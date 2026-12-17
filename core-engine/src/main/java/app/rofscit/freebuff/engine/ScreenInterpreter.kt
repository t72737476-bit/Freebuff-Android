package app.rofscit.freebuff.engine

/**
 * Mengubah snapshot grid terminal (VtScreen) menjadi transcript chat
 * bersih + [ChatUiState]. Murni Kotlin, bisa di-unit-test di JVM.
 *
 * Kenapa dari layar, bukan file sesi: format file sesi manicode
 * (`~/.config/manicode/...`) belum terverifikasi, jadi watcher file
 * sesi tidak dipakai sebagai sumber transcript. Layar TUI adalah
 * sumber utama; interpreter ini yang menjinakkannya.
 *
 * ## Dedupe & streaming (inti desain)
 *
 * Snapshot adalah keadaan layar saat ini (scrollback + frame TUI),
 * bukan aliran append: baris yang sama muncul lagi di setiap redraw.
 * Karena itu interpreter memelihara daftar baris "committed" dan
 * hanya menambahkan baris kandidat yang belum pernah di-commit,
 * dihitung dengan multiset kunci ternormalisasi (jenis + teks):
 * kandidat yang memuat baris sama dua kali me-commit dua kali,
 * redraw yang memuatnya sekali lagi tidak menambah apa-apa, dan
 * frame yang sempat ter-erase di tengah redraw tidak menghapus
 * transcript yang sudah committed.
 *
 * Baris konten terakhir yang belum pernah terlihat identik di
 * snapshot sebelumnya dianggap masih streaming: ia ditahan sebagai
 * satu item "live" yang di-replace tiap snapshot (bukan bubble
 * baru). Baris di atasnya yang sudah tidak terakhir, atau yang
 * muncul identik dua snapshot berturut-turut, di-commit. Bila baris
 * live ternyata perpanjangan prefix dari baris committed terakhir
 * (streaming sempat berhenti lalu lanjut), baris committed itu
 * ditarik kembali jadi live agar tidak dobel sebagian. Baris-baris
 * asisten berurutan digabung jadi satu AssistantText saat render,
 * jadi paragraf yang tumbuh tetap satu bubble.
 *
 * Spinner thinking/working varian apa pun (thinking/hinking/
 * tinking/thnking/thiking/working...) tidak pernah jadi baris
 * transcript. Kalimat ringkasan think (mis. "Greeting and waiting
 * for the user to describe their request.") selalu masuk ThinkLog
 * collapsible, tidak pernah bubble asisten, di mana pun posisinya
 * terhadap spinner; selama busy ada satu ThinkLog live tambahan
 * sebagai indikator. Durasi think diambil dari baris timer
 * ("2s ■ Esc", footer "• 2s • △ ▽", "Completed in 2s").
 *
 * Baris otomatis CLI lain juga dibuang dari transcript: referral/
 * invite ("✦ Refer friends 'n earn hours:", "Copy invite link
 * Learn More"), timestamp "[10:57 AM]", echo pesan user, baris
 * status model ("/model to change" maupun "/ model to change",
 * segmen "Chat: …", path config "~/.config/manicode"), footer
 * durasi/ikon, dan petunjuk "… for history". Chip model diekstrak
 * dari segmen pertama baris status plus mode-nya (mis.
 * "DeepSeek V4.1 Flash · Efficient"); path proyek hanya dari
 * segmen path status yang layak (bukan folder config).
 *
 * Layar picker `/model` di frame aktif (judul mengandung "model"
 * + daftar opsi berpenanda ❯/>/●/○) diekstrak ke
 * ChatUiState.modelOptions/modelPickerVisible dan baris-barisnya
 * tidak masuk transcript.
 *
 * Event user tidak dibuat di sini (bubble user dipegang sesi/UI);
 * echo pesan yang sudah dikirim ([sentMessages]) dibuang dari
 * transcript.
 *
 * Transcript diambil dari scrollback+frame, tetapi state sekarang
 * (busy/izin/saran/spinner/think) hanya dari frame aktif
 * (`frameLines`): prompt/spinner lama di scrollback tidak mengunci
 * dialog atau busy. Model/path/ad lengket dari frame. Dedupe
 * di-reset per turn user ([onUserTurn]) dengan seed dari kandidat
 * terakhir, agar baris identik sah di turn berikutnya tetap muncul.
 */
class ScreenInterpreter {

    data class Interpreted(
        val events: List<ChatEvent>,
        val state: ChatUiState,
    )

    private enum class Kind { ASSISTANT, THINK, TOOL, CODE, SYSTEM, BLANK }

    private data class ContentLine(
        val kind: Kind,
        val text: String,
        val title: String? = null,
        val exitCode: Int? = null,
        val rawIndex: Int = -1,
        /** Durasi think (detik) untuk Kind.THINK, diisi dari timer. */
        var durationSeconds: Int? = null,
    ) {
        val key: String get() = "${kind.name}\u0000${title ?: ""}\u0000$text\u0000${exitCode ?: ""}"
    }

    // Transcript committed + hitungan dedupe-nya.
    private val committed = mutableListOf<ContentLine>()
    private val committedCounts = mutableMapOf<String, Int>()

    // Kandidat snapshot sebelumnya, untuk deteksi baris stabil.
    private var prevContentCounts: Map<String, Int> = emptyMap()
    private var prevLastContentKey: String? = null

    // Baris stabil snapshot terakhir (tanpa baris live), untuk seed
    // dedupe saat turn user baru dimulai (lihat onUserTurn).
    private var lastStableCandidates: List<ContentLine> = emptyList()

    // Prompt izin terakhir yang terlihat di frame + penekanan prompt
    // identik sesaat setelah dijawab, agar frame lama yang belum
    // ter-redraw tidak memunculkan dialog yang sama lagi.
    private var lastPermission: PermissionPrompt? = null
    private var suppressedPermissionHash: Int? = null
    private var suppressedPermissionUntilMs: Long = 0L

    /** Durasi think turn ini (detik, nilai timer terbesar terlihat). */
    private var thinkDurationSeconds: Int? = null

    // State lengket: tidak hilang hanya karena satu frame redraw
    // tidak memuat baris statusnya.
    private var stickyModel: String? = null
    private var modelMode: String? = null
    private var stickyPath: String? = null
    private var stickyAd: String? = null
    private var hoursRemaining: String? = null
    private var streakDays: Int? = null

    fun reset() {
        committed.clear()
        committedCounts.clear()
        prevContentCounts = emptyMap()
        prevLastContentKey = null
        lastStableCandidates = emptyList()
        lastPermission = null
        suppressedPermissionHash = null
        suppressedPermissionUntilMs = 0L
        thinkDurationSeconds = null
        stickyModel = null
        modelMode = null
        stickyPath = null
        stickyAd = null
        hoursRemaining = null
        streakDays = null
    }

    /**
     * Kosongkan transcript tampil (mis. perintah /new) tetapi pertahankan
     * hitungan dedupe dan state lengket, supaya konten lama yang masih
     * ada di scrollback layar tidak di-commit ulang.
     */
    fun clearTranscript() {
        committed.clear()
        thinkDurationSeconds = null
        lastPermission = null
        suppressedPermissionHash = null
        suppressedPermissionUntilMs = 0L
    }

    /**
     * Turn user baru dimulai. Hitungan dedupe global di-reset agar
     * baris identik yang sah di turn berikutnya (mis. "Selesai."
     * lagi) tidak hilang, tetapi event committed dipertahankan dan
     * hitungan di-seed dari kandidat stabil snapshot terakhir:
     * baris lama yang masih tampil di layar terkunci pada jumlah
     * tampilnya saat ini, jadi hanya kemunculan tambahan di turn
     * baru yang di-commit. Baris live terakhir tidak ikut di-seed
     * karena belum committed; ia harus tetap bisa di-commit saat
     * stabil.
     */
    fun onUserTurn() {
        // Timer turn sebelumnya tidak boleh menempel ke think baru.
        thinkDurationSeconds = null
        committedCounts.clear()
        var prevNonBlankKey: String? = null
        for (line in lastStableCandidates) {
            if (line.kind == Kind.BLANK) {
                val blankKey = "BLANK\u0000${prevNonBlankKey ?: ""}"
                committedCounts[blankKey] = (committedCounts[blankKey] ?: 0) + 1
            } else {
                prevNonBlankKey = line.key
                committedCounts[line.key] = (committedCounts[line.key] ?: 0) + 1
            }
        }
    }

    /**
     * Tekan prompt izin yang baru saja dijawab: prompt identik
     * (hash judul+detail sama) tidak dimunculkan lagi selama
     * [PERMISSION_SUPPRESS_MS], memberi waktu TUI me-redraw frame
     * tanpa prompt itu. Prompt berbeda tetap muncul seketika.
     */
    fun suppressPermission() {
        val permission = lastPermission ?: return
        suppressedPermissionHash = permissionHash(permission.title, permission.detail)
        suppressedPermissionUntilMs =
            System.currentTimeMillis() + PERMISSION_SUPPRESS_MS
    }

    private fun permissionHash(title: String, detail: String): Int =
        (title + "\u0000" + detail).hashCode()

    /**
     * [lines] = scrollback + frame (sumber transcript), [frameLines]
     * = frame aktif saja (sumber state sekarang: busy, izin, saran,
     * spinner/think; model/path/ad lengket dari frame). Prompt izin
     * atau spinner lama di scrollback tidak boleh mengunci state.
     * Default [frameLines] = [lines] untuk pemanggil lama/test.
     */
    fun onSnapshot(
        lines: List<String>,
        sentMessages: List<String>,
        frameLines: List<String> = lines,
    ): Interpreted {
        val cleaned = lines.map { cleanLine(it) }
        // Timestamp "[10:57 AM]" (sendiri / awalan / akhiran) bukan
        // konten: buang sebelum klasifikasi & ekstraksi state.
        val stripped = cleaned.map { stripTimestamp(stripBorder(it)) }
        val frameStripped =
            frameLines.map { stripTimestamp(stripBorder(cleanLine(it))) }
        val sentNormalized = sentMessages
            .flatMap { it.lines() }
            .map { normalize(it) }
            .filter { it.isNotEmpty() }
            .toSet()

        // State sekarang hanya dari frame aktif.
        val extracted = extractState(frameStripped, commitState = true)
        val busy = extracted.busy

        // Baris state (izin/saran/iklan) yang sudah masuk scrollback
        // tetap harus dibuang dari transcript, tetapi tanpa
        // memengaruhi state: deteksi ulang di baris gabungan hanya
        // untuk indeks consumed-nya, tanpa efek samping lengket.
        val frameOffset = frameOffsetIn(lines, frameLines)
        val consumed = if (frameOffset == 0) {
            extracted.consumed
        } else {
            extractState(stripped, commitState = false).consumed
        }
        val spinnerIndices = frameOffset?.let { offset ->
            extracted.spinnerIndices.map { it + offset }
        } ?: emptyList()

        // Durasi think dari timer frame aktif (nilai terbesar turn ini).
        extracted.thinkDurationSeconds?.let { seconds ->
            val current = thinkDurationSeconds
            if (current == null || seconds > current) {
                thinkDurationSeconds = seconds
            }
        }

        val content = classify(
            cleaned = cleaned,
            stripped = stripped,
            consumed = consumed,
            sentNormalized = sentNormalized,
        )

        // Streaming sempat berhenti (baris ter-commit) lalu lanjut:
        // tarik baris committed terakhir kembali bila baris kandidat
        // terakhir adalah perpanjangan prefix-nya.
        val lastContent = content.lastOrNull { it.kind != Kind.BLANK }
        val lastCommitted = committed.lastOrNull { it.kind != Kind.BLANK }
        if (lastContent != null && lastCommitted != null &&
            lastContent.kind == lastCommitted.kind &&
            lastContent.kind in PREFIX_SUPERSEDE_KINDS &&
            lastCommitted.text.length >= 3 &&
            lastContent.text.length > lastCommitted.text.length &&
            lastContent.text.startsWith(lastCommitted.text) &&
            prevLastContentKey == lastCommitted.key
        ) {
            committed.remove(lastCommitted)
            decrementCount(lastCommitted.key)
        }

        // Baris terakhir yang belum stabil = live, sisanya commit.
        val liveLine: ContentLine?
        val stableLines: List<ContentLine>
        if (lastContent != null && (prevContentCounts[lastContent.key] ?: 0) == 0) {
            liveLine = lastContent
            stableLines = content.dropLastWhile { it.kind == Kind.BLANK }
                .dropLast(1)
        } else {
            liveLine = null
            stableLines = content
        }
        commitStable(stableLines)
        lastStableCandidates = stableLines

        // Susun urutan live: ThinkLog live (indikator busy, body
        // kosong; ringkasan think asli adalah baris THINK konten)
        // vs baris live, menurut posisi aslinya di layar (spinner
        // biasanya di bawah konten). Render menggabungkan ThinkLog
        // yang berurutan, jadi indikator tidak menggandakan ringkasan.
        val sequence = committed.toMutableList()
        val thinkRawIndex = spinnerIndices.firstOrNull()
        if (busy) {
            val thinkLine = ContentLine(
                kind = Kind.THINK,
                text = "",
                rawIndex = thinkRawIndex ?: Int.MAX_VALUE,
            )
            if (liveLine == null) {
                sequence.add(thinkLine)
            } else if (thinkLine.rawIndex < liveLine.rawIndex) {
                sequence.add(thinkLine)
                sequence.add(liveLine)
            } else {
                sequence.add(liveLine)
                sequence.add(thinkLine)
            }
        } else if (liveLine != null) {
            sequence.add(liveLine)
        }

        // Tempelkan durasi ke ThinkLog turn ini: baris THINK yang
        // masih tampil di snapshot ini (atau indikator live saat
        // busy), bukan ThinkLog lama yang hanya ada di committed.
        val duration = thinkDurationSeconds
        if (duration != null) {
            // Baris THINK committed adalah instance snapshot lama,
            // jadi cocokkan lewat kunci teksnya dengan THINK yang
            // masih tampil di snapshot ini.
            val contentThinkKeys = content
                .filter { it.kind == Kind.THINK }
                .map { it.key }
                .toSet()
            val target = sequence.lastOrNull { line ->
                line.kind == Kind.THINK &&
                    (busy || line.key in contentThinkKeys)
            }
            if (target != null &&
                (target.durationSeconds == null ||
                    duration > target.durationSeconds!!)
            ) {
                target.durationSeconds = duration
            }
        }

        prevContentCounts = content.groupingBy { it.key }.eachCount()
        prevLastContentKey = lastContent?.key

        val state = ChatUiState(
            model = modelChip(),
            sessionInfo = sessionInfo(),
            adLine = stickyAd,
            suggestions = if (busy) emptyList() else extracted.suggestions,
            permission = extracted.permission,
            busy = busy,
            path = stickyPath,
            modelOptions = extracted.modelOptions,
            modelPickerVisible = extracted.modelPickerVisible,
        )
        return Interpreted(events = render(sequence), state = state)
    }

    /**
     * Offset frame di dalam baris gabungan, bila frame adalah sufiks
     * persisnya (jaminan VtScreen: scrollback + frame). Frame kosong
     * berarti mulai sesudah semua baris. Null bila tidak cocok:
     * indeks frame tidak bisa diterjemahkan ke koordinat gabungan,
     * jadi spinner/think tidak diambil dari transcript.
     */
    private fun frameOffsetIn(lines: List<String>, frameLines: List<String>): Int? {
        if (frameLines.isEmpty()) return lines.size
        if (frameLines.size > lines.size) return null
        val offset = lines.size - frameLines.size
        return if (lines.subList(offset, lines.size) == frameLines) offset else null
    }

    // ------------------------------------------------------------------
    // Commit / render
    // ------------------------------------------------------------------

    private fun commitStable(lines: List<ContentLine>) {
        val seen = mutableMapOf<String, Int>()
        var prevNonBlankKey: String? = null
        for (line in lines) {
            if (line.kind == Kind.BLANK) {
                // Pemisah paragraf dikunci ke konteks baris sebelumnya
                // agar blank yang sama tidak ter-commit berulang,
                // tetapi blank setelah baris baru tetap masuk.
                val blankKey = "BLANK\u0000${prevNonBlankKey ?: ""}"
                val seenCount = (seen[blankKey] ?: 0) + 1
                seen[blankKey] = seenCount
                if (seenCount > (committedCounts[blankKey] ?: 0) &&
                    committed.lastOrNull()?.kind != Kind.BLANK &&
                    committed.isNotEmpty()
                ) {
                    committed.add(line)
                    committedCounts[blankKey] = (committedCounts[blankKey] ?: 0) + 1
                }
                continue
            }
            prevNonBlankKey = line.key
            val seenCount = (seen[line.key] ?: 0) + 1
            seen[line.key] = seenCount
            if (seenCount > (committedCounts[line.key] ?: 0)) {
                committed.add(line)
                committedCounts[line.key] = (committedCounts[line.key] ?: 0) + 1
            }
        }
        // Batasi pertumbuhan; hitungan dedupe dipertahankan agar
        // baris lama di scrollback tidak masuk lagi.
        while (committed.size > MAX_COMMITTED_LINES) committed.removeAt(0)
    }

    private fun decrementCount(key: String) {
        val current = committedCounts[key] ?: return
        if (current <= 1) committedCounts.remove(key) else committedCounts[key] = current - 1
    }

    private fun render(sequence: List<ContentLine>): List<ChatEvent> {
        val events = mutableListOf<ChatEvent>()
        var breakBeforeNext = true
        for (line in sequence) {
            when (line.kind) {
                Kind.BLANK -> breakBeforeNext = true
                Kind.ASSISTANT -> {
                    val last = events.lastOrNull()
                    if (!breakBeforeNext && last is ChatEvent.AssistantText) {
                        events[events.lastIndex] =
                            ChatEvent.AssistantText(last.text + "\n" + line.text)
                    } else {
                        events.add(ChatEvent.AssistantText(line.text))
                    }
                    breakBeforeNext = false
                }
                Kind.THINK -> {
                    val last = events.lastOrNull()
                    // ThinkLog berurutan digabung jadi satu blok
                    // collapsible; indikator live ber-body kosong juga
                    // digabung walau ada baris kosong di antaranya,
                    // tetapi dua ringkasan think yang terpisah baris
                    // kosong (mis. beda turn) tetap blok sendiri.
                    if (last is ChatEvent.ThinkLog &&
                        (!breakBeforeNext || last.body.isBlank() ||
                            line.text.isBlank())
                    ) {
                        val body = when {
                            last.body.isBlank() -> line.text
                            line.text.isBlank() || last.body.endsWith(line.text) -> last.body
                            else -> last.body + "\n" + line.text
                        }
                        val mergedDuration = listOfNotNull(
                            last.durationSeconds,
                            line.durationSeconds,
                        ).maxOrNull()
                        events[events.lastIndex] = ChatEvent.ThinkLog(
                            last.title,
                            body,
                            mergedDuration,
                        )
                    } else {
                        events.add(
                            ChatEvent.ThinkLog(
                                "Think",
                                line.text,
                                line.durationSeconds,
                            ),
                        )
                    }
                    breakBeforeNext = false
                }
                Kind.CODE -> {
                    val title = line.title ?: "Review"
                    val last = events.lastOrNull()
                    if (!breakBeforeNext && last is ChatEvent.ReviewBlock &&
                        last.title == title
                    ) {
                        events[events.lastIndex] =
                            ChatEvent.ReviewBlock(title, last.code + "\n" + line.text)
                    } else {
                        events.add(ChatEvent.ReviewBlock(title, line.text))
                    }
                    breakBeforeNext = false
                }
                Kind.TOOL -> {
                    events.add(
                        ChatEvent.ToolLog(
                            name = line.title ?: "Tool",
                            detail = line.text,
                            exitCode = line.exitCode,
                        ),
                    )
                    breakBeforeNext = false
                }
                Kind.SYSTEM -> {
                    events.add(ChatEvent.SystemLine(line.text))
                    breakBeforeNext = false
                }
            }
        }
        return events
    }

    // ------------------------------------------------------------------
    // Ekstraksi state
    // ------------------------------------------------------------------

    private data class Extracted(
        val busy: Boolean,
        val permission: PermissionPrompt?,
        val consumed: Set<Int>,
        val spinnerIndices: List<Int>,
        val suggestions: List<String>,
        val modelOptions: List<ModelOption> = emptyList(),
        val modelPickerVisible: Boolean = false,
        val thinkDurationSeconds: Int? = null,
    )

    /**
     * Ekstrak state dari [stripped]. Bila [commitState] false, hanya
     * indeks consumed yang dipakai (membuang baris state lama di
     * scrollback dari transcript): tidak ada efek samping lengket
     * (model/path/ad/saran) dan busy/izin hasil tidak dipakai.
     */
    private fun extractState(
        stripped: List<String>,
        commitState: Boolean,
    ): Extracted {
        val consumed = mutableSetOf<Int>()
        val spinnerIndices = mutableListOf<Int>()
        var busy = false
        var thinkDurationSeconds: Int? = null
        // Saran tidak lengket: hanya dari frame saat ini.
        var suggestions: List<String> = emptyList()

        stripped.forEachIndexed { index, line ->
            if (line.isEmpty()) return@forEachIndexed
            // Baris login/auth_code tidak pernah jadi sumber state
            // (model/path/iklan); classify yang meredaksinya.
            if (isAuthLine(line)) return@forEachIndexed

            if (isSpinnerLine(line)) {
                spinnerIndices.add(index)
                busy = true
            }
            if (line.contains("Add to the current task", ignoreCase = true) ||
                line.contains("Starting your model session", ignoreCase = true) ||
                ESC_INTERRUPT_REGEX.containsMatchIn(line)
            ) {
                busy = true
            }

            // Timer think: "1s ■ Esc", footer "• 2s • △ ▽",
            // "Completed in 2s". Hanya dari frame (commitState);
            // salinan lama di scrollback tidak menghidupkan durasi.
            if (commitState) {
                extractModelAndSession(line)
                extractPath(line)
                HOURS_REGEX.find(line)?.let { match ->
                    hoursRemaining =
                        "${match.groupValues[1]}/${match.groupValues[2]} jam tersisa"
                }
                STREAK_REGEX.find(line)?.let { match ->
                    streakDays = match.groupValues.drop(1)
                        .firstOrNull { it.isNotEmpty() }?.toIntOrNull()
                }
                timerSecondsIn(line)?.let { seconds ->
                    val current = thinkDurationSeconds
                    if (current == null || seconds > current) {
                        thinkDurationSeconds = seconds
                    }
                }
            }
            if (REFERRAL_REGEX.containsMatchIn(line)) {
                // Referral/invite dibuang total: bukan transcript,
                // bukan strip iklan.
                consumed.add(index)
            } else if (line.contains(GIFT)) {
                val ad = line.substring(line.indexOf(GIFT)).trim()
                if (commitState && ad.length > GIFT.length) stickyAd = ad
                consumed.add(index)
            } else if (SPONSORED_REGEX.containsMatchIn(line)) {
                if (commitState) stickyAd = line.trim()
                consumed.add(index)
            }
        }

        // Saran prompt awal: "Try one of these: A / B / C" satu baris,
        // atau judul lalu daftar baris di bawahnya.
        val suggestionTitleIndex = stripped.indexOfFirst {
            it.contains("Try one of these", ignoreCase = true)
        }
        if (suggestionTitleIndex >= 0) {
            consumed.add(suggestionTitleIndex)
            val titleLine = stripped[suggestionTitleIndex]
            val remainder = titleLine.substringAfter(':', "").trim()
            val found = mutableListOf<String>()
            if (remainder.contains(" / ")) {
                found.addAll(remainder.split(" / ").map { it.trim() }.filter { it.isNotEmpty() })
            } else {
                if (remainder.length > 3) found.add(remainder)
                var i = suggestionTitleIndex + 1
                while (i < stripped.size && found.size < MAX_SUGGESTIONS) {
                    val candidate = stripped[i]
                    if (candidate.isEmpty() || isNoiseLine(candidate) ||
                        isSpinnerLine(candidate)
                    ) {
                        break
                    }
                    found.add(
                        candidate
                            .replace(BULLET_REGEX, "")
                            .trim(),
                    )
                    consumed.add(i)
                    i++
                }
            }
            val cleanFound = found.filterNot { isAuthLine(it) }
            if (cleanFound.isNotEmpty()) {
                suggestions = cleanFound.take(MAX_SUGGESTIONS)
            }
        }

        // Picker model: hanya frame aktif yang menentukan state
        // tampil; panggilan scrollback (commitState=false) hanya
        // menyumbang indeks consumed agar baris picker lama tidak
        // masuk transcript.
        val pickerOptions = extractModelPicker(stripped, consumed)
        val modelPickerVisible = commitState && pickerOptions.isNotEmpty()

        var permission = extractPermission(stripped, consumed)
        if (commitState) {
            if (permission != null) lastPermission = permission
            // Prompt yang baru dijawab ditekan sesaat: dialog tidak
            // muncul lagi dari frame lama, dan busy tidak dipaksa
            // mati oleh prompt yang sudah tidak menunggu user.
            if (permission != null &&
                permissionHash(permission.title, permission.detail) ==
                suppressedPermissionHash &&
                System.currentTimeMillis() < suppressedPermissionUntilMs
            ) {
                permission = null
            }
        }
        if (permission != null) busy = false // menunggu user, bukan bekerja
        if (modelPickerVisible) busy = false // picker menunggu pilihan user

        return Extracted(
            busy = busy,
            permission = permission,
            consumed = consumed,
            spinnerIndices = spinnerIndices,
            suggestions = suggestions,
            modelOptions = if (modelPickerVisible) pickerOptions else emptyList(),
            modelPickerVisible = modelPickerVisible,
            thinkDurationSeconds = thinkDurationSeconds,
        )
    }

    /**
     * Ekstrak model + mode HANYA dari baris status ber-separator
     * yang jelas (mengandung "/model to change" / "/ model to
     * change", "? for help", "hours remaining", segmen "Chat: …",
     * atau segmen path), atau pola dua segmen "Model · Mode".
     * Label bebas "Model: X" dan kalimat asisten ber-separator
     * tidak boleh memalsukan chip model resmi — itu sumber chip
     * salah "for history" di v0.2.0.
     *
     * Segmen pertama baris status device berbentuk
     * "DeepSeek V4.1 Flash Efficient" (mode menempel di nama) atau
     * "DeepSeek V4.1 Flash 10/17" dengan mode sebagai segmen
     * sendiri ("High"). Keduanya dinormalisasi jadi chip
     * "DeepSeek V4.1 Flash · Efficient" / "… · High".
     */
    private fun extractModelAndSession(line: String) {
        val segments = line.split(SEPARATOR_REGEX).map { it.trim() }
            .filter { it.isNotEmpty() }
        if (segments.size < 2) return
        val hasStatusMarker = MODEL_TO_CHANGE_REGEX.containsMatchIn(line) ||
            line.contains("? for help") ||
            line.contains("hours remaining", ignoreCase = true) ||
            segments.any { it.startsWith("Chat:", ignoreCase = true) } ||
            segments.any { isPathSegment(it) }
        val modeSegment = segments.drop(1).firstOrNull { it in MODE_WORDS }
        if (!hasStatusMarker && !(segments.size == 2 && modeSegment != null)) {
            return
        }
        val first = segments.first()
        // Baris "Fast • High · /path · …" tidak memuat nama model;
        // mode-nya hanya mengisi bila chip belum punya mode, agar
        // tidak menimpa mode dari baris model yang sebenarnya.
        if (first in SPEED_TIERS || first in MODE_WORDS) {
            if (modelMode == null && modeSegment != null) modelMode = modeSegment
            return
        }
        val (name, trailingMode) = splitTrailingMode(first)
        val clean = cleanModelName(name) ?: return
        stickyModel = clean
        val mode = trailingMode ?: modeSegment
        if (mode != null) modelMode = mode
    }

    /** "DeepSeek V4.1 Flash Efficient" -> ("DeepSeek V4.1 Flash", "Efficient"). */
    private fun splitTrailingMode(segment: String): Pair<String, String?> {
        val withoutDate = segment.replace(TRAILING_DATE_REGEX, "").trim()
        val words = withoutDate.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val last = words.lastOrNull()
        return if (words.size >= 2 && last != null && last in MODE_WORDS) {
            words.dropLast(1).joinToString(" ") to last
        } else {
            withoutDate to null
        }
    }

    /**
     * Nama model yang layak chip: 1-5 kata, diawali huruf kapital/
     * angka, tanpa tanda kalimat dan tanpa kata petunjuk UI
     * ("for history", "to change", "Chat:", …).
     */
    private fun cleanModelName(raw: String): String? {
        var name = raw.trim().trim('·', '•', '|', '-', '✦').trim()
        name = name.replace(TRAILING_DATE_REGEX, "").trim()
        if (name.isEmpty() || name.length > 48) return null
        if (MODEL_LABEL_REGEX.containsMatchIn(name)) return null
        if (name.startsWith("/") || name.startsWith("~")) return null
        if (name in SPEED_TIERS || name in MODE_WORDS) return null
        if (!name.first().isUpperCase() && !name.first().isDigit()) return null
        if (!name.any { it.isLetter() }) return null
        if (name.endsWith(".") || name.endsWith("?") || name.endsWith("!") ||
            name.contains(":")
        ) {
            return null
        }
        val words = name.split(Regex("\\s+"))
        if (words.size > 5) return null
        val lower = name.lowercase()
        if (lower.contains("for history") || lower.contains("for help") ||
            lower.contains("to change") || lower.contains("model") ||
            lower.contains("chat") || lower.contains("history") ||
            lower.contains("invite") || lower.contains("refer")
        ) {
            return null
        }
        return name
    }

    /** Chip model siap tampil: "Nama · Mode" atau nama saja. */
    private fun modelChip(): String? {
        val model = stickyModel ?: return null
        val mode = modelMode ?: return model
        return "$model · $mode"
    }

    /** Segmen yang berbentuk path guest/host-storage/config. */
    private fun isPathSegment(segment: String): Boolean =
        segment.startsWith("/") || segment.startsWith("~/") ||
            segment == "~"

    /**
     * Path proyek HANYA dari segmen path baris status, dan hanya
     * yang layak proyek: folder config ("~/.config/manicode",
     * "/root/.config/manicode"), HOME, dan root tidak pernah
     * diterima — itulah bug header "/root/.config/manicode" saat
     * proyek sebenarnya /sdcard/Projects. Path yang disebut di
     * teks asisten juga tidak mengisi path (bisa path file yang
     * sedang dibahas, bukan cwd). "/storage/emulated/0/X"
     * dinormalisasi ke guest "/sdcard/X".
     */
    private fun extractPath(line: String) {
        val segments = line.split(SEPARATOR_REGEX).map { it.trim() }
            .filter { it.isNotEmpty() }
        if (segments.size < 2) return
        val isStatusLine = MODEL_TO_CHANGE_REGEX.containsMatchIn(line) ||
            line.contains("? for help") ||
            line.contains("hours remaining", ignoreCase = true) ||
            segments.any { it.startsWith("Chat:", ignoreCase = true) } ||
            segments.any { it in MODE_WORDS }
        if (!isStatusLine) return
        val candidate = segments.firstOrNull { segment ->
            isPathSegment(segment) &&
                !MODEL_TO_CHANGE_REGEX.containsMatchIn(segment)
        } ?: return
        val guest = EnginePaths.normalizeGuestPath(
            candidate.trimEnd('.', ',', ')', ']', ':', ';'),
        ) ?: return
        if (guest == "/" || EnginePaths.isConfigGuestPath(guest)) return
        stickyPath = guest
    }

    /** Info sesi ringkas: sisa jam + streak saja (mode ada di chip model). */
    private fun sessionInfo(): String? {
        val parts = listOfNotNull(
            hoursRemaining,
            streakDays?.let { "streak $it hari" },
        )
        return parts.joinToString(" · ").ifEmpty { null }
    }

    /** Detik dari baris timer think, atau null bila bukan baris timer. */
    private fun timerSecondsIn(line: String): Int? {
        for (regex in TIMER_REGEXES) {
            regex.find(line)?.let { match ->
                return match.groupValues[1].toIntOrNull()
            }
        }
        return null
    }

    /**
     * Deteksi layar picker model di [stripped]: judul mengandung
     * "model" (bukan baris status "/model to change") diikuti
     * daftar >= 2 opsi, minimal satu berpenanda ❯/>/●/○/◉.
     * Opsi tanpa penanda (daftar polos di bawah kursor ❯) ikut
     * diterima selama barisnya pendek dan bukan kalimat/footer.
     * Baris judul+opsi+petunjuk footer dimasukkan ke [consumed]
     * agar tidak masuk transcript. Mengembalikan opsi picker
     * terakhir yang ditemukan (untuk frame aktif), atau kosong.
     *
     * Asumsi format (belum terverifikasi persis di device): judul
     * seperti "Select a model" / "Choose model" / "Model:", opsi
     * satu baris per model, penanda kursor ❯ atau radio ●/○,
     * detail sesudah "·"/"-"/dalam kurung, footer petunjuk
     * panah/Enter/Esc.
     */
    private fun extractModelPicker(
        stripped: List<String>,
        consumed: MutableSet<Int>,
    ): List<ModelOption> {
        var result: List<ModelOption> = emptyList()
        var index = 0
        while (index < stripped.size) {
            val title = stripped[index]
            if (!isModelPickerTitle(title)) {
                index++
                continue
            }
            val options = mutableListOf<ModelOption>()
            var markedCount = 0
            var lastConsumed = index
            var i = index + 1
            var blankRun = 0
            while (i < stripped.size && i <= index + MAX_PICKER_LINES) {
                val line = stripped[i]
                if (line.isEmpty()) {
                    blankRun++
                    if (options.isNotEmpty() || blankRun > 1) break
                    i++
                    continue
                }
                blankRun = 0
                if (isPickerFooterLine(line)) {
                    lastConsumed = i
                    i++
                    continue
                }
                val option = parseModelOptionLine(line)
                if (option == null) break
                if (option.second) markedCount++
                options.add(option.first)
                lastConsumed = i
                i++
            }
            if (options.size >= 2 && markedCount >= 1) {
                for (k in index..lastConsumed) consumed.add(k)
                result = options
                index = lastConsumed + 1
            } else {
                index++
            }
        }
        return result
    }

    private fun isModelPickerTitle(line: String): Boolean {
        val s = line.trim()
        if (s.isEmpty() || s.length > 50) return false
        if (MODEL_TO_CHANGE_REGEX.containsMatchIn(s)) return false
        if (s.contains('·') || s.contains('•')) return false
        if (s.endsWith(".")) return false
        if (!s.contains("model", ignoreCase = true)) return false
        return PICKER_TITLE_REGEX.containsMatchIn(s) ||
            s.endsWith(":") ||
            s.startsWith("Model", ignoreCase = true)
    }

    private fun isPickerFooterLine(line: String): Boolean =
        FOOTER_HINT_REGEX.containsMatchIn(line) ||
            line.contains("for history", ignoreCase = true) ||
            line.contains('△') || line.contains('▽')

    /**
     * Satu baris opsi picker -> (opsi, berpenanda?) atau null bila
     * baris bukan opsi (kalimat, status, placeholder, dll).
     */
    private fun parseModelOptionLine(line: String): Pair<ModelOption, Boolean>? {
        val s = line.trim()
        if (s.isEmpty() || s.length > 80) return null
        if (isSpinnerLine(s) || isAuthLine(s)) return null
        if (PLACEHOLDER_REGEX.containsMatchIn(s)) return null

        var rest = s
        var marked = false
        var selected = false
        val marker = PICKER_MARKER_REGEX.find(rest)
        if (marker != null) {
            marked = true
            selected = marker.groupValues[1] in SELECTED_MARKERS
            rest = rest.substring(marker.value.length).trim()
        }
        // Nomor urut "1. Nama" / "2) Nama" sesudah penanda (atau polos).
        rest = rest.replace(PICKER_NUMBER_REGEX, "").trim()
        if (rest.isEmpty()) return null
        // Label "(current)"/"(selected)"/"✓" di ekor = terpilih.
        if (CURRENT_LABEL_REGEX.containsMatchIn(rest)) {
            selected = true
            rest = rest.replace(CURRENT_LABEL_REGEX, "").trim()
        }
        // Di konteks picker, baris "Nama · Mode" dan nama model
        // polos adalah opsi sah walau di transcript keduanya noise
        // (status / label "Model …"): jangan ditolak di sini.
        // Baris noise lain (referral, status, footer) tetap ditolak
        // karena namanya tidak plausible sebagai nama model.
        val modeSeparator = listOf(" · ", " • ", " - ")
            .firstOrNull { rest.contains(it) }
        val isModelModeLine = modeSeparator != null &&
            rest.substringAfterLast(modeSeparator).trim() in MODE_WORDS &&
            isPlausibleModelOptionName(
                rest.substringBefore(modeSeparator).trim(),
            )
        if (isNoiseLine(rest) && !isModelModeLine &&
            !isPlausibleModelOptionName(rest)
        ) {
            return null
        }
        // Pisah nama vs detail: "Nama · detail", "Nama - detail",
        // "Nama (detail)".
        var name = rest
        var detail: String? = null
        val separatorIndex = listOf(
            rest.indexOf(" · "),
            rest.indexOf(" • "),
            rest.indexOf(" - "),
        ).filter { it > 0 }.minOrNull()
        if (separatorIndex != null) {
            name = rest.substring(0, separatorIndex).trim()
            detail = rest.substring(separatorIndex + 3).trim()
                .ifEmpty { null }
        } else {
            PAREN_DETAIL_REGEX.find(rest)?.let { match ->
                name = rest.substring(0, match.range.first).trim()
                detail = match.groupValues[1].trim().ifEmpty { null }
            }
        }
        if (!isPlausibleModelOptionName(name)) return null
        return ModelOption(name = name, selected = selected, detail = detail) to marked
    }

    private fun isPlausibleModelOptionName(name: String): Boolean {
        if (name.length !in 2..60) return false
        if (!name.any { it.isLetter() }) return false
        if (name.endsWith(".") || name.endsWith("?") || name.endsWith("!")) {
            return false
        }
        if (name.contains(':') || name.contains('[') || name.contains(']')) {
            return false
        }
        if (name.split(Regex("\\s+")).size > 6) return false
        val lower = name.lowercase()
        return !lower.contains("for history") &&
            !lower.contains("to change") &&
            !lower.contains("invite") &&
            !lower.startsWith("chat:")
    }

    private data class PermissionOption(
        val text: String,
        val hasMarker: Boolean,
        val highlighted: Boolean,
    )

    private fun extractPermission(
        stripped: List<String>,
        consumed: MutableSet<Int>,
    ): PermissionPrompt? {
        var result: PermissionPrompt? = null
        stripped.forEachIndexed { index, line ->
            if (line.isEmpty() || isAuthLine(line) ||
                !PERMISSION_QUESTION_REGEX.containsMatchIn(line)
            ) {
                return@forEachIndexed
            }
            val options = mutableListOf<PermissionOption>()
            var lastOptionIndex = -1
            val detailLines = mutableListOf<String>()
            if (YES_NO_REGEX.containsMatchIn(line)) {
                options.add(PermissionOption("Yes", hasMarker = false, highlighted = false))
                options.add(PermissionOption("No", hasMarker = false, highlighted = false))
                lastOptionIndex = index
            }
            var i = index + 1
            while (i < stripped.size && i <= index + 8) {
                val candidate = stripped[i]
                val option = OPTION_LINE_REGEX.find(candidate)
                if (option != null) {
                    options.add(
                        PermissionOption(
                            text = option.groupValues[1].trim(),
                            // Penanda pilihan TUI di awal baris opsi.
                            hasMarker = candidate.startsWith("❯") ||
                                candidate.startsWith(">"),
                            highlighted = candidate.startsWith("❯"),
                        ),
                    )
                    lastOptionIndex = i
                } else if (candidate.isNotEmpty() && options.isEmpty() &&
                    !isNoiseLine(candidate) && !isAuthLine(candidate)
                ) {
                    detailLines.add(candidate)
                }
                i++
            }
            if (options.isEmpty()) return@forEachIndexed

            // Persempit deteksi: teks asisten yang membahas izin
            // tidak boleh memicu dialog. Wajib ada penanda pilihan
            // (❯ atau > di awal baris opsi), ATAU judul memuat
            // proceed/allow/approve/permission DAN ada >= 2 baris
            // opsi Yes/No/Allow/Deny.
            val hasMarker = options.any { it.hasMarker }
            val titleHasKeyword =
                PERMISSION_TITLE_KEYWORD_REGEX.containsMatchIn(line)
            val keywordOptionCount = options.count {
                OPTION_KEYWORD_REGEX.containsMatchIn(it.text)
            }
            if (!hasMarker && !(titleHasKeyword && keywordOptionCount >= 2)) {
                return@forEachIndexed
            }

            // Konteks sebelum pertanyaan (mis. command yang diminta)
            // jadi detail, tetapi barisnya tetap tampil di transcript.
            val context = mutableListOf<String>()
            var j = index - 1
            while (j >= 0 && context.size < 2 && index - j <= 3) {
                val candidate = stripped[j]
                if (candidate.isNotEmpty() && !isNoiseLine(candidate) &&
                    !isSpinnerLine(candidate) && !isAuthLine(candidate)
                ) {
                    context.add(0, candidate)
                }
                j--
            }
            val detail = (context + detailLines).distinct().joinToString("\n")
            result = PermissionPrompt(
                title = line.replace(PROMPT_MARKER_REGEX, "").trim(),
                detail = detail,
                options = options.map { it.text }.distinct(),
                highlighted = options.firstOrNull { it.highlighted }?.text,
            )
            for (k in index..lastOptionIndex) consumed.add(k)
        }
        return result
    }

    // ------------------------------------------------------------------
    // Klasifikasi baris
    // ------------------------------------------------------------------

    private fun classify(
        cleaned: List<String>,
        stripped: List<String>,
        consumed: Set<Int>,
        sentNormalized: Set<String>,
    ): List<ContentLine> {
        val content = mutableListOf<ContentLine>()
        var inFence = false
        var fenceTitle = "Review"
        var inThinkBlock = false
        // Baris sesudah URL login yang terpotong wrap terminal
        // (token tunggal tanpa spasi) ikut diredaksi.
        var redactContinuation = false

        val diffLines = diffRunLines(stripped)

        stripped.forEachIndexed { index, line ->
            // Redaksi auth: URL login / auth_code tidak pernah masuk
            // event mana pun (termasuk di dalam fence kode); ganti
            // dengan pemberitahuan sesi berakhir tanpa URL/kode.
            if (isAuthLine(line)) {
                redactContinuation = true
                inThinkBlock = false
                content.add(
                    ContentLine(Kind.SYSTEM, AUTH_REDACTED_TEXT, rawIndex = index),
                )
                return@forEachIndexed
            }
            if (redactContinuation) {
                if (line.isNotEmpty() &&
                    AUTH_CONTINUATION_REGEX.matches(line) &&
                    (line.contains('=') || line.length >= 12)
                ) {
                    content.add(
                        ContentLine(
                            Kind.SYSTEM,
                            AUTH_REDACTED_TEXT,
                            rawIndex = index,
                        ),
                    )
                    return@forEachIndexed
                }
                redactContinuation = false
            }
            if (index in consumed) return@forEachIndexed
            val rawDisplay = cleaned[index]

            if (inFence) {
                if (line.startsWith("```")) {
                    inFence = false
                } else {
                    content.add(
                        ContentLine(
                            kind = Kind.CODE,
                            text = stripBorderPreserveIndent(rawDisplay),
                            title = fenceTitle,
                            rawIndex = index,
                        ),
                    )
                }
                return@forEachIndexed
            }
            if (line.startsWith("```")) {
                inFence = true
                fenceTitle = line.removePrefix("```").trim()
                    .ifEmpty { "Review" }
                inThinkBlock = false
                return@forEachIndexed
            }

            if (line.isEmpty() || HORIZONTAL_RULE_REGEX.matches(line)) {
                inThinkBlock = false
                content.add(ContentLine(Kind.BLANK, "", rawIndex = index))
                return@forEachIndexed
            }
            if (isSpinnerLine(line) || isNoiseLine(line)) return@forEachIndexed
            if (isEcho(line, sentNormalized)) return@forEachIndexed

            // Kalimat ringkasan think ("Greeting and waiting for
            // the user to describe their request.") selalu masuk
            // ThinkLog collapsible — tidak pernah bubble asisten —
            // di frame maupun scrollback, dekat spinner atau tidak.
            // Dedupe committed membuat kemunculan berulang di
            // redraw hanya tampil sekali.
            if (isThinkStatusSentence(line)) {
                content.add(ContentLine(Kind.THINK, line, rawIndex = index))
                inThinkBlock = false
                return@forEachIndexed
            }

            if (diffLines[index]) {
                inThinkBlock = false
                content.add(
                    ContentLine(Kind.CODE, line, title = "Review", rawIndex = index),
                )
                return@forEachIndexed
            }

            // Header Think eksplisit; baris menjorok sesudahnya = body.
            if (line == "Think" || line == "Thought") {
                inThinkBlock = true
                return@forEachIndexed
            }
            val thinkMatch = THINK_PREFIX_REGEX.find(line)
            if (thinkMatch != null) {
                val body = thinkMatch.groupValues[1].trim()
                if (body.isNotEmpty()) {
                    content.add(ContentLine(Kind.THINK, body, rawIndex = index))
                }
                inThinkBlock = true
                return@forEachIndexed
            }
            if (inThinkBlock && rawDisplay.startsWith("  ")) {
                content.add(ContentLine(Kind.THINK, line, rawIndex = index))
                return@forEachIndexed
            }
            inThinkBlock = false

            val tool = parseToolLine(line)
            if (tool != null) {
                content.add(tool.copy(rawIndex = index))
                return@forEachIndexed
            }

            REVIEW_PREFIX_REGEX.find(line)?.let { match ->
                val rest = match.groupValues[1].trim()
                content.add(
                    ContentLine(
                        Kind.CODE,
                        rest.ifEmpty { line },
                        title = "Review",
                        rawIndex = index,
                    ),
                )
                return@forEachIndexed
            }

            if (SYSTEM_LINE_REGEX.containsMatchIn(line)) {
                content.add(ContentLine(Kind.SYSTEM, line, rawIndex = index))
                return@forEachIndexed
            }

            val assistantText = line
                .replace(ASSISTANT_MARKER_REGEX, "")
                .replace(USER_PREFIX_REGEX, "")
                .trim()
            if (assistantText.isNotEmpty()) {
                content.add(
                    ContentLine(Kind.ASSISTANT, assistantText, rawIndex = index),
                )
            }
        }

        // Rapikan blank: buang di awal/akhir, gabung yang berurutan.
        val tidied = mutableListOf<ContentLine>()
        for (line in content) {
            if (line.kind == Kind.BLANK &&
                (tidied.isEmpty() || tidied.last().kind == Kind.BLANK)
            ) {
                continue
            }
            // Baris identik berurutan dalam satu snapshot hampir
            // selalu artefak redraw (scrollback + frame), bukan
            // konten yang memang diulang. Kode dikecualikan.
            if (line.kind in CONSECUTIVE_DEDUPE_KINDS &&
                tidied.lastOrNull()?.key == line.key
            ) {
                continue
            }
            tidied.add(line)
        }
        while (tidied.lastOrNull()?.kind == Kind.BLANK) {
            tidied.removeAt(tidied.lastIndex)
        }
        return tidied
    }

    /** Baris diff hanya bila berurutan >= 3 (satu baris +/- = daftar). */
    private fun diffRunLines(stripped: List<String>): BooleanArray {
        val isDiffish = BooleanArray(stripped.size) { i ->
            val line = stripped[i]
            DIFF_LINE_REGEX.containsMatchIn(line) && !line.startsWith("+++") &&
                !line.startsWith("---")
        }
        val result = BooleanArray(stripped.size)
        var i = 0
        while (i < stripped.size) {
            if (!isDiffish[i]) {
                i++
                continue
            }
            var j = i
            while (j < stripped.size && isDiffish[j]) j++
            if (j - i >= 3) {
                for (k in i until j) result[k] = true
            }
            i = j
        }
        return result
    }

    private fun parseToolLine(line: String): ContentLine? {
        var rest = line
        var hadSymbol = false
        val symbolMatch = TOOL_SYMBOL_REGEX.find(rest)
        if (symbolMatch != null) {
            hadSymbol = true
            rest = rest.substring(symbolMatch.value.length).trim()
        }
        val match = TOOL_REGEX.find(rest) ?: return null
        val name = match.groupValues[1]
        // Grup: 2=detail kurung, 3=ekor setelah kurung (mis. exit
        // code), 4=detail titik dua, 5=detail spasi.
        val parenDetail = listOf(match.groupValues[2], match.groupValues[3])
            .filter { it.isNotBlank() }
            .joinToString(" ")
        val colonDetail = match.groupValues[4]
        val spaceDetail = match.groupValues[5]
        val detailRaw = when {
            parenDetail.isNotEmpty() -> parenDetail
            colonDetail.isNotEmpty() -> colonDetail
            spaceDetail.isNotEmpty() -> {
                // "Read the file..." adalah kalimat asisten, bukan tool,
                // kecuali ada simbol tool atau detail mirip path/command.
                val looksLikeArg = spaceDetail.startsWith("/") ||
                    spaceDetail.startsWith("`") || spaceDetail.startsWith("\"") ||
                    spaceDetail.startsWith("'") || spaceDetail.contains("/") ||
                    FILENAME_REGEX.matches(spaceDetail)
                if (!hadSymbol && !looksLikeArg) return null
                spaceDetail
            }
            else -> ""
        }
        val exitCode = EXIT_CODE_REGEX.find(detailRaw)
            ?.groupValues?.get(1)?.toIntOrNull()
        val detail = detailRaw
            .replace(EXIT_CODE_PAREN_REGEX, "")
            .trim()
            .trimEnd(')', ' ')
        return ContentLine(
            kind = Kind.TOOL,
            text = detail,
            title = name,
            exitCode = exitCode,
        )
    }

    // ------------------------------------------------------------------
    // Noise / echo / spinner
    // ------------------------------------------------------------------

    /** Baris yang memuat URL login / kode auth: wajib diredaksi. */
    private fun isAuthLine(line: String): Boolean =
        line.contains("freebuff.com/login", ignoreCase = true) ||
            line.contains("auth_code", ignoreCase = true)

    private fun isSpinnerLine(line: String): Boolean {
        val core = line.trim()
            .trim(*SPINNER_CHARS.toCharArray())
            .trim()
        return SPINNER_WORD_REGEX.matches(core) ||
            (core.isEmpty() && line.any { it in SPINNER_CHARS })
    }

    private fun isThinkStatusSentence(line: String): Boolean {
        if (line.length > 90 || line.contains('`') || line.contains('/')) return false
        if (line.contains(':') || line.contains('?') || line.contains('!')) {
            return false
        }
        if (TOOL_REGEX.containsMatchIn(line)) return false
        val words = line.split(Regex("\\s+")).size
        if (words !in 3..14) return false
        return THINK_STATUS_REGEX.matches(line) ||
            ((line.endsWith("…") || line.endsWith("...")) && words <= 10)
    }

    private fun isNoiseLine(line: String): Boolean {
        val s = line.trim()
        if (s.isEmpty()) return true
        if (isBlockOrBorderDominant(s)) return true
        // Referral/invite: "✦ Refer friends 'n earn hours:",
        // "Copy invite link Learn More".
        if (REFERRAL_REGEX.containsMatchIn(s)) return true
        if (s.equals("Learn More", ignoreCase = true)) return true
        // Timestamp sendiri "[10:57 AM]" (biasanya sudah ter-strip).
        if (TIMESTAMP_ONLY_REGEX.matches(s)) return true
        // Timer think + Esc: "1s ■ Esc", "2s ■ Esc".
        if (TIMER_ESC_LINE_REGEX.matches(s)) return true
        // Footer durasi/ikon: "• 2s • △ ▽".
        if ((s.contains('△') || s.contains('▽')) && s.length < 40) return true
        if (FOOTER_DURATION_REGEX.matches(s)) return true
        // Ringkasan durasi: masuk durasi ThinkLog, bukan transcript.
        if (COMPLETED_REGEX.containsMatchIn(s)) return true
        // Petunjuk riwayat: "↑↓ for history" dsb.
        if (s.contains("for history", ignoreCase = true) && s.length < 60) {
            return true
        }
        if (PLACEHOLDER_REGEX.containsMatchIn(s)) return true
        if (STATUS_NOISE_REGEX.containsMatchIn(s)) return true
        if (FOOTER_HINT_REGEX.containsMatchIn(s)) return true
        if (MODEL_LABEL_REGEX.containsMatchIn(s)) return true
        if (FRAGMENT_REGEX.matches(s)) return true
        if (s == "FREEBUFF" || s == "Freebuff" ||
            VERSION_LINE_REGEX.matches(s)
        ) {
            return true
        }
        // Baris status model, kedua ejaan: "/model to change"
        // (device) dan "/ model to change" (asumsi lama).
        if (MODEL_TO_CHANGE_REGEX.containsMatchIn(s)) return true
        val segments = s.split(SEPARATOR_REGEX).map { it.trim() }
            .filter { it.isNotEmpty() }
        val separators = s.count { it == '·' || it == '•' }
        // Status dengan segmen "Chat: hai" / "Chat: New chat".
        if (separators >= 1 &&
            segments.any { it.startsWith("Chat:", ignoreCase = true) }
        ) {
            return true
        }
        // Baris status ber-separator: model/path/help/hours/mode.
        if (separators >= 2 &&
            (s.contains("? for help") ||
                s.contains("hours remaining", ignoreCase = true) ||
                PATH_REGEX.containsMatchIn(s) ||
                segments.any { isPathSegment(it) } ||
                segments.any { it in MODE_WORDS })
        ) {
            return true
        }
        // Pola dua segmen "Nama Model · Mode" / "Fast · High".
        if (separators == 1 && segments.size == 2 &&
            segments[1] in MODE_WORDS &&
            (segments[0] in SPEED_TIERS ||
                cleanModelName(splitTrailingMode(segments[0]).first) != null)
        ) {
            return true
        }
        // Progress bar: blok + persen.
        if (s.contains('%') && s.any { it in BLOCK_CHARS }) return true
        // Prompt kosong.
        if (s == ">" || s == "❯" || s == "›" || s == "$") return true
        return false
    }

    private fun isBlockOrBorderDominant(s: String): Boolean {
        val nonSpace = s.filter { !it.isWhitespace() }
        if (nonSpace.length < 3) return false
        val decorative = nonSpace.count { it in BLOCK_CHARS || it in BORDER_CHARS }
        if (decorative == 0) return false
        if (decorative.toDouble() / nonSpace.length >= 0.5) return true
        // Logo: blok mengelilingi kata FREEBUFF.
        return s.contains("FREEBUFF") && decorative >= 2
    }

    private fun isEcho(line: String, sentNormalized: Set<String>): Boolean {
        if (sentNormalized.isEmpty()) return false
        val candidates = mutableListOf(line)
        // "[09:50 AM] hai 1h 1m left" -> "hai" (timestamp biasanya
        // sudah ter-strip; ini untuk sisa bentuk lain).
        candidates.add(
            line.replace(TIMESTAMP_PREFIX_REGEX, "")
                .replace(TIMESTAMP_SUFFIX_REGEX, "")
                .replace(TIME_LEFT_SUFFIX_REGEX, "")
                .trim(),
        )
        candidates.add(line.replace(PROMPT_MARKER_REGEX, "").trim())
        candidates.add(line.replace(USER_PREFIX_REGEX, "").trim())
        // Penanda dekoratif di awal: "✦ hai", "● hai", "> hai".
        candidates.add(line.trimStart('✦', '✱', '●', '○', '❯', '>', '›', ' ')
            .trim())
        // Segmen status: "… · Chat: hai" -> "hai".
        val segments = line.split(SEPARATOR_REGEX).map { it.trim() }
        candidates.addAll(segments)
        segments.firstOrNull { it.startsWith("Chat:", ignoreCase = true) }
            ?.let { candidates.add(it.substringAfter(':').trim()) }
        // Kutip pembungkus echo.
        candidates.add(line.trim().trim('"', '\'', '“', '”').trim())
        return candidates.any { normalize(it) in sentNormalized }
    }

    // ------------------------------------------------------------------
    // Pembersihan baris
    // ------------------------------------------------------------------

    private fun cleanLine(raw: String): String {
        return raw
            .replace(OSC_REGEX, "")
            .replace(CSI_REGEX, "")
            .replace(ESC_REGEX, "")
            .replace(RESIDUAL_CSI_REGEX, "")
            .replace("\t", "    ")
            .filter { it >= ' ' || it == '\u00A0' }
            .trimEnd()
    }

    /** Buang border box di tepi baris: "│ hai │" -> "hai". */
    private fun stripBorder(line: String): String {
        var s = line.trim()
        while (s.isNotEmpty() && s.first() in BORDER_EDGE_CHARS) {
            s = s.substring(1).trimStart()
        }
        while (s.isNotEmpty() && s.last() in BORDER_EDGE_CHARS) {
            s = s.dropLast(1).trimEnd()
        }
        return s
    }

    private fun stripBorderPreserveIndent(line: String): String {
        return line
            .replace(BORDER_PREFIX_REGEX, "")
            .replace(BORDER_SUFFIX_REGEX, "")
            .trimEnd()
    }

    /**
     * Buang timestamp "[10:57 AM]" di awal/akhir baris; baris yang
     * hanya timestamp menjadi kosong. Konten sesudah timestamp
     * dipertahankan (echo-nya ditangani isEcho).
     */
    private fun stripTimestamp(line: String): String {
        var s = line.trim()
        if (TIMESTAMP_ONLY_REGEX.matches(s)) return ""
        s = s.replace(TIMESTAMP_PREFIX_REGEX, "").trim()
        s = s.replace(TIMESTAMP_SUFFIX_REGEX, "").trim()
        return s
    }

    private fun normalize(text: String): String =
        text.trim().lowercase().replace(Regex("\\s+"), " ")

    companion object {
        private const val MAX_COMMITTED_LINES = 4000
        private const val MAX_SUGGESTIONS = 3
        private const val MAX_PICKER_LINES = 24
        private const val PERMISSION_SUPPRESS_MS = 10_000L
        private const val AUTH_REDACTED_TEXT =
            "Sesi berakhir — login ulang dari Home."
        private const val GIFT = "🎁"

        private val PREFIX_SUPERSEDE_KINDS =
            setOf(Kind.ASSISTANT, Kind.TOOL, Kind.SYSTEM)
        private val CONSECUTIVE_DEDUPE_KINDS =
            setOf(Kind.ASSISTANT, Kind.THINK, Kind.SYSTEM)

        private const val BLOCK_CHARS = "█▀▄▌▐░▒▓■□▪▫●○◐◑◒◓"
        private const val BORDER_CHARS =
            "─│╭╮╰╯├┤┬┴┼═║╔╗╚╝╠╣╦╩╬┌┐└┘┬┴├┤┼┏┓┗┛┣┫┳┻╋━┃"
        private const val BORDER_EDGE_CHARS = "│┃║"
        private const val SPINNER_CHARS = "⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏◐◑◒◓●○■□✻✽✢✦✱·•…"

        /**
         * Kata mode model di baris status: menempel di nama
         * ("DeepSeek V4.1 Flash Efficient") atau segmen sendiri
         * ("High"). "Efficient" adalah mode device v0.2.0.
         */
        private val MODE_WORDS = setOf(
            "Efficient", "Balanced", "Quality", "Fast", "Standard",
            "Turbo", "Slow", "High", "Medium", "Low", "Max",
            "Minimal", "None", "Auto",
        )
        private val SPEED_TIERS = setOf("Fast", "Standard", "Slow", "Turbo")
        private val SELECTED_MARKERS = setOf("❯", "●", "◉")

        private val OSC_REGEX =
            Regex("\u001B\\][^\u0007\u001B]*(\u0007|\u001B\\\\)")
        private val CSI_REGEX = Regex("\u001B\\[[0-9;:<=>?]*[ -/]*[@-~]")
        private val ESC_REGEX = Regex("\u001B[@-Z\\\\-_]")
        // Sisa fragment CSI tanpa ESC, mis. "[>0q", "[38;2;172;179;191m".
        private val RESIDUAL_CSI_REGEX =
            Regex("""\[[?>=!<][0-9;]*[A-Za-z]|\[\d+(?:;\d+)+m""")
        private val FRAGMENT_REGEX = Regex("""^['"`,;:\[\]()>]+[a-z]?$""")

        private val SEPARATOR_REGEX = Regex("[·•]")
        private val PATH_REGEX =
            Regex("""(/(?:sdcard|storage|home|root|data|usr|tmp|mnt|Users)[\w./-]*)""")
        private val MODEL_LABEL_REGEX =
            Regex("""^Model[:\s]+(.+)$""", RegexOption.IGNORE_CASE)
        private val TRAILING_DATE_REGEX = Regex("""\s+\d{1,2}/\d{1,2}$""")
        // "/model to change" (device) dan "/ model to change".
        private val MODEL_TO_CHANGE_REGEX =
            Regex("""/\s?model\s+to\s+change""", RegexOption.IGNORE_CASE)
        private val HOURS_REGEX = Regex(
            """(\d+:\d{2})\s*/\s*(\d+:\d{2})\s*(?:hours?\s+remaining|jam\s+tersisa|left)\b""",
            RegexOption.IGNORE_CASE,
        )
        private val STREAK_REGEX = Regex(
            """(?:(\d+)\s*day\s+streak|streak\s+(\d+)\s*hari)""",
            RegexOption.IGNORE_CASE,
        )
        private val SPONSORED_REGEX =
            Regex("""^(\[?ad\]?|sponsored|iklan)[:\s-]""", RegexOption.IGNORE_CASE)
        private val BULLET_REGEX = Regex("""^([-*•·]|\d+[.)])\s+""")

        private val ESC_INTERRUPT_REGEX = Regex(
            """(?i)(esc\s+to\s+interrupt|■\s*esc\b|esc:\s*back\s+to\s+draft)""",
        )
        // Spinner thinking/working dengan huruf yang hilang/tertukar
        // karena redraw parsial: thinking, hinking, tinking,
        // thnking, thiking, working, processing, ...
        private val SPINNER_WORD_REGEX = Regex(
            """(?i)^(th[i1]?nk\w*|hinking|tinking|thnking|thiking|thikning|thinkng|thinking|""" +
                """working|processing|generating|reasoning|loading|waiting)""" +
                """\s*(\.\.\.|…)?\s*(■.*|esc.*|\d+s.*|\(.*\))?$""",
        )
        // Timer think dalam berbagai bentuk baris otomatis CLI.
        private val TIMER_REGEXES = listOf(
            Regex("""^\s*[•·]?\s*(\d+)s\s*[•·]?\s*(?:■\s*esc|esc\b|△|▽)""", RegexOption.IGNORE_CASE),
            Regex("""\b(\d+)s\s+■\s*esc\b""", RegexOption.IGNORE_CASE),
            Regex("""completed\s+in\s+(\d+)s\b""", RegexOption.IGNORE_CASE),
            Regex("""^\s*[•·]\s*(\d+)s\s*[•·]"""),
        )
        private val TIMER_ESC_LINE_REGEX = Regex(
            """^\s*[•·]?\s*\d+s\s*(?:■\s*)?esc\b.*$""",
            RegexOption.IGNORE_CASE,
        )
        private val FOOTER_DURATION_REGEX =
            Regex("""^\s*[•·]\s*\d+s\b.*$""")
        private val COMPLETED_REGEX = Regex(
            """(?i)^[✓✔]?\s*completed\s+in\s+\d+s\b""",
        )
        private val REFERRAL_REGEX = Regex(
            """(?i)(refer\s+friends|invite\s+link|copy\s+invite|earn\s+hours|referral)""",
        )
        private val THINK_STATUS_REGEX = Regex(
            """^[A-Z][\w'-]*ing\b.*(\.|…|\.\.\.)$""",
        )
        private val THINK_PREFIX_REGEX = Regex(
            """^(?:Think|Thinking|Thought)[:\s]+(.*)$""",
            RegexOption.IGNORE_CASE,
        )
        private val TOOL_SYMBOL_REGEX = Regex("""^[●⏺○✓✔✗✕⚙]\s*""")
        private val TOOL_REGEX = Regex(
            """^(Bash|Glob|Read|Edit|Write|Grep|Search|List|Fetch|Task|Shell|Run)""" +
                """(?:\s*\((.*)\)\s*(.*)|[:\-]\s*(.*)|\s+(.*))?$""",
        )
        private val EXIT_CODE_REGEX = Regex(
            """(?i)exit(?:\s*code)?[:\s=]+(-?\d+)""",
        )
        private val EXIT_CODE_PAREN_REGEX = Regex(
            """(?i)\s*\(?\s*exit(?:\s*code)?[:\s=]+-?\d+\s*\)?\s*$""",
        )
        private val FILENAME_REGEX = Regex("""^[\w.-]+\.[A-Za-z0-9]+$""")
        private val REVIEW_PREFIX_REGEX = Regex(
            """^(?:Review|Diff)[:\s]+(.*)$""",
            RegexOption.IGNORE_CASE,
        )
        private val SYSTEM_LINE_REGEX = Regex(
            """^(Error|Warning|Warn|Failed|Failure|✗|⚠)[:\s]""",
            RegexOption.IGNORE_CASE,
        )
        private val DIFF_LINE_REGEX = Regex("""^([+-]\s|[+-][^+\-\s]|@@)""")
        private val HORIZONTAL_RULE_REGEX = Regex("""^(-{3,}|\*{3,}|_{3,})$""")
        private val VERSION_LINE_REGEX =
            Regex("""^Freebuff(\s+v?[\d.]+)?$""", RegexOption.IGNORE_CASE)

        private val PLACEHOLDER_REGEX = Regex(
            """(?i)(enter a coding task|add to the current task|""" +
                """enter a task|type a message|ask anything|""" +
                """type to search|search models|filter models)""",
        )
        private val STATUS_NOISE_REGEX = Regex(
            """(?i)(/\s?model to change|\? for help|chat:\s*new chat|""" +
                """session active|end session|may use data for ai training|""" +
                """starting your model session|your message is saved|""" +
                """esc:\s*back to draft|try one of these|""" +
                """hours remaining|\d+\s*day\s+streak|logged in as|""" +
                """\[\d{1,2}:\d{2}\s*[AP]M\].*\bleft\b)""",
        )
        private val FOOTER_HINT_REGEX = Regex(
            """(?i)(esc to interrupt|esc to (cancel|close|go back)|ctrl\+c|↑↓|""" +
                """enter to select|to navigate|arrow keys|""" +
                """tab to (complete|switch)|shift\+tab|press enter to)""",
        )
        private val TIMESTAMP_ONLY_REGEX =
            Regex("""^\[\d{1,2}:\d{2}\s*[AP]M\]$""", RegexOption.IGNORE_CASE)
        private val TIMESTAMP_PREFIX_REGEX =
            Regex("""^\[\d{1,2}:\d{2}\s*[AP]M\]\s*""", RegexOption.IGNORE_CASE)
        private val TIMESTAMP_SUFFIX_REGEX =
            Regex("""\s*\[\d{1,2}:\d{2}\s*[AP]M\]$""", RegexOption.IGNORE_CASE)
        private val TIME_LEFT_SUFFIX_REGEX =
            Regex("""\s+\d+h\s*\d*m\s+left$""", RegexOption.IGNORE_CASE)
        private val PROMPT_MARKER_REGEX = Regex("""^[❯>›]\s+""")
        private val USER_PREFIX_REGEX =
            Regex("""^(You|User|Human)[:\s]+""", RegexOption.IGNORE_CASE)
        private val ASSISTANT_MARKER_REGEX = Regex("""^[●⏺✦]\s+""")
        private val BORDER_PREFIX_REGEX = Regex("""^\s*[│┃║]\s?""")
        private val BORDER_SUFFIX_REGEX = Regex("""\s*[│┃║]\s*$""")

        private val PERMISSION_QUESTION_REGEX = Regex(
            """(?i)(do you want to proceed|run this command|""" +
                """execute this command|allow\b.*\?|approve\b.*\?|""" +
                """permission|proceed\b.*\?|continue\?)""",
        )
        private val PERMISSION_TITLE_KEYWORD_REGEX = Regex(
            """(?i)\b(proceed|allow|approve|permission)\b""",
        )
        private val OPTION_KEYWORD_REGEX = Regex(
            """(?i)^(Yes|No|Allow|Deny)\b""",
        )
        // Potongan token URL login yang ter-wrap: tanpa spasi.
        private val AUTH_CONTINUATION_REGEX = Regex(
            """^[A-Za-z0-9_\-=&%./:?#~+]+$""",
        )
        private val OPTION_LINE_REGEX = Regex(
            """^[❯>›*\-]?\s*(?:\d+[.)]\s*)?""" +
                """((?:Yes|No|Allow once|Allow always|Allow|Deny|Approve|Reject|Cancel)\b.*)$""",
            RegexOption.IGNORE_CASE,
        )
        private val PICKER_TITLE_REGEX = Regex(
            """(?i)\b(select|choose|switch|pick)\b.*\bmodels?\b|""" +
                """\bmodels?\s+(selection|picker|options?)\b|""" +
                """^models?\s*[:\-]?\s*$""",
        )
        private val PICKER_MARKER_REGEX = Regex("""^([❯>●○◉◯])\s*""")
        private val PICKER_NUMBER_REGEX = Regex("""^\d+[.)]\s+""")
        private val CURRENT_LABEL_REGEX = Regex(
            """(?i)\s*(\(current\)|\(selected\)|✓)\s*$""",
        )
        private val PAREN_DETAIL_REGEX = Regex("""\s*\(([^()]{1,60})\)\s*$""")
        private val YES_NO_REGEX = Regex("""(?i)\[y/n\]|\(y/n\)""")
    }
}
