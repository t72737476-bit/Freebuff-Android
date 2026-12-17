package app.rofscit.freebuff.engine

import android.content.Context
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Backup/restore isi penting engine sebagai satu file zip.
 *
 * Isi backup (streaming, tidak pernah memuat file utuh ke memori,
 * jadi tidak OOM walau folder sesi besar):
 * - `manicode/…` — seluruh rootfs/root/.config/manicode (login,
 *   config, dan file sesi Freebuff), kecuali subfolder cache/tmp.
 * - `app/shared_prefs/…` — konfigurasi app (preferensi UI).
 * - `backup-manifest.json` — metadata format (versi, waktu buat,
 *   nama paket); tidak memuat kredensial.
 *
 * Rootfs penuh (Ubuntu + Node + paket, bisa bergiga-giga) SENGAJA
 * tidak dibackup: install ulang mengunduhnya lagi, sedangkan yang
 * tidak bisa diunduh ulang adalah login/sesi/config di atas.
 *
 * PERINGATAN: zip backup memuat kredensial login Freebuff
 * (manicode/credentials.json). Perlakukan file backup seperti
 * kata sandi: jangan dibagikan. Isi kredensial tidak pernah
 * di-log di sini.
 *
 * Export menulis ke
 * `/storage/emulated/0/FreebuffBackup/freebuff-backup-<timestamp>.zip`
 * (butuh izin akses storage yang sudah diminta onboarding).
 * Ukuran hasil adalah `file.length()` dari [File] yang
 * dikembalikan [exportBackup] — UI menampilkannya ke user.
 *
 * Import mengekstrak dengan perlindungan zip-slip (entry di luar
 * prefix yang diizinkan / menembus folder tujuan ditolak), batas
 * total ukuran hasil ekstrak, dan staging folder sementara:
 * file tujuan hanya ditimpa sesudah seluruh zip terbukti aman
 * terekstrak. Sesudah import, app sebaiknya di-restart agar
 * SharedPreferences dan sesi membaca data hasil restore.
 */
object EngineBackup {

    /** Folder tujuan export di storage bersama. */
    const val BACKUP_DIR_HOST: String = "/storage/emulated/0/FreebuffBackup"

    private const val MANIFEST_ENTRY = "backup-manifest.json"
    private const val MANICODE_PREFIX = "manicode/"
    private const val SHARED_PREFS_PREFIX = "app/shared_prefs/"
    private const val BACKUP_FORMAT_VERSION = 1
    private const val BUFFER_SIZE = 64 * 1024
    private const val MAX_ENTRIES = 100_000

    /** Batas total byte hasil ekstrak import (anti zip-bomb). */
    private const val MAX_EXTRACTED_BYTES = 2L * 1024 * 1024 * 1024

    private val SKIP_DIR_NAMES = setOf("cache", ".cache", "tmp", "temp")

    /**
     * Buat zip backup dan kembalikan filenya. Gagal (folder tujuan
     * tidak bisa ditulis, manicode belum ada, IO error) dilaporkan
     * sebagai Result.failure, bukan exception ke pemanggil.
     */
    suspend fun exportBackup(context: Context): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val appContext = context.applicationContext
                val paths = EnginePaths(appContext)
                val backupDir = File(BACKUP_DIR_HOST)
                if (!backupDir.isDirectory && !backupDir.mkdirs()) {
                    throw IOException(
                        "Folder backup tidak bisa dibuat: $BACKUP_DIR_HOST",
                    )
                }
                val timestamp = SimpleDateFormat(
                    "yyyyMMdd-HHmmss",
                    Locale.US,
                ).format(Date())
                val output = File(
                    backupDir,
                    "freebuff-backup-$timestamp.zip",
                )
                val sharedPrefsDir = File(
                    appContext.filesDir.parentFile,
                    "shared_prefs",
                )
                ZipOutputStream(
                    BufferedOutputStream(FileOutputStream(output)),
                ).use { zip ->
                    zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
                    zip.write(
                        manifestJson(appContext.packageName)
                            .toByteArray(Charsets.UTF_8),
                    )
                    zip.closeEntry()
                    if (paths.manicodeDir.isDirectory) {
                        zipDirectory(zip, paths.manicodeDir, MANICODE_PREFIX)
                    }
                    if (sharedPrefsDir.isDirectory) {
                        zipDirectory(
                            zip,
                            sharedPrefsDir,
                            SHARED_PREFS_PREFIX,
                        )
                    }
                }
                output
            }
        }

    /**
     * Restore zip backup [file] ke lokasi semula (manicode +
     * shared_prefs). Entry tak dikenal diabaikan; entry yang
     * mencoba keluar dari folder tujuan (zip-slip) membuat
     * seluruh import gagal tanpa menimpa data yang ada.
     */
    suspend fun importBackup(context: Context, file: File): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!file.isFile) {
                    throw IOException("File backup tidak ditemukan: ${file.name}")
                }
                val appContext = context.applicationContext
                val paths = EnginePaths(appContext)
                val sharedPrefsDir = File(
                    appContext.filesDir.parentFile,
                    "shared_prefs",
                )
                // Staging di filesDir: tujuan asli hanya ditimpa
                // sesudah zip utuh terekstrak dengan aman.
                val staging = File(
                    appContext.filesDir,
                    "backup-import-staging",
                )
                staging.deleteRecursively()
                if (!staging.mkdirs()) {
                    throw IOException("Folder staging import tidak bisa dibuat")
                }
                try {
                    extractZipSafely(file, staging)
                    val stagedManicode = File(staging, "manicode")
                    if (stagedManicode.isDirectory) {
                        paths.manicodeDir.mkdirs()
                        copyTree(stagedManicode, paths.manicodeDir)
                    }
                    val stagedPrefs = File(staging, "app/shared_prefs")
                    if (stagedPrefs.isDirectory) {
                        sharedPrefsDir.mkdirs()
                        copyTree(stagedPrefs, sharedPrefsDir)
                    }
                } finally {
                    staging.deleteRecursively()
                }
                Unit
            }
        }

    // ------------------------------------------------------------------

    private fun manifestJson(packageName: String): String {
        val createdAt = SimpleDateFormat(
            "yyyy-MM-dd'T'HH:mm:ssZ",
            Locale.US,
        ).format(Date())
        return "{" +
            "\"format\":\"freebuff-backup\"," +
            "\"version\":$BACKUP_FORMAT_VERSION," +
            "\"createdAt\":\"$createdAt\"," +
            "\"package\":\"$packageName\"," +
            "\"contents\":[\"manicode\",\"app/shared_prefs\"]" +
            "}"
    }

    /** Tulis isi [dir] ke zip secara streaming di bawah [prefix]. */
    private fun zipDirectory(zip: ZipOutputStream, dir: File, prefix: String) {
        val buffer = ByteArray(BUFFER_SIZE)
        fun walk(current: File, entryPrefix: String) {
            val children = current.listFiles()?.sortedBy { it.name }
                ?: return
            for (child in children) {
                if (child.isDirectory) {
                    if (child.name.lowercase() in SKIP_DIR_NAMES) continue
                    walk(child, entryPrefix + child.name + "/")
                } else if (child.isFile) {
                    zip.putNextEntry(ZipEntry(entryPrefix + child.name))
                    BufferedInputStream(FileInputStream(child)).use { input ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            zip.write(buffer, 0, read)
                        }
                    }
                    zip.closeEntry()
                }
            }
        }
        walk(dir, prefix)
    }

    /**
     * Ekstrak zip ke [staging] dengan penjagaan:
     * - hanya prefix manicode/, app/shared_prefs/, dan manifest;
     * - path entry dinormalisasi dan wajib tetap di dalam staging
     *   (anti zip-slip: "../", path absolut, backslash);
     * - jumlah entry dan total byte hasil ekstrak dibatasi.
     */
    private fun extractZipSafely(zipFile: File, staging: File) {
        val stagingCanonical = staging.canonicalFile
        val buffer = ByteArray(BUFFER_SIZE)
        var entryCount = 0
        var totalBytes = 0L
        ZipInputStream(
            BufferedInputStream(FileInputStream(zipFile)),
        ).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entryCount++
                if (entryCount > MAX_ENTRIES) {
                    throw IOException("Backup berisi terlalu banyak file")
                }
                val name = entry.name.replace('\\', '/')
                val allowed = name == MANIFEST_ENTRY ||
                    name.startsWith(MANICODE_PREFIX) ||
                    name.startsWith(SHARED_PREFS_PREFIX)
                if (!allowed || entry.isDirectory) {
                    zip.closeEntry()
                    continue
                }
                // Tolak segmen traversal secara eksplisit, lalu
                // buktikan lagi lewat path kanonis tujuan.
                val segments = name.split('/')
                    .filter { it.isNotEmpty() && it != "." }
                if (segments.any { it == ".." } || name.startsWith("/")) {
                    throw IOException("Entry backup tidak aman: $name")
                }
                val target = File(stagingCanonical, segments.joinToString("/"))
                val targetCanonical = target.canonicalFile
                if (!targetCanonical.path.startsWith(
                        stagingCanonical.path + File.separator,
                    )
                ) {
                    throw IOException("Entry backup keluar folder tujuan: $name")
                }
                targetCanonical.parentFile?.mkdirs()
                BufferedOutputStream(FileOutputStream(targetCanonical))
                    .use { output ->
                        while (true) {
                            val read = zip.read(buffer)
                            if (read <= 0) break
                            totalBytes += read
                            if (totalBytes > MAX_EXTRACTED_BYTES) {
                                throw IOException(
                                    "Hasil ekstrak backup melebihi batas aman",
                                )
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                zip.closeEntry()
            }
        }
    }

    /** Salin pohon file [from] ke [to] secara streaming (timpa). */
    private fun copyTree(from: File, to: File) {
        val buffer = ByteArray(BUFFER_SIZE)
        val children = from.listFiles() ?: return
        for (child in children) {
            val target = File(to, child.name)
            if (child.isDirectory) {
                target.mkdirs()
                copyTree(child, target)
            } else if (child.isFile) {
                BufferedInputStream(FileInputStream(child)).use { input ->
                    BufferedOutputStream(FileOutputStream(target))
                        .use { output ->
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                output.write(buffer, 0, read)
                            }
                        }
                }
            }
        }
    }
}
