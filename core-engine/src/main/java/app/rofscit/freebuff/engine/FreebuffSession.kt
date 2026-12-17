package app.rofscit.freebuff.engine

import android.content.Context
import java.io.File
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Satu sesi chat Freebuff yang berjalan di PTY proot.
 *
 * ## Cara output dibaca (perbaikan bug TUI full-screen)
 *
 * Freebuff adalah TUI full-screen yang me-redraw layarnya; parser
 * lama yang meng-append per baris membocorkan sisa ANSI
 * (`[>0q[>4;1m`, `[38;2;172;179;191m`), logo blok, border box,
 * placeholder, dan status berulang ke chat. Sekarang output PTY
 * diumpankan ke [VtScreen] (emulator VT: redraw hanya menimpa sel),
 * lalu snapshot grid-nya diinterpretasikan [ScreenInterpreter]
 * menjadi transcript bersih + [ChatUiState]. Lihat dokumentasi
 * kedua kelas untuk desain dedupe/streaming.
 *
 * Format file sesi manicode belum terverifikasi, jadi watcher file
 * sesi TIDAK dipakai sebagai sumber transcript; screen interpreter
 * adalah sumber utama. Model yang ditampilkan hanya dari deteksi
 * (layar Freebuff / ModelDetector); tidak ada daftar model karangan.
 * Kredensial tidak pernah dibaca/di-log di sini.
 *
 * ## Urutan bubble
 *
 * Event interpreter adalah transcript dari layar. Bubble user dan
 * SystemLine lokal disimpan terpisah di `localEvents`, masing-masing
 * mencatat posisi sisipnya = jumlah event interpreter saat itu.
 * [events] adalah gabungan keduanya menurut posisi itu, jadi pesan
 * user selalu tampil sebelum jawaban yang muncul sesudahnya, dan
 * redraw layar tidak menggeser bubble user.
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

    /** Keadaan chat dari layar: model, info sesi, iklan, saran, izin, path. */
    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    /**
     * True saat agent sedang menjawab (setelah kirim, sampai layar
     * tidak lagi menunjukkan thinking / output berhenti). Berbeda
     * dari [isRunning] = proses Freebuff hidup. Tombol kirim harus
     * selalu tampil; Stop hanya saat busy.
     */
    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    @Volatile
    private var lastOutputAt: Long = 0L

    /** Terakhir kali layar menunjukkan thinking/busy. */
    @Volatile
    private var lastScreenBusyAt: Long = 0L
    private var busyJob: Job? = null
    private var lastResumeId: String? = null

    /**
     * Folder kerja guest saat ini (dari layar, diperbarui real-time).
     * Selalu path guest; bawaan proyek "/sdcard/Projects", tidak
     * pernah "/root" atau folder config manicode.
     */
    private val _currentPath =
        MutableStateFlow(EnginePaths.DEFAULT_PROJECT_GUEST)
    val currentPath: StateFlow<String> = _currentPath.asStateFlow()

    /** Model terdeteksi dari layar/config Freebuff, null bila tak ketemu. */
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

    /**
     * Satu coroutine writer untuk semua tulis PTY: FIFO serial, jadi
     * urutan keystroke (pesan, Enter izin, Ctrl+C) tidak pernah
     * tertukar oleh launch yang balapan. Generasi+fd dicek saat
     * eksekusi: tulisan sesi lama yang masih antre tidak boleh
     * masuk ke PTY sesi baru (fd bisa dipakai ulang OS).
     */
    private class PtyWrite(
        val generation: Int,
        val fd: Int,
        val bytes: ByteArray,
    )

    private val writeChannel = Channel<PtyWrite>(Channel.UNLIMITED)

    // --- Keadaan transcript; semua akses di bawah stateLock. ---
    private val stateLock = Any()
    private val vtScreen = VtScreen(COLS, ROWS)
    private val interpreter = ScreenInterpreter()
    private var interpretedEvents: List<ChatEvent> = emptyList()

    /** Event lokal (bubble user / system) + posisi sisipnya. */
    private data class LocalEvent(val event: ChatEvent, val position: Int)

    private val localEvents = mutableListOf<LocalEvent>()

    /** Pesan + perintah yang sudah dikirim, untuk membuang echo-nya. */
    private val sentMessages = mutableListOf<String>()

    // Keadaan snapshot; semua akses di bawah stateLock agar
    // schedule/loop tidak balapan membuat dua job.
    private var snapshotDirty = false
    private var snapshotGeneration: Int = 0
    private var snapshotJob: Job? = null

    // Snapshot terakhir yang diproses, untuk skip redraw identik.
    private var lastSnapshotLines: List<String>? = null
    private var lastFrameLines: List<String>? = null

    // Hash prompt izin yang sudah dijawab (anti double-tap).
    private var answeredPermissionHash: Int? = null

    init {
        scope.launch(Dispatchers.IO) {
            for (write in writeChannel) {
                if (write.generation != generation || write.fd != ptyFd ||
                    write.fd < 0
                ) {
                    continue
                }
                try {
                    var offset = 0
                    while (offset < write.bytes.size) {
                        val written = PtyNative.write(
                            write.fd,
                            write.bytes.copyOfRange(offset, write.bytes.size),
                        )
                        if (written <= 0) break
                        offset += written
                    }
                } catch (_: Exception) {
                    // PTY tertutup di tengah jalan; reader mengakhiri sesi.
                }
            }
        }
    }

    /**
     * Mulai Freebuff di [hostCwd]. [resumeId] melanjutkan sesi lama
     * (`freebuff --continue <id>`, best-effort/belum terverifikasi).
     * Bila sesi sedang berjalan, sesi lama dihentikan dulu.
     */
    fun start(hostCwd: File, resumeId: String? = null) {
        startInternal(hostCwd, resumeId, force = false)
    }

    private fun startInternal(hostCwd: File, resumeId: String?, force: Boolean) {
        // Idempotent: masuk lagi ke chat folder/sesi sama tidak
        // me-restart, kecuali dipaksa (newChat).
        val effectiveGuest = EnginePaths.sanitizeProjectGuestPath(
            paths.guestPath(hostCwd),
        )
        if (!force && _isRunning.value &&
            lastHostCwd?.path == paths.hostPath(effectiveGuest).path &&
            lastResumeId == resumeId
        ) {
            return
        }
        if (_isRunning.value) {
            stop()
        }
        synchronized(stateLock) { resetTranscriptLocked() }
        // Sanitasi cwd: folder config manicode / HOME / rootfs yang
        // terbawa riwayat lama tidak boleh jadi proyek (bug header
        // "/root/.config/manicode"); jatuh ke proyek bawaan
        // /sdcard/Projects. Path tampil selalu guest.
        val guestCwd = EnginePaths.sanitizeProjectGuestPath(
            paths.guestPath(hostCwd),
        )
        val effectiveHostCwd = paths.hostPath(guestCwd)
        runCatching { effectiveHostCwd.mkdirs() }
        lastHostCwd = effectiveHostCwd
        lastResumeId = resumeId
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
            runSession(command, effectiveHostCwd, myGeneration)
        }
    }

    /** Kirim pesan user ke Freebuff (teks + Enter). */
    fun send(text: String) {
        // Buang karakter kontrol (ESC, Ctrl+huruf, DEL, C1) dari
        // teks kiriman, kecuali newline dan tab: paste tidak boleh
        // menyuntikkan escape sequence/keystroke ke TUI.
        val sanitized = text.filter { ch ->
            ch == '\n' || ch == '\t' ||
                (ch.code >= 0x20 && ch.code != 0x7F && ch.code !in 0x80..0x9F)
        }
        val trimmed = sanitized.trim()
        if (trimmed.isEmpty()) return
        synchronized(stateLock) {
            // Turn baru: baris identik sah di jawaban berikutnya
            // tidak boleh hilang karena dedupe turn sebelumnya.
            interpreter.onUserTurn()
            localEvents.add(
                LocalEvent(ChatEvent.UserMessage(trimmed), interpretedEvents.size),
            )
            sentMessages.add(trimmed)
            publishEventsLocked()
        }
        if (!_isRunning.value || ptyFd < 0) {
            appendLocal(
                ChatEvent.SystemLine(
                    "Engine belum berjalan. Tekan Run Engine dulu.",
                ),
            )
            return
        }
        markBusy()
        // Multi-baris via bracketed paste agar newline tidak men-submit
        // per baris di TUI; Enter tunggal di akhir = kirim.
        if (trimmed.contains('\n')) {
            writeToPty("\u001B[200~" + trimmed + "\u001B[201~\r")
        } else {
            writeToPty(trimmed + "\r")
        }
    }

    /**
     * Kirim perintah slash (mis. "/new", "/model") lewat PTY tanpa
     * bubble user. Untuk /new transcript lokal dibersihkan; dedupe
     * interpreter dipertahankan agar konten lama di scrollback layar
     * tidak muncul lagi.
     */
    fun sendCommand(command: String) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return
        synchronized(stateLock) {
            sentMessages.add(trimmed)
            if (trimmed == "/new" || trimmed.startsWith("/new ")) {
                localEvents.clear()
                interpretedEvents = emptyList()
                interpreter.clearTranscript()
                publishEventsLocked()
            }
        }
        if (_isRunning.value && ptyFd >= 0) {
            writeToPty(trimmed + "\r")
        }
    }

    /**
     * Minta Freebuff membuka picker model: kirim "/model" + Enter.
     * Daftar opsi muncul di [uiState] (modelOptions +
     * modelPickerVisible) begitu layar picker terdeteksi
     * ScreenInterpreter dari frame aktif; tidak ada daftar model
     * karangan di sisi app.
     */
    fun requestModelPicker() {
        sendCommand("/model")
    }

    /**
     * Pilih opsi picker model pada [index] (urutan sama dengan
     * uiState.modelOptions; [name] hanya untuk validasi pemanggil,
     * navigasi murni berdasarkan index).
     *
     * Asumsi navigasi (format picker belum terverifikasi persis di
     * device): kursor picker mulai di opsi terpilih saat ini
     * (modelOptions.firstOrNull { it.selected }, atau index 0 bila
     * tidak ada penanda terpilih), panah bawah/atas
     * (ESC [ B / ESC [ A) memindahkan kursor satu opsi per
     * keystroke tanpa wrap-around yang perlu diperhitungkan, dan
     * Enter memilih opsi di kursor. Karena itu dikirim panah
     * sebanyak selisih index dari opsi terpilih, lalu Enter,
     * dalam satu tulisan PTY agar urutannya tidak terpisah.
     * Picker disembunyikan optimistis; bila navigasi ternyata
     * tidak menutup picker, snapshot berikutnya memunculkannya
     * lagi dari layar sebenarnya.
     */
    fun selectModel(index: Int, name: String) {
        val options = _uiState.value.modelOptions
        if (index < 0 || (options.isNotEmpty() && index >= options.size)) {
            return
        }
        val current = options.indexOfFirst { it.selected }
            .takeIf { it >= 0 } ?: 0
        val delta = index - current
        val arrows = when {
            delta > 0 -> "\u001B[B".repeat(delta)
            delta < 0 -> "\u001B[A".repeat(-delta)
            else -> ""
        }
        synchronized(stateLock) {
            _uiState.value = _uiState.value.copy(
                modelOptions = emptyList(),
                modelPickerVisible = false,
            )
        }
        if (_isRunning.value && ptyFd >= 0) {
            writeToPty(arrows + "\r")
        }
    }

    /**
     * Tutup picker model tanpa memilih: kirim Esc. Picker
     * disembunyikan optimistis; snapshot berikutnya mengoreksi
     * bila picker ternyata masih tampil.
     */
    fun dismissModelPicker() {
        synchronized(stateLock) {
            _uiState.value = _uiState.value.copy(
                modelOptions = emptyList(),
                modelPickerVisible = false,
            )
        }
        if (_isRunning.value && ptyFd >= 0) {
            writeToPty("\u001B")
        }
    }

    /**
     * Ganti model manual dengan nama yang diketik user:
     * kirim "/model <name>" + Enter. Nama dibersihkan dari
     * karakter kontrol agar tidak menyuntikkan keystroke ke TUI.
     */
    fun sendManualModel(name: String) {
        val cleaned = name.filter { ch ->
            ch.code >= 0x20 && ch.code != 0x7F && ch.code !in 0x80..0x9F
        }.trim()
        if (cleaned.isEmpty()) return
        sendCommand("/model $cleaned")
    }

    /**
     * Jawab prompt izin yang tampil di layar.
     *
     * Asumsi konservatif (belum terverifikasi di device): Enter
     * memilih opsi yang sedang ter-highlight (umumnya Yes/Allow pada
     * prompt izin TUI), Esc membatalkan/menolak. Sengaja tidak
     * mengirim "y" buta, karena pada prompt pilihan huruf bisa
     * terketik ke input box bila prompt ternyata tidak aktif.
     */
    fun respondPermission(approve: Boolean) {
        synchronized(stateLock) {
            // Double-tap / dialog basi: abaikan bila tidak ada prompt
            // aktif atau prompt yang sama sudah dijawab.
            val current = _uiState.value.permission ?: return
            val hash = (current.title + "\u0000" + current.detail).hashCode()
            if (hash == answeredPermissionHash) return
            answeredPermissionHash = hash
            // Dialog langsung hilang dan prompt identik ditekan
            // sesaat di interpreter, walau frame lama belum redraw.
            interpreter.suppressPermission()
            _uiState.value = _uiState.value.copy(permission = null)
        }
        writeToPty(if (approve) "\r" else "\u001B")
    }

    /** Kirim keystroke mentah ke PTY (mis. panah, Tab, Ctrl+huruf). */
    fun sendRaw(text: String) {
        if (text.isEmpty()) return
        writeToPty(text)
    }

    /** Chat baru: hentikan sesi, bersihkan tampilan, mulai lagi di folder sama. */
    fun newChat() {
        val cwd = lastHostCwd ?: paths.defaultProjectDir
        stop()
        synchronized(stateLock) { resetTranscriptLocked() }
        lastResumeId = null
        scope.launch(Dispatchers.IO) {
            // Tunggu proses lama benar-benar mati (maks 5 detik).
            var waited = 0
            while (_isRunning.value && waited < 5000) {
                delay(100); waited += 100
            }
            // Paksa restart: lewati idempotent start, walau proses
            // lama belum mati sesudah timeout tunggu.
            startInternal(cwd, resumeId = null, force = true)
        }
    }

    /** Interrupt jawaban saat ini (Ctrl+C) tanpa membunuh sesi. */
    fun interrupt() {
        enqueueWrite(byteArrayOf(0x03))
        _isBusy.value = false
    }

    /** Sesuaikan ukuran PTY dan grid VT dengan layar. */
    fun resize(cols: Int, rows: Int) {
        if (cols <= 0 || rows <= 0) return
        synchronized(stateLock) { vtScreen.resize(cols, rows) }
        val fd = ptyFd
        if (fd >= 0) {
            try { PtyNative.resize(fd, rows, cols) } catch (_: Exception) {}
        }
    }

    private fun markBusy() {
        _isBusy.value = true
        val now = System.currentTimeMillis()
        lastOutputAt = now
        // Masa tenggang: layar belum sempat menunjukkan thinking.
        lastScreenBusyAt = now
        startBusyWatcher()
    }

    private fun startBusyWatcher() {
        busyJob?.cancel()
        busyJob = scope.launch(Dispatchers.IO) {
            while (_isBusy.value) {
                delay(400)
                val now = System.currentTimeMillis()
                // Berhenti bila output berhenti, atau layar sudah lama
                // tidak menunjukkan thinking (redraw berkala TUI tidak
                // boleh membuat busy macet).
                if (now - lastOutputAt > 1800 || now - lastScreenBusyAt > 3000) {
                    _isBusy.value = false
                }
            }
        }
    }

    /** Hentikan sesi: Ctrl+C dulu, lalu SIGTERM bila masih hidup. */
    fun stop() {
        generation++ // event sesi lama tidak boleh masuk sesi baru
        _isBusy.value = false
        synchronized(stateLock) { resetTranscriptLocked() }
        val fd = ptyFd
        val processPid = pid
        if (fd < 0 && processPid <= 0) {
            _isRunning.value = false
            return
        }
        // Ctrl+C lewat writer FIFO yang sama (generasi baru + fd
        // lama: terbuang otomatis bila sesi baru sudah mulai).
        if (fd >= 0) enqueueWrite(byteArrayOf(0x03))
        scope.launch(Dispatchers.IO) {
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
    // Transcript
    // ------------------------------------------------------------------

    /** Panggil hanya di bawah stateLock. */
    private fun resetTranscriptLocked() {
        vtScreen.reset()
        // Ukuran grid kembali ke default PTY; resize berikutnya dari
        // UI akan menyesuaikan lagi bila perlu.
        vtScreen.resize(COLS, ROWS)
        interpreter.reset()
        interpretedEvents = emptyList()
        localEvents.clear()
        sentMessages.clear()
        lastSnapshotLines = null
        lastFrameLines = null
        answeredPermissionHash = null
        _uiState.value = ChatUiState()
        _events.value = emptyList()
    }

    private fun appendLocal(event: ChatEvent) {
        synchronized(stateLock) {
            localEvents.add(LocalEvent(event, interpretedEvents.size))
            publishEventsLocked()
        }
    }

    /** Gabung event interpreter + lokal menurut posisi sisip. Di bawah stateLock. */
    private fun publishEventsLocked() {
        val merged = ArrayList<ChatEvent>(interpretedEvents.size + localEvents.size)
        var localIndex = 0
        for (i in interpretedEvents.indices) {
            while (localIndex < localEvents.size &&
                localEvents[localIndex].position <= i
            ) {
                merged.add(localEvents[localIndex].event)
                localIndex++
            }
            merged.add(interpretedEvents[i])
        }
        while (localIndex < localEvents.size) {
            merged.add(localEvents[localIndex].event)
            localIndex++
        }
        _events.value =
            if (merged.size > MAX_EVENTS) merged.takeLast(MAX_EVENTS) else merged
    }

    /**
     * Jadwalkan pemrosesan snapshot dengan debounce singkat: satu
     * frame redraw TUI bisa terpotong beberapa chunk PTY, dan
     * snapshot di tengah frame bisa memuat baris setengah jadi.
     * 60 ms cukup untuk menggabungkan chunk satu frame tanpa terasa
     * lambat; state (model/busy/izin) ikut terbit di siklus yang sama.
     */
    private fun scheduleSnapshot(myGeneration: Int) {
        // Sinkron di bawah stateLock: tepat satu job snapshot,
        // tidak ada lost-wakeup antara cek job dan launch.
        synchronized(stateLock) {
            snapshotDirty = true
            snapshotGeneration = myGeneration
            if (snapshotJob?.isActive == true) return
            snapshotJob = scope.launch(Dispatchers.IO) { snapshotLoop() }
        }
    }

    private suspend fun snapshotLoop() {
        while (true) {
            val myGeneration = synchronized(stateLock) {
                if (!snapshotDirty) {
                    // Keputusan keluar + kosongkan job atomik terhadap
                    // scheduleSnapshot yang balapan.
                    snapshotJob = null
                    return
                }
                snapshotGeneration
            }
            delay(SNAPSHOT_DEBOUNCE_MS)
            if (generation == myGeneration) {
                processSnapshot(myGeneration)
            } else {
                synchronized(stateLock) {
                    if (snapshotGeneration == myGeneration) {
                        snapshotDirty = false
                    }
                }
            }
        }
    }

    private fun processSnapshot(myGeneration: Int) {
        synchronized(stateLock) {
            // Snapshot sesi lama tidak boleh menerbitkan apa pun ke
            // sesi baru.
            if (generation != myGeneration) return
            if (snapshotGeneration == myGeneration) snapshotDirty = false
            val lines = vtScreen.snapshotLines()
            val frameLines = vtScreen.frameLines()
            // Redraw identik persis: tidak ada yang berubah.
            if (lines == lastSnapshotLines && frameLines == lastFrameLines) {
                if (_uiState.value.busy) {
                    lastScreenBusyAt = System.currentTimeMillis()
                }
                return
            }
            lastSnapshotLines = lines
            lastFrameLines = frameLines
            val interpreted = interpreter.onSnapshot(
                lines,
                // Echo suppression hanya untuk kiriman terakhir
                // (pesan + perintah slash seperti /model): pesan
                // lama yang identik dengan jawaban sah berikutnya
                // tidak boleh ikut terbuang.
                sentMessages.takeLast(4),
                frameLines,
            )
            interpretedEvents = interpreted.events
            publishEventsLocked()
            val state = interpreted.state
            // Prompt yang diterbitkan snapshot adalah prompt aktif
            // yang boleh dijawab (termasuk kemunculan ulang sesudah
            // masa penekanan habis).
            if (state.permission != null) answeredPermissionHash = null
            _uiState.value = state
            state.model?.let { _detectedModel.value = it }
            // Path tampil selalu guest dan tidak pernah folder
            // config: nilai layar yang tidak layak diabaikan,
            // currentPath tetap folder proyek sesi ini.
            state.path
                ?.let { EnginePaths.normalizeGuestPath(it) }
                ?.takeIf {
                    it != "/" && !EnginePaths.isConfigGuestPath(it)
                }
                ?.let { _currentPath.value = it }
            if (state.busy) {
                lastScreenBusyAt = System.currentTimeMillis()
                if (!_isBusy.value) {
                    _isBusy.value = true
                    startBusyWatcher()
                }
            } else if (state.permission != null) {
                // Menunggu jawaban user: bukan busy.
                _isBusy.value = false
            }
            // Bila layar tidak busy, busyWatcher fallback yang
            // mematikan busy (dengan tenggang), agar frame sesaat
            // tanpa spinner tidak membuat tombol Stop berkedip.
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
            appendLocal(
                ChatEvent.SystemLine("Gagal memulai engine: ${e.message}"),
            )
            return
        }
        if (fd < 0) {
            appendLocal(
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
        try {
            val buffer = ByteArray(8192)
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
                val input = ByteBuffer.wrap(chunk)
                val output = CharBuffer.allocate(chunk.size + 1)
                decoder.decode(input, output, false)
                // Byte UTF-8 tak lengkap di ekor disimpan untuk chunk
                // berikut, tidak di-decode jadi replacement char.
                leftover = ByteArray(input.remaining()).also { input.get(it) }
                output.flip()
                val text = output.toString()
                if (text.isNotEmpty() && generation == myGeneration) {
                    synchronized(stateLock) {
                        if (generation == myGeneration) vtScreen.feed(text)
                    }
                    scheduleSnapshot(myGeneration)
                }
            }
            // Sisa byte terakhir + snapshot penutup.
            if (leftover.isNotEmpty()) {
                val input = ByteBuffer.wrap(leftover)
                val output = CharBuffer.allocate(leftover.size + 1)
                decoder.decode(input, output, true)
                decoder.flush(output)
                output.flip()
                val text = output.toString()
                if (text.isNotEmpty() && generation == myGeneration) {
                    synchronized(stateLock) {
                        if (generation == myGeneration) vtScreen.feed(text)
                    }
                }
            }
            if (generation == myGeneration) processSnapshot(myGeneration)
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
            // Bersihkan status hanya bila fd ini masih sesi aktif;
            // reader sesi lama yang terlambat tidak boleh mematikan
            // sesi baru, tetapi stop() juga tidak boleh meninggalkan
            // isRunning=true selamanya.
            if (ptyFd == fd) {
                ptyFd = -1
                pid = -1
                _isRunning.value = false
                _isBusy.value = false
            }
            if (generation == myGeneration) {
                _detectedModel.value =
                    _detectedModel.value ?: ModelDetector.detectedModel(paths)
            }
        }
    }

    private fun writeToPty(text: String) {
        enqueueWrite(text.toByteArray(Charsets.UTF_8))
    }

    /** Antrekan tulisan ke writer FIFO; generasi+fd dicek saat jalan. */
    private fun enqueueWrite(bytes: ByteArray) {
        val fd = ptyFd
        if (fd < 0) return
        writeChannel.trySend(PtyWrite(generation, fd, bytes))
    }

    companion object {
        // Grid cukup lebar agar baris status/model TUI tidak terpotong
        // dan cukup tinggi untuk satu frame penuh.
        private const val ROWS = 42
        private const val COLS = 110
        private const val SIGTERM = 15
        private const val SIGKILL = 9
        private const val MAX_EVENTS = 2000
        private const val SNAPSHOT_DEBOUNCE_MS = 60L
    }
}
