package app.rofscit.freebuff.engine

import java.io.File
import java.util.Calendar

/** Satu item riwayat chat untuk daftar di Home. */
data class ChatHistoryItem(
    val id: String,
    val title: String,
    val projectPath: String,
    val updatedAt: Long,
)

/**
 * Riwayat sesi + pemakaian mingguan, dibaca BEST-EFFORT dari file sesi
 * lokal di ~/.config/manicode (format persisnya belum terverifikasi di
 * device). credentials.json tidak pernah dibaca di sini.
 *
 * Pemakaian mingguan murni lokal (mtime file sesi), tanpa server.
 */
class SessionHistory(private val paths: EnginePaths) {

    /** Daftar sesi terbaru dulu (maks 100). */
    fun list(): List<ChatHistoryItem> =
        scanSessionFiles()
            .map { file -> toHistoryItem(file) }
            .distinctBy { it.id }
            .sortedByDescending { it.updatedAt }
            .take(100)

    /**
     * Jumlah sesi per hari minggu ini, 7 nilai Senin..Minggu,
     * berdasarkan mtime file sesi lokal.
     */
    fun usageLastWeek(): List<Int> {
        val counts = IntArray(7)
        val now = Calendar.getInstance()
        val monday = (now.clone() as Calendar).apply {
            // Geser ke Senin minggu ini, jam 00:00.
            val dayOfWeek = get(Calendar.DAY_OF_WEEK) // Minggu=1 .. Sabtu=7
            val daysSinceMonday = (dayOfWeek + 5) % 7
            add(Calendar.DAY_OF_YEAR, -daysSinceMonday)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val weekStart = monday.timeInMillis
        val weekEnd = weekStart + 7L * 24 * 60 * 60 * 1000
        for (file in scanSessionFiles()) {
            val modified = file.lastModified()
            if (modified in weekStart until weekEnd) {
                val index = ((modified - weekStart) /
                    (24L * 60 * 60 * 1000)).toInt()
                if (index in 0..6) counts[index]++
            }
        }
        return counts.toList()
    }

    // ------------------------------------------------------------------

    /**
     * File yang diduga file sesi: .json/.jsonl di bawah manicode,
     * kecuali kredensial dan file config umum.
     */
    private fun scanSessionFiles(): List<File> {
        val base = paths.manicodeDir
        if (!base.isDirectory) return emptyList()
        val result = mutableListOf<File>()
        fun walk(dir: File, depth: Int) {
            if (depth > MAX_DEPTH || result.size >= MAX_FILES) return
            val children = dir.listFiles() ?: return
            for (child in children) {
                if (child.isDirectory) {
                    walk(child, depth + 1)
                } else if (isSessionFile(child)) {
                    result.add(child)
                }
            }
        }
        walk(base, 0)
        return result
    }

    private fun isSessionFile(file: File): Boolean {
        val name = file.name.lowercase()
        if (name == "credentials.json") return false
        if (name in CONFIG_FILE_NAMES) return false
        return name.endsWith(".json") || name.endsWith(".jsonl")
    }

    private fun toHistoryItem(file: File): ChatHistoryItem {
        var title: String? = null
        var projectPath: String? = null
        var id: String? = null
        // Baca sepotong awal file saja untuk metadata (judul/path/id).
        val head = try {
            file.inputStream().use { input ->
                val buffer = ByteArray(16 * 1024)
                val read = input.read(buffer)
                if (read > 0) String(buffer, 0, read, Charsets.UTF_8) else ""
            }
        } catch (_: Exception) {
            ""
        }
        if (head.isNotEmpty()) {
            title = firstJsonString(head, "title", "name", "firstMessage", "prompt")
            projectPath = firstJsonString(head, "projectPath", "cwd", "path")
            id = firstJsonString(head, "id", "sessionId", "chatId")
        }
        val fallbackTitle = file.parentFile?.name
            ?.takeIf { it.isNotBlank() && it != "manicode" }
            ?: file.nameWithoutExtension
        return ChatHistoryItem(
            id = id ?: file.nameWithoutExtension,
            title = (title ?: fallbackTitle).take(80),
            projectPath = projectPath
                ?: paths.guestPath(file.parentFile ?: paths.homeDir),
            updatedAt = file.lastModified(),
        )
    }

    private fun firstJsonString(text: String, vararg keys: String): String? {
        for (key in keys) {
            val match = Regex(
                "\"${Regex.escape(key)}\"\\s*:\\s*\"([^\"]{1,200})\"",
            ).find(text)
            val value = match?.groupValues?.get(1)?.trim()
            if (!value.isNullOrEmpty()) return value
        }
        return null
    }

    companion object {
        private const val MAX_DEPTH = 4
        private const val MAX_FILES = 500
        private val CONFIG_FILE_NAMES = setOf(
            "config.json", "settings.json", "preferences.json",
            "user.json", "profile.json",
        )
    }
}
