package app.rofscit.freebuff.engine

import android.content.Context
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import kotlinx.coroutines.launch

/**
 * Satu sesi chat Freebuff yang berjalan di PTY proot.
 *
 * PENTING — PARSING BEST-EFFORT, BELUM TERVERIFIKASI DI DEVICE:
 * Freebuff adalah CLI interaktif; format output terminalnya belum
 * diamati langsung di device. Parser di bawah menebak baris
 * Think/Bash/Glob/Read/Edit/Write/Review/AD dari pola teks umum dan
 * membuang kode ANSI. Baris yang tidak dikenali tetap ditampilkan
 * sebagai AssistantText/SystemLine agar tidak ada output hilang.
 * Sesuaikan pola setelah melihat output asli di device.
 *
 * Model yang ditampilkan hanya dari deteksi (ModelDetector / baris
 * "Model:" di output); tidak ada daftar model karangan.
 * Kredensial tidak pernah dibaca/di-log di sini.
 */
class FreebuffSession(
    context: Context,
    private val paths: EnginePaths,
    private val scope: CoroutineScope,
) {
    private val appContext: Context = context.applicationContext
    private val proot = ProotRuntime(appContext, paths)

    private val _events = MutableStateFlow<List<ChatEvent>>(emptyList())
    val events: StateFlow<List<ChatEvent>> = _events.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    /**
     * True saat agent sedang menjawab (setelah kirim, sampai output
     * berhenti). Berbeda dari [isRunning] = proses Freebuff hidup.
     * Tombol kirim harus selalu tampil; Stop hanya saat busy.
     */
    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    @Volatile
    private var lastOutputAt: Long = 0L
    private var busyJob: Job? = null
    private var lastResumeId: String? = null

    /** Folder kerja guest saat ini (best-effort, diperbarui real-time). */
    private val _currentPath = MutableStateFlow("/root")
    val currentPath: StateFlow<String> = _currentPath.asStateFlow()

    /** Model terdeteksi dari config/output Freebuff, null bila tak ketemu. */
    private val _detectedModel = MutableStateFlow<String?>(null)
    val detectedModel: StateFlow<String?> = _detectedModel.asStateFlow()

    @Volatile
    private var ptyFd: Int = -1

    @Volatile
    private var pid: Int = -1

    @Volatile
    private var generation: Int = 0

    private var readerJob: Job? = null
    private var lastHostCwd: File? = null
    private val writeLock = Any()

    /**
     * Mulai Freebuff di [hostCwd]. [resumeId] melanjutkan sesi lama
     * (`freebuff --continue <id>`, best-effort/belum terverifikasi).
     * Bila sesi sedang berjalan, sesi lama dihentikan dulu.
     */
    fun start(hostCwd: File, resumeId: String? = null) {
        // Idempotent: masuk lagi ke chat folder/sesi sama tidak me-restart.
        if (_isRunning.value && lastHostCwd?.path == hostCwd.path &&
            lastResumeId == resumeId
        ) {
            return
        }
        if (_isRunning.value) {
            stop()
            _events.value = emptyList()
        }
        lastHostCwd = hostCwd
        lastResumeId = resumeId
        val guestCwd = paths.guestPath(hostCwd)
        _currentPath.value = guestCwd
        _detectedModel.value = ModelDetector.detectedModel(paths)
        val myGeneration = ++generation
        val guestArgs = if (resumeId.isNullOrBlank()) {
            listOf("freebuff")
        } else {
            listOf("freebuff", "--continue", resumeId)
        }
        val command = proot.command(guestArgs, guestCwd)
        readerJob = scope.launch(Dispatchers.IO) {
            runSession(command, hostCwd, myGeneration)
        }
    }

    /** Kirim pesan user ke Freebuff (teks + Enter). */
    fun send(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        appendEvent(ChatEvent.UserMessage(trimmed))
        if (!_isRunning.value || ptyFd < 0) {
            appendEvent(
                ChatEvent.SystemLine(
                    "Engine belum berjalan. Tekan Run Engine dulu.",
                ),
            )
            return
        }
        _isBusy.value = true
        lastOutputAt = System.currentTimeMillis()
        startBusyWatcher()
        // Multi-baris via bracketed paste agar newline tidak men-submit
        // per baris di TUI; Enter tunggal di akhir = kirim.
        if (trimmed.contains('\n')) {
            writeToPty("\u001B[200~" + trimmed + "\u001B[201~\r")
        } else {
            writeToPty(trimmed + "\r")
        }
    }

    /** Chat baru: hentikan sesi, bersihkan tampilan, mulai lagi di folder sama. */
    fun newChat() {
        val cwd = lastHostCwd ?: paths.homeDir
        stop()
        _events.value = emptyList()
        lastResumeId = null
        scope.launch(Dispatchers.IO) {
            // Tunggu proses lama benar-benar mati (maks 5 detik).
            var waited = 0
            while (_isRunning.value && waited < 5000) {
                delay(100); waited += 100
            }
            start(cwd)
        }
    }

    /** Interrupt jawaban saat ini (Ctrl+C) tanpa membunuh sesi. */
    fun interrupt() {
        val fd = ptyFd
        if (fd >= 0) {
            synchronized(writeLock) {
                try { PtyNative.write(fd, byteArrayOf(0x03)) } catch (_: Exception) {}
            }
        }
        _isBusy.value = false
    }

    /** Sesuaikan ukuran PTY dengan layar. */
    fun resize(cols: Int, rows: Int) {
        val fd = ptyFd
        if (fd >= 0 && cols > 0 && rows > 0) {
            try { PtyNative.resize(fd, rows, cols) } catch (_: Exception) {}
        }
    }

    private fun startBusyWatcher() {
        busyJob?.cancel()
        busyJob = scope.launch(Dispatchers.IO) {
            while (_isBusy.value) {
                delay(400)
                if (System.currentTimeMillis() - lastOutputAt > 1800) {
                    _isBusy.value = false
                }
            }
        }
    }

    /** Hentikan sesi: Ctrl+C dulu, lalu SIGTERM bila masih hidup. */
    fun stop() {
        generation++ // event sesi lama tidak boleh masuk sesi baru
        _isBusy.value = false
        val fd = ptyFd
        val processPid = pid
        if (fd < 0 && processPid <= 0) {
            _isRunning.value = false
            return
        }
        scope.launch(Dispatchers.IO) {
            if (fd >= 0) {
                synchronized(writeLock) {
                    try {
                        PtyNative.write(fd, byteArrayOf(0x03)) // Ctrl+C
                    } catch (_: Exception) {
                        // PTY mungkin sudah tertutup.
                    }
                }
            }
            delay(600)
            // Kill process-group (child setsid, pgid = pid) lalu eskalasi.
            if (processPid > 0 && _isRunning.value) {
                try { PtyNative.kill(-processPid, SIGTERM) } catch (_: Exception) {}
            }
            delay(1500)
            if (processPid > 0 && _isRunning.value) {
                try { PtyNative.kill(-processPid, SIGKILL) } catch (_: Exception) {}
                try { PtyNative.kill(processPid, SIGKILL) } catch (_: Exception) {}
            }
        }
    }

    // ------------------------------------------------------------------
    // Loop PTY
    // ------------------------------------------------------------------

    private fun runSession(
        command: List<String>,
        hostCwd: File,
        myGeneration: Int,
    ) {
        val outPid = IntArray(1)
        val fd = try {
            PtyNative.create(
                command.toTypedArray(),
                proot.env(),
                hostCwd.path,
                ROWS,
                COLS,
                outPid,
            )
        } catch (e: Exception) {
            appendEvent(
                ChatEvent.SystemLine("Gagal memulai engine: ${e.message}"),
            )
            return
        }
        if (fd < 0) {
            appendEvent(
                ChatEvent.SystemLine(
                    "Gagal memulai engine (PTY tidak terbuka). " +
                        "Pastikan install selesai.",
                ),
            )
            return
        }
        ptyFd = fd
        pid = outPid[0]
        _isRunning.value = true
        val parser = OutputParser()
        try {
            val buffer = ByteArray(8192)
            var pending = ""
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
            var leftover = ByteArray(0)
            while (generation == myGeneration) {
                val read = try {
                    PtyNative.read(fd, buffer)
                } catch (_: Exception) {
                    -1
                }
                if (read <= 0) break
                lastOutputAt = System.currentTimeMillis()
                val chunk = leftover + buffer.copyOf(read)
                val charBuffer = decoder.decode(ByteBuffer.wrap(chunk))
                pending += charBuffer.toString()
                // Simpan byte UTF-8 tak lengkap di ekor untuk chunk berikut.
                leftover = trailingIncompleteUtf8(chunk)
                // Proses baris lengkap; sisa parsial menunggu chunk berikut.
                var newlineIndex = pending.indexOf('\n')
                while (newlineIndex >= 0) {
                    val rawLine = pending.substring(0, newlineIndex)
                    pending = pending.substring(newlineIndex + 1)
                    parser.onLine(cleanLine(rawLine))?.let { appendEvent(it) }
                    newlineIndex = pending.indexOf('\n')
                }
                // Baris parsial yang sudah panjang (prompt tanpa newline)
                // tetap diperiksa untuk path/model, tanpa ditampilkan dobel.
                if (pending.length > 512) {
                    parser.onLine(cleanLine(pending))?.let { appendEvent(it) }
                    pending = ""
                }
            }
            if (pending.isNotBlank()) {
                parser.onLine(cleanLine(pending))?.let { appendEvent(it) }
            }
            parser.flush()?.let { appendEvent(it) }
        } finally {
            try {
                if (outPid[0] > 0) PtyNative.waitPid(outPid[0])
            } catch (_: Exception) {
                // Abaikan; proses mungkin sudah di-reap.
            }
            try {
                PtyNative.close(fd)
            } catch (_: Exception) {
                // Abaikan.
            }
            if (generation == myGeneration) {
                ptyFd = -1
                pid = -1
                _isRunning.value = false
                _isBusy.value = false
                _detectedModel.value =
                    _detectedModel.value ?: ModelDetector.detectedModel(paths)
            }
        }
    }

    private fun writeToPty(text: String) {
        val fd = ptyFd
        if (fd < 0) return
        scope.launch(Dispatchers.IO) {
            synchronized(writeLock) {
                try {
                    val bytes = text.toByteArray(Charsets.UTF_8)
                    var offset = 0
                    while (offset < bytes.size) {
                        val written = PtyNative.write(
                            fd,
                            bytes.copyOfRange(offset, bytes.size),
                        )
                        if (written <= 0) break
                        offset += written
                    }
                } catch (_: Exception) {
                    // PTY tertutup di tengah jalan; reader akan mengakhiri sesi.
                }
            }
        }
    }

    private fun trailingIncompleteUtf8(bytes: ByteArray): ByteArray {
        var i = bytes.size - 1
        var cont = 0
        while (i >= 0 && cont < 3 && (bytes[i].toInt() and 0xC0) == 0x80) {
            i--; cont++
        }
        if (i < 0) return ByteArray(0)
        val lead = bytes[i].toInt() and 0xFF
        val need = when {
            lead >= 0xF0 -> 3
            lead >= 0xE0 -> 2
            lead >= 0xC0 -> 1
            else -> 0
        }
        return if (need > cont) bytes.copyOfRange(i, bytes.size) else ByteArray(0)
    }

    private fun appendEvent(event: ChatEvent) {
      _events.update { current ->
        // Gabung baris asisten berurutan jadi satu bubble.
        val merged = if (event is ChatEvent.AssistantText &&
            current.lastOrNull() is ChatEvent.AssistantText
        ) {
            val last = current.last() as ChatEvent.AssistantText
            current.dropLast(1) +
                ChatEvent.AssistantText(last.text + "\n" + event.text)
        } else {
            current + event
        }
        if (merged.size > MAX_EVENTS) merged.takeLast(MAX_EVENTS) else merged
      }
    }

    /** Buang ANSI (CSI/OSC/escape lain) dan karakter kontrol dari satu baris. */
    private fun cleanLine(raw: String): String {
        // Carriage return = tulis ulang baris; ambil hasil akhirnya.
        val lastSegment = raw.substringAfterLast('\r')
        return lastSegment
            .replace(OSC_REGEX, "")
            .replace(CSI_REGEX, "")
            .replace(ESC_REGEX, "")
            .filter { it == '\t' || it >= ' ' }
            .trimEnd()
    }

    /**
     * Parser baris output — BEST-EFFORT, belum terverifikasi di device.
     * Mengembalikan event untuk ditampilkan, atau null untuk baris yang
     * disembunyikan (kosong/spinner) / sedang dikumpulkan (blok kode).
     */
    private inner class OutputParser {
        private var inCodeFence = false
        private var codeTitle = "Review"
        private val codeLines = mutableListOf<String>()

        fun onLine(line: String): ChatEvent? {
            val trimmed = line.trim()
            if (inCodeFence) {
                if (trimmed.startsWith("```")) {
                    inCodeFence = false
                    val code = codeLines.joinToString("\n")
                    codeLines.clear()
                    return ChatEvent.ReviewBlock(codeTitle, code)
                }
                codeLines.add(line)
                return null
            }
            if (trimmed.isEmpty()) return null
            if (trimmed.all { it in SPINNER_CHARS }) return null

            // Folder kerja real-time (best-effort).
            PATH_REGEX.find(trimmed)?.let { match ->
                _currentPath.value = match.groupValues[1]
            }
            // Model terdeteksi dari output (hanya yang resmi ditampilkan CLI).
            MODEL_REGEX.find(trimmed)?.let { match ->
                _detectedModel.value = match.groupValues[1].trim()
            }

            if (trimmed.startsWith("```")) {
                inCodeFence = true
                codeTitle = trimmed.removePrefix("```").trim()
                    .ifEmpty { "Review" }
                codeLines.clear()
                return null
            }
            THINK_REGEX.find(trimmed)?.let { match ->
                return ChatEvent.ThinkLog(
                    title = "Think",
                    body = match.groupValues[1].trim(),
                )
            }
            TOOL_REGEX.find(trimmed)?.let { match ->
                val detail = match.groupValues[2].ifEmpty { match.groupValues[3] }.trim()
                val exitCode = EXIT_CODE_REGEX.find(detail)
                    ?.groupValues?.get(1)?.toIntOrNull()
                return ChatEvent.ToolLog(
                    name = match.groupValues[1],
                    detail = detail,
                    exitCode = exitCode,
                )
            }
            if (AD_REGEX.containsMatchIn(trimmed)) {
                return ChatEvent.AdLine(trimmed)
            }
            if (REVIEW_REGEX.containsMatchIn(trimmed)) {
                return ChatEvent.ReviewBlock("Review", trimmed)
            }
            if (SYSTEM_REGEX.containsMatchIn(trimmed)) {
                return ChatEvent.SystemLine(trimmed)
            }
            return ChatEvent.AssistantText(line.trimEnd())
        }

        fun flush(): ChatEvent? {
            if (!inCodeFence || codeLines.isEmpty()) return null
            inCodeFence = false
            val code = codeLines.joinToString("\n")
            codeLines.clear()
            return ChatEvent.ReviewBlock(codeTitle, code)
        }
    }

    companion object {
        private const val ROWS = 40
        private const val COLS = 56
        private const val SIGTERM = 15
        private const val SIGKILL = 9
        private const val MAX_EVENTS = 2000
        private const val SPINNER_CHARS = "⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏|/-\\·•…"

        private val CSI_REGEX = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
        private val OSC_REGEX =
            Regex("\u001B\\][^\u0007\u001B]*(\u0007|\u001B\\\\)")
        private val ESC_REGEX = Regex("\u001B[@-Z\\\\-_]")

        private val THINK_REGEX = Regex(
            "^(?:Think|Thinking|Thought)[:\\s]+(.*)$",
            RegexOption.IGNORE_CASE,
        )
        private val TOOL_REGEX = Regex(
            "^(Bash|Glob|Read|Edit|Write|Grep|Search|List|Fetch|Task)" +
                "(?:\\s*\\((.*)\\)|[:\\s]+(.*))$",
        )
        private val EXIT_CODE_REGEX = Regex(
            "exit(?:\\s*code)?[:\\s]+(\\d+)",
            RegexOption.IGNORE_CASE,
        )
        private val AD_REGEX = Regex(
            "^(?:\\[?ad\\]?|sponsored|iklan)[:\\s]",
            RegexOption.IGNORE_CASE,
        )
        private val REVIEW_REGEX = Regex(
            "^(?:Review|Diff)[:\\s]",
            RegexOption.IGNORE_CASE,
        )
        private val SYSTEM_REGEX = Regex(
            "^(?:Freebuff|Model|Logged in|Login|Error|Warning|Completed in)" +
                "[:\\s]",
            RegexOption.IGNORE_CASE,
        )
        private val PATH_REGEX = Regex(
            "(?:cwd|Working directory|Project|Folder)[:\\s]+(/[\\w./-]+)",
            RegexOption.IGNORE_CASE,
        )
        private val MODEL_REGEX = Regex(
            "Model[:\\s]+([A-Za-z0-9._/ -]+)$",
            RegexOption.IGNORE_CASE,
        )
    }
}
