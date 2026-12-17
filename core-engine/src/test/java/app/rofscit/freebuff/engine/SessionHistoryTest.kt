package app.rofscit.freebuff.engine

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionHistoryTest {

    private fun tempFile(name: String, content: String): File {
        val dir = Files.createTempDirectory("freebuff-history-test").toFile()
        val file = File(dir, name)
        file.parentFile?.mkdirs()
        file.writeText(content)
        return file
    }

    @Test
    fun settingsAndNonSessionFilesAreIgnored() {
        assertNull(
            SessionHistory.parseSessionFile(
                tempFile(
                    "settings.json",
                    """{"theme":"dark","model":"DeepSeek V4.1 Flash"}""",
                ),
            ),
        )
        assertNull(
            SessionHistory.parseSessionFile(
                tempFile("credentials.json", """{"token":"rahasia"}"""),
            ),
        )
        // JSON tanpa bukti sesi bukan riwayat.
        assertNull(
            SessionHistory.parseSessionFile(
                tempFile("random.json", """{"foo":"bar","count":3}"""),
            ),
        )
        assertNull(
            SessionHistory.parseSessionFile(tempFile("session-1.json", "")),
        )
    }

    @Test
    fun titleFromFirstUserMessageAndGuestProjectPath() {
        val file = tempFile(
            "session-abc.json",
            """
            {
              "sessionId": "abc-123",
              "cwd": "/storage/emulated/0/Projects",
              "messages": [
                {"role": "user", "content": "Buatkan aplikasi kasir sederhana"},
                {"role": "assistant", "content": "Siap, saya buatkan."}
              ]
            }
            """.trimIndent(),
        )
        val item = SessionHistory.parseSessionFile(file)
        assertNotNull(item)
        assertEquals("abc-123", item!!.id)
        assertEquals("Buatkan aplikasi kasir sederhana", item.title)
        // Path host dinormalisasi ke guest untuk resume.
        assertEquals("/sdcard/Projects", item.projectGuestPath)
        assertEquals("/sdcard/Projects", item.projectPath)
    }

    @Test
    fun isoTimestampTitleRejectedAndConfigPathFallsBackToDefaultProject() {
        val file = tempFile(
            "chat-2026.json",
            """
            {
              "id": "chat-1",
              "title": "2026-12-17T10:57:00.000Z",
              "projectPath": "/root/.config/manicode",
              "messages": [
                {"content": "hai", "role": "user"}
              ]
            }
            """.trimIndent(),
        )
        val item = SessionHistory.parseSessionFile(file)
        assertNotNull(item)
        // Judul dari pesan user pertama, bukan timestamp ISO.
        assertEquals("hai", item!!.title)
        // Folder config tidak pernah jadi proyek.
        assertEquals(
            EnginePaths.DEFAULT_PROJECT_GUEST,
            item.projectGuestPath,
        )
    }

    @Test
    fun titleFallsBackToProjectFolderName() {
        val file = tempFile(
            "conversation-9.jsonl",
            """{"sessionId":"s9","cwd":"/sdcard/Projects/KasirKu","messages":[]}""",
        )
        val item = SessionHistory.parseSessionFile(file)
        assertNotNull(item)
        assertEquals("KasirKu", item!!.title)
        assertEquals("/sdcard/Projects/KasirKu", item.projectGuestPath)
    }

    @Test
    fun dedupeKeepsNewestPerIdAndFingerprint() {
        val older = ChatHistoryItem(
            id = "s1",
            title = "hai",
            projectPath = "/sdcard/Projects",
            updatedAt = 1_000_000L,
            projectGuestPath = "/sdcard/Projects",
        )
        val newerSameId = older.copy(updatedAt = 2_000_000L)
        val copyDifferentId = older.copy(
            id = "s1-copy",
            updatedAt = 2_000_500L,
        )
        val other = ChatHistoryItem(
            id = "s2",
            title = "Buat kalkulator",
            projectPath = "/sdcard/Projects",
            updatedAt = 3_000_000L,
            projectGuestPath = "/sdcard/Projects",
        )
        val result = SessionHistory.dedupeAndSort(
            listOf(older, newerSameId, copyDifferentId, other),
        )
        // s1 hanya sekali (terbaru), salinan se-detik terbuang.
        assertEquals(listOf("s2", "s1"), result.map { it.id })
        assertEquals(2_000_000L, result[1].updatedAt)
    }

    @Test
    fun guestHostConversionRoundTripAndSanitize() {
        val rootfs = "/data/user/0/app/files/rootfs"
        val shared = "/data/user/0/app/files/shared"
        val external = "/storage/emulated/0"

        assertEquals(
            "/storage/emulated/0/Projects",
            EnginePaths.guestToHostPath(
                "/sdcard/Projects", rootfs, shared, external,
            ),
        )
        assertEquals(
            "/sdcard/Projects",
            EnginePaths.hostToGuestPath(
                "/storage/emulated/0/Projects", rootfs, shared, external,
            ),
        )
        assertEquals(
            "$rootfs/root/.config/manicode",
            EnginePaths.guestToHostPath(
                "/root/.config/manicode", rootfs, shared, external,
            ),
        )
        assertEquals(
            "/root/.config/manicode",
            EnginePaths.hostToGuestPath(
                "$rootfs/root/.config/manicode", rootfs, shared, external,
            ),
        )
        // Relatif mendarat di proyek bawaan, bukan home/config.
        assertEquals(
            "/storage/emulated/0/Projects/KasirKu",
            EnginePaths.guestToHostPath(
                "KasirKu", rootfs, shared, external,
            ),
        )

        assertEquals(
            "/sdcard/Projects",
            EnginePaths.sanitizeProjectGuestPath("/root/.config/manicode"),
        )
        assertEquals(
            "/sdcard/Projects",
            EnginePaths.sanitizeProjectGuestPath("~/.config/manicode"),
        )
        assertEquals(
            "/sdcard/Projects",
            EnginePaths.sanitizeProjectGuestPath(null),
        )
        assertEquals(
            "/sdcard/Projects/KasirKu",
            EnginePaths.sanitizeProjectGuestPath(
                "/storage/emulated/0/Projects/KasirKu",
            ),
        )
        assertTrue(EnginePaths.isConfigGuestPath("/root/.config/manicode"))
        assertTrue(!EnginePaths.isConfigGuestPath("/sdcard/Projects"))
    }
}
