package com.yukisoffd.lyracode.plugins

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.yukisoffd.lyracode.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

internal data class PluginUiNode(
    val type: String,
    val text: PluginText,
    val name: String,
    val style: String,
    val size: Int,
    val spacing: Int,
    val padding: Int,
    val hostAction: Boolean,
    val children: List<PluginUiNode>,
)

internal fun validatePluginContent(json: JSONObject): PluginUiNode {
    var count = 0
    fun parse(node: JSONObject, depth: Int): PluginUiNode {
        require(depth <= 12 && ++count <= 120) { "Plugin content is too large" }
        val type = node.getString("type")
        require(type in setOf("column", "row", "text", "button", "input", "page", "space", "divider")) {
            "Unknown plugin content node: $type"
        }
        val text = PluginText.read(node.opt(if (type == "text") "text" else "label"))
        require(text.default.length <= 16_000 && text.translations.values.all { it.length <= 16_000 }) {
            "Plugin content label is too long"
        }
        val name = node.optString(if (type == "button") "action" else "name")
        if (type in setOf("button", "page", "input")) require(name.matches(capabilityKey)) { "Invalid content name: $name" }
        val items = node.optJSONArray("children")
        if (node.has("children")) require(items != null)
        if (items != null) require(type == "column" || type == "row")
        val children = items?.let { array -> List(array.length()) { parse(array.getJSONObject(it), depth + 1) } }.orEmpty()
        return PluginUiNode(type, text, name, node.optString("style"), node.optInt("size", 8).coerceIn(0, 96),
            node.optInt("spacing", 8).coerceIn(0, 32), node.optInt("padding").coerceIn(0, 48),
            node.optBoolean("hostAction"), children)
    }
    return parse(json, 0)
}

private val LocalPluginContentEnabled = staticCompositionLocalOf { true }
private val contentVariable by lazy { Regex("\\{\\{([a-z][a-z0-9_]*)\\}\\}") }

internal fun contentText(source: String, data: JSONObject): String = buildString {
    val limit = 16_000
    var start = 0
    for (match in contentVariable.findAll(source)) {
        if (length == limit) break
        append(source, start, minOf(match.range.first, start + (limit - length)))
        append(data.optString(match.groupValues[1]).take(limit - length))
        start = match.range.last + 1
    }
    append(source, start, minOf(source.length, start + (limit - length)))
}

@Composable
internal fun WithDefaultPluginContent(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalPluginContentEnabled provides false, content = content)

/** Routes every page or component in a family through the same content contract. */
@Composable
internal fun PluginContentOutlet(
    target: String,
    page: Boolean = false,
    data: (() -> JSONObject)? = null,
    hostActions: Map<String, (JSONObject) -> Unit> = emptyMap(),
    contributionsModifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val extensions = LocalPluginExtensions.current
    val enabled = LocalPluginContentEnabled.current
    val contributions = remember(extensions, enabled, target) {
        if (enabled) CapabilityRegistry(extensions).content(target) else emptyList()
    }
    if (contributions.isEmpty()) {
        content()
        return
    }
    val replacement = contributions.firstOrNull { it.capability.mode != ContributionMode.Add }
    if (target == "app.shell" && replacement != null) {
        val context = LocalContext.current
        BackHandler { context.startActivity(PluginManagerActivity.managementIntent(context)) }
    }
    Column(contributionsModifier.then(if (page) Modifier.fillMaxSize() else Modifier.fillMaxWidth())) {
        if (replacement == null) {
            if (page) Box(Modifier.weight(1f)) { content() } else content()
        }
        for (binding in contributions) {
            if (binding.capability.mode == ContributionMode.Disable) continue
            key(binding.address) {
                val modifier = if (page) {
                    val sized = if (binding == replacement) Modifier.weight(1f) else Modifier
                    sized.fillMaxWidth().then(
                        if (binding == replacement) Modifier.verticalScroll(rememberScrollState())
                        else Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                    )
                } else Modifier.fillMaxWidth()
                PluginContentContribution(binding, target, modifier, data, hostActions)
            }
        }
    }
}

@Composable
private fun PluginContentContribution(
    binding: CapabilityBinding,
    target: String,
    modifier: Modifier,
    data: (() -> JSONObject)?,
    hostActions: Map<String, (JSONObject) -> Unit>,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val configured = remember(binding.address) { validatePluginContent(binding.capability.config.getJSONObject("content")) }
    var content by remember(binding.address) { mutableStateOf(configured) }
    val input = remember(binding.address) { mutableStateMapOf<String, String>() }
    var busy by remember(binding.address) { mutableStateOf(false) }
    var failure by remember(binding.address) { mutableStateOf<String?>(null) }
    val metadata = data?.invoke() ?: JSONObject()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        RenderPluginNode(
            content,
            input,
            busy,
            metadata,
            onAction = { node ->
                val values = JSONObject(input.toMap())
                if (node.hostAction) {
                    val action = hostActions[node.name]
                    if (action == null) failure = context.getString(R.string.plugins_unknown_host_action, node.name) else action(values)
                } else {
                    busy = true
                    failure = null
                    scope.launch {
                        try {
                            val request = JSONObject().put("event", "action").put("action", node.name)
                                .put("values", values).put("data", metadata)
                            val response = PluginExtensions.call(context, binding, target, request)
                            response.optJSONObject("content")?.let { content = validatePluginContent(it) }
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            android.util.Log.w("LyraPlugins", "Content callback failed: $target", e)
                            failure = context.pluginError(e)
                        } finally {
                            busy = false
                        }
                    }
                }
            },
            onPage = { page -> context.startActivity(PluginSurfaceActivity.intent(context, binding.address, target, page)) },
        )
        failure?.let { Text(stringResource(R.string.plugins_failed, it), color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun RenderPluginNode(
    node: PluginUiNode,
    input: MutableMap<String, String>,
    busy: Boolean,
    metadata: JSONObject,
    onAction: (PluginUiNode) -> Unit,
    onPage: (String) -> Unit,
) {
    val modifier = Modifier.padding(node.padding.dp)
    val spacing = Arrangement.spacedBy(node.spacing.dp)
    val text = contentText(node.text.resolve(LocalConfiguration.current.locales[0]), metadata)
    when (node.type) {
        "column" -> Column(modifier.fillMaxWidth(), verticalArrangement = spacing) {
            for (child in node.children) RenderPluginNode(child, input, busy, metadata, onAction, onPage)
        }
        "row" -> Row(modifier.fillMaxWidth(), horizontalArrangement = spacing) {
            for (child in node.children) RenderPluginNode(child, input, busy, metadata, onAction, onPage)
        }
        "text" -> Text(text, modifier, style = when (node.style) {
            "title" -> MaterialTheme.typography.titleLarge
            "label" -> MaterialTheme.typography.labelMedium
            else -> MaterialTheme.typography.bodyMedium
        })
        "button" -> Button(onClick = { onAction(node) }, modifier = modifier, enabled = !busy) { Text(text) }
        "page" -> Button(onClick = { onPage(node.name) }, modifier = modifier) { Text(text) }
        "input" -> OutlinedTextField(
            value = input[node.name].orEmpty(), onValueChange = { input[node.name] = it.take(4096) },
            modifier = modifier.fillMaxWidth(), label = { Text(text) }, singleLine = true,
        )
        "space" -> Spacer(modifier.height(node.size.dp))
        "divider" -> HorizontalDivider(modifier)
    }
}
