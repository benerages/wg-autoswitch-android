package ch.wgautoswitch.android.ui

import android.content.Context
import androidx.core.content.edit

/**
 * Hints the user has closed, in the same app-private "ui" SharedPreferences as the theme
 * (excluded from backups like everything else).
 */
class HintPreference(context: Context) {
    private val prefs = context.getSharedPreferences("ui", Context.MODE_PRIVATE)

    /** "Always-on VPN is off" on the status tab; Settings keeps showing the state. */
    var alwaysOnDismissed: Boolean
        get() = prefs.getBoolean(KEY_ALWAYS_ON, false)
        set(value) = prefs.edit { putBoolean(KEY_ALWAYS_ON, value) }

    private companion object {
        const val KEY_ALWAYS_ON = "hint_always_on_dismissed"
    }
}
