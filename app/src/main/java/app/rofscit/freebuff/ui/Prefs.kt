package app.rofscit.freebuff.ui

import android.content.Context
import android.content.SharedPreferences

/** Preferensi UI sederhana (tanpa DataStore). */
object Prefs {
    private const val NAME = "freebuff_ui"
    private const val KEY_ONBOARDING = "onboarding_done"
    private const val KEY_TIER = "package_tier"
    private const val KEY_PROJECT = "project_path"
    private const val KEY_LANG = "language"
    private const val KEY_PHOTO = "profile_photo_path"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun onboardingDone(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ONBOARDING, false)

    fun setOnboardingDone(context: Context, tierName: String) {
        prefs(context).edit()
            .putBoolean(KEY_ONBOARDING, true)
            .putString(KEY_TIER, tierName)
            .apply()
    }

    fun tierName(context: Context): String? = prefs(context).getString(KEY_TIER, null)

    /**
     * Folder proyek sebagai path GUEST ("/sdcard/..."). Nilai lama yang
     * tersimpan sebagai path host ("/storage/emulated/0/..." atau path
     * rootfs) dinormalisasi saat dibaca; nilai tak layak (mis. folder
     * config manicode) dianggap belum ada -> pemanggil pakai default
     * [GuestPaths.DEFAULT_PROJECT_GUEST].
     */
    fun projectPath(context: Context): String? =
        GuestPaths.normalizeProjectGuest(prefs(context).getString(KEY_PROJECT, null))

    /** Simpan folder proyek; selalu dinormalisasi ke path guest. */
    fun setProjectPath(context: Context, path: String) {
        val guest = GuestPaths.normalizeProjectGuest(path)
            ?: GuestPaths.DEFAULT_PROJECT_GUEST
        prefs(context).edit().putString(KEY_PROJECT, guest).apply()
    }

    fun lang(context: Context): Lang =
        if (prefs(context).getString(KEY_LANG, "ID") == "EN") Lang.EN else Lang.ID

    fun setLang(context: Context, lang: Lang) {
        prefs(context).edit().putString(KEY_LANG, lang.name).apply()
    }

    fun photoPath(context: Context): String? = prefs(context).getString(KEY_PHOTO, null)

    fun setPhotoPath(context: Context, path: String?) {
        prefs(context).edit().putString(KEY_PHOTO, path).apply()
    }
}
