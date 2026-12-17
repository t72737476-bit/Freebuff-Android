package app.rofscit.freebuff.engine

import java.io.File
import java.util.Calendar

/**
 * Satu item riwayat chat untuk daftar di Home.
 *
 * [projectPath] dan [projectGuestPath] sama-sama path GUEST folder
 * proyek (mis. "/sdcard/Projects") untuk resume; tidak pernah path
 * host dan tidak pernah folder config manicode. [projectPath]
 * dipertahankan untuk pemanggil lama, [projectGuestPath] adalah
 * nama eksplisitnya.
 */
data class ChatHistoryItem(
    val id: String,
    val title: String,
    val projectPath: String,
    val updatedAt: Long,
    val projectGuestPath: String = projectPath,
)

/**
 * Riwayat sesi + pemakaian mingguan, dibaca BEST-EFFORT dari file sesi
 * lokal di ~/.config/manicode (format persisnya belum terverifikasi di
 * device). credentials.json tidak pernah dibaca di sini.
 *
 * ## Asumsi format & parsing defensif (v0.3.0)
 *
 * File sesi diduga JSON/JSONL yang memuat salah satu bukti sesi:
 * field "messages"/"role"/"sessionId"/"chatId"/"conversationId",
 * nama file mengandung session/chat/conversation, folder induk
 * bernama sessions/chats/conversations/history, atau nama file
 * mirip UUID dengan field waktu/model. File config (settings.json,
 * config.json, preferences.json, user.json, profile.json, auth,
 * token, cache, dll) dan file tanpa bukti sesi diabaikan, supaya
 * daftar riwayat hanya berisi sesi asli — bukan settings.json dan
 * bukan entri sampah bertimestamp ISO.
 *
 * Judul diambil dari pesan user pertama (field title/name yang
 * layak, firstMessage/prompt, atau pesan ber-"role":"user"),
 * selain itu nama folder proyek. Judul berupa timestamp ISO,
 * tanggal saja, atau UUID ditolak. Path proyek diambil dari field
 * projectPath/cwd/workingDirectory/dll lalu dinormalisasi guest
 * lewat [EnginePaths.sanitizeProjectGuestPath]; nilai config
 * manicode / kosong jatuh ke proyek bawaan /sdcard/Projects,
 * BUKAN folder induk file sesi (bug lama: proyek tampil
 * /root/.config/manicode). Entri duplikat (id sama, atau judul +
 * proyek + detik mtime sama) digabung, yang terbaru menang.
 *
 * Pemakaian mingguan murni lokal (mtime sesi asli ter-dedupe),
 * tanpa server.
 */
class SessionHistory(private val paths: EnginePaths) {

    /** Daftar sesi asli terbaru dulu (maks 100), sudah ter-dedupe. */
    fun list(): List<ChatHistoryItem> =
        dedupeAndSort(
            scanSessionFiles().mapNotNull { file -> parseSessionFile(file) },
        ).take(100)

    /**
     * Jumlah sesi per hari minggu ini, 7 nilai Senin..Minggu,
     * berdasarkan mtime sesi asli lokal yang sudah ter-dedupe.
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
        for (item in list()) {
            val modified = item.updatedAt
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
     * Kandidat file sesi: .json/.jsonl di bawah manicode, kecuali
     * kredensial/config dan folder cache/tmp/log. Bukti sesi
     * diperiksa di [parseSessionFile] dari isinya.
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
                    if (child.name.lowercase() !in SKIP_DIR_NAMES) {
                        walk(child, depth + 1)
                    }
                } else if (isCandidateFileName(child.name)) {
                    result.add(child)
                }
            }
        }
        walk(base, 0)
        return result
    }

    companion object {
        private const val MAX_DEPTH = 4
        private const val MAX_FILES = 500
        private const val MAX_HEAD_BYTES = 128 * 1024

        private val SKIP_DIR_NAMES = setOf(
            "cache", ".cache", "tmp", "temp", "logs", "log",
            "node_modules",
        )

        /** Nama file config/non-sesi yang tidak pernah jadi riwayat. */
        private val CONFIG_FILE_NAMES = setOf(
            "credentials.json", "config.json", "settings.json",
            "preferences.json", "user.json", "profile.json",
            "auth.json", "token.json", "tokens.json",
            "account.json", "cache.json", "state.json",
            "telemetry.json", "analytics.json", "update.json",
            "version.json", "models.json", "model.json",
        )

        private val SESSION_DIR_NAMES = setOf(
            "sessions", "session", "chats", "chat",
            "conversations", "conversation", "history",
        )

        private val ISO_TIMESTAMP_REGEX = Regex(
            """^\d{4}-\d{2}-\d{2}([T ]\d{2}:\d{2}(:\d{2})?(\.\d+)?(Z|[+-]\d{2}:?\d{2})?)?$""",
        )
        private val UUID_REGEX = Regex(
            """^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-""" +
                """[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$""",
        )
        private val LONG_HEX_REGEX = Regex("""^[0-9a-fA-F]{16,}$""")

        /** True bila nama file mungkin file sesi (bukan config). */
        internal fun isCandidateFileName(name: String): Boolean {
            val lower = name.lowercase()
            if (lower in CONFIG_FILE_NAMES) return false
            if (lower.contains("credential") || lower.contains("token") ||
                lower.contains("settings") || lower.contains("config")
            ) {
                return false
            }
            return lower.endsWith(".json") || lower.endsWith(".jsonl")
        }

        /**
         * Parse satu file menjadi item riwayat, atau null bila file
         * bukan sesi asli (config / tanpa bukti sesi / kosong).
         * Murni dari [file] agar bisa di-unit-test di JVM.
         */
        internal fun parseSessionFile(file: File): ChatHistoryItem? {
            if (!file.isFile || !isCandidateFileName(file.name)) return null
            val head = readHead(file)
            if (head.isBlank()) return null
            if (!hasSessionEvidence(file, head)) return null

            val id = firstJsonString(
                head, "sessionId", "chatId", "conversationId", "id",
            )?.takeIf { it.length <= 128 }
                ?: file.nameWithoutExtension
            val projectGuestPath = EnginePaths.sanitizeProjectGuestPath(
                firstJsonString(
                    head,
                    "projectPath", "projectGuestPath", "cwd",
                    "workingDirectory", "workingDir", "projectDir",
                    "workspacePath", "workspace", "rootPath", "path",
                ),
            )
            val title = extractTitle(head)
                ?: projectFolderName(projectGuestPath)
            return ChatHistoryItem(
                id = id,
                title = title.take(80),
                projectPath = projectGuestPath,
                updatedAt = file.lastModified(),
                projectGuestPath = projectGuestPath,
            )
        }

        /**
         * Urut terbaru dulu lalu dedupe: id sama hanya satu (yang
         * terbaru), dan entri dengan judul + proyek + detik mtime
         * sama dianggap salinan sesi yang sama.
         */
        internal fun dedupeAndSort(
            items: List<ChatHistoryItem>,
        ): List<ChatHistoryItem> {
            // 1. Id sama: yang terbaru menang.
            val byId = items.sortedByDescending { it.updatedAt }
                .distinctBy { it.id }
            // 2. Fingerprint sama (judul + proyek + detik mtime):
            //    salinan file biasanya ber-mtime sedikit lebih baru,
            //    jadi yang paling awal (aslinya) yang dipertahankan.
            fun fingerprint(item: ChatHistoryItem): String =
                item.title.trim().lowercase() + "\u0000" +
                    item.projectGuestPath + "\u0000" +
                    (item.updatedAt / 1000L)
            val kept = byId.groupBy { fingerprint(it) }
                .values
                .map { group -> group.minByOrNull { it.updatedAt }!! }
            return kept.sortedByDescending { it.updatedAt }
        }

        /** Judul layak dari isi file, atau null (pemanggil pakai proyek). */
        internal fun extractTitle(head: String): String? {
            // 1. Judul eksplisit yang layak (bukan timestamp/UUID).
            for (key in listOf("title", "name", "chatTitle", "summary")) {
                val value = firstJsonString(head, key)
                if (value != null && isPlausibleTitle(value)) {
                    return cleanTitle(value)
                }
            }
            // 2. Pesan user pertama dari berbagai bentuk field.
            for (key in listOf(
                "firstMessage", "firstUserMessage", "userMessage",
                "prompt", "initialPrompt",
            )) {
                val value = firstJsonString(head, key)
                if (value != null && isPlausibleTitle(value)) {
                    return cleanTitle(value)
                }
            }
            // 3. Pesan ber-role user di array messages (kedua urutan
            //    field role/content dalam satu objek).
            firstUserMessageContent(head)?.let { value ->
                if (isPlausibleTitle(value)) return cleanTitle(value)
            }
            return null
        }

        private fun hasSessionEvidence(file: File, head: String): Boolean {
            val lowerName = file.name.lowercase()
            if (lowerName.contains("session") ||
                lowerName.contains("chat") ||
                lowerName.contains("conversation")
            ) {
                return true
            }
            val parentName = file.parentFile?.name?.lowercase()
            if (parentName in SESSION_DIR_NAMES) return true
            val evidenceKeys = listOf(
                "\"messages\"", "\"role\"", "\"sessionId\"",
                "\"chatId\"", "\"conversationId\"", "\"firstMessage\"",
                "\"userMessage\"",
            )
            if (evidenceKeys.any { head.contains(it) }) return true
            // Nama file UUID/hex panjang + metadata waktu/model:
            // pola umum file sesi per-id.
            val baseName = file.nameWithoutExtension
            if (UUID_REGEX.matches(baseName) ||
                LONG_HEX_REGEX.matches(baseName)
            ) {
                return head.contains("\"createdAt\"") ||
                    head.contains("\"updatedAt\"") ||
                    head.contains("\"model\"") ||
                    head.contains("\"cwd\"") ||
                    head.contains("\"projectPath\"")
            }
            return false
        }

        private fun firstUserMessageContent(head: String): String? {
            // {"role":"user", ... "content":"..."}
            val roleFirst = Regex(
                "\"(?:role|type)\"\\s*:\\s*\"(?:user|human)\"" +
                    "[^}]{0,600}?\"(?:content|text|message)\"\\s*:\\s*\"" +
                    "((?:\\\\.|[^\"\\\\])*)\"",
                RegexOption.IGNORE_CASE,
            )
            roleFirst.find(head)?.let { match ->
                return unescapeJsonString(match.groupValues[1])
            }
            // {"content":"...", ... "role":"user"}
            val contentFirst = Regex(
                "\"(?:content|text|message)\"\\s*:\\s*\"" +
                    "((?:\\\\.|[^\"\\\\])*)\"" +
                    "[^}]{0,600}?\"(?:role|type)\"\\s*:\\s*\"(?:user|human)\"",
                RegexOption.IGNORE_CASE,
            )
            contentFirst.find(head)?.let { match ->
                return unescapeJsonString(match.groupValues[1])
            }
            return null
        }

        private fun isPlausibleTitle(value: String): Boolean {
            val title = value.trim()
            if (title.length < 2) return false
            if (ISO_TIMESTAMP_REGEX.matches(title)) return false
            if (UUID_REGEX.matches(title)) return false
            if (LONG_HEX_REGEX.matches(title)) return false
            // Nama file / path bukan judul.
            if (title.endsWith(".json") || title.endsWith(".jsonl")) {
                return false
            }
            if (title.startsWith("/") && !title.contains(' ')) return false
            val lower = title.lowercase()
            if (lower in setOf(
                "settings", "config", "manicode", "untitled",
                "new chat", "chat",
            )
            ) {
                return false
            }
            return title.any { it.isLetter() }
        }

        private fun cleanTitle(value: String): String =
            value.replace(Regex("\\s+"), " ").trim().take(80)

        private fun projectFolderName(projectGuestPath: String): String {
            val name = projectGuestPath.trimEnd('/')
                .substringAfterLast('/')
            return name.ifBlank { "Chat" }
        }

        private fun readHead(file: File): String = try {
            file.inputStream().use { input ->
                val buffer = ByteArray(MAX_HEAD_BYTES)
                var total = 0
                while (total < buffer.size) {
                    val read = input.read(buffer, total, buffer.size - total)
                    if (read <= 0) break
                    total += read
                }
                if (total > 0) String(buffer, 0, total, Charsets.UTF_8) else ""
            }
        } catch (_: Exception) {
            ""
        }

        private fun firstJsonString(text: String, vararg keys: String): String? {
            for (key in keys) {
                val match = Regex(
                    "\"${Regex.escape(key)}\"\\s*:\\s*\"" +
                        "((?:\\\\.|[^\"\\\\]){1,500})\"",
                ).find(text)
                val value = match?.groupValues?.get(1)
                    ?.let { unescapeJsonString(it) }?.trim()
                if (!value.isNullOrEmpty()) return value
            }
            return null
        }

        /** Unescape string JSON sederhana (\n, \", \\, \uXXXX, dll). */
        internal fun unescapeJsonString(raw: String): String {
            if (!raw.contains('\\')) return raw
            val out = StringBuilder(raw.length)
            var i = 0
            while (i < raw.length) {
                val ch = raw[i]
                if (ch != '\\' || i + 1 >= raw.length) {
                    out.append(ch)
                    i++
                    continue
                }
                when (val esc = raw[i + 1]) {
                    'n' -> { out.append('\n'); i += 2 }
                    'r' -> { out.append('\r'); i += 2 }
                    't' -> { out.append('\t'); i += 2 }
                    'b' -> { out.append('\b'); i += 2 }
                    'f' -> { out.append('\u000C'); i += 2 }
                    '/', '\\', '"' -> { out.append(esc); i += 2 }
                    'u' -> {
                        val hex = raw.substring(
                            i + 2,
                            minOf(i + 6, raw.length),
                        )
                        val code = hex.toIntOrNull(16)
                        if (code != null && hex.length == 4) {
                            out.append(code.toChar())
                            i += 6
                        } else {
                            out.append(esc)
                            i += 2
                        }
                    }
                    else -> { out.append(esc); i += 2 }
                }
            }
            return out.toString()
        }
    }
}
