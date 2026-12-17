package app.rofscit.freebuff.engine

import android.content.Context
import android.os.Environment
import java.io.File

/**
 * Semua lokasi file engine di host Android dan pemetaannya ke path guest
 * (di dalam proot rootfs Ubuntu).
 *
 * Layout host:
 * - filesDir/rootfs  -> guest "/"
 * - filesDir/shared  -> guest "/shared" (file URL login dari shim xdg-open)
 * - filesDir/tmp     -> TMPDIR host untuk proot (PROOT_TMP_DIR)
 * - storage eksternal (/storage/emulated/0) -> guest "/sdcard"
 *
 * Aturan path proyek (perbaikan v0.3.0): folder proyek bawaan adalah
 * guest [DEFAULT_PROJECT_GUEST] ("/sdcard/Projects", host
 * "/storage/emulated/0/Projects"). Path yang ditampilkan UI selalu
 * guest. Folder config Freebuff ("/root/.config/manicode", "~/.config/…")
 * TIDAK PERNAH layak jadi folder proyek — nilai seperti itu yang
 * terbaca dari baris status CLI / file sesi lama harus dinormalisasi
 * ke default lewat [sanitizeProjectGuestPath], bukan ditampilkan
 * atau dipakai sebagai cwd.
 */
class EnginePaths(context: Context) {

    private val appContext: Context = context.applicationContext
    private val filesDir: File = appContext.filesDir

    /** Root filesystem Ubuntu di host; menjadi "/" di guest. */
    val rootfsDir: File = File(filesDir, "rootfs")

    /** HOME guest (/root) di host. */
    val homeDir: File = File(rootfsDir, "root")

    /** Direktori temp host untuk proot (PROOT_TMP_DIR / TMPDIR proses proot). */
    val tmpDir: File = File(filesDir, "tmp")

    /** Direktori bersama host<->guest, ter-bind ke /shared. */
    val sharedDir: File = File(filesDir, "shared")

    /** Direktori unduhan tarball rootfs (untuk resume install). */
    val downloadDir: File = File(filesDir, "downloads")

    /** Marker: install selesai penuh (rootfs + paket + Node + Freebuff). */
    val installMarkerFile: File = File(rootfsDir, ".freebuff-installed")

    /** Marker: rootfs sudah terekstrak (resume: lewati unduh/extract). */
    val extractedMarkerFile: File = File(rootfsDir, ".freebuff-extracted")

    /** File kredensial Freebuff di rootfs. Isinya TIDAK BOLEH di-log. */
    val credentialsFile: File =
        File(homeDir, ".config/manicode/credentials.json")

    /** Direktori config/sesi Freebuff (manicode) di rootfs. */
    val manicodeDir: File = File(homeDir, ".config/manicode")

    /** File yang ditulis shim xdg-open berisi URL login terakhir. */
    val loginUrlFile: File = File(sharedDir, "login-url.txt")

    /** Root storage bersama di host (guest "/sdcard"). */
    @Suppress("DEPRECATION")
    val externalStorageDir: File =
        Environment.getExternalStorageDirectory()
            ?: File(DEFAULT_PROJECT_HOST).parentFile
            ?: File("/storage/emulated/0")

    /** Folder proyek bawaan di host: /storage/emulated/0/Projects. */
    val defaultProjectDir: File = File(externalStorageDir, "Projects")

    fun ensureBaseDirs() {
        rootfsDir.mkdirs()
        homeDir.mkdirs()
        tmpDir.mkdirs()
        sharedDir.mkdirs()
        downloadDir.mkdirs()
    }

    /** True bila install selesai dan binary freebuff benar-benar ada. */
    fun isInstalled(): Boolean =
        installMarkerFile.isFile &&
            File(rootfsDir, "usr/bin").isDirectory &&
            (File(rootfsDir, "usr/local/bin/freebuff").exists() ||
                File(rootfsDir, "usr/bin/freebuff").exists())

    /**
     * Petakan path guest ke file host (kebalikan [guestPath]).
     * - "/sdcard/…" dan "/storage/emulated/0/…" -> storage eksternal
     * - "/shared/…" -> [sharedDir]
     * - "~/…" -> HOME guest ([homeDir])
     * - path absolut lain -> di dalam rootfs ("/root/…" dll)
     * - path relatif -> di dalam folder proyek bawaan
     *   ([defaultProjectDir]), BUKAN home/config: path relatif dari
     *   riwayat/sesi tidak boleh mendarat di ~/.config/manicode.
     */
    fun hostPath(guest: String): File = File(
        guestToHostPath(
            guest = guest,
            rootfsPath = rootfsDir.path,
            sharedPath = sharedDir.path,
            externalPath = externalStorageDir.path,
        ),
    )

    /** Alias eksplisit [hostPath]: konversi guest -> host. */
    fun guestToHost(guest: String): File = hostPath(guest)

    /**
     * Petakan path host ke path guest.
     * - Di dalam rootfs   -> path guest apa adanya (mis. /root, /usr/bin)
     * - Di dalam sharedDir -> /shared/...
     * - Di storage eksternal (termasuk alias /storage/emulated/0,
     *   /storage/self/primary, /sdcard) -> /sdcard/...
     * - Selain itu dikembalikan apa adanya (tidak ter-bind di guest;
     *   pemanggil sebaiknya hanya memakai folder di tiga lokasi di atas,
     *   dan untuk folder proyek melewatkannya ke
     *   [sanitizeProjectGuestPath]).
     */
    fun guestPath(host: File): String {
        val canonical = try {
            host.canonicalFile
        } catch (_: Exception) {
            host.absoluteFile
        }
        return hostToGuestPath(
            hostPath = canonical.path,
            rootfsPath = canonicalPath(rootfsDir),
            sharedPath = canonicalPath(sharedDir),
            externalPath = canonicalPath(externalStorageDir),
        )
    }

    /** Alias eksplisit [guestPath]: konversi host -> guest. */
    fun hostToGuest(host: File): String = guestPath(host)

    private fun canonicalPath(file: File): String = try {
        file.canonicalPath
    } catch (_: Exception) {
        file.absolutePath
    }

    companion object {
        /** Folder proyek bawaan, path guest. */
        const val DEFAULT_PROJECT_GUEST: String = "/sdcard/Projects"

        /** Folder proyek bawaan, path host. */
        const val DEFAULT_PROJECT_HOST: String = "/storage/emulated/0/Projects"

        /** Root storage bersama di host; di guest ter-bind "/sdcard". */
        const val SDCARD_HOST_ROOT: String = "/storage/emulated/0"

        /** Path guest folder config/sesi Freebuff (bukan proyek). */
        const val MANICODE_GUEST_DIR: String = "/root/.config/manicode"

        private val SDCARD_HOST_ALIASES = listOf(
            SDCARD_HOST_ROOT,
            "/storage/self/primary",
            "/sdcard",
        )

        /**
         * True bila [guest] menunjuk folder config Freebuff / HOME
         * config, yang tidak pernah layak jadi folder proyek:
         * "/root", "~", "~/.config/…", "/root/.config/…", path apa
         * pun yang mengandung "/.config/" atau berakhir "/manicode".
         */
        fun isConfigGuestPath(guest: String?): Boolean {
            val path = normalizeGuestPath(guest) ?: return false
            return path == "/root" || path == "~" ||
                path.contains("/.config/") || path.endsWith("/.config") ||
                path == MANICODE_GUEST_DIR ||
                path.startsWith("$MANICODE_GUEST_DIR/") ||
                path.endsWith("/manicode")
        }

        /**
         * Normalisasi path apa pun (guest, host storage, "~/…")
         * menjadi path guest bersih, atau null bila kosong/bukan
         * path. "/storage/emulated/0/X" -> "/sdcard/X", "~" ->
         * "/root", "~/X" -> "/root/X", slash ganda dan slash ekor
         * dibersihkan. Path host rootfs (…/files/rootfs/X) juga
         * dipetakan ke "/X" agar tidak pernah tampil mentah.
         */
        fun normalizeGuestPath(raw: String?): String? {
            var path = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            // Buang kutip pembungkus yang kadang ikut dari file sesi.
            if (path.length >= 2 &&
                ((path.first() == '"' && path.last() == '"') ||
                    (path.first() == '\'' && path.last() == '\''))
            ) {
                path = path.substring(1, path.length - 1).trim()
            }
            if (path.isEmpty()) return null
            path = when {
                path == "~" -> "/root"
                path.startsWith("~/") -> "/root/" + path.removePrefix("~/")
                path == SDCARD_HOST_ROOT -> "/sdcard"
                path.startsWith("$SDCARD_HOST_ROOT/") ->
                    "/sdcard/" + path.removePrefix("$SDCARD_HOST_ROOT/")
                path == "/storage/self/primary" -> "/sdcard"
                path.startsWith("/storage/self/primary/") ->
                    "/sdcard/" + path.removePrefix("/storage/self/primary/")
                path.endsWith("/files/rootfs") -> "/"
                path.contains("/files/rootfs/") ->
                    "/" + path.substringAfter("/files/rootfs/")
                path.endsWith("/files/shared") -> "/shared"
                path.contains("/files/shared/") ->
                    "/shared/" + path.substringAfter("/files/shared/")
                else -> path
            }
            if (!path.startsWith("/")) return null
            // Path host Android lain (/data/…, /storage/<volume>/…)
            // tidak punya padanan guest yang aman ditampilkan;
            // alias yang dikenal sudah diubah di atas.
            if (path.startsWith("/data/") || path.startsWith("/storage/")) {
                return null
            }
            // Runtuhkan slash ganda / segmen "."; ".." tidak
            // diselesaikan di sini (path tampilan, bukan akses file),
            // tetapi segmen ".." membuat path tidak layak proyek.
            val segments = path.split('/').filter { it.isNotEmpty() && it != "." }
            if (segments.any { it == ".." }) return null
            return if (segments.isEmpty()) "/" else "/" + segments.joinToString("/")
        }

        /**
         * Path proyek guest yang aman dipakai/ditampilkan: hasil
         * [normalizeGuestPath] bila layak, selain itu
         * [DEFAULT_PROJECT_GUEST]. Tidak layak = kosong, "/",
         * folder config manicode/HOME (lihat [isConfigGuestPath]).
         * Inilah penjaga agar proyek tidak pernah menjadi
         * /root/.config/manicode.
         */
        fun sanitizeProjectGuestPath(raw: String?): String {
            val guest = normalizeGuestPath(raw)
            return if (guest == null || guest == "/" || isConfigGuestPath(guest)) {
                DEFAULT_PROJECT_GUEST
            } else {
                guest
            }
        }

        /**
         * Konversi murni guest -> host (string), dipisah dari Context
         * agar bisa di-unit-test di JVM. Lihat [hostPath] untuk aturan.
         */
        fun guestToHostPath(
            guest: String,
            rootfsPath: String,
            sharedPath: String,
            externalPath: String,
        ): String {
            val trimmed = guest.trim()
            val normalized = normalizeGuestPath(trimmed)
            return when {
                normalized == null ->
                    // Relatif: di dalam proyek bawaan host.
                    joinPath(
                        joinPath(externalPath, "Projects"),
                        trimmed.trimStart('/'),
                    )
                normalized == "/sdcard" || normalized.startsWith("/sdcard/") ->
                    joinPath(externalPath, normalized.removePrefix("/sdcard").trimStart('/'))
                normalized == "/shared" || normalized.startsWith("/shared/") ->
                    joinPath(sharedPath, normalized.removePrefix("/shared").trimStart('/'))
                else -> joinPath(rootfsPath, normalized.trimStart('/'))
            }
        }

        /**
         * Konversi murni host -> guest (string), dipisah dari Context
         * agar bisa di-unit-test di JVM. Lihat [guestPath] untuk aturan.
         */
        fun hostToGuestPath(
            hostPath: String,
            rootfsPath: String,
            sharedPath: String,
            externalPath: String,
        ): String {
            relativeUnder(hostPath, rootfsPath)?.let { rel ->
                return if (rel.isEmpty()) "/" else "/$rel"
            }
            relativeUnder(hostPath, sharedPath)?.let { rel ->
                return if (rel.isEmpty()) "/shared" else "/shared/$rel"
            }
            for (base in listOf(externalPath) + SDCARD_HOST_ALIASES) {
                relativeUnder(hostPath, base)?.let { rel ->
                    return if (rel.isEmpty()) "/sdcard" else "/sdcard/$rel"
                }
            }
            return hostPath
        }

        private fun joinPath(base: String, rel: String): String =
            if (rel.isEmpty()) base else base.trimEnd('/') + "/" + rel

        /** Path relatif [path] terhadap [base], atau null bila di luar. */
        private fun relativeUnder(path: String, base: String): String? {
            val cleanBase = base.trimEnd('/').ifEmpty { "/" }
            return when {
                path == cleanBase -> ""
                cleanBase == "/" && path.startsWith("/") -> path.trimStart('/')
                path.startsWith("$cleanBase/") -> path.substring(cleanBase.length + 1)
                else -> null
            }
        }
    }
}
