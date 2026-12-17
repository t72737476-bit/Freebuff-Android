package app.rofscit.freebuff.engine

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Info profil dari kredensial lokal (hanya nama/email; token tak pernah dibaca keluar). */
data class ProfileInfo(
    val name: String?,
    val email: String?,
)

/**
 * Login Freebuff device-code flow.
 *
 * `freebuff login` (best-effort, belum terverifikasi di device) menampilkan
 * URL https://freebuff.com/login?auth_code=... dan melakukan polling;
 * kredensial tersimpan di ~/.config/manicode/credentials.json di rootfs.
 * URL ditangkap dari dua jalur:
 * 1. shim xdg-open menulis URL ke /shared/login-url.txt (jalur utama,
 *    karena BROWSER=/usr/local/bin/xdg-open), atau
 * 2. regex URL login pada output PTY (cadangan).
 *
 * Isi credentials.json TIDAK PERNAH di-log. Satu akun hanya punya satu
 * sesi Freebuff aktif pada satu waktu.
 */
class LoginManager(
    context: Context,
    private val paths: EnginePaths,
    @Suppress("unused") private val scope: CoroutineScope,
) {
    private val appContext: Context = context.applicationContext
    private val proot = ProotRuntime(appContext, paths)

    /**
     * True bila credentials.json ada dan tidak kosong. Token tidak
     * dibaca sama sekali; nama/email dibaca terpisah oleh [profile].
     */
    fun isLoggedIn(): Boolean {
        val file = paths.credentialsFile
        return file.isFile && file.length() > 2
    }

    /** Nama/email dari kredensial lokal, atau null bila belum login. */
    fun profile(): ProfileInfo? {
        val file = paths.credentialsFile
        if (!file.isFile) return null
        return try {
            val json = org.json.JSONObject(file.readText())
            val user = json.optJSONObject("user")
            val name = json.optString("name").ifBlank {
                user?.optString("name").orEmpty()
            }.ifBlank { null }
            val email = json.optString("email").ifBlank {
                user?.optString("email").orEmpty()
            }.ifBlank { null }
            if (name == null && email == null) null
            else ProfileInfo(name = name, email = email)
        } catch (_: Exception) {
            null
        }
    }

    /** Logout: hapus credentials.json dari rootfs. */
    fun logout() {
        try {
            paths.credentialsFile.delete()
        } catch (_: Exception) {
            // Abaikan; isLoggedIn() akan melaporkan keadaan sebenarnya.
        }
    }

    /**
     * Jalankan login; [onUrl] dipanggil sekali (di Main thread) dengan URL
     * login untuk dibuka di browser/Custom Tab. Menunggu sampai kredensial
     * muncul / proses selesai, timeout 5 menit. Return true bila login.
     */
    suspend fun startLogin(onUrl: (String) -> Unit): Boolean {
        if (isLoggedIn()) return true
        // Guard konkurensi: hanya satu proses login pada satu waktu.
        if (!loginInProgress.compareAndSet(false, true)) return false
        try {
            return startLoginInternal(onUrl)
        } finally {
            loginInProgress.set(false)
        }
    }

    private suspend fun startLoginInternal(onUrl: (String) -> Unit): Boolean {
        return withContext(Dispatchers.IO) {
            paths.ensureBaseDirs()
            // Buang URL basi dari percobaan sebelumnya.
            paths.loginUrlFile.delete()

            val command = proot.command(listOf("freebuff", "login"), "/root")
            val outPid = IntArray(1)
            val fd = try {
                PtyNative.create(
                    command.toTypedArray(),
                    proot.env(),
                    paths.homeDir.path,
                    ROWS,
                    COLS,
                    outPid,
                )
            } catch (_: Exception) {
                -1
            }
            if (fd < 0) return@withContext false
            val pid = outPid[0]

            // Baca output PTY di latar untuk menangkap URL (cadangan shim).
            // Reader berjalan sampai EOF (proses login selesai), bukan
            // berhenti saat URL ketemu, agar isCompleted berarti proses mati.
            val urlFromOutput = AtomicReference<String?>(null)
            val readerJob = async(Dispatchers.IO) {
                val buffer = ByteArray(4096)
                var text = ""
                while (true) {
                    val read = try {
                        PtyNative.read(fd, buffer)
                    } catch (_: Exception) {
                        -1
                    }
                    if (read <= 0) break
                    text += String(buffer, 0, read, Charsets.UTF_8)
                    if (urlFromOutput.get() == null) {
                        LOGIN_URL_REGEX.find(stripAnsi(text))?.let { match ->
                            urlFromOutput.set(match.value)
                        }
                    }
                    if (text.length > 64 * 1024) {
                        text = text.takeLast(16 * 1024)
                    }
                }
            }

            var urlDelivered = false
            val deadline = System.currentTimeMillis() + LOGIN_TIMEOUT_MS
            try {
                while (System.currentTimeMillis() < deadline) {
                    if (isLoggedIn()) return@withContext true
                    if (!urlDelivered) {
                        val url = readLoginUrlFile() ?: urlFromOutput.get()
                        if (!url.isNullOrBlank()) {
                            urlDelivered = true
                            withContext(Dispatchers.Main) { onUrl(url) }
                        }
                    }
                    if (readerJob.isCompleted && !isLoggedIn()) {
                        // Proses login berakhir tanpa kredensial.
                        // Beri kesempatan singkat file kredensial tertulis.
                        delay(500)
                        return@withContext isLoggedIn()
                    }
                    delay(POLL_INTERVAL_MS)
                }
                isLoggedIn()
            } finally {
                if (pid > 0) {
                    // Kill process-group, tunggu reader EOF, lalu reap.
                    try { PtyNative.kill(-pid, SIGTERM) } catch (_: Exception) {}
                }
                var waited = 0
                while (!readerJob.isCompleted && waited < 2000) {
                    delay(50); waited += 50
                }
                if (pid > 0 && !readerJob.isCompleted) {
                    try { PtyNative.kill(-pid, SIGKILL) } catch (_: Exception) {}
                }
                try { PtyNative.close(fd) } catch (_: Exception) {}
                readerJob.cancel()
                if (pid > 0) {
                    try { PtyNative.waitPid(pid) } catch (_: Exception) {}
                }
            }
        }
    }

    private fun readLoginUrlFile(): String? {
        val file = paths.loginUrlFile
        if (!file.isFile) return null
        val content = try {
            file.readText().trim()
        } catch (_: Exception) {
            return null
        }
        // Hanya URL login Freebuff resmi; file bersama bisa ditulis
        // proses guest mana pun, jangan buka URL arbitrer.
        return LOGIN_URL_REGEX.find(content)?.value
    }

    private fun stripAnsi(text: String): String = text
        .replace(OSC_REGEX, "")
        .replace(CSI_REGEX, "")
        .replace(ESC_REGEX, "")

    companion object {
        private const val ROWS = 40
        private const val COLS = 56
        private const val SIGTERM = 15
        private const val SIGKILL = 9
        private val loginInProgress = AtomicBoolean(false)
        private const val POLL_INTERVAL_MS = 250L
        private const val LOGIN_TIMEOUT_MS = 5 * 60 * 1000L

        private val CSI_REGEX = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
        private val OSC_REGEX =
            Regex("\u001B\\][^\u0007\u001B]*(\u0007|\u001B\\\\)")
        private val ESC_REGEX = Regex("\u001B[@-Z\\\\-_]")

        /** URL device-code Freebuff, mis. https://freebuff.com/login?auth_code=... */
        private val LOGIN_URL_REGEX = Regex(
            "https://(?:www\\.)?freebuff\\.com/login\\?[^\\s\"'<>]+",
        )
    }
}
