package app.rofscit.freebuff.ui

import androidx.compose.runtime.staticCompositionLocalOf

enum class Lang { ID, EN }

/**
 * Tabel string manual sederhana: label navigasi + judul/tombol utama saja
 * yang berganti bahasa. Teks detail tetap Bahasa Indonesia.
 */
data class UiStrings(
    val home: String,
    val files: String,
    val profile: String,
    val runEngine: String,
    val login: String,
    val logout: String,
    val history: String,
    val noHistory: String,
    val projectFolder: String,
    val change: String,
    val newChat: String,
    val messageHint: String,
    val notLoggedIn: String,
    val tapToLogin: String,
    val language: String,
    val activityWeek: String,
    val permissionsTitle: String,
    val allow: String,
    val next: String,
    val skip: String,
    val choosePackage: String,
    val installing: String,
    val search: String,
    val save: String,
    val cancel: String,
    val delete: String,
    val paste: String,
)

val StringsId = UiStrings(
    home = "Beranda",
    files = "Berkas",
    profile = "Profil",
    runEngine = "Run Engine",
    login = "Login",
    logout = "Logout",
    history = "Riwayat chat",
    noHistory = "Belum ada riwayat. Tekan Run Engine untuk mulai.",
    projectFolder = "Folder proyek",
    change = "Ganti",
    newChat = "Chat Baru",
    messageHint = "Tulis pesan…",
    notLoggedIn = "Belum login",
    tapToLogin = "Ketuk untuk login Freebuff",
    language = "Bahasa",
    activityWeek = "Aktivitas 7 hari terakhir",
    permissionsTitle = "Izin yang dibutuhkan",
    allow = "Izinkan",
    next = "Lanjut",
    skip = "Lewati",
    choosePackage = "Pilih paket instalasi",
    installing = "Menginstal…",
    search = "Cari berkas…",
    save = "Simpan",
    cancel = "Batal",
    delete = "Hapus",
    paste = "Tempel",
)

val StringsEn = UiStrings(
    home = "Home",
    files = "Files",
    profile = "Profile",
    runEngine = "Run Engine",
    login = "Log in",
    logout = "Log out",
    history = "Chat history",
    noHistory = "No history yet. Tap Run Engine to start.",
    projectFolder = "Project folder",
    change = "Change",
    newChat = "New Chat",
    messageHint = "Type a message…",
    notLoggedIn = "Not logged in",
    tapToLogin = "Tap to log in to Freebuff",
    language = "Language",
    activityWeek = "Activity, last 7 days",
    permissionsTitle = "Permissions needed",
    allow = "Allow",
    next = "Continue",
    skip = "Skip",
    choosePackage = "Choose install package",
    installing = "Installing…",
    search = "Search files…",
    save = "Save",
    cancel = "Cancel",
    delete = "Delete",
    paste = "Paste",
)

fun stringsFor(lang: Lang): UiStrings = if (lang == Lang.EN) StringsEn else StringsId

val LocalStrings = staticCompositionLocalOf { StringsId }
