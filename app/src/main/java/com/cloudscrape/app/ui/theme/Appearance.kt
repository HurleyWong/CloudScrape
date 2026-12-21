package com.cloudscrape.app.ui.theme

import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.core.content.edit

internal enum class Appearance(val key: String) {
    SYSTEM("system"), LIGHT("light"), DARK("dark");

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }

    companion object {
        fun from(key: String?) = entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

// Read once before the first frame, using the same non-sensitive store as app language.
@Stable
internal class AppearanceSettings(private val prefs: SharedPreferences) {
    var mode by mutableStateOf(Appearance.from(prefs.getString("appearance", null)))
        private set

    fun select(value: Appearance) {
        if (mode == value) return
        prefs.edit { putString("appearance", value.key) }
        mode = value
    }
}

internal val LocalAppearance = staticCompositionLocalOf<AppearanceSettings> {
    error("AppearanceSettings is provided by MainActivity")
}
