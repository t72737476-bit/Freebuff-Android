package app.rofscit.freebuff.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VtScreenTest {

    private val esc = "\u001B"

    @Test
    fun privateCsiAndTruecolorDoNotLeak() {
        val screen = VtScreen(80, 24)
        // Persis bocoran parser lama di device.
        screen.feed("$esc[>0q$esc[>4;1m$esc[38;2;172;179;191mhalo$esc[0m dunia\r\n")
        screen.feed("$esc[?25l$esc[?2004h$esc[2;1Hteks$esc[?25h")
        val lines = screen.snapshotLines()
        assertTrue(lines.any { it.contains("halo dunia") })
        val joined = lines.joinToString("\n")
        assertFalse(joined.contains("[>0q"))
        assertFalse(joined.contains("38;2"))
        assertFalse(joined.contains(esc))
    }

    @Test
    fun carriageReturnOverwritesAndEraseLineClears() {
        val screen = VtScreen(40, 10)
        screen.feed("thinking...\r")
        screen.feed("hinking...  \r")
        assertEquals(listOf("hinking..."), screen.snapshotLines())
        screen.feed("$esc[2Kbersih")
        assertEquals(listOf("bersih"), screen.snapshotLines())
        screen.feed("\r$esc[Kx")
        assertEquals(listOf("x"), screen.snapshotLines())
    }

    @Test
    fun cursorMovementRedrawReplacesFrame() {
        val screen = VtScreen(40, 10)
        screen.feed("baris satu\r\nbaris dua\r\nstatus lama")
        // Redraw frame: naik 2, hapus ke bawah, tulis ulang.
        screen.feed("$esc[2A\r$esc[Jbaris satu\r\nbaris dua\r\nstatus baru")
        assertEquals(
            listOf("baris satu", "baris dua", "status baru"),
            screen.snapshotLines(),
        )
    }

    @Test
    fun sequenceSplitAcrossFeedsDoesNotLeak() {
        val screen = VtScreen(40, 10)
        screen.feed("awal $esc[38;2;17")
        assertEquals(listOf("awal"), screen.snapshotLines())
        screen.feed("2;179;191mmerah$esc[0m")
        assertEquals(listOf("awal merah"), screen.snapshotLines())

        // OSC terpotong, diakhiri BEL di feed berikut.
        screen.feed("$esc]8;;https://example.com")
        screen.feed("\u0007tautan$esc]8;;\u0007")
        assertTrue(screen.snapshotLines().any { it.contains("tautan") })

        // Surrogate pair emoji terpotong antar-feed.
        val gift = "🎁"
        screen.feed("\r\n" + gift.substring(0, 1))
        screen.feed(gift.substring(1) + " hadiah")
        assertTrue(screen.snapshotLines().any { it.contains("🎁 hadiah") })
    }

    @Test
    fun alternateScreenRestoresMainAndSkipsScrollback() {
        val screen = VtScreen(40, 5)
        screen.feed("main satu\r\nmain dua")
        screen.feed("$esc[?1049h")
        screen.feed("alt penuh\r\nalt dua\r\nalt tiga\r\nalt empat\r\nalt lima\r\nalt enam")
        assertTrue(screen.snapshotLines().any { it.contains("alt enam") })
        assertFalse(screen.snapshotLines().any { it.contains("main satu") })
        screen.feed("$esc[?1049l")
        assertEquals(listOf("main satu", "main dua"), screen.snapshotLines())
    }

    @Test
    fun scrollbackCapturesScrolledMainScreenLines() {
        val screen = VtScreen(20, 3)
        screen.feed("satu\r\ndua\r\ntiga\r\nempat\r\nlima")
        assertEquals(
            listOf("satu", "dua", "tiga", "empat", "lima"),
            screen.snapshotLines(),
        )
    }

    @Test
    fun insertDeleteCharsAndLines() {
        val screen = VtScreen(20, 5)
        screen.feed("abcd\r$esc[2@XY")
        assertEquals("XYabcd", screen.snapshotLines()[0])
        screen.feed("\r$esc[2P")
        assertEquals("abcd", screen.snapshotLines()[0])
        screen.feed("\r\nkedua\r\nketiga$esc[A\r$esc[Lsisip")
        assertEquals(
            listOf("abcd", "sisip", "kedua", "ketiga"),
            screen.snapshotLines(),
        )
        screen.feed("$esc[M")
        assertEquals(
            listOf("abcd", "kedua", "ketiga"),
            screen.snapshotLines(),
        )
    }

    @Test
    fun scrollRegionAndSaveRestoreCursor() {
        val screen = VtScreen(20, 5)
        screen.feed("atas\r\nsatu\r\ndua\r\nbawah")
        // Scroll region baris 2-3, scroll up di dalamnya saja.
        screen.feed("$esc[2;3r$esc[3;1H\r\ntiga")
        assertEquals(
            listOf("atas", "dua", "tiga", "bawah"),
            screen.snapshotLines(),
        )
        screen.feed("$esc[r$esc[H${esc}7pindah${esc}8X")
        assertEquals("Xindah", screen.snapshotLines()[0])
    }

    @Test
    fun decCharsetAndWideChars() {
        val screen = VtScreen(20, 5)
        screen.feed("$esc(0lqk$esc(B biasa")
        assertEquals("┌─┐ biasa", screen.snapshotLines()[0])
        screen.feed("\r\n🎁x")
        // Emoji lebar 2 sel: x langsung sesudahnya tanpa spasi ekstra.
        assertEquals("🎁x", screen.snapshotLines()[1])
    }

    @Test
    fun oscDcsApcSkippedUntilTerminator() {
        val screen = VtScreen(40, 5)
        screen.feed("${esc}Ppayload dcs$esc\\")
        screen.feed("${esc}_Gpayload apc$esc\\")
        screen.feed("terlihat")
        assertEquals(listOf("terlihat"), screen.snapshotLines())
    }

    @Test
    fun resetClearsEverything() {
        val screen = VtScreen(20, 5)
        screen.feed("satu\r\ndua\r\ntiga")
        screen.feed("${esc}cbaru")
        assertEquals(listOf("baru"), screen.snapshotLines())
    }

    @Test
    fun resizeKeepsContent() {
        val screen = VtScreen(10, 3)
        screen.feed("halo dunia\r\nbaris")
        screen.resize(20, 5)
        assertEquals(20, screen.cols)
        assertEquals(5, screen.rows)
        assertEquals(listOf("halo dunia", "baris"), screen.snapshotLines())
    }

    @Test
    fun frameLinesExcludeScrollback() {
        val screen = VtScreen(20, 3)
        screen.feed("satu\r\ndua\r\ntiga\r\nempat\r\nlima")
        assertEquals(
            listOf("satu", "dua", "tiga", "empat", "lima"),
            screen.snapshotLines(),
        )
        // Frame aktif saja: state sekarang tidak membaca scrollback.
        assertEquals(listOf("tiga", "empat", "lima"), screen.frameLines())
    }
}
