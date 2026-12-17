package app.rofscit.freebuff.files

import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Kompres/ekstrak ZIP (java.util.zip, tanpa library eksternal).
 *
 * Extract dilindungi anti zip-slip: canonical path setiap entri harus
 * berada di dalam folder tujuan; entri yang kabur (../) ditolak.
 */
object ZipOps {

    /**
     * Kompres [sources] (file/folder) menjadi [zipFile].
     * [onProgress] menerima fraksi 0f..1f berdasarkan byte terproses.
     */
    suspend fun compress(
        sources: List<File>,
        zipFile: File,
        onProgress: (Float) -> Unit,
    ) {
        withContext(Dispatchers.IO) {
            require(sources.isNotEmpty()) { "Tidak ada file untuk dikompres" }
            zipFile.parentFile?.mkdirs()
            val zipCanonical = zipFile.canonicalFile
            // Kumpulkan file yang akan masuk; zip tujuan sendiri dikecualikan
            // bila berada di dalam folder yang dikompres.
            val entries = mutableListOf<Pair<File, String>>()
            var totalBytes = 0L
            fun collect(file: File, entryName: String) {
                if (file.canonicalFile == zipCanonical) return
                if (file.isDirectory) {
                    entries.add(file to "$entryName/")
                    file.listFiles()
                        ?.sortedBy { it.name.lowercase() }
                        ?.forEach { child ->
                            collect(child, "$entryName/${child.name}")
                        }
                } else if (file.isFile) {
                    entries.add(file to entryName)
                    totalBytes += file.length()
                }
            }
            for (source in sources) {
                require(source.exists()) { "Sumber tidak ada: ${source.path}" }
                collect(source, source.name)
            }
            val total = totalBytes.coerceAtLeast(1)
            var doneBytes = 0L
            ZipOutputStream(zipFile.outputStream().buffered()).use { zip ->
                val buffer = ByteArray(64 * 1024)
                for ((file, entryName) in entries) {
                    currentCoroutineContext().ensureActive()
                    val entry = ZipEntry(entryName)
                    entry.time = file.lastModified()
                    zip.putNextEntry(entry)
                    if (file.isFile) {
                        file.inputStream().use { input ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                zip.write(buffer, 0, read)
                                doneBytes += read
                                onProgress(
                                    (doneBytes.toFloat() / total)
                                        .coerceIn(0f, 1f),
                                )
                            }
                        }
                    }
                    zip.closeEntry()
                }
            }
            onProgress(1f)
        }
    }

    /**
     * Ekstrak [zipFile] ke [dstDir] (dibuat bila belum ada).
     * Entri zip-slip (../ keluar tujuan) ditolak dengan IOException.
     * File yang sudah ada ditimpa.
     */
    suspend fun extract(
        zipFile: File,
        dstDir: File,
        onProgress: (Float) -> Unit,
    ) {
        withContext(Dispatchers.IO) {
            require(zipFile.isFile) { "File zip tidak ada: ${zipFile.path}" }
            dstDir.mkdirs()
            val dstCanonical = dstDir.canonicalFile
            ZipFile(zipFile).use { zip ->
                val entries = zip.entries().toList()
                // Batas anti zip-bomb.
                if (entries.size > 20_000) {
                    throw IOException("Zip berisi terlalu banyak entri (${entries.size})")
                }
                val declaredTotal = entries.sumOf { it.size.coerceAtLeast(0) }
                if (declaredTotal > 4L * 1024 * 1024 * 1024) {
                    throw IOException("Isi zip terlalu besar (>4 GB)")
                }
                val totalBytes = entries
                    .sumOf { entry -> entry.size.coerceAtLeast(0) }
                    .coerceAtLeast(1)
                var doneBytes = 0L
                val buffer = ByteArray(64 * 1024)
                for (entry in entries) {
                    currentCoroutineContext().ensureActive()
                    val target = File(dstCanonical, entry.name)
                    // Anti zip-slip: canonical path harus di dalam tujuan.
                    val targetCanonical = target.canonicalFile
                    if (targetCanonical.path != dstCanonical.path &&
                        !targetCanonical.path.startsWith(
                            dstCanonical.path + File.separator,
                        )
                    ) {
                        throw IOException(
                            "Entri zip berbahaya ditolak: ${entry.name}",
                        )
                    }
                    if (entry.isDirectory) {
                        targetCanonical.mkdirs()
                        continue
                    }
                    targetCanonical.parentFile?.mkdirs()
                    // Jangan tulis menembus symlink yang sudah ada.
                    if (java.nio.file.Files.isSymbolicLink(targetCanonical.toPath())) {
                        targetCanonical.delete()
                    }
                    zip.getInputStream(entry).use { input ->
                        targetCanonical.outputStream().use { output ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                doneBytes += read
                                onProgress(
                                    (doneBytes.toFloat() / totalBytes)
                                        .coerceIn(0f, 1f),
                                )
                            }
                        }
                    }
                    if (entry.time > 0) {
                        targetCanonical.setLastModified(entry.time)
                    }
                }
            }
            onProgress(1f)
        }
    }
}
