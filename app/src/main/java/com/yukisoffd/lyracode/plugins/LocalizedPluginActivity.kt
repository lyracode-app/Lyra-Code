package com.yukisoffd.lyracode.plugins

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.yukisoffd.lyracode.data.AppSettings
import com.yukisoffd.lyracode.localizedContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val LANGUAGE_MODE = "com.yukisoffd.lyracode.plugin.LANGUAGE_MODE"

internal fun Intent.withPluginLanguage(context: Context) = putExtra(LANGUAGE_MODE, AppSettings(context).languageMode)

internal fun Intent.pluginLanguageMode() = getStringExtra(LANGUAGE_MODE)

abstract class LocalizedPluginActivity : ComponentActivity() {
    private var localizedResources: Resources? = null
    private var languageMode: String? = null

    override fun getResources(): Resources = localizedResources ?: super.getResources()

    override fun onCreate(savedInstanceState: Bundle?) {
        val mode = intent.pluginLanguageMode() ?: lastLanguageMode ?: AppSettings(this).languageMode
        languageMode = mode
        lastLanguageMode = mode
        if (mode != AppSettings.LANGUAGE_SYSTEM) localizedResources = baseContext.localizedContext(mode).resources
        super.onCreate(savedInstanceState)
        if (pluginLanguageTag(mode) != null) {
            val initial = PluginExtensions.registry.translations(mode)
            lifecycleScope.launch {
                PluginExtensions.active.first { it != null && PluginExtensions.registry.translations(mode) != initial }
                recreate()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val mode = intent.pluginLanguageMode()
        if (mode != null && mode != languageMode) {
            setIntent(intent)
            recreate()
        }
    }

    companion object {
        // The plugin process can outlive an app language change. Use the last explicit
        // selection for a dialog launched by ComboLite inside that process.
        private var lastLanguageMode: String? = null
    }
}
