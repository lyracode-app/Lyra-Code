package com.yukisoffd.lyracode.plugins

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.lifecycle.lifecycleScope
import com.yukisoffd.lyracode.PredictiveBackStyle
import com.yukisoffd.lyracode.R
import com.yukisoffd.lyracode.data.AppSettings
import com.yukisoffd.lyracode.localizedContext
import com.yukisoffd.lyracode.rememberPredictiveBackGestureState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val LANGUAGE_MODE = "com.yukisoffd.lyracode.plugin.LANGUAGE_MODE"
private const val FOLLOW_BACK_EDGE = "com.yukisoffd.lyracode.plugin.FOLLOW_BACK_EDGE"
private var lastPluginBackEdgePreference: Boolean? = null

internal fun Intent.withPluginPagePreferences(context: Context): Intent {
    val settings = AppSettings(context)
    return putExtra(LANGUAGE_MODE, settings.languageMode).putExtra(FOLLOW_BACK_EDGE, settings.followPluginBackEdge())
}

internal fun Intent.pluginLanguageMode() = getStringExtra(LANGUAGE_MODE)

abstract class LocalizedPluginActivity : ComponentActivity() {
    private var localizedResources: Resources? = null
    private var languageMode: String? = null
    protected open val supportsPageBackAnimation: Boolean get() = false
    internal var followsBackEdge = false
        private set

    override fun getResources(): Resources = localizedResources ?: super.getResources()

    override fun onCreate(savedInstanceState: Bundle?) {
        followsBackEdge = supportsPageBackAnimation && intent.followsPluginBackEdge(this)
        if (followsBackEdge) setTheme(R.style.Theme_LyraCode_PluginEdgeBack)
        val mode = intent.pluginLanguageMode() ?: lastLanguageMode ?: AppSettings(this).languageMode
        languageMode = mode
        lastLanguageMode = mode
        if (mode != AppSettings.LANGUAGE_SYSTEM) localizedResources = baseContext.localizedContext(mode).resources
        super.onCreate(savedInstanceState)
        if (followsBackEdge) enablePluginBackPreview()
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
        if ((mode != null && mode != languageMode) ||
            (supportsPageBackAnimation && followsBackEdge != intent.followsPluginBackEdge(this))) {
            recreate()
        }
    }

    companion object {
        // The plugin process can outlive an app language change. Use the last explicit
        // selection for a dialog launched by ComboLite inside that process.
        private var lastLanguageMode: String? = null
    }
}

internal fun AppSettings.followPluginBackEdge() =
    predictiveBackEnabled && predictiveBackStyle == PredictiveBackStyle.FOLLOW_EDGE

internal fun Intent.followsPluginBackEdge(context: Context): Boolean {
    if (hasExtra(FOLLOW_BACK_EDGE)) {
        return getBooleanExtra(FOLLOW_BACK_EDGE, false).also { lastPluginBackEdgePreference = it }
    }
    return lastPluginBackEdgePreference ?: AppSettings(context).followPluginBackEdge()
}

@Composable
internal fun LocalizedPluginActivity.rememberPluginWindowBack(enabled: Boolean = true) =
    rememberPredictiveBackGestureState(enabled = enabled && followsBackEdge, retainCompletedState = true) {
        finishPluginBackGesture()
    }

internal fun ComponentActivity.enablePluginBackPreview() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setTranslucent(true)
    enableEdgeToEdge()
}

internal fun ComponentActivity.finishPluginBackGesture() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0)
    }
    finish()
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
