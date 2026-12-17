package app.rofscit.freebuff.engine

/**
 * Prompt izin yang sedang ditampilkan TUI Freebuff (mis. menjalankan
 * command). Diekstrak ScreenInterpreter dari layar; UI menampilkan
 * kartu persetujuan dan menjawab lewat
 * FreebuffSession.respondPermission.
 */
data class PermissionPrompt(
    val title: String,
    val detail: String,
    val options: List<String>,
    /** Opsi yang sedang ter-highlight di TUI (baris ber-❯), bila ada. */
    val highlighted: String? = null,
)

/**
 * Keadaan chat di luar transcript: model resmi yang terdeteksi dari
 * layar Freebuff (tidak pernah dikarang), info sesi ringkas, baris
 * iklan satu baris, saran prompt awal, prompt izin aktif, status
 * sibuk, dan folder kerja saat ini.
 */
data class ChatUiState(
    val model: String? = null,
    val sessionInfo: String? = null,
    val adLine: String? = null,
    val suggestions: List<String> = emptyList(),
    val permission: PermissionPrompt? = null,
    val busy: Boolean = false,
    val path: String? = null,
)
