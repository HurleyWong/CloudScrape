package com.cloudscrape.app

import android.content.Context
import androidx.core.content.edit
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.*
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.cloudscrape.app.ui.*
import java.util.Locale
import androidx.lifecycle.lifecycleScope
import com.cloudscrape.app.update.UpdateFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.runtime.CompositionLocalProvider
import com.cloudscrape.app.ui.theme.AppearanceSettings
import com.cloudscrape.app.ui.theme.LocalAppearance

class MainActivity : ComponentActivity() {
    private val vm by viewModels<LibraryViewModel>()
    override fun attachBaseContext(base: Context) {
        val code = base.getSharedPreferences("ui",0).getString("locale","").orEmpty()
        super.attachBaseContext(if (code.isBlank()) base else base.createConfigurationContext(
            Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag(code)) }))
    }
    private fun handleCallback(value: Intent?) {
        if (value?.action == Intent.ACTION_VIEW) {
            val url = value.dataString ?: return
            value.data = null
            vm.callback(url)
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleCallback(intent)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleCallback(intent)
        if (savedInstanceState == null) lifecycleScope.launch(Dispatchers.IO) {
            UpdateFiles(applicationContext).clearInstalled()
        }
        // Compose supplies the surface below the navigation bar. Avoid a second
        // contrast scrim derived from the device theme when the user overrides it.
        enableEdgeToEdge(navigationBarStyle = SystemBarStyle.light(
            android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT
        ))
        val prefs = getSharedPreferences("ui", MODE_PRIVATE)
        val appearance = AppearanceSettings(prefs)
        setContent {
            CompositionLocalProvider(LocalAppearance provides appearance) {
                CloudApp(vm) { code ->
                    prefs.edit { putString("locale",code) }
                    recreate()
                }
            }
        }
    }
}
