package com.lyracode.plugin.api

import androidx.compose.runtime.Composable
import org.json.JSONObject

/** Metadata keys in the plugin APK. See the plugin distribution format for the APK and catalog fields. */
object LyraPluginManifest {
    const val API_VERSION = 3
    const val ASSET_PATH = "assets/lyra-extension.json"
    const val MIN_LYRA_CODE_VERSION = "minLyraCodeVersion"
    const val PRIORITY = "priority"
    const val DESCRIPTION = "plugin.description"
}

interface LyraPluginHost {
    fun callService(pluginId: String, name: String, minimumVersion: Int, request: JSONObject): JSONObject
    fun isPluginEnabled(pluginId: String): Boolean
    fun setPluginEnabled(pluginId: String, enabled: Boolean)
}

/** Entry point for executable contributions declared in the API 3 capabilities list. */
interface LyraCapabilityPlugin {
    fun invokeCapability(type: String, name: String, request: JSONObject, host: LyraPluginHost): JSONObject
}

/** Optional full Compose page opened from a ui.content contribution. */
interface LyraPagePlugin {
    @Composable
    fun Page(name: String, target: String)
}
