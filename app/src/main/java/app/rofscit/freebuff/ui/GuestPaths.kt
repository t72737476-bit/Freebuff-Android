package app.rofscit.freebuff.ui

import java.io.File

/**
 * Konversi path host Android <-> path guest proot untuk keperluan UI.
 *
 * Aturan tampilan/simpan di UI: SELALU path guest ("/sdcard/...",
 * "/root/..."), tidak pernah path host rootfs
 * ("/data/user/0/.../files/rootfs/...") atau path host storage
 * ("/storage/emulated/0/...").
 */
object GuestPaths {

    /** Root storage bersama di host; di guest ter-bind sebagai /sdcard. */
    const val SDCARD_HOST_ROOT = "/storage/emulated/0"

    /** Folder proyek bawaan (guest). */
    const val DEFAULT_PROJECT_GUEST = "/sdcard/Projects"

    /**
     * Ubah path apa pun (guest, host storage, host rootfs/shared) menjadi
     * path guest untuk ditampilkan. Mengembalikan null bila path adalah
     * path host yang tidak punya padanan guest yang aman ditampilkan
     * (mis. /data/user/... di luar rootfs) — pemanggil pakai fallback,
     * jangan tampilkan path host mentah.
     */
    fun toGuestDisplay(raw: String?): String? {
        val path = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            path == SDCARD_HOST_ROOT -> "/sdcard"
            path.startsWith("$SDCARD_HOST_ROOT/") ->
                "/sdcard/" + path.removePrefix("$SDCARD_HOST_ROOT/")
            path == "/sdcard" || path.startsWith("/sdcard/") ->
                path.trimEnd('/').ifEmpty { "/sdcard" }
            // Host rootfs: .../files/rootfs/<guest>
            path.endsWith("/files/rootfs") -> "/"
            path.contains("/files/rootfs/") ->
                "/" + path.substringAfter("/files/rootfs/")
            // Host shared: .../files/shared/<guest>
            path.endsWith("/files/shared") -> "/shared"
            path.contains("/files/shared/") ->
                "/shared/" + path.substringAfter("/files/shared/")
            // Path host lain tidak ditampilkan apa adanya.
            path.startsWith("/data/") || path.startsWith("/storage/") -> null
            // Sudah path guest (/root, /home, /usr, ...).
            path.startsWith("/") -> path.trimEnd('/').ifEmpty { "/" }
            else -> null
        }
    }

    /**
     * Normalisasi path proyek tersimpan/riwayat menjadi path guest yang
     * layak jadi folder proyek, atau null bila tidak layak (kosong, "/",
     * folder config manicode, path host tak dikenal) sehingga pemanggil
     * memakai [DEFAULT_PROJECT_GUEST].
     */
    fun normalizeProjectGuest(raw: String?): String? {
        val guest = toGuestDisplay(raw) ?: return null
        if (guest == "/") return null
        // Folder config/sesi Freebuff bukan folder proyek (bug lama:
        // proyek tampil /root/.config/manicode).
        if (guest == "/root/.config/manicode" ||
            guest.startsWith("/root/.config/manicode/")
        ) {
            return null
        }
        return guest
    }

    /** File host untuk path guest /sdcard/... (untuk picker folder). */
    fun sdcardHostFile(guest: String): File {
        val rel = guest.removePrefix("/sdcard").trimStart('/')
        return if (rel.isEmpty()) File(SDCARD_HOST_ROOT)
        else File(SDCARD_HOST_ROOT, rel)
    }

    /** Path guest /sdcard/... untuk file host di bawah [SDCARD_HOST_ROOT]. */
    fun guestForSdcardHost(file: File): String {
        val path = file.absolutePath
        return when {
            path == SDCARD_HOST_ROOT -> "/sdcard"
            path.startsWith("$SDCARD_HOST_ROOT/") ->
                "/sdcard/" + path.removePrefix("$SDCARD_HOST_ROOT/")
            else -> toGuestDisplay(path) ?: DEFAULT_PROJECT_GUEST
        }
    }
}
