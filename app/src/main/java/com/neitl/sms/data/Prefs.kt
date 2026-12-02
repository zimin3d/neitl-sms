package com.neitl.sms.data

import android.content.Context
import com.neitl.sms.ui.ThemeId

class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var themeId: ThemeId
        get() = ThemeId.fromId(sp.getString(KEY_THEME, ThemeId.OLED.id))
        set(value) {
            sp.edit().putString(KEY_THEME, value.id).apply()
        }

    companion object {
        private const val PREFS_NAME = "neitl_sms_prefs"
        private const val KEY_THEME = "theme_id"
    }
}
