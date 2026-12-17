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
 * Satu opsi pada picker model Freebuff (layar `/model`), diekstrak
 * ScreenInterpreter dari frame aktif. Nama hanya yang benar-benar
 * tampil di layar CLI — tidak ada daftar model karangan. [selected]
 * true untuk opsi berpenanda ❯/●/◉ atau berlabel "(current)".
 * [detail] adalah keterangan sesudah separator (mis. sesudah "·")
 * bila tampil di baris opsi yang sama.
 */
data class ModelOption(
    val name: String,
    val selected: Boolean,
    val detail: String? = null,
)

/**
 * Keadaan chat di luar transcript: model resmi yang terdeteksi dari
 * layar Freebuff (tidak pernah dikarang), info sesi ringkas, baris
 * iklan satu baris, saran prompt awal, prompt izin aktif, status
 * sibuk, folder kerja saat ini, dan picker model aktif.
 *
 * [model] adalah chip model siap tampil: nama model terdeteksi plus
 * mode-nya bila tampil di baris status, mis.
 * "DeepSeek V4.1 Flash · Efficient".
 *
 * [path] selalu path GUEST (mis. "/sdcard/Projects"), tidak pernah
 * path host dan tidak pernah folder config manicode.
 *
 * [modelOptions]/[modelPickerVisible] hanya terisi selama layar
 * picker `/model` benar-benar tampil di frame aktif; keduanya
 * kosong/false begitu picker tertutup. UI memilih lewat
 * FreebuffSession.selectModel, membatalkan lewat
 * FreebuffSession.dismissModelPicker.
 */
data class ChatUiState(
    val model: String? = null,
    val sessionInfo: String? = null,
    val adLine: String? = null,
    val suggestions: List<String> = emptyList(),
    val permission: PermissionPrompt? = null,
    val busy: Boolean = false,
    val path: String? = null,
    val modelOptions: List<ModelOption> = emptyList(),
    val modelPickerVisible: Boolean = false,
)
