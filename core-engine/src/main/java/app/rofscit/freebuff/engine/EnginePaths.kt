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
 * - storage eksternal -> guest "/sdcard"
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

    /** Petakan path guest kembali ke path host (kebalikan [guestPath]). */
    fun hostPath(guest: String): File = when {
        guest == "/sdcard" || guest.startsWith("/sdcard/") ->
            File(android.os.Environment.getExternalStorageDirectory(),
                guest.removePrefix("/sdcard").trimStart('/'))
        guest == "/shared" || guest.startsWith("/shared/") ->
            File(sharedDir, guest.removePrefix("/shared").trimStart('/'))
        guest.startsWith("/") -> File(rootfsDir, guest.trimStart('/'))
        else -> File(homeDir, guest)
    }

    /**
     * Petakan path host ke path guest.
     * - Di dalam rootfs   -> path guest apa adanya (mis. /root, /usr/bin)
     * - Di dalam sharedDir -> /shared/...
     * - Di storage eksternal -> /sdcard/...
     * - Selain itu dikembalikan apa adanya (tidak ter-bind di guest;
     *   pemanggil sebaiknya hanya memakai folder di tiga lokasi di atas).
     */
    fun guestPath(host: File): String {
        val canonical = try {
            host.canonicalFile
        } catch (_: Exception) {
            host.absoluteFile
        }
        relativeUnder(canonical, rootfsDir)?.let { rel ->
            return if (rel.isEmpty()) "/" else "/$rel"
        }
        relativeUnder(canonical, sharedDir)?.let { rel ->
            return if (rel.isEmpty()) "/shared" else "/shared/$rel"
        }
        @Suppress("DEPRECATION")
        val external = Environment.getExternalStorageDirectory()
        if (external != null) {
            relativeUnder(canonical, external)?.let { rel ->
                return if (rel.isEmpty()) "/sdcard" else "/sdcard/$rel"
            }
            // Alias umum storage emulated.
            val emulated = File("/storage/emulated/0")
            relativeUnder(canonical, emulated)?.let { rel ->
                return if (rel.isEmpty()) "/sdcard" else "/sdcard/$rel"
            }
        }
        return canonical.path
    }

    /** Path relatif [file] terhadap [base], atau null bila di luar [base]. */
    private fun relativeUnder(file: File, base: File): String? {
        val baseCanonical = try {
            base.canonicalFile
        } catch (_: Exception) {
            base.absoluteFile
        }
        val filePath = file.path
        val basePath = baseCanonical.path
        return when {
            filePath == basePath -> ""
            filePath.startsWith(basePath + File.separator) ->
                filePath.substring(basePath.length + 1)
                    .replace(File.separatorChar, '/')
            else -> null
        }
    }
}
