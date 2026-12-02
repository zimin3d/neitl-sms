package com.neitl.sms.data

import android.content.Context
import com.neitl.sms.ui.ThemeId

class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var themeId: ThemeId
        get() = ThemeId.fromId(sp.getString(KEY_THEME, ThemeId.OLED.id))
        set(value) {
            sp.edit()
                .putString(KEY_THEME, value.id)
                .putBoolean(KEY_THEME_EXPLICIT, true)
                .apply()
        }

    val hasUserExplicitTheme: Boolean
        get() = sp.getBoolean(KEY_THEME_EXPLICIT, false)

    /**
     * Adopts an external theme ID passed from NEITL Launcher (`com.neitl.EXTRA_THEME`)
     * only if the user has not explicitly chosen a theme inside NEITL SMS.
     */
    fun adoptExternalThemeIfNotOverridden(rawThemeId: String?): Boolean {
        if (hasUserExplicitTheme || rawThemeId.isNullOrBlank()) return false
        val matched = ThemeId.entries.firstOrNull { it.id.equals(rawThemeId.trim(), ignoreCase = true) }
            ?: return false
        if (matched == themeId) return false
        sp.edit().putString(KEY_THEME, matched.id).apply()
        return true
    }

    companion object {
        const val EXTRA_THEME = "com.neitl.EXTRA_THEME"
        private const val PREFS_NAME = "neitl_sms_prefs"
        private const val KEY_THEME = "theme_id"
        private const val KEY_THEME_EXPLICIT = "theme_explicit"
    }
}
