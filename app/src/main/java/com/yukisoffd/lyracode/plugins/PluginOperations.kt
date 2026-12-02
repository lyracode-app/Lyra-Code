package com.yukisoffd.lyracode.plugins

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

internal class PluginOperations(
    private val context: Context,
    private val registry: CapabilityRegistry,
) {
    suspend fun before(operation: String, data: JSONObject, apply: (JSONObject) -> Unit = {}): String? {
        for (binding in registry.hooks(operation, "before")) {
            val patch = notify(binding, operation, "before", data) ?: continue
            if (patch.optBoolean("cancel")) return binding.plugin.name
            apply(patch)
        }
        return null
    }

    suspend fun after(operation: String, data: JSONObject, status: String) {
        data.put("status", status)
        for (binding in registry.hooks(operation, "after")) notify(binding, operation, "after", data)
    }

    private suspend fun notify(binding: CapabilityBinding, operation: String, event: String, data: JSONObject): JSONObject? {
        return try {
            PluginExtensions.call(context, binding, operation, JSONObject().put("event", event).put("data", data))
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w("LyraPlugins", "$event hook for $operation failed in ${binding.plugin.id}: ${e.javaClass.simpleName}")
            null
        }
    }
}
