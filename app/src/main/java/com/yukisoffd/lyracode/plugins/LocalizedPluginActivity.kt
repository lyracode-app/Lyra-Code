package com.yukisoffd.lyracode.plugins

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import com.yukisoffd.lyracode.data.AppSettings
import com.yukisoffd.lyracode.installNonPredictiveBackFallback
import com.yukisoffd.lyracode.localizedContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val LANGUAGE_MODE = "com.yukisoffd.lyracode.plugin.LANGUAGE_MODE"
private const val PREDICTIVE_BACK_ENABLED = "com.yukisoffd.lyracode.plugin.PREDICTIVE_BACK_ENABLED"
private var lastPluginPredictiveBackEnabled: Boolean? = null

internal fun Intent.withPluginPagePreferences(context: Context): Intent {
    val settings = AppSettings(context)
    return putExtra(LANGUAGE_MODE, settings.languageMode).putExtra(PREDICTIVE_BACK_ENABLED, settings.predictiveBackEnabled)
}

internal fun Intent.pluginLanguageMode() = getStringExtra(LANGUAGE_MODE)
internal fun Intent.pluginPredictiveBackEnabled(): Boolean? =
    if (hasExtra(PREDICTIVE_BACK_ENABLED)) getBooleanExtra(PREDICTIVE_BACK_ENABLED, false) else null

abstract class LocalizedPluginActivity : ComponentActivity() {
    private var localizedResources: Resources? = null
    private var languageMode: String? = null
    protected open val usesPredictiveBackPreference: Boolean get() = false
    private var windowBackFallback: OnBackPressedCallback? = null

    override fun getResources(): Resources = localizedResources ?: super.getResources()

    override fun onCreate(savedInstanceState: Bundle?) {
        val mode = intent.pluginLanguageMode() ?: lastLanguageMode ?: AppSettings(this).languageMode
        languageMode = mode
        lastLanguageMode = mode
        if (mode != AppSettings.LANGUAGE_SYSTEM) localizedResources = baseContext.localizedContext(mode).resources
        super.onCreate(savedInstanceState)
        if (usesPredictiveBackPreference) {
            windowBackFallback = installNonPredictiveBackFallback(intent.resolvePluginPredictiveBackEnabled(this))
        }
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
        setIntent(intent)
        windowBackFallback?.isEnabled = !intent.resolvePluginPredictiveBackEnabled(this)
        if (mode != null && mode != languageMode) recreate()
    }

    companion object {
        // The plugin process can outlive an app language change. Use the last explicit
        // selection for a dialog launched by ComboLite inside that process.
        private var lastLanguageMode: String? = null
    }
}

internal fun Intent.resolvePluginPredictiveBackEnabled(context: Context): Boolean {
    // Plugin pages can launch each other in :plugins, where SharedPreferences can be stale.
    pluginPredictiveBackEnabled()?.let {
        lastPluginPredictiveBackEnabled = it
        return it
    }
    return lastPluginPredictiveBackEnabled ?: AppSettings(context).predictiveBackEnabled
}
