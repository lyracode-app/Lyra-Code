package com.yukisoffd.lyracode.plugins

import com.yukisoffd.lyracode.R
import org.json.JSONObject
import java.util.Locale

internal enum class CapabilityKind(val id: String, val deadlineMillis: Long) {
    Tool("agent.tool", 20_000),
    Web("web.provider", 20_000),
    Model("model.provider", 45_000),
    Hook("operation.hook", 1_000),
    Service("plugin.service", 5_000),
    Content("ui.content", 5_000),
    Theme("ui.theme", 0),
    Layout("ui.layout", 0),
    Usage("ui.message_usage", 0),
    Text("ui.text", 0),
    Translation("ui.translation", 0),
}

internal enum class ContributionMode { Add, Replace, Disable }

internal data class Capability(
    val kind: CapabilityKind,
    val key: String,
    val target: String,
    val mode: ContributionMode,
    val config: JSONObject,
)

internal data class CapabilityBinding(val plugin: PluginExtension, val capability: Capability) {
    val address: CapabilityAddress
        get() = CapabilityAddress(plugin.id, plugin.versionCode, plugin.revision, capability.kind, capability.key)

}

internal data class CapabilityAddress(
    val pluginId: String,
    val versionCode: Long,
    val revision: String,
    val kind: CapabilityKind,
    val key: String,
) {
    fun toJson(): JSONObject = JSONObject().put("pluginId", pluginId).put("versionCode", versionCode)
        .put("revision", revision).put("type", kind.id).put("name", key)

    companion object {
        fun read(json: JSONObject) = CapabilityAddress(json.getString("pluginId"), json.getLong("versionCode"),
            json.getString("revision"), CapabilityKind.entries.first { it.id == json.getString("type") }, json.getString("name"))
    }
}

internal const val WEB_SEARCH_TOOL = "web_search"
internal const val WEB_READ_TOOL = "read_web_page"
internal const val MODEL_OPERATION = "model.request"
internal const val TOOL_OPERATION = "agent.tool"
internal val replaceableWebTools = setOf(WEB_SEARCH_TOOL, WEB_READ_TOOL)
internal val capabilityKey = Regex("[a-z][a-z0-9_]{0,38}")
private val toolTarget = Regex("[a-zA-Z0-9_]{1,64}")
private val contentTarget = Regex("(?:[a-z][a-z0-9_]*\\.)+(?:[a-z][a-z0-9_]*|\\*)")

internal fun parseCapabilities(manifest: JSONObject, publicName: (String) -> String): List<Capability> {
    if (!manifest.has("capabilities")) return emptyList()
    val entries = manifest.getJSONArray("capabilities")
    val keys = mutableSetOf<Pair<CapabilityKind, String>>()
    return List(entries.length()) { index ->
        val entry = entries.getJSONObject(index)
        val type = entry.getString("type")
        val kind = CapabilityKind.entries.firstOrNull { it.id == type }
            ?: throw PluginFailure(R.string.plugins_api_unknown_capability, type.take(100))
        val key = entry.getString("name")
        require(key.matches(capabilityKey) && keys.add(kind to key)) { "Invalid or duplicate capability: ${kind.id}/$key" }
        val mode = when (val modeName = entry.optString("mode", if (kind == CapabilityKind.Web) "replace" else "add")) {
            "add" -> ContributionMode.Add
            "replace" -> ContributionMode.Replace
            "disable" -> ContributionMode.Disable
            else -> error("Unsupported capability mode: $modeName")
        }
        val target = when (kind) {
            CapabilityKind.Tool -> {
                if (mode == ContributionMode.Add) {
                    require(entry.getJSONObject("parameters").optString("type") == "object")
                    require(entry.getString("description").isNotBlank())
                    publicName(key)
                } else entry.getString("target").also { require(it.matches(toolTarget)) }
            }
            CapabilityKind.Web -> {
                require(mode != ContributionMode.Add) { "web.provider must replace or disable the web backend" }
                "web"
            }
            CapabilityKind.Model -> {
                require(mode == ContributionMode.Add && PluginText.read(entry.get("label")).hasText)
                require(validProtocolPath(entry.optString("defaultPath", "/chat")))
                publicName(key)
            }
            CapabilityKind.Hook -> {
                require(mode == ContributionMode.Add)
                val events = entry.getJSONArray("events")
                require(events.length() > 0 && (0 until events.length()).map(events::getString).all { it == "before" || it == "after" })
                entry.getString("target").also { require(it in setOf(MODEL_OPERATION, TOOL_OPERATION)) }
            }
            CapabilityKind.Service -> {
                require(mode == ContributionMode.Add && entry.getInt("apiVersion") > 0)
                key
            }
            CapabilityKind.Content -> entry.getString("target").also {
                require(it.length <= 100 && it.matches(contentTarget)) { "Invalid UI target: $it" }
                if (mode != ContributionMode.Disable) validatePluginContent(entry.getJSONObject("content"))
            }
            CapabilityKind.Theme, CapabilityKind.Layout, CapabilityKind.Usage -> {
                require(mode == ContributionMode.Add)
                entry.getJSONObject("value")
                kind.id
            }
            CapabilityKind.Text -> entry.getString("target").also {
                require(mode == ContributionMode.Add && it.matches(Regex("[a-zA-Z][a-zA-Z0-9_]{0,127}")))
                require(entry.getString("value").length <= 4096)
            }
            CapabilityKind.Translation -> {
                require(mode == ContributionMode.Add)
                validateTranslationCapability(entry)
            }
        }
        val config = when (kind) {
            CapabilityKind.Theme, CapabilityKind.Layout, CapabilityKind.Usage -> entry.getJSONObject("value")
            else -> entry
        }
        Capability(kind, key, target, mode, config)
    }
}

internal fun validProtocolPath(path: String) = path.startsWith('/') && !path.startsWith("//")

internal class CapabilityRegistry(plugins: List<PluginExtension>) {
    private val entries = plugins.inExtensionOrder().flatMap { plugin ->
        plugin.capabilities.map { CapabilityBinding(plugin, it) }
    }
    private val byKind = entries.groupBy { it.capability.kind }
    private val languagePacks = plugins.inExtensionOrder().flatMap(PluginExtension::translations).groupBy(PluginTranslation::locale)

    val languages: List<PluginTranslation> = languagePacks.values.map { it.first() }.sortedBy { it.locale }

    fun translations(locale: String): List<PluginTranslation> = languagePacks[locale].orEmpty()

    fun find(address: CapabilityAddress) = entries.firstOrNull { it.address == address }

    fun find(kind: CapabilityKind, target: String) = byKind[kind].orEmpty().firstOrNull {
        it.capability.target == target && it.capability.mode == ContributionMode.Add
    }

    fun service(pluginId: String, name: String, minimumVersion: Int): CapabilityBinding? =
        byKind[CapabilityKind.Service].orEmpty().find {
            it.plugin.id == pluginId && it.capability.key == name && minimumVersion > 0 &&
                it.capability.config.getInt("apiVersion") >= minimumVersion
        }

    fun toolOverride(tool: String): CapabilityBinding? = entries.firstOrNull {
        val action = it.capability
        when (action.kind) {
            CapabilityKind.Tool -> action.mode != ContributionMode.Add && action.target == tool
            CapabilityKind.Web -> tool in replaceableWebTools
            else -> false
        }
    }

    fun hooks(target: String, event: String): List<CapabilityBinding> =
        byKind[CapabilityKind.Hook].orEmpty().filter {
            val events = it.capability.config.getJSONArray("events")
            it.capability.target == target && (0 until events.length()).any { index -> events.getString(index) == event }
        }

    fun hasTexts() = CapabilityKind.Text in byKind

    fun text(resourceKey: String, locale: Locale): String? =
        byKind[CapabilityKind.Text].orEmpty().firstOrNull {
            val language = it.capability.config.optString("locale")
            it.capability.target == resourceKey &&
                (language.isEmpty() || language.equals(locale.toLanguageTag(), true) || language.equals(locale.language, true))
        }?.capability?.config?.getString("value")

    fun content(target: String): List<CapabilityBinding> {
        val matching = byKind[CapabilityKind.Content].orEmpty().filter {
            val name = it.capability.target
            name == target || (name.endsWith(".*") && target.startsWith(name.dropLast(1)))
        }.sortedWith(compareByDescending<CapabilityBinding> { it.plugin.priority }
            .thenByDescending { it.capability.target == target }.thenBy { it.plugin.id }.thenBy { it.capability.key })
        val override = matching.firstOrNull { it.capability.mode != ContributionMode.Add }
        if (override?.capability?.mode == ContributionMode.Disable) return listOf(override)
        return listOfNotNull(override) + matching.filter { it.capability.mode == ContributionMode.Add }
    }

    fun resolves(binding: CapabilityBinding, target: String): Boolean = when (binding.capability.kind) {
        CapabilityKind.Tool -> if (binding.capability.mode == ContributionMode.Add) find(CapabilityKind.Tool, target)?.address == binding.address
            else toolOverride(target)?.address == binding.address
        CapabilityKind.Web -> toolOverride(target)?.address == binding.address
        CapabilityKind.Content -> content(target).any { it.address == binding.address }
        else -> binding.capability.target == target
    }
}
