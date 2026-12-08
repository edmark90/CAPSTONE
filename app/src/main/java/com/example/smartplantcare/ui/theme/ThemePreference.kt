package com.example.smartplantcare.ui.theme

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persisted, reactive theme selection. Reads the stored value synchronously on
 * startup so the first frame already uses the correct palette (no flicker).
 */
object AppThemePreference {

    private const val PREFS_NAME = "smartplantcare_settings"
    private const val KEY_APP_THEME = "app_theme"

    private val _theme = MutableStateFlow(AppTheme.DEFAULT)
    val theme: StateFlow<AppTheme> = _theme.asStateFlow()

    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val stored = prefs(context).getString(KEY_APP_THEME, null)
            _theme.value = AppTheme.fromStorage(stored)
            initialized = true
        }
    }

    fun setTheme(context: Context, appTheme: AppTheme) {
        prefs(context).edit().putString(KEY_APP_THEME, appTheme.storageValue).apply()
        _theme.value = appTheme
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
