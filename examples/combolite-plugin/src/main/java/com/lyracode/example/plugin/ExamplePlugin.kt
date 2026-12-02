package com.lyracode.example.plugin

import android.app.Application
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import com.lyracode.plugin.api.LyraCapabilityPlugin
import com.lyracode.plugin.api.LyraPagePlugin
import com.lyracode.plugin.api.LyraPluginHost
import org.json.JSONArray
import org.json.JSONObject

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.combo.core.api.IPluginEntryClass
import com.combo.core.model.PluginContext
import org.koin.core.module.Module

class ExamplePlugin : IPluginEntryClass, LyraCapabilityPlugin, LyraPagePlugin {
    override val pluginModule = emptyList<Module>()
    private lateinit var version: String
    private lateinit var app: Application

    override fun onLoad(context: PluginContext) {
        app = context.application
        version = context.pluginInfo.versionName
    }
    override fun onUnload() = Unit

    private fun powerStatus(): JSONObject {
        val power = app.getSystemService(PowerManager::class.java)
        return JSONObject().put("powerSaveMode", power.isPowerSaveMode)
            .put("interactive", power.isInteractive)
    }

    override fun invokeCapability(type: String, name: String, request: JSONObject, host: LyraPluginHost): JSONObject {
        return when (type) {
            "agent.tool" -> JSONObject().put("content", powerStatus().toString())
            "web.provider" -> {
                val arguments = request.getJSONObject("arguments")
                val content = when (request.getString("target")) {
                    "web_search" -> "Offline search results for ${arguments.getString("query")}"
                    "read_web_page" -> "Offline page preview for ${arguments.getString("url")}"
                    else -> error("Unknown web operation")
                }
                JSONObject().put("content", content)
            }
            "model.provider" -> requestModel(name, request)
            "operation.hook" -> {
                val data = request.getJSONObject("data")
                Log.i("LyraPluginExample", "${request.getString("target")} ${request.getString("event")} " +
                    "model=${data.optString("model")} tool=${data.optString("tool")} status=${data.optString("status")}")
                JSONObject()
            }
            "plugin.service" -> powerStatus()
            "ui.content" -> JSONObject().put("content", browserSettings(powerStatus()))
            else -> error("Unknown capability: $type/$name")
        }
    }

    private fun requestModel(name: String, request: JSONObject): JSONObject {
        require(name == "lyra_demo" && request.getString("endpoint") == "https://example.invalid/reply") {
            "The demo runs offline using https://example.invalid/reply"
        }
        val messages = request.getJSONArray("messages")
        val last = (messages.length() - 1 downTo 0).firstOrNull { index ->
            val message = messages.getJSONObject(index)
            message.optString("role") == "user" && !message.optString("content").startsWith("LYRA_RUNTIME_CONTEXT_SNAPSHOT_V1\n")
        } ?: return JSONObject().put("content", "Lyra Demo")
        val text = messages.getJSONObject(last).optString("content")
        val toolResult = (last + 1 until messages.length()).firstNotNullOfOrNull { index ->
            messages.getJSONObject(index).takeIf { it.optString("role") == "tool" }?.optString("content")
        }
        val reply = JSONObject()
        val webTool = when {
            text.startsWith("/plugin-web ") -> "web_search"
            text.startsWith("/plugin-read ") -> "read_web_page"
            else -> null
        }
        val offered = request.getJSONArray("tools")
        if (request.optString("purpose") == "chat" && webTool != null && toolResult == null &&
            (0 until offered.length()).any { offered.getJSONObject(it).getJSONObject("function").optString("name") == webTool }) {
            val argument = if (webTool == "web_search") "query" else "url"
            reply.put("toolCalls", JSONArray().put(JSONObject().put("id", "offline_web").put("name", webTool)
                .put("arguments", JSONObject().put(argument, text.substringAfter(' ')))))
        } else reply.put("content", "Lyra Demo: ${toolResult ?: text.take(120)}")
        return reply
            .put("usage", JSONObject().put("input_tokens", 16).put("output_tokens", 8).put("cached_input_tokens", 4))
    }

    private fun localized(default: String, simplified: String, traditional: String) =
        JSONObject().put("default", default).put("zh-CN", simplified).put("zh-TW", traditional)

    private fun browserSettings(power: JSONObject): JSONObject {
        val powerSaving = power.getBoolean("powerSaveMode")
        val interactive = power.getBoolean("interactive")
        val title = localized("Offline browser settings", "离线浏览器设置", "離線瀏覽器設定")
        val status = localized(
            "Battery saver: ${if (powerSaving) "on" else "off"} · Screen interactive: ${if (interactive) "yes" else "no"}",
            "省电模式：${if (powerSaving) "开启" else "关闭"} · 屏幕可交互：${if (interactive) "是" else "否"}",
            "省電模式：${if (powerSaving) "開啟" else "關閉"} · 螢幕可互動：${if (interactive) "是" else "否"}",
        )
        return JSONObject().put("type", "column").put("padding", 12).put("children", JSONArray()
            .put(JSONObject().put("type", "text").put("text", title).put("style", "title"))
            .put(JSONObject().put("type", "text").put("text", status))
            .put(JSONObject().put("type", "button").put("action", "power")
                .put("label", localized("Read power state from this plugin", "读取电源状态", "讀取電源狀態")))
            .put(JSONObject().put("type", "page").put("name", "browser")
                .put("label", localized("Open browser demo page", "打开浏览器演示页", "開啟瀏覽器示範頁面"))))
    }

    @Composable
    override fun Content() {
        val context = LocalContext.current
        var clicks by remember { mutableIntStateOf(0) }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.demo_instructions))
            Button(onClick = { clicks++ }) { Text(stringResource(R.string.counter, version, clicks)) }
            Button(onClick = { context.startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS)) }) {
                Text(stringResource(R.string.display_settings))
            }
        }
    }

    @Composable
    override fun Page(name: String, target: String) {
        require(name == "browser")
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.browser))
            Text(stringResource(R.string.opened_from, target))
        }
    }
}
