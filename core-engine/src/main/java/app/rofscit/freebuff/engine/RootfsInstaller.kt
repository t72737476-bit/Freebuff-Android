package app.rofscit.freebuff.engine

import android.content.Context
import android.system.Os
import android.system.OsConstants
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Install pertama: unduh ubuntu-base 24.04 arm64, verifikasi SHA-256
 * terhadap SHA256SUMS resmi dari folder rilis yang sama (hash TIDAK
 * di-hardcode), extract aman anti path-traversal, lalu jalankan script
 * setup tier + NodeSource + Freebuff di dalam proot.
 *
 * Resume sederhana: bila rootfs sudah terekstrak (marker extracted),
 * unduh/extract dilewati; script setup idempotent sehingga aman diulang.
 *
 * Belum terverifikasi di device.
 */
class RootfsInstaller(
    context: Context,
    private val paths: EnginePaths,
) {
    private val appContext: Context = context.applicationContext
    private val proot = ProotRuntime(appContext, paths)

    suspend fun install(
        tier: PackageTier,
        onProgress: (InstallProgress) -> Unit,
    ) {
        if (!installInProgress.compareAndSet(false, true)) {
            throw IOException("Install lain sedang berjalan.")
        }
        try {
            EngineService.start(appContext)
            installInternal(tier, onProgress)
        } finally {
            EngineService.stop(appContext)
            installInProgress.set(false)
        }
    }

    private suspend fun installInternal(
        tier: PackageTier,
        onProgress: (InstallProgress) -> Unit,
    ) {
        withContext(Dispatchers.IO) {
            paths.ensureBaseDirs()
            try {
                if (paths.extractedMarkerFile.isFile &&
                    File(paths.rootfsDir, "usr/bin").isDirectory
                ) {
                    onProgress(
                        InstallProgress(
                            "Rootfs sudah ada, melewati unduh",
                            0.35f,
                            null,
                        ),
                    )
                } else {
                    val tarball = downloadRootfs(onProgress)
                    verifyChecksum(tarball, onProgress)
                    extractRootfs(tarball, onProgress)
                    paths.extractedMarkerFile.writeText("extracted\n")
                }
                prepareRootfs(onProgress)
                runSetup(tier, onProgress)
                paths.installMarkerFile.writeText(
                    "tier=${tier.name}\ninstalledAt=${System.currentTimeMillis()}\n",
                )
                onProgress(InstallProgress("Selesai", 1f, null))
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                throw IOException(
                    "Install gagal: ${e.message ?: e.javaClass.simpleName}",
                    e,
                )
            }
        }
    }

    // ------------------------------------------------------------------
    // Unduh + verifikasi
    // ------------------------------------------------------------------

    private suspend fun downloadRootfs(
        onProgress: (InstallProgress) -> Unit,
    ): File {
        val dest = File(paths.downloadDir, ROOTFS_FILE_NAME)
        if (dest.isFile && dest.length() > 0) {
            onProgress(
                InstallProgress("Tarball sudah terunduh", 0.15f, dest.name),
            )
            return dest
        }
        onProgress(InstallProgress("Mengunduh Ubuntu 24.04", 0f, ROOTFS_URL))
        val part = File(paths.downloadDir, "$ROOTFS_FILE_NAME.part")
        val connection = openConnection(ROOTFS_URL)
        try {
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                FileOutputStream(part).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var lastReport = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        if (done - lastReport > 512 * 1024) {
                            lastReport = done
                            val fraction = if (total > 0) {
                                (done.toFloat() / total) * 0.15f
                            } else {
                                null
                            }
                            onProgress(
                                InstallProgress(
                                    "Mengunduh Ubuntu 24.04",
                                    fraction,
                                    "${done / (1024 * 1024)} MB" +
                                        if (total > 0) {
                                            " / ${total / (1024 * 1024)} MB"
                                        } else {
                                            ""
                                        },
                                ),
                            )
                        }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
        if (!part.renameTo(dest)) {
            part.copyTo(dest, overwrite = true)
            part.delete()
        }
        return dest
    }

    /**
     * Ambil SHA256SUMS resmi dari folder rilis yang sama dan cocokkan hash
     * tarball. Bila tidak cocok, tarball dihapus dan install dibatalkan.
     */
    private fun verifyChecksum(
        tarball: File,
        onProgress: (InstallProgress) -> Unit,
    ) {
        onProgress(
            InstallProgress("Memverifikasi checksum", 0.17f, SHA256SUMS_URL),
        )
        val sumsText = openConnection(SHA256SUMS_URL).let { conn ->
            try {
                conn.inputStream.bufferedReader().use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }
        val expected = sumsText.lineSequence()
            .map { it.trim() }
            .firstOrNull { line ->
                line.endsWith(ROOTFS_FILE_NAME) ||
                    line.endsWith("*$ROOTFS_FILE_NAME")
            }
            ?.split(Regex("\\s+"))
            ?.firstOrNull()
            ?.lowercase()
            ?: throw IOException(
                "SHA256SUMS resmi tidak memuat entri $ROOTFS_FILE_NAME",
            )
        if (!expected.matches(Regex("[0-9a-f]{64}"))) {
            throw IOException("Format hash di SHA256SUMS tidak valid")
        }
        val actual = sha256Hex(tarball)
        if (actual != expected) {
            tarball.delete()
            throw IOException(
                "Checksum rootfs tidak cocok (unduhan rusak/berubah). " +
                    "Tarball dihapus; coba install lagi.",
            )
        }
        onProgress(
            InstallProgress("Checksum cocok", 0.2f, "SHA-256 terverifikasi"),
        )
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun openConnection(url: String): HttpURLConnection {
        var current = url
        repeat(5) {
            val conn = URL(current).openConnection() as HttpURLConnection
            conn.connectTimeout = 30_000
            conn.readTimeout = 60_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "Freebuff-Android")
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                    ?: throw IOException("Redirect tanpa Location dari $current")
                conn.disconnect()
                val next = URL(URL(current), location)
                if (next.protocol != "https") {
                    throw IOException("Redirect ke non-HTTPS ditolak: $next")
                }
                current = next.toString()
                return@repeat
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IOException("HTTP $code saat mengunduh $current")
            }
            return conn
        }
        throw IOException("Terlalu banyak redirect saat mengunduh $url")
    }

    // ------------------------------------------------------------------
    // Extract tar.gz aman
    // ------------------------------------------------------------------

    private suspend fun extractRootfs(
        tarball: File,
        onProgress: (InstallProgress) -> Unit,
    ) {
        onProgress(InstallProgress("Mengekstrak rootfs", 0.2f, null))
        paths.rootfsDir.mkdirs()
        val rootCanonical = paths.rootfsDir.canonicalFile
        val totalBytes = tarball.length().coerceAtLeast(1)
        var lastReport = 0L
        CountingInputStream(BufferedInputStream(FileInputStream(tarball)))
            .use { counting ->
                GZIPInputStream(counting).use { gzip ->
                    TarReader(gzip).use { tar ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val entry = tar.nextEntry() ?: break
                            extractEntry(tar, entry, rootCanonical)
                            if (counting.count - lastReport > 1024 * 1024) {
                                lastReport = counting.count
                                val f = 0.2f +
                                    (counting.count.toFloat() / totalBytes) *
                                    0.15f
                                onProgress(
                                    InstallProgress(
                                        "Mengekstrak rootfs",
                                        f.coerceAtMost(0.35f),
                                        entry.name,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        onProgress(InstallProgress("Rootfs terekstrak", 0.35f, null))
    }

    /**
     * Tulis satu entri tar ke rootfs dengan perlindungan path-traversal:
     * - nama entri dinormalisasi; entri yang kabur keluar rootfs ditolak,
     * - canonical path target harus di dalam rootfs (menangkap symlink
     *   perantara yang menunjuk keluar),
     * - symlink absolut guest (/usr/...) ditulis ulang menjadi relatif
     *   yang setara di dalam rootfs, symlink yang kabur keluar ditolak.
     */
    private fun extractEntry(
        tar: TarReader,
        entry: TarEntry,
        rootCanonical: File,
    ) {
        val guestPath = normalizeGuestPath(entry.name) ?: run {
            tar.skipEntryData()
            return
        }
        if (guestPath.isEmpty()) {
            tar.skipEntryData()
            return
        }
        val target = File(rootCanonical, guestPath)
        // Canonical check: menangkap ".." maupun symlink perantara keluar.
        val parentCanonical = target.parentFile?.let { parent ->
            ensureParentDirs(parent, rootCanonical)
            try {
                parent.canonicalFile
            } catch (_: Exception) {
                null
            }
        }
        if (parentCanonical == null ||
            !isInside(parentCanonical, rootCanonical)
        ) {
            tar.skipEntryData()
            return
        }
        when (entry.type) {
            TarEntry.TYPE_DIRECTORY -> {
                if (target.exists() && !target.isDirectory) target.delete()
                target.mkdirs()
                applyMode(target, entry.mode)
                tar.skipEntryData()
            }
            TarEntry.TYPE_SYMLINK -> {
                tar.skipEntryData()
                val linkTarget = entry.linkName ?: return
                val safeTarget = safeSymlinkTarget(guestPath, linkTarget)
                    ?: return // symlink kabur keluar rootfs: tolak
                if (target.exists() || isSymlink(target)) {
                    deleteRecursivelyQuiet(target)
                }
                try {
                    Os.symlink(safeTarget, target.path)
                } catch (_: Exception) {
                    // Filesystem tidak mendukung symlink: lewati entri ini.
                }
            }
            TarEntry.TYPE_HARDLINK -> {
                tar.skipEntryData()
                val linkGuest = entry.linkName
                    ?.let { normalizeGuestPath(it) } ?: return
                val source = File(rootCanonical, linkGuest)
                if (!source.isFile || !isInside(source.canonicalFile, rootCanonical)) {
                    return
                }
                if (target.exists() || isSymlink(target)) {
                    deleteRecursivelyQuiet(target)
                }
                try {
                    Os.link(source.path, target.path)
                } catch (_: Exception) {
                    source.copyTo(target, overwrite = true)
                    applyMode(target, entry.mode)
                }
            }
            TarEntry.TYPE_FILE -> {
                if (target.isDirectory) deleteRecursivelyQuiet(target)
                if (isSymlink(target)) target.delete()
                FileOutputStream(target).use { output ->
                    tar.copyEntryDataTo(output)
                }
                applyMode(target, entry.mode)
                if (entry.modTime > 0) {
                    target.setLastModified(entry.modTime * 1000)
                }
            }
            else -> {
                // char/block device, fifo, dll: dilewati; /dev di-bind proot.
                tar.skipEntryData()
            }
        }
    }

    private fun ensureParentDirs(parent: File, rootCanonical: File) {
        // Buat direktori induk bertahap, berhenti bila ada komponen yang
        // berupa symlink (canonical check sesudahnya yang memutuskan).
        val parentCanonical = try {
            parent.canonicalFile
        } catch (_: Exception) {
            return
        }
        if (!isInside(parentCanonical, rootCanonical)) return
        val rel = parentCanonical.path.removePrefix(rootCanonical.path)
        var current = rootCanonical
        for (part in rel.split(File.separatorChar).filter { it.isNotEmpty() }) {
            if (part == "..") return
            current = File(current, part)
            if (isSymlink(current)) return
            if (current.exists() && !current.isDirectory) current.delete()
            if (!current.exists()) current.mkdir()
        }
    }

    private fun isInside(file: File, root: File): Boolean =
        file.path == root.path ||
            file.path.startsWith(root.path + File.separator)

    private fun isSymlink(file: File): Boolean = try {
        val stat = Os.lstat(file.path)
        stat.st_mode and OsConstants.S_IFMT == OsConstants.S_IFLNK
    } catch (_: Exception) {
        false
    }

    private fun deleteRecursivelyQuiet(file: File) {
        if (file.isDirectory && !isSymlink(file)) {
            file.listFiles()?.forEach { deleteRecursivelyQuiet(it) }
        }
        file.delete()
    }

    private fun applyMode(file: File, mode: Int) {
        if (mode == 0) return
        // File sensitif tidak boleh world-readable di guest.
        if (file.name == "shadow" || file.name == "gshadow") {
            try { Os.chmod(file.path, 0b110_000_000) } catch (_: Exception) {}
            return
        }
        // Pertahankan sticky bit direktori (mis. /tmp) via chmod langsung.
        try {
            Os.chmod(file.path, mode and 0b111_111_111_111)
        } catch (_: Exception) {
            file.setReadable(mode and 0b100_000_000 != 0, false)
            file.setWritable(mode and 0b010_000_000 != 0, true)
            file.setExecutable(mode and 0b001_001_001 != 0, false)
        }
    }

    /** Tulis file di rootfs tanpa mengikuti symlink yang ditanam guest. */
    private fun safeWrite(dest: File, text: String) {
        if (isSymlink(dest)) dest.delete()
        dest.parentFile?.mkdirs()
        val rootCanonical = paths.rootfsDir.canonicalPath
        val parentCanonical = dest.parentFile?.canonicalPath ?: rootCanonical
        if (!parentCanonical.startsWith(rootCanonical)) {
            throw IOException("Path persiapan kabur dari rootfs: ${dest.path}")
        }
        dest.writeText(text)
    }

    /**
     * Normalisasi nama entri tar menjadi path relatif di dalam rootfs,
     * atau null bila entri mencoba kabur (../ melewati root).
     */
    private fun normalizeGuestPath(name: String): String? {
        val parts = mutableListOf<String>()
        for (part in name.replace('\\', '/').split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> {
                    if (parts.isEmpty()) return null
                    parts.removeAt(parts.lastIndex)
                }
                else -> parts.add(part)
            }
        }
        return parts.joinToString("/")
    }

    /**
     * Target symlink yang aman ditulis di host:
     * - target absolut guest (/a/b) ditulis ulang relatif terhadap folder
     *   symlink, sehingga di host tetap di dalam rootfs dan di guest
     *   menunjuk tempat yang sama;
     * - target relatif diterima hanya bila hasil resolusinya tetap di
     *   dalam rootfs; selain itu null (ditolak).
     */
    private fun safeSymlinkTarget(
        guestPathOfLink: String,
        linkTarget: String,
    ): String? {
        val parentParts = guestPathOfLink.split('/')
            .dropLast(1)
            .filter { it.isNotEmpty() }
        return if (linkTarget.startsWith("/")) {
            val targetParts = normalizeGuestPath(linkTarget)
                ?.split('/')
                ?.filter { it.isNotEmpty() }
                ?: return null
            // Path relatif dari folder symlink ke target guest.
            var common = 0
            while (common < parentParts.size &&
                common < targetParts.size &&
                parentParts[common] == targetParts[common]
            ) {
                common++
            }
            val ups = List(parentParts.size - common) { ".." }
            val rest = targetParts.drop(common)
            (ups + rest).joinToString("/").ifEmpty { "." }
        } else {
            // Resolusi relatif terhadap folder symlink harus tetap di rootfs.
            val resolved = normalizeGuestPath(
                (parentParts + linkTarget.split('/')).joinToString("/"),
            ) ?: return null
            if (resolved.isEmpty() && linkTarget.contains("..")) {
                // Menunjuk tepat ke root guest: aman sebagai path relatif.
                return linkTarget
            }
            linkTarget
        }
    }

    // ------------------------------------------------------------------
    // Persiapan rootfs + setup via proot
    // ------------------------------------------------------------------

    private fun prepareRootfs(onProgress: (InstallProgress) -> Unit) {
        onProgress(InstallProgress("Menyiapkan rootfs", 0.37f, null))
        val rootfs = paths.rootfsDir
        File(rootfs, "root").mkdirs()
        File(rootfs, "tmp").mkdirs()
        File(rootfs, "tmp").setWritable(true, false)
        File(rootfs, "tmp").setExecutable(true, false)
        paths.sharedDir.mkdirs()
        paths.tmpDir.mkdirs()

        // DNS: tidak ada resolver Android di dalam proot.
        File(rootfs, "etc").mkdirs()
        safeWrite(File(rootfs, "etc/resolv.conf"), 
            "nameserver 8.8.8.8\nnameserver 1.1.1.1\n",
        )
        File(rootfs, "etc/hosts").apply {
            if (!exists() || isSymlink(this)) {
                safeWrite(this, "127.0.0.1 localhost\n::1 localhost\n")
            }
        }

        // Apt sources Ubuntu 24.04 (noble) untuk arm64: ports.ubuntu.com.
        val sourcesDir = File(rootfs, "etc/apt/sources.list.d")
        sourcesDir.mkdirs()
        safeWrite(File(sourcesDir, "ubuntu.sources"), 
            """
            Types: deb
            URIs: http://ports.ubuntu.com/ubuntu-ports
            Suites: noble noble-updates noble-security
            Components: main restricted universe multiverse
            Signed-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg
            """.trimIndent() + "\n",
        )
        // Hindari duplikat dari sources.list bawaan base image.
        safeWrite(File(rootfs, "etc/apt/sources.list"), 
            "# Sumber apt ada di sources.list.d/ubuntu.sources\n",
        )
        // apt di proot: sandbox user _apt tidak bisa setuid; pakai root.
        val aptConfDir = File(rootfs, "etc/apt/apt.conf.d")
        aptConfDir.mkdirs()
        safeWrite(File(aptConfDir, "99freebuff"), 
            "APT::Sandbox::User \"root\";\nAcquire::Retries \"3\";\n",
        )
        // Hemat storage: jangan pasang man/doc (selain copyright).
        val dpkgConfDir = File(rootfs, "etc/dpkg/dpkg.cfg.d")
        dpkgConfDir.mkdirs()
        safeWrite(File(dpkgConfDir, "99freebuff"), 
            "path-exclude=/usr/share/man/*\n" +
                "path-exclude=/usr/share/doc/*\n" +
                "path-include=/usr/share/doc/*/copyright\n",
        )

        // Shim xdg-open: menulis URL login ke /shared/login-url.txt.
        val binDir = File(rootfs, "usr/local/bin")
        binDir.mkdirs()
        copyAsset("scripts/xdg-open", File(binDir, "xdg-open"))
        File(binDir, "xdg-open").setExecutable(true, false)

        // Script setup ke /root/.freebuff-setup di guest.
        val setupDir = File(rootfs, "root/.freebuff-setup")
        setupDir.mkdirs()
        for (name in SCRIPT_NAMES) {
            val dest = File(setupDir, name)
            copyAsset("scripts/$name", dest)
            dest.setExecutable(true, false)
        }
    }

    private suspend fun runSetup(
        tier: PackageTier,
        onProgress: (InstallProgress) -> Unit,
    ) {
        onProgress(
            InstallProgress(
                "Memasang paket ${tier.label} + Node + Freebuff",
                null,
                "Tahap ini bisa beberapa menit; jangan tutup aplikasi.",
            ),
        )
        val command = proot.command(
            listOf(
                "/bin/bash",
                "/root/.freebuff-setup/bootstrap.sh",
                tier.name.lowercase(),
            ),
            guestCwd = "/root",
        )
        val process = ProcessBuilder(command)
            .redirectErrorStream(true)
            .apply {
                environment().clear()
                for (entry in proot.env()) {
                    val idx = entry.indexOf('=')
                    if (idx > 0) {
                        environment()[entry.substring(0, idx)] =
                            entry.substring(idx + 1)
                    }
                }
            }
            .start()
        val lastLines = ArrayDeque<String>()
        val job = currentCoroutineContext()[kotlinx.coroutines.Job]
        try {
            process.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (job?.isActive == false) {
                        process.destroyForcibly()
                        break
                    }
                    val trimmed = line.trim()
                    if (trimmed.isEmpty()) continue
                    lastLines.addLast(trimmed)
                    while (lastLines.size > 20) lastLines.removeFirst()
                    onProgress(
                        InstallProgress(
                            "Memasang paket ${tier.label} + Node + Freebuff",
                            null,
                            trimmed,
                        ),
                    )
                }
            }
        } finally {
            // Bila coroutine dibatalkan, proses setup ikut dihentikan.
            try {
                currentCoroutineContext().ensureActive()
            } catch (e: kotlinx.coroutines.CancellationException) {
                process.destroyForcibly()
                throw e
            }
        }
        val exitCode = process.waitFor()
        if (exitCode != 0) {
            throw IOException(
                "Script setup gagal (exit $exitCode). Baris terakhir:\n" +
                    lastLines.joinToString("\n"),
            )
        }
        onProgress(InstallProgress("Paket terpasang", 0.98f, null))
    }

    private fun copyAsset(assetPath: String, dest: File) {
        if (isSymlink(dest)) dest.delete()
        dest.parentFile?.mkdirs()
        appContext.assets.open(assetPath).use { input ->
            FileOutputStream(dest).use { output -> input.copyTo(output) }
        }
    }

    private class CountingInputStream(
        private val delegate: InputStream,
    ) : InputStream() {
        var count: Long = 0
            private set

        override fun read(): Int {
            val value = delegate.read()
            if (value >= 0) count++
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val read = delegate.read(buffer, offset, length)
            if (read > 0) count += read
            return read
        }

        override fun close() = delegate.close()
    }

    companion object {
        private val installInProgress =
            java.util.concurrent.atomic.AtomicBoolean(false)
        const val ROOTFS_FILE_NAME = "ubuntu-base-24.04.5-base-arm64.tar.gz"
        const val ROOTFS_BASE_URL =
            "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04.5/release/"
        const val ROOTFS_URL = ROOTFS_BASE_URL + ROOTFS_FILE_NAME
        const val SHA256SUMS_URL = ROOTFS_BASE_URL + "SHA256SUMS"

        private val SCRIPT_NAMES = listOf(
            "bootstrap.sh",
            "setup-lite.sh",
            "setup-recommended.sh",
            "setup-max.sh",
            "install-freebuff.sh",
        )
    }
}

/** Satu entri tar. */
private class TarEntry(
    val name: String,
    val mode: Int,
    val size: Long,
    val modTime: Long,
    val type: Char,
    val linkName: String?,
) {
    companion object {
        const val TYPE_FILE = '0'
        const val TYPE_HARDLINK = '1'
        const val TYPE_SYMLINK = '2'
        const val TYPE_DIRECTORY = '5'
    }
}

/**
 * Pembaca tar minimal (ustar + GNU longname/longlink + pax path/linkpath),
 * cukup untuk ubuntu-base. Tanpa library eksternal.
 */
private class TarReader(private val input: InputStream) : java.io.Closeable {

    private var remainingInEntry: Long = 0
    private var entrySize: Long = 0
    private var entryActive: Boolean = false
    private var pendingLongName: String? = null
    private var pendingLongLink: String? = null
    private var pendingPaxPath: String? = null
    private var pendingPaxLink: String? = null

    fun nextEntry(): TarEntry? {
        skipEntryData()
        while (true) {
            val header = ByteArray(512)
            if (!readFully(header)) return null
            if (header.all { it == 0.toByte() }) {
                // Blok nol: akhir arsip (atau padding).
                val next = ByteArray(512)
                if (!readFully(next) || next.all { it == 0.toByte() }) {
                    return null
                }
                // Bukan akhir sungguhan; perlakukan blok kedua sebagai header.
                System.arraycopy(next, 0, header, 0, 512)
            }
            val name = readString(header, 0, 100)
            val mode = readOctal(header, 100, 8)
            val size = readSize(header, 124, 12)
            val modTime = readOctalLong(header, 136, 12)
            val type = header[156].toInt().toChar()
            val linkName = readString(header, 157, 100)
            val prefix = readString(header, 345, 155)
            remainingInEntry = size
            entrySize = size
            entryActive = true
            when (type) {
                'L' -> { // GNU longname
                    pendingLongName = readEntryDataAsString()
                    continue
                }
                'K' -> { // GNU longlink
                    pendingLongLink = readEntryDataAsString()
                    continue
                }
                'x', 'g' -> { // pax extended/global header
                    parsePax(readEntryDataAsString())
                    continue
                }
            }
            val fullName = pendingPaxPath ?: pendingLongName
                ?: if (prefix.isNotEmpty()) "$prefix/$name" else name
            val fullLink = pendingPaxLink ?: pendingLongLink
                ?: linkName.ifEmpty { null }
            pendingLongName = null
            pendingLongLink = null
            pendingPaxPath = null
            pendingPaxLink = null
            val normalizedType = when {
                type == '\u0000' -> TarEntry.TYPE_FILE
                type == TarEntry.TYPE_FILE && fullName.endsWith("/") ->
                    TarEntry.TYPE_DIRECTORY
                else -> type
            }
            return TarEntry(
                name = fullName,
                mode = mode,
                size = size,
                modTime = modTime,
                type = normalizedType,
                linkName = fullLink,
            )
        }
    }

    fun copyEntryDataTo(output: FileOutputStream) {
        val buffer = ByteArray(64 * 1024)
        while (remainingInEntry > 0) {
            val toRead = minOf(buffer.size.toLong(), remainingInEntry).toInt()
            val read = input.read(buffer, 0, toRead)
            if (read < 0) throw IOException("Tarball terpotong di tengah file")
            output.write(buffer, 0, read)
            remainingInEntry -= read
        }
        skipPaddingBytes(entrySize)
        entryActive = false
    }

    fun skipEntryData() {
        if (!entryActive) return
        var toSkip = remainingInEntry + paddingFor(entrySize)
        remainingInEntry = 0
        entryActive = false
        val buffer = ByteArray(8192)
        while (toSkip > 0) {
            val read = input.read(
                buffer,
                0,
                minOf(buffer.size.toLong(), toSkip).toInt(),
            )
            if (read < 0) return
            toSkip -= read
        }
    }

    private fun readEntryDataAsString(): String {
        val bytes = ByteArray(remainingInEntry.toInt())
        var offset = 0
        while (offset < bytes.size) {
            val read = input.read(bytes, offset, bytes.size - offset)
            if (read < 0) break
            offset += read
        }
        remainingInEntry = 0
        skipPaddingBytes(entrySize)
        entryActive = false
        return String(bytes, 0, offset, Charsets.UTF_8)
            .trimEnd('\u0000')
    }

    private fun parsePax(text: String) {
        // Format: "<len> <key>=<value>\n" berurutan.
        var index = 0
        while (index < text.length) {
            val space = text.indexOf(' ', index)
            if (space < 0) break
            val length = text.substring(index, space).toIntOrNull() ?: break
            if (length <= 0 || index + length > text.length) break
            val record = text.substring(space + 1, index + length).trimEnd('\n')
            val eq = record.indexOf('=')
            if (eq > 0) {
                when (record.substring(0, eq)) {
                    "path" -> pendingPaxPath = record.substring(eq + 1)
                    "linkpath" -> pendingPaxLink = record.substring(eq + 1)
                }
            }
            index += length
        }
    }

    private fun skipPaddingBytes(size: Long) {
        var padding = paddingFor(size)
        val buffer = ByteArray(512)
        while (padding > 0) {
            val read = input.read(buffer, 0, padding.toInt())
            if (read < 0) return
            padding -= read
        }
    }

    private fun paddingFor(size: Long): Long {
        val remainder = size % 512
        return if (remainder == 0L) 0 else 512 - remainder
    }

    private fun readFully(buffer: ByteArray): Boolean {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read < 0) return offset > 0
            offset += read
        }
        return true
    }

    private fun readString(header: ByteArray, offset: Int, length: Int): String {
        var end = offset
        val limit = offset + length
        while (end < limit && header[end] != 0.toByte()) end++
        return String(header, offset, end - offset, Charsets.UTF_8)
    }

    private fun readOctal(header: ByteArray, offset: Int, length: Int): Int =
        readOctalLong(header, offset, length).toInt()

    private fun readOctalLong(
        header: ByteArray,
        offset: Int,
        length: Int,
    ): Long {
        var value = 0L
        for (i in offset until offset + length) {
            val c = header[i].toInt().toChar()
            if (c in '0'..'7') {
                value = value * 8 + (c - '0')
            } else if (value > 0 && (c == ' ' || c == '\u0000')) {
                break
            }
        }
        return value
    }

    private fun readSize(header: ByteArray, offset: Int, length: Int): Long {
        // GNU base-256 bila bit tertinggi byte pertama ter-set.
        if (header[offset].toInt() and 0x80 != 0) {
            var value = (header[offset].toInt() and 0x7F).toLong()
            for (i in offset + 1 until offset + length) {
                value = (value shl 8) or (header[i].toInt() and 0xFF).toLong()
            }
            return value
        }
        return readOctalLong(header, offset, length)
    }

    override fun close() = input.close()

}
