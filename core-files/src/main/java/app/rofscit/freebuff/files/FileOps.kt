package app.rofscit.freebuff.files

import android.os.Environment
import android.os.StatFs
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Satu item di file manager. */
data class FileItem(
    val file: File,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val modified: Long,
)

/**
 * Operasi file untuk file manager (gaya ZArchiver): daftar, salin,
 * pindah (cut), hapus rekursif, rename, buat folder/file.
 *
 * Copy/move folder ke dalam dirinya sendiri ditolak. Bila nama tujuan
 * sudah ada, nama baru dibuat otomatis ("nama (1)", "nama (2)", ...)
 * agar tidak menimpa file lain tanpa sengaja.
 */
object FileOps {

    /** Isi [dir]: folder dulu, lalu alfabet (tidak peka huruf besar/kecil). */
    fun list(dir: File): List<FileItem> {
        val children = dir.listFiles() ?: return emptyList()
        return children
            .map { file ->
                FileItem(
                    file = file,
                    name = file.name,
                    isDirectory = file.isDirectory,
                    size = if (file.isDirectory) 0L else file.length(),
                    modified = file.lastModified(),
                )
            }
            .sortedWith(
                compareByDescending<FileItem> { it.isDirectory }
                    .thenBy { it.name.lowercase() },
            )
    }

    /**
     * Salin [src] (file/folder) ke dalam [dstDir].
     * [onProgress] menerima fraksi 0f..1f. Return file tujuan.
     */
    suspend fun copy(
        src: File,
        dstDir: File,
        onProgress: (Float) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        require(src.exists()) { "Sumber tidak ada: ${src.path}" }
        require(dstDir.isDirectory) { "Tujuan bukan folder: ${dstDir.path}" }
        rejectIntoItself(src, dstDir)
        val dest = uniqueDestination(dstDir, src.name)
        val totalBytes = totalSize(src).coerceAtLeast(1)
        var copiedBytes = 0L
        suspend fun copyRecursive(from: File, to: File) {
            currentCoroutineContext().ensureActive()
            if (from.isDirectory && !isSymlink(from)) {
                to.mkdirs()
                from.listFiles()?.forEach { child ->
                    copyRecursive(child, File(to, child.name))
                }
            } else if (!from.isDirectory) {
                from.inputStream().use { input ->
                    to.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            copiedBytes += read
                            onProgress(
                                (copiedBytes.toFloat() / totalBytes)
                                    .coerceIn(0f, 1f),
                            )
                        }
                    }
                }
                to.setLastModified(from.lastModified())
            }
        }
        copyRecursive(src, dest)
        onProgress(1f)
        dest
    }

    /**
     * Pindah [src] ke dalam [dstDir] (cut+paste). Rename langsung bila
     * satu filesystem; selain itu salin lalu hapus sumber.
     */
    suspend fun move(
        src: File,
        dstDir: File,
        onProgress: (Float) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        require(src.exists()) { "Sumber tidak ada: ${src.path}" }
        require(dstDir.isDirectory) { "Tujuan bukan folder: ${dstDir.path}" }
        rejectIntoItself(src, dstDir)
        val dest = uniqueDestination(dstDir, src.name)
        if (src.renameTo(dest)) {
            onProgress(1f)
            return@withContext dest
        }
        // Beda filesystem / rename gagal: salin ke nama tujuan persis,
        // lalu hapus sumber. copy() membuat nama unik sendiri, jadi
        // salin manual lewat folder sementara tidak diperlukan karena
        // dest dijamin belum ada.
        val copied = copyToExact(src, dest, onProgress)
        if (!delete(src)) {
            throw IOException(
                "Sudah disalin ke ${copied.path} tetapi sumber gagal dihapus",
            )
        }
        copied
    }

    /** Hapus file/folder secara rekursif. True bila benar-benar hilang. */
    fun delete(file: File): Boolean {
        // Symlink dihapus sebagai symlink, targetnya tidak disentuh.
        if (isSymlink(file)) return file.delete()
        if (!file.exists()) return true
        if (file.isDirectory) {
            file.listFiles()?.forEach { child -> delete(child) }
        }
        return file.delete() || !file.exists()
    }

    /** Rename [file] menjadi [newName] di folder yang sama, null bila gagal. */
    fun rename(file: File, newName: String): File? {
        val trimmed = newName.trim()
        if (trimmed.isEmpty() || trimmed.contains('/') ||
            trimmed.contains('\\') || trimmed == "." || trimmed == ".."
        ) {
            return null
        }
        val parent = file.parentFile ?: return null
        val dest = File(parent, trimmed)
        if (dest.exists()) return null
        return if (file.renameTo(dest)) dest else null
    }

    /** Buat folder [name] di [parent]; return foldernya atau null bila gagal. */
    fun createFolder(parent: File, name: String): File? {
        val trimmed = validName(name) ?: return null
        val dir = File(parent, trimmed)
        if (dir.exists()) return if (dir.isDirectory) dir else null
        return if (dir.mkdirs()) dir else null
    }

    /** Buat file kosong [name] di [parent]; return filenya atau null bila gagal. */
    fun createFile(parent: File, name: String): File? {
        val trimmed = validName(name) ?: return null
        val file = File(parent, trimmed)
        if (file.exists()) return if (file.isFile) file else null
        return try {
            if (file.createNewFile()) file else null
        } catch (_: IOException) {
            null
        }
    }

    /** Ruang bebas storage eksternal dalam byte. */
    fun freeSpace(): Long {
        @Suppress("DEPRECATION")
        val external = Environment.getExternalStorageDirectory()
            ?: return 0L
        return try {
            StatFs(external.path).availableBytes
        } catch (_: Exception) {
            external.usableSpace
        }
    }

    // ------------------------------------------------------------------

    private fun isSymlink(file: File): Boolean = try {
        OsConstants.S_ISLNK(Os.lstat(file.path).st_mode)
    } catch (_: Exception) {
        false
    }

    private fun validName(name: String): String? {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed.contains('/') ||
            trimmed.contains('\\') || trimmed == "." || trimmed == ".."
        ) return null
        return trimmed
    }

    private suspend fun copyToExact(
        src: File,
        dest: File,
        onProgress: (Float) -> Unit,
    ): File {
        val totalBytes = totalSize(src).coerceAtLeast(1)
        var copiedBytes = 0L
        suspend fun copyRecursive(from: File, to: File) {
            currentCoroutineContext().ensureActive()
            if (from.isDirectory) {
                to.mkdirs()
                from.listFiles()?.forEach { child ->
                    copyRecursive(child, File(to, child.name))
                }
            } else {
                from.inputStream().use { input ->
                    to.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            copiedBytes += read
                            onProgress(
                                (copiedBytes.toFloat() / totalBytes)
                                    .coerceIn(0f, 1f),
                            )
                        }
                    }
                }
                to.setLastModified(from.lastModified())
            }
        }
        copyRecursive(src, dest)
        onProgress(1f)
        return dest
    }

    private fun rejectIntoItself(src: File, dstDir: File) {
        if (!src.isDirectory) return
        val srcCanonical = src.canonicalFile
        val dstCanonical = dstDir.canonicalFile
        require(
            dstCanonical.path != srcCanonical.path &&
                !dstCanonical.path.startsWith(srcCanonical.path + File.separator),
        ) { "Tidak bisa menyalin/memindah folder ke dalam dirinya sendiri" }
    }

    /** Nama tujuan yang belum dipakai: "nama", "nama (1)", "nama (2)", ... */
    private fun uniqueDestination(dstDir: File, name: String): File {
        val direct = File(dstDir, name)
        if (!direct.exists() && !isSymlink(direct)) return direct
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val extension = if (dot > 0) name.substring(dot) else ""
        var counter = 1
        while (true) {
            val candidate = File(dstDir, "$base ($counter)$extension")
            if (!candidate.exists() && !isSymlink(candidate)) return candidate
            counter++
        }
    }

    private fun totalSize(file: File, seen: MutableSet<String> = mutableSetOf()): Long {
        if (isSymlink(file) || !file.isDirectory) return file.length()
        if (!seen.add(file.canonicalPath)) return 0L // siklus symlink
        var total = 0L
        file.listFiles()?.forEach { child -> total += totalSize(child, seen) }
        return total
    }
}
