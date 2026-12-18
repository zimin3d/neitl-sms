package com.neitl.sms.data

import android.content.Context
import android.content.Intent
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

    fun getFontScale(): Float = sp.getFloat(KEY_FONT_SCALE, 1.0f).coerceIn(0.85f, 1.6f)

    fun isBoldText(): Boolean = sp.getBoolean(KEY_BOLD_TEXT, false)

    fun adoptSyncedTypography(intent: Intent?): Boolean {
        if (intent == null) return false
        var changed = false
        val editor = sp.edit()
        if (intent.hasExtra(EXTRA_FONT_SCALE)) {
            val scale = intent.getFloatExtra(EXTRA_FONT_SCALE, 1.0f).coerceIn(0.85f, 1.6f)
            if (scale != getFontScale()) {
                editor.putFloat(KEY_FONT_SCALE, scale)
                changed = true
            }
        }
        if (intent.hasExtra(EXTRA_BOLD_TEXT)) {
            val bold = intent.getBooleanExtra(EXTRA_BOLD_TEXT, false)
            if (bold != isBoldText()) {
                editor.putBoolean(KEY_BOLD_TEXT, bold)
                changed = true
            }
        }
        if (changed) editor.apply()
        return changed
    }

    companion object {
        const val EXTRA_THEME = "com.neitl.EXTRA_THEME"
        const val EXTRA_FONT_SCALE = "com.neitl.EXTRA_FONT_SCALE"
        const val EXTRA_BOLD_TEXT = "com.neitl.EXTRA_BOLD_TEXT"
        private const val PREFS_NAME = "neitl_sms_prefs"
        private const val KEY_THEME = "theme_id"
        private const val KEY_THEME_EXPLICIT = "theme_explicit"
        private const val KEY_FONT_SCALE = "font_scale"
        private const val KEY_BOLD_TEXT = "bold_text"
    }
}
