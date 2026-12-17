package app.rofscit.freebuff.engine

import java.io.File

/**
 * Mendeteksi model yang sedang dipakai Freebuff dari config/sesi lokal
 * di ~/.config/manicode.
 *
 * Hanya model terdeteksi/resmi yang dikembalikan — TIDAK ada daftar
 * model karangan. Bila tidak ketemu, null (UI menyembunyikan label model).
 * credentials.json tidak dibaca. Best-effort, belum terverifikasi di device.
 */
object ModelDetector {

    fun detectedModel(paths: EnginePaths): String? {
        val base = paths.manicodeDir
        if (!base.isDirectory) return null
        // Prioritas: file config dulu, lalu file sesi paling baru.
        val candidates = mutableListOf<File>()
        for (name in CONFIG_NAMES) {
            val file = File(base, name)
            if (file.isFile) candidates.add(file)
        }
        base.walkTopDown()
            .maxDepth(3)
            .filter { file ->
                file.isFile &&
                    file.name.lowercase() != "credentials.json" &&
                    (file.name.endsWith(".json") ||
                        file.name.endsWith(".jsonl"))
            }
            .sortedByDescending { it.lastModified() }
            .take(20)
            .forEach { file ->
                if (file !in candidates) candidates.add(file)
            }
        for (file in candidates) {
            findModelInFile(file)?.let { return it }
        }
        return null
    }

    private fun findModelInFile(file: File): String? {
        val text = try {
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                val read = input.read(buffer)
                if (read > 0) String(buffer, 0, read, Charsets.UTF_8) else ""
            }
        } catch (_: Exception) {
            return null
        }
        if (text.isEmpty()) return null
        // Coba parse JSON sungguhan dulu (rekursif cari field "model").
        try {
            val json = org.json.JSONObject(text)
            findModelInJson(json)?.let { return it }
        } catch (_: Exception) {
            // Bukan JSON utuh (mis. jsonl): lanjut ke regex.
        }
        val match = MODEL_FIELD_REGEX.find(text)
        val value = match?.groupValues?.get(1)?.trim()
        return value?.takeIf { it.isNotEmpty() && it.length <= 100 }
    }

    private fun findModelInJson(json: org.json.JSONObject): String? {
        for (key in MODEL_KEYS) {
            val value = json.optString(key).trim()
            if (value.isNotEmpty()) return value
        }
        val keys = json.keys()
        while (keys.hasNext()) {
            val child = json.optJSONObject(keys.next()) ?: continue
            findModelInJson(child)?.let { return it }
        }
        return null
    }

    private val CONFIG_NAMES = listOf(
        "config.json", "settings.json", "preferences.json",
    )
    private val MODEL_KEYS = listOf("model", "modelId", "currentModel")
    private val MODEL_FIELD_REGEX = Regex(
        "\"(?:model|modelId|currentModel)\"\\s*:\\s*\"([^\"]{1,100})\"",
    )
}
