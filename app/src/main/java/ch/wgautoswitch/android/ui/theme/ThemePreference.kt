package ch.wgautoswitch.android.ui.theme

import android.content.Context
import androidx.core.content.edit

/**
 * Stores the chosen look in app-private SharedPreferences. Excluded from any backup
 * like everything else (allowBackup = false). Read once per activity start – tiny.
 */
class ThemePreference(context: Context) {
    private val prefs = context.getSharedPreferences("ui", Context.MODE_PRIVATE)

    var mode: ThemeMode
        get() = ThemeMode.entries.firstOrNull { it.name == prefs.getString(KEY, null) } ?: ThemeMode.SYSTEM
        set(value) = prefs.edit { putString(KEY, value.name) }

    private companion object {
        const val KEY = "theme"
    }
}
