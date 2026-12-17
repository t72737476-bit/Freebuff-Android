package app.rofscit.freebuff.engine

/**
 * Emulator terminal VT100/xterm minimal, murni Kotlin (tanpa dependensi
 * Android) supaya bisa di-unit-test di JVM.
 *
 * Kenapa ini ada: Freebuff adalah TUI full-screen yang me-redraw
 * layarnya (gerakan kursor + erase + tulis ulang). Parser lama yang
 * meng-append per baris dan men-strip ANSI membocorkan sisa sequence
 * (`[>0q[>4;1m`, `[38;2;172;179;191m`), logo blok, border box, dan
 * status berulang ke chat. Dengan grid layar sungguhan, redraw hanya
 * menimpa sel yang sama; [snapshotLines] adalah keadaan layar saat
 * ini, bukan akumulasi semua frame.
 *
 * Yang diimplementasikan:
 * - Teks per code point UTF-16 (surrogate pair utuh), karakter lebar
 *   (CJK/emoji) menempati 2 sel (sel lanjutan = string kosong),
 *   combining mark menempel ke sel sebelumnya.
 * - Kontrol C0: CR, LF/VT/FF, BS, TAB, BEL, SI/SO (shift charset),
 *   CAN/SUB (batalkan sequence).
 * - CSI lengkap: private prefix (`?`, `>`, `=`, `<`), parameter
 *   `;`/`:` dan intermediate (` `, `!`, `$`, `'`, ...). SGR (`m`)
 *   dan sequence tak dikenal diabaikan dengan aman. Gerakan kursor
 *   A B C D E F G H f d e a `, erase J/K/X, insert/delete baris L/M,
 *   insert/delete karakter @/P, scroll S/T, scroll region r,
 *   save/restore cursor s/u, alternate screen ?47/?1047/?1049,
 *   origin mode ?6, wrap mode ?7, insert mode 4, newline mode 20.
 * - OSC (diakhiri BEL atau ST), DCS/APC/PM/SOS (skip sampai ST).
 * - ESC: charset designate ( ) * +, save/restore 7/8, reset c,
 *   index D, next-line E, reverse-index M, intermediate lain.
 * - Scrollback maks [MAX_SCROLLBACK] baris, hanya dari main screen
 *   (alternate screen tidak masuk scrollback).
 *
 * Sequence yang terpotong antar-[feed] ditahan di state parser:
 * feed parsial tidak pernah membocorkan potongan escape ke grid.
 *
 * Tidak thread-safe; pemanggil menyinkronkan akses (FreebuffSession
 * memakai satu lock untuk feed/snapshot/resize).
 */
class VtScreen(cols: Int, rows: Int) {

    var cols: Int = cols.coerceAtLeast(1)
        private set
    var rows: Int = rows.coerceAtLeast(1)
        private set

    /** Grid layar aktif: rows baris, masing-masing cols sel. */
    private var grid: MutableList<MutableList<String>> = blankGrid(this.cols, this.rows)

    /** Grid main screen yang disimpan saat alternate screen aktif. */
    private var savedMainGrid: MutableList<MutableList<String>>? = null
    private var inAltScreen = false

    private val scrollback = ArrayDeque<String>()

    private var cursorX = 0
    private var cursorY = 0
    private var pendingWrap = false

    private var scrollTop = 0
    private var scrollBottom = this.rows - 1

    private var originMode = false
    private var wrapMode = true
    private var insertMode = false
    private var newlineMode = false

    // Charset: G0/G1 yang di-designate + yang sedang aktif (GL).
    private var g0Charset = 'B'
    private var g1Charset = 'B'
    private var activeCharsetIsG1 = false

    private data class SavedCursor(
        val x: Int,
        val y: Int,
        val pendingWrap: Boolean,
        val g0: Char,
        val g1: Char,
        val g1Active: Boolean,
        val originMode: Boolean,
        val wrapMode: Boolean,
    )

    private var savedCursor: SavedCursor? = null
    private var altSavedCursor: SavedCursor? = null

    private var lastPrinted: String? = null

    // ------------------------------------------------------------------
    // State parser
    // ------------------------------------------------------------------

    private enum class State {
        GROUND, ESC, ESC_INTERMEDIATE, CHARSET_DESIGNATE,
        CSI, OSC, OSC_ESC, STRING, STRING_ESC,
    }

    private var state = State.GROUND
    private val csiParams = StringBuilder()
    private val csiIntermediates = StringBuilder()
    private var escIntermediate = ' '
    private var charsetSlot = 0

    // ------------------------------------------------------------------
    // API publik
    // ------------------------------------------------------------------

    /** Umpankan potongan output PTY (boleh memotong sequence di mana pun). */
    fun feed(input: String) {
        // Gabung surrogate tinggi yang tertahan dari feed sebelumnya.
        val text = pendingHighSurrogate?.let { held ->
            pendingHighSurrogate = null
            held.toString() + input
        } ?: input
        var i = 0
        while (i < text.length) {
            val cp = Character.codePointAt(text, i)
            val charCount = Character.charCount(cp)
            // Surrogate tinggi di ekor feed: tahan sampai feed berikut
            // agar pasangan tidak pecah jadi replacement char.
            if (cp in 0xD800..0xDBFF && i + charCount >= text.length) {
                pendingHighSurrogate = text[i]
                break
            }
            val ch = text[i]
            i += charCount
            when (state) {
                State.GROUND -> onGround(cp, ch)
                State.ESC -> onEsc(cp, ch)
                State.ESC_INTERMEDIATE -> onEscIntermediate(ch)
                State.CHARSET_DESIGNATE -> {
                    // Satu karakter final 0x30..0x7E menutup designate.
                    if (ch.code in 0x30..0x7E) {
                        when (charsetSlot) {
                            0 -> g0Charset = ch
                            1 -> g1Charset = ch
                            // G2/G3 tidak dipakai GL; abaikan.
                        }
                        state = State.GROUND
                    } else {
                        state = State.GROUND
                        onGround(cp, ch)
                    }
                }
                State.CSI -> onCsi(ch)
                State.OSC -> when {
                    ch == BEL -> state = State.GROUND
                    ch == ESC -> state = State.OSC_ESC
                    ch == CAN || ch == SUB -> state = State.GROUND
                    // Isi OSC (judul window, hyperlink, dll) diabaikan.
                }
                State.OSC_ESC -> {
                    if (ch == '\\') {
                        state = State.GROUND // ST: OSC selesai.
                    } else {
                        // ESC memulai sequence baru; OSC batal.
                        state = State.ESC
                        onEsc(cp, ch)
                    }
                }
                State.STRING -> when {
                    ch == ESC -> state = State.STRING_ESC
                    ch == CAN || ch == SUB -> state = State.GROUND
                    // DCS/APC/PM/SOS: skip semua sampai ST.
                }
                State.STRING_ESC -> {
                    if (ch == '\\') {
                        state = State.GROUND
                    } else {
                        state = State.ESC
                        onEsc(cp, ch)
                    }
                }
            }
        }
    }

    private var pendingHighSurrogate: Char? = null

    /** Ubah ukuran grid; isi dipertahankan sebisa mungkin. */
    fun resize(newCols: Int, newRows: Int) {
        val c = newCols.coerceAtLeast(1)
        val r = newRows.coerceAtLeast(1)
        if (c == cols && r == rows) return
        grid = resizeGrid(grid, c, r, pushToScrollback = !inAltScreen)
        savedMainGrid?.let { savedMainGrid = resizeGrid(it, c, r, pushToScrollback = false) }
        cols = c
        rows = r
        scrollTop = 0
        scrollBottom = r - 1
        cursorX = cursorX.coerceIn(0, c - 1)
        cursorY = cursorY.coerceIn(0, r - 1)
        pendingWrap = false
    }

    /**
     * Scrollback + layar saat ini, tiap baris di-trimEnd, baris kosong
     * di ekor dibuang. Baris kosong di tengah dipertahankan (pemisah
     * paragraf).
     */
    fun snapshotLines(): List<String> {
        val lines = ArrayList<String>(scrollback.size + rows)
        lines.addAll(scrollback)
        for (row in grid) lines.add(row.joinToString("").trimEnd())
        return trimTrailingBlank(lines)
    }

    /**
     * Frame aktif saja (grid saat ini, tanpa scrollback), tiap baris
     * di-trimEnd, baris kosong di ekor dibuang. State "sekarang"
     * (busy/izin/saran/spinner) harus diekstrak dari sini, bukan dari
     * [snapshotLines]: prompt izin atau spinner lama yang sudah masuk
     * scrollback tidak boleh mengunci dialog/busy selamanya. Bila
     * frame tidak kosong, hasilnya adalah sufiks [snapshotLines].
     */
    fun frameLines(): List<String> =
        trimTrailingBlank(grid.map { row -> row.joinToString("").trimEnd() })

    private fun trimTrailingBlank(lines: List<String>): List<String> {
        var end = lines.size
        while (end > 0 && lines[end - 1].isBlank()) end--
        return lines.subList(0, end).toList()
    }

    /** Reset total (seperti ESC c): grid, scrollback, mode, kursor. */
    fun reset() {
        grid = blankGrid(cols, rows)
        savedMainGrid = null
        inAltScreen = false
        scrollback.clear()
        cursorX = 0
        cursorY = 0
        pendingWrap = false
        scrollTop = 0
        scrollBottom = rows - 1
        originMode = false
        wrapMode = true
        insertMode = false
        newlineMode = false
        g0Charset = 'B'
        g1Charset = 'B'
        activeCharsetIsG1 = false
        savedCursor = null
        altSavedCursor = null
        lastPrinted = null
        state = State.GROUND
        pendingHighSurrogate = null
    }

    // ------------------------------------------------------------------
    // Ground / teks
    // ------------------------------------------------------------------

    private fun onGround(cp: Int, ch: Char) {
        when {
            ch == ESC -> state = State.ESC
            ch == '\r' -> {
                cursorX = 0
                pendingWrap = false
            }
            ch == '\n' || ch == VT || ch == FF -> {
                indexDown()
                if (newlineMode) cursorX = 0
                pendingWrap = false
            }
            ch == BS -> {
                if (cursorX > 0) cursorX--
                pendingWrap = false
            }
            ch == '\t' -> {
                val next = ((cursorX / 8) + 1) * 8
                cursorX = minOf(next, cols - 1)
                pendingWrap = false
            }
            ch == BEL || ch == NUL || ch == DEL -> Unit
            ch == SO -> activeCharsetIsG1 = true
            ch == SI -> activeCharsetIsG1 = false
            ch.code < 0x20 -> Unit // kontrol C0 lain: abaikan
            else -> printCodePoint(cp)
        }
    }

    private fun printCodePoint(cp: Int) {
        var glyph = if (cp in 0xD800..0xDFFF) {
            "\uFFFD" // surrogate yatim
        } else {
            String(Character.toChars(cp))
        }
        // DEC special graphics (charset '0'): q=─, x=│, l=╭/┌, dst.
        val charset = if (activeCharsetIsG1) g1Charset else g0Charset
        if (charset == '0' && cp in 0x5F..0x7E) {
            glyph = DEC_GRAPHICS[cp - 0x5F].toString()
        }
        val width = charWidth(cp)
        if (width == 0) {
            // Combining mark / variation selector / ZWJ: tempel ke sel
            // sebelumnya agar tidak menggeser kolom.
            val targetX = when {
                pendingWrap -> cols - 1
                cursorX > 0 -> cursorX - 1
                else -> 0
            }
            val cell = grid[cursorY][targetX]
            if (cell.isNotEmpty()) grid[cursorY][targetX] = cell + glyph
            return
        }
        if (pendingWrap && wrapMode) {
            cursorX = 0
            indexDown()
        }
        pendingWrap = false
        if (insertMode) insertBlankChars(width)
        if (width == 2 && cursorX == cols - 1) {
            // Karakter lebar di kolom terakhir: bungkus ke baris berikut
            // (atau timpa kolom terakhir bila wrap mati).
            if (wrapMode) {
                grid[cursorY][cursorX] = " "
                cursorX = 0
                indexDown()
            }
        }
        clearWideAt(cursorX, cursorY)
        grid[cursorY][cursorX] = glyph
        if (width == 2 && cursorX + 1 < cols) {
            clearWideAt(cursorX + 1, cursorY)
            grid[cursorY][cursorX + 1] = ""
        }
        lastPrinted = glyph
        val advance = if (width == 2 && cursorX + 1 < cols) 2 else 1
        if (cursorX + advance >= cols) {
            cursorX = cols - 1
            if (wrapMode) pendingWrap = true
        } else {
            cursorX += advance
        }
    }

    /** Bila sel adalah separuh karakter lebar, bersihkan pasangannya. */
    private fun clearWideAt(x: Int, y: Int) {
        val cell = grid[y][x]
        if (cell.isEmpty()) {
            // Sel lanjutan: kosongkan sel utamanya di kiri.
            if (x > 0 && grid[y][x - 1].isNotEmpty()) grid[y][x - 1] = " "
        } else if (x + 1 < cols && grid[y][x + 1].isEmpty()) {
            grid[y][x + 1] = " "
        }
    }

    // ------------------------------------------------------------------
    // ESC
    // ------------------------------------------------------------------

    private fun onEsc(cp: Int, ch: Char) {
        when {
            ch == '[' -> {
                csiParams.setLength(0)
                csiIntermediates.setLength(0)
                state = State.CSI
            }
            ch == ']' -> state = State.OSC
            ch == 'P' || ch == 'X' || ch == '^' || ch == '_' -> state = State.STRING
            ch == '(' || ch == ')' || ch == '*' || ch == '+' -> {
                charsetSlot = when (ch) {
                    '(' -> 0
                    ')' -> 1
                    '*' -> 2
                    else -> 3
                }
                state = State.CHARSET_DESIGNATE
            }
            ch.code in 0x20..0x2F -> {
                escIntermediate = ch
                state = State.ESC_INTERMEDIATE
            }
            ch == '7' -> {
                saveCursor()
                state = State.GROUND
            }
            ch == '8' -> {
                restoreCursor()
                state = State.GROUND
            }
            ch == 'c' -> reset()
            ch == 'D' -> {
                indexDown()
                pendingWrap = false
                state = State.GROUND
            }
            ch == 'E' -> {
                cursorX = 0
                indexDown()
                pendingWrap = false
                state = State.GROUND
            }
            ch == 'M' -> {
                reverseIndex()
                pendingWrap = false
                state = State.GROUND
            }
            ch == CAN || ch == SUB -> state = State.GROUND
            else -> state = State.GROUND // =, >, H, \, dll: abaikan
        }
    }

    private fun onEscIntermediate(ch: Char) {
        when {
            ch.code in 0x20..0x2F -> escIntermediate = ch // intermediate lanjutan
            ch.code in 0x30..0x7E -> state = State.GROUND // final: abaikan
            ch == ESC -> state = State.ESC
            else -> state = State.GROUND
        }
    }

    // ------------------------------------------------------------------
    // CSI
    // ------------------------------------------------------------------

    private fun onCsi(ch: Char) {
        when {
            ch.code in 0x30..0x3F -> csiParams.append(ch) // 0-9 ; : < = > ?
            ch.code in 0x20..0x2F -> csiIntermediates.append(ch)
            ch.code in 0x40..0x7E -> {
                dispatchCsi(ch)
                state = State.GROUND
            }
            ch == ESC -> state = State.ESC // sequence batal, mulai baru
            ch == CAN || ch == SUB -> state = State.GROUND
            ch == BEL || ch == BS || ch == '\t' || ch == '\r' || ch == '\n' -> {
                // Kontrol di tengah CSI dieksekusi, sequence berlanjut.
                onGround(ch.code, ch)
            }
            else -> Unit
        }
    }

    private fun dispatchCsi(final: Char) {
        val raw = csiParams.toString()
        val intermediates = csiIntermediates.toString()
        val prefix = raw.firstOrNull()?.takeIf { it in "<=>?" }
        val paramText = if (prefix != null) raw.substring(1) else raw
        val params: List<Int?> = if (paramText.isEmpty()) {
            emptyList()
        } else {
            paramText.split(';', ':').map { it.toIntOrNull() }
        }
        fun p(index: Int, default: Int): Int =
            params.getOrNull(index)?.takeIf { it > 0 } ?: default
        fun p0(index: Int): Int = params.getOrNull(index) ?: 0

        // SGR dan sequence ber-intermediate khusus (cursor style q,
        // DECSCUSR, dll) tidak mengubah grid.
        if (final == 'm') return
        if (intermediates.isNotEmpty() && final !in "hl") {
            // Mis. CSI 2 SP q, CSI ! p (soft reset): abaikan kecuali
            // soft reset yang mengembalikan mode ke default.
            if (intermediates == "!" && final == 'p') {
                insertMode = false
                originMode = false
                wrapMode = true
                scrollTop = 0
                scrollBottom = rows - 1
            }
            return
        }

        when (final) {
            'A' -> moveCursor(cursorX, cursorY - p(0, 1))
            'B', 'e' -> moveCursor(cursorX, cursorY + p(0, 1))
            'C', 'a' -> moveCursor(cursorX + p(0, 1), cursorY)
            'D' -> moveCursor(cursorX - p(0, 1), cursorY)
            'E' -> moveCursor(0, cursorY + p(0, 1))
            'F' -> moveCursor(0, cursorY - p(0, 1))
            'G', '`' -> moveCursor(p(0, 1) - 1, cursorY)
            'H', 'f' -> {
                val row = p(0, 1) - 1
                val col = p(1, 1) - 1
                if (originMode) {
                    moveCursor(col, scrollTop + row)
                } else {
                    moveCursor(col, row)
                }
            }
            'd' -> {
                val row = p(0, 1) - 1
                moveCursor(cursorX, if (originMode) scrollTop + row else row)
            }
            'J' -> eraseInDisplay(p0(0))
            'K' -> eraseInLine(p0(0))
            'X' -> eraseChars(p(0, 1))
            'L' -> insertLines(p(0, 1))
            'M' -> deleteLines(p(0, 1))
            '@' -> insertBlankChars(p(0, 1))
            'P' -> deleteChars(p(0, 1))
            'S' -> scrollRegionUp(p(0, 1))
            'T' -> if (prefix == null && params.size <= 1) scrollRegionDown(p(0, 1))
            'r' -> {
                val top = (p(0, 1) - 1).coerceIn(0, rows - 1)
                val bottom = (p(1, rows) - 1).coerceIn(0, rows - 1)
                if (bottom > top) {
                    scrollTop = top
                    scrollBottom = bottom
                } else {
                    scrollTop = 0
                    scrollBottom = rows - 1
                }
                // DECSTBM memindahkan kursor ke home (relatif origin).
                moveCursor(0, if (originMode) scrollTop else 0)
            }
            's' -> if (prefix == null) saveCursor()
            'u' -> if (prefix == null && intermediates.isEmpty()) restoreCursor()
            // CSI >...u / =...u / <...u = kitty keyboard protocol: abaikan.
            'h' -> setModes(params, prefix, enabled = true)
            'l' -> setModes(params, prefix, enabled = false)
            'b' -> {
                // REP: ulangi karakter terakhir.
                val glyph = lastPrinted
                if (glyph != null) {
                    repeat(p(0, 1).coerceAtMost(cols * 2)) {
                        printCodePoint(glyph.codePointAt(0))
                    }
                }
            }
            // c (DA), n (DSR), q, t, x, Z, I, ...: tidak mengubah grid.
            else -> Unit
        }
    }

    private fun setModes(params: List<Int?>, prefix: Char?, enabled: Boolean) {
        for (param in params) {
            val mode = param ?: continue
            if (prefix == '?') {
                when (mode) {
                    6 -> {
                        originMode = enabled
                        moveCursor(0, if (originMode) scrollTop else 0)
                    }
                    7 -> wrapMode = enabled
                    47, 1047 -> if (enabled) enterAltScreen(clear = mode == 1047) else exitAltScreen()
                    1048 -> if (enabled) saveCursor() else restoreCursor()
                    1049 -> if (enabled) {
                        altSavedCursor = currentSavedCursor()
                        enterAltScreen(clear = true)
                    } else {
                        exitAltScreen()
                        altSavedCursor?.let { applySavedCursor(it) }
                        altSavedCursor = null
                    }
                    // 25 kursor, 2004 bracketed paste, 1000+ mouse,
                    // 2026 synchronized output, dll: abaikan.
                    else -> Unit
                }
            } else if (prefix == null) {
                when (mode) {
                    4 -> insertMode = enabled
                    20 -> newlineMode = enabled
                    else -> Unit
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Operasi grid
    // ------------------------------------------------------------------

    private fun moveCursor(x: Int, y: Int) {
        cursorX = x.coerceIn(0, cols - 1)
        cursorY = if (originMode) {
            y.coerceIn(scrollTop, scrollBottom)
        } else {
            y.coerceIn(0, rows - 1)
        }
        pendingWrap = false
    }

    private fun indexDown() {
        if (cursorY == scrollBottom) {
            scrollRegionUp(1)
        } else if (cursorY < rows - 1) {
            cursorY++
        }
    }

    private fun reverseIndex() {
        if (cursorY == scrollTop) {
            scrollRegionDown(1)
        } else if (cursorY > 0) {
            cursorY--
        }
    }

    private fun scrollRegionUp(count: Int) {
        val n = count.coerceIn(0, scrollBottom - scrollTop + 1)
        repeat(n) {
            val removed = grid.removeAt(scrollTop)
            if (!inAltScreen && scrollTop == 0) {
                pushScrollback(removed.joinToString("").trimEnd())
            }
            grid.add(scrollBottom, blankRow(cols))
        }
    }

    private fun scrollRegionDown(count: Int) {
        val n = count.coerceIn(0, scrollBottom - scrollTop + 1)
        repeat(n) {
            grid.removeAt(scrollBottom)
            grid.add(scrollTop, blankRow(cols))
        }
    }

    private fun pushScrollback(line: String) {
        scrollback.addLast(line)
        while (scrollback.size > MAX_SCROLLBACK) scrollback.removeFirst()
    }

    private fun eraseInDisplay(mode: Int) {
        when (mode) {
            0 -> {
                eraseInLine(0)
                for (y in cursorY + 1 until rows) grid[y] = blankRow(cols)
            }
            1 -> {
                eraseInLine(1)
                for (y in 0 until cursorY) grid[y] = blankRow(cols)
            }
            2 -> for (y in 0 until rows) grid[y] = blankRow(cols)
            3 -> {
                for (y in 0 until rows) grid[y] = blankRow(cols)
                scrollback.clear()
            }
        }
    }

    private fun eraseInLine(mode: Int) {
        val row = grid[cursorY]
        when (mode) {
            0 -> for (x in cursorX until cols) row[x] = " "
            1 -> for (x in 0..cursorX) row[x] = " "
            2 -> for (x in 0 until cols) row[x] = " "
        }
        pendingWrap = false
    }

    private fun eraseChars(count: Int) {
        val row = grid[cursorY]
        val end = minOf(cols, cursorX + count)
        for (x in cursorX until end) row[x] = " "
    }

    private fun insertLines(count: Int) {
        if (cursorY !in scrollTop..scrollBottom) return
        val n = count.coerceAtMost(scrollBottom - cursorY + 1)
        repeat(n) {
            grid.removeAt(scrollBottom)
            grid.add(cursorY, blankRow(cols))
        }
    }

    private fun deleteLines(count: Int) {
        if (cursorY !in scrollTop..scrollBottom) return
        val n = count.coerceAtMost(scrollBottom - cursorY + 1)
        repeat(n) {
            grid.removeAt(cursorY)
            grid.add(scrollBottom, blankRow(cols))
        }
    }

    private fun insertBlankChars(count: Int) {
        val row = grid[cursorY]
        val n = count.coerceAtMost(cols - cursorX)
        for (x in cols - 1 downTo cursorX + n) row[x] = row[x - n]
        for (x in cursorX until cursorX + n) row[x] = " "
    }

    private fun deleteChars(count: Int) {
        val row = grid[cursorY]
        val n = count.coerceAtMost(cols - cursorX)
        for (x in cursorX until cols - n) row[x] = row[x + n]
        for (x in cols - n until cols) row[x] = " "
    }

    private fun enterAltScreen(clear: Boolean) {
        if (inAltScreen) {
            if (clear) grid = blankGrid(cols, rows)
            return
        }
        savedMainGrid = grid
        grid = blankGrid(cols, rows)
        inAltScreen = true
    }

    private fun exitAltScreen() {
        if (!inAltScreen) return
        grid = savedMainGrid ?: blankGrid(cols, rows)
        savedMainGrid = null
        inAltScreen = false
        cursorX = cursorX.coerceIn(0, cols - 1)
        cursorY = cursorY.coerceIn(0, rows - 1)
        pendingWrap = false
    }

    private fun currentSavedCursor() = SavedCursor(
        x = cursorX,
        y = cursorY,
        pendingWrap = pendingWrap,
        g0 = g0Charset,
        g1 = g1Charset,
        g1Active = activeCharsetIsG1,
        originMode = originMode,
        wrapMode = wrapMode,
    )

    private fun saveCursor() {
        savedCursor = currentSavedCursor()
    }

    private fun applySavedCursor(saved: SavedCursor) {
        cursorX = saved.x.coerceIn(0, cols - 1)
        cursorY = saved.y.coerceIn(0, rows - 1)
        pendingWrap = saved.pendingWrap
        g0Charset = saved.g0
        g1Charset = saved.g1
        activeCharsetIsG1 = saved.g1Active
        originMode = saved.originMode
        wrapMode = saved.wrapMode
    }

    private fun restoreCursor() {
        savedCursor?.let { applySavedCursor(it) }
    }

    private fun resizeGrid(
        old: MutableList<MutableList<String>>,
        newCols: Int,
        newRows: Int,
        pushToScrollback: Boolean,
    ): MutableList<MutableList<String>> {
        var lines = old.map { row ->
            val resized = MutableList(newCols) { x -> row.getOrElse(x) { " " } }
            // Potongan di tengah karakter lebar: sel lanjutan yatim
            // di kolom pertama / sel utama tanpa pasangan di ekor.
            if (resized.isNotEmpty() && resized[0].isEmpty()) resized[0] = " "
            if (resized.size > 1 && resized[resized.size - 1].isNotEmpty() &&
                charWidth(resized[resized.size - 1].codePointAt(0)) == 2
            ) {
                resized[resized.size - 1] = " "
            }
            resized
        }.toMutableList()
        if (lines.size > newRows) {
            val excess = lines.size - newRows
            if (pushToScrollback) {
                for (i in 0 until excess) {
                    pushScrollback(lines[i].joinToString("").trimEnd())
                }
            }
            lines = lines.drop(excess).toMutableList()
        }
        while (lines.size < newRows) lines.add(blankRow(newCols))
        return lines
    }

    private fun blankRow(width: Int): MutableList<String> = MutableList(width) { " " }

    private fun blankGrid(width: Int, height: Int): MutableList<MutableList<String>> =
        MutableList(height) { blankRow(width) }

    companion object {
        const val MAX_SCROLLBACK = 600

        private const val ESC = '\u001B'
        private const val BEL = '\u0007'
        private const val BS = '\u0008'
        private const val VT = '\u000B'
        private const val FF = '\u000C'
        private const val SO = '\u000E'
        private const val SI = '\u000F'
        private const val CAN = '\u0018'
        private const val SUB = '\u001A'
        private const val NUL = '\u0000'
        private const val DEL = '\u007F'

        /** DEC special graphics untuk 0x5F..0x7E. */
        private const val DEC_GRAPHICS =
            "\u00A0\u25C6\u2592\u2409\u240C\u240D\u240A\u00B0\u00B1\u2424\u240B" +
                "\u2518\u2510\u250C\u2514\u253C\u23BA\u23BB\u2500\u23BC\u23BD" +
                "\u251C\u2524\u2534\u252C\u2502\u2264\u2265\u03C0\u2260\u00A3\u00B7"

        /** Lebar sel: 0 combining, 2 lebar (CJK/emoji), 1 sisanya. */
        internal fun charWidth(cp: Int): Int = when {
            cp == 0 -> 0
            cp < 0x20 -> 0
            cp in 0x0300..0x036F || // combining diacritical
                cp in 0x0483..0x0489 ||
                cp in 0x0591..0x05BD || cp == 0x05BF ||
                cp in 0x05C1..0x05C2 || cp in 0x05C4..0x05C7 ||
                cp in 0x0610..0x061A || cp in 0x064B..0x065F ||
                cp == 0x0670 || cp in 0x06D6..0x06DC ||
                cp in 0x0E31..0x0E3A || cp in 0x0E47..0x0E4E ||
                cp in 0x1AB0..0x1AFF || cp in 0x1DC0..0x1DFF ||
                cp in 0x20D0..0x20FF || // combining marks for symbols
                cp in 0xFE00..0xFE0F || // variation selectors
                cp in 0xFE20..0xFE2F ||
                cp == 0x200B || cp == 0x200D || cp == 0xFEFF -> 0
            cp in 0x1100..0x115F || // Hangul Jamo
                cp in 0x2E80..0x303E || // CJK radicals/kangxi
                cp in 0x3041..0x33FF || // Hiragana..CJK compat
                cp in 0x3400..0x4DBF || // CJK ext A
                cp in 0x4E00..0x9FFF || // CJK unified
                cp in 0xA000..0xA4CF || // Yi
                cp in 0xAC00..0xD7A3 || // Hangul syllables
                cp in 0xF900..0xFAFF || // CJK compat ideographs
                cp in 0xFE30..0xFE4F || // CJK compat forms
                cp in 0xFF00..0xFF60 || // fullwidth forms
                cp in 0xFFE0..0xFFE6 ||
                cp in 0x1F300..0x1F64F || // emoji
                cp in 0x1F680..0x1F6FF ||
                cp in 0x1F900..0x1F9FF ||
                cp in 0x1FA70..0x1FAFF ||
                cp in 0x20000..0x2FFFD ||
                cp in 0x30000..0x3FFFD -> 2
            else -> 1
        }
    }
}
