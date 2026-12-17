package app.rofscit.freebuff.engine

/**
 * Satu item di tampilan chat native.
 *
 * Event-event ini hasil parsing BEST-EFFORT output terminal Freebuff
 * (lihat FreebuffSession). Parsing belum terverifikasi di device;
 * baris yang tidak dikenali jatuh ke [AssistantText]/[SystemLine]
 * supaya tidak ada output yang hilang.
 */
sealed interface ChatEvent {

    /** Pesan yang dikirim user dari UI. */
    data class UserMessage(val text: String) : ChatEvent

    /** Teks jawaban asisten (baris-baris digabung). */
    data class AssistantText(val text: String) : ChatEvent

    /**
     * Blok berpikir/log internal yang bisa dilipat di UI.
     * [durationSeconds] terisi bila timer think terdeteksi di layar
     * (mis. baris "2s ■ Esc" / footer "• 2s • △ ▽"), selain itu null.
     */
    data class ThinkLog(
        val title: String,
        val body: String,
        val durationSeconds: Int? = null,
    ) : ChatEvent

    /** Panggilan tool (Bash/Glob/Read/Edit/Write/dll). */
    data class ToolLog(
        val name: String,
        val detail: String,
        val exitCode: Int?,
    ) : ChatEvent

    /** Blok review/kode yang bisa dilipat, disalin, dan diperluas. */
    data class ReviewBlock(val title: String, val code: String) : ChatEvent

    /** Baris iklan dari Freebuff (UI boleh menyembunyikan/mengecilkan). */
    data class AdLine(val text: String) : ChatEvent

    /** Baris sistem/status (login, model terdeteksi, error engine, dll). */
    data class SystemLine(val text: String) : ChatEvent
}
