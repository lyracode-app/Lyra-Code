package com.yukisoffd.lyracode.plugins

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.lyracode.plugin.api.LyraPluginManifest
import com.yukisoffd.lyracode.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

internal const val LYRA_PLUGIN_API = LyraPluginManifest.API_VERSION
internal const val PLUGIN_IPC_CHARS = 192_000

internal data class PluginTool(val key: String, val function: JSONObject) {
    val name: String get() = function.getString("name")
}
internal data class PluginProtocol(val id: String, val key: String, val label: PluginText, val defaultPath: String)
internal data class PluginDependency(val id: String, val minimumVersion: Long)
internal data class PluginExtension(
    val id: String,
    val name: String,
    val manifest: JSONObject,
    val versionCode: Long = 0,
    val revision: String = "",
    val apk: File? = null,
) {
    init {
        val version = manifest.optInt("version")
        val minimum = manifest.optInt("minHostApi", version)
        if (maxOf(version, minimum) > LYRA_PLUGIN_API) {
            throw PluginFailure(R.string.plugins_api_needs_newer_host, "${maxOf(version, minimum)}", "$LYRA_PLUGIN_API")
        }
        if (version <= 0) throw PluginFailure(R.string.plugins_api_missing, "$LYRA_PLUGIN_API")
        if (version != LYRA_PLUGIN_API) {
            throw PluginFailure(R.string.plugins_api_not_supported, "$version", "$LYRA_PLUGIN_API")
        }
        if (minimum != LYRA_PLUGIN_API) throw PluginFailure(R.string.plugins_api_invalid_minimum, "$LYRA_PLUGIN_API")
        manifest.requireCompatibleLyraVersion()
    }

    private val namespace = MessageDigest.getInstance("SHA-256").digest(id.toByteArray())
        .take(8).joinToString("") { "%02x".format(it) }
    private fun publicName(key: String) = "plugin_${namespace}_$key"

    val priority = manifest.optInt(LyraPluginManifest.PRIORITY).also { require(it in -100..100) }
    val dependencies = manifest.optJSONArray("dependencies")?.let { items ->
        List(items.length()) { index ->
            val item = items.getJSONObject(index)
            PluginDependency(item.getString("id"), item.optLong("minVersionCode", 1)).also {
                require(it.id.isNotBlank() && it.id != id && it.minimumVersion > 0)
            }
        }.also { require(it.map(PluginDependency::id).distinct().size == it.size) }
    }.orEmpty()
    val controllers = strings("allowControlBy").toSet()
    val capabilities = parseCapabilities(manifest, ::publicName).also { entries ->
        require(entries.count { it.kind == CapabilityKind.Web } <= 1) { "A plugin can register one web provider" }
        require(entries.filter { it.kind == CapabilityKind.Tool }.distinctBy { it.target }.size ==
            entries.count { it.kind == CapabilityKind.Tool }) { "Duplicate tool target in $id" }
        for (kind in listOf(CapabilityKind.Theme, CapabilityKind.Layout, CapabilityKind.Usage)) {
            require(entries.count { it.kind == kind } <= 1) { "Duplicate ${kind.id} in $id" }
        }
    }
    val theme = capabilities.find { it.kind == CapabilityKind.Theme }?.config
    val layout = capabilities.find { it.kind == CapabilityKind.Layout }?.config
    val usage = capabilities.find { it.kind == CapabilityKind.Usage }?.config
    val translations = readPluginTranslations(capabilities, apk)
    val tools = capabilities.filter { it.kind == CapabilityKind.Tool && it.mode == ContributionMode.Add }.map {
        PluginTool(it.key, JSONObject().put("name", it.target).put("description", it.config.getString("description"))
            .put("parameters", it.config.getJSONObject("parameters")))
    }
    val protocols = capabilities.filter { it.kind == CapabilityKind.Model }.map {
        PluginProtocol(it.target, it.key, PluginText.read(it.config.get("label")), it.config.optString("defaultPath", "/chat"))
    }

    private fun strings(field: String): List<String> {
        val items = manifest.optJSONArray(field) ?: return emptyList()
        return List(items.length(), items::getString)
    }
}

internal fun List<PluginExtension>.inExtensionOrder(): List<PluginExtension> =
    sortedWith(compareByDescending<PluginExtension> { it.priority }.thenBy { it.id })

// Filter dependencies to a fixed point from the roots. A cycle never becomes active.
internal fun activePluginExtensions(
    candidates: List<PluginExtension>,
    enabledVersions: Map<String, Long>,
): List<PluginExtension> {
    val byId = candidates.associateBy { it.id }
    val active = mutableMapOf<String, Boolean>()
    fun available(id: String, visiting: MutableSet<String>): Boolean {
        active[id]?.let { return it }
        if (!visiting.add(id)) return false
        val extension = byId[id]
        val result = id in enabledVersions && (extension?.dependencies.orEmpty().all {
            (enabledVersions[it.id] ?: 0) >= it.minimumVersion && available(it.id, visiting)
        })
        visiting.remove(id)
        active[id] = result
        return result
    }
    return candidates.filter { available(it.id, mutableSetOf()) }.inExtensionOrder()
}

internal object PluginExtensions {
    private val current = MutableStateFlow<List<PluginExtension>?>(null)
    val active = current.asStateFlow()
    @Volatile
    var registry = CapabilityRegistry(emptyList())
        private set
    private var lastCatalogJson: String? = null
    private val catalogRead = Any()

    fun uri(context: Context): Uri = Uri.parse("content://${context.packageName}.plugin-extensions")

    fun catalog(context: Context): List<PluginExtension> {
        // Do not queue behind an old Binder request while the plugin process is being stopped.
        synchronized(this) {
            if (PluginRecovery.blocksAll(context, PluginRecovery.generation(context))) {
                lastCatalogJson = "[]"
                registry = CapabilityRegistry(emptyList())
                current.value = emptyList()
                return emptyList()
            }
        }
        return synchronized(catalogRead) { refreshCatalog(context) }
    }

    private fun refreshCatalog(context: Context): List<PluginExtension> {
        try {
            val generation = PluginRecovery.generation(context)
            if (PluginRecovery.blocksAll(context, generation)) return emptyList()
            val entries = readCatalog(context)
            val json = entries.toString()
            val previous = synchronized(this) {
                if (json == lastCatalogJson) return current.value.orEmpty()
                current.value.orEmpty()
            }
            if (generation == PluginRecovery.generation(context)) {
                val extensions = List(entries.length()) { i ->
                    val item = entries.getJSONObject(i)
                    val id = item.getString("id")
                    val revision = item.getString("revision")
                    val version = item.getLong("versionCode")
                    previous.find { it.id == id && it.revision == revision && it.versionCode == version }
                        ?: PluginExtension(id, item.getString("name"), item.getJSONObject("manifest"), version, revision,
                            item.optString("apkPath").takeIf { it.isNotEmpty() }?.let(::File))
                }
                val next = CapabilityRegistry(extensions)
                synchronized(this) {
                    if (generation == PluginRecovery.generation(context)) {
                        lastCatalogJson = json
                        registry = next
                        current.value = extensions
                    }
                }
            }
        } catch (e: Exception) {
            Log.w("LyraPlugins", "Could not read plugin extensions", e)
        }
        // A process restart must preserve explicit tool overrides until a new catalog is available.
        return current.value.orEmpty()
    }

    private fun readCatalog(context: Context): JSONArray {
        // Most installations have no plugins. Avoid starting another process on a clean installation.
        if (!context.filesDir.resolve(com.combo.core.runtime.installer.InstallerManager.PLUGINS_DIR).isDirectory) return JSONArray()
        val client = context.contentResolver.acquireUnstableContentProviderClient(uri(context))
            ?: error("Plugin process is unavailable")
        return client.use {
            val entries = JSONArray()
            var offset = 0
            do {
                val data = requireNotNull(it.call("catalog", offset.toString(), null))
                data.throwPluginError()
                val batch = JSONArray(data.getString("entries") ?: "[]")
                for (i in 0 until batch.length()) entries.put(batch.getJSONObject(i))
                offset = data.getInt("next", 0)
            } while (offset > 0)
            entries
        }
    }

    suspend fun call(context: Context, binding: CapabilityBinding, target: String, request: JSONObject): JSONObject {
        val generation = PluginRecovery.generation(context)
        if (!PluginRecovery.allows(context, generation, binding.plugin.id)) {
            throw PluginFailure(R.string.plugins_error_disabled, binding.plugin.id)
        }
        val result = invoke(context, "capability", target, binding.address.toJson().put("request", request))
        if (PluginRecovery.generation(context) != generation) {
            throw PluginFailure(R.string.plugins_error_disabled, binding.plugin.id)
        }
        return JSONObject(result)
    }

    private suspend fun invoke(context: Context, method: String, name: String, args: JSONObject): String =
        withContext(Dispatchers.IO) {
            val input = args.toString()
            if (input.length > PLUGIN_IPC_CHARS) throw PluginFailure(R.string.plugins_request_too_large)
            // An unstable reference keeps a plugin process crash from taking down its client.
            val reply = context.contentResolver.acquireUnstableContentProviderClient(uri(context))?.use {
                it.call(method, name, Bundle().apply { putString("arguments", input) })
            }
            reply?.throwPluginError()
            reply?.getString("result") ?: throw PluginFailure(R.string.plugins_error_no_result)
        }

    private fun Bundle.throwPluginError() {
        val id = getInt("errorId")
        if (id != 0) throw PluginFailure(id, *getStringArray("errorArguments").orEmpty())
    }
}

internal val LocalPluginExtensions = staticCompositionLocalOf { emptyList<PluginExtension>() }

@Composable
internal fun WithPluginExtensions(content: @Composable () -> Unit) {
    val context = LocalContext.current.applicationContext
    val extensions by PluginExtensions.active.collectAsState()
    LaunchedEffect(context) {
        callbackFlow {
            val observer = object : ContentObserver(null) {
                override fun onChange(selfChange: Boolean) { trySend(Unit) }
            }
            context.contentResolver.registerContentObserver(PluginExtensions.uri(context), false, observer)
            trySend(Unit)
            awaitClose { context.contentResolver.unregisterContentObserver(observer) }
        }.conflate().collect {
            withContext(Dispatchers.IO) { PluginExtensions.catalog(context) }
        }
    }
    CompositionLocalProvider(LocalPluginExtensions provides extensions.orEmpty(), content = content)
}
