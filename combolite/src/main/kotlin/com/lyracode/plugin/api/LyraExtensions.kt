package com.lyracode.plugin.api

import androidx.compose.runtime.Composable
import org.json.JSONObject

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
