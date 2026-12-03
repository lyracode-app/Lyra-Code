package com.yukisoffd.lyracode.plugins

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.util.Log
import com.combo.core.component.activity.BaseHostActivity
import com.combo.core.api.IPluginEntryClass
import com.combo.core.model.PluginInfo
import com.combo.core.runtime.PluginManager
import com.combo.core.runtime.ValidationStrategy
import com.lyracode.plugin.api.LyraCapabilityPlugin
import com.lyracode.plugin.api.LyraPluginHost
import com.yukisoffd.lyracode.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlin.coroutines.resume

internal object PluginRuntime {
    private val initialization = Mutex()
    private lateinit var application: Application
    val operations = Mutex()
    private var indexedPlugins = emptyList<PluginInfo>()
    private var index = emptyList<PluginExtension>()
    private var incompatible = emptyMap<String, Throwable>()
    private val messages = ConcurrentHashMap<String, PluginFailure>()
    private val activeCalls = mutableSetOf<String>()
    private val workers = ThreadPoolExecutor(0, 16, 30, TimeUnit.SECONDS, SynchronousQueue()) { task ->
        Thread(task, "LyraPluginCallback").apply { isDaemon = true }
    }

    suspend fun initialize(app: Application) = initialization.withLock {
        application = app
        if (!PluginManager.isInitialized) {
            PluginManager.initialize(app)
            PluginManager.proxyManager.setHostActivity(BaseHostActivity::class.java)
            PluginManager.setValidationStrategy(ValidationStrategy.UserGrant)
            PluginManager.authorizationManager.setAuthorizationHandler(PluginAuthorization(app))
        }
    }

    private fun checkAvailable(id: String) {
        if (!PluginRecovery.allows(application, PluginRecovery.generation(application), id)) {
            throw PluginFailure(R.string.plugins_error_disabled, id)
        }
        if (PluginManager.getAllInstallPlugins().none { it.enabled && it.id == id }) throw PluginFailure(R.string.plugins_error_disabled, id)
        if (id in activeCalls) throw PluginFailure(R.string.plugins_error_busy, id)
        requireSupported(id)
        if (extensions().none { it.id == id }) throw PluginFailure(R.string.plugins_error_dependencies, id)
    }

    private suspend fun entry(id: String): IPluginEntryClass {
        if (PluginManager.getPluginInstance(id) == null) {
            if (!PluginManager.launchPlugin(id)) throw PluginFailure(R.string.plugins_error_load, id)
        }
        return PluginManager.getPluginInstance(id) ?: throw PluginFailure(R.string.plugins_error_load, id)
    }

    fun report(id: String, message: PluginFailure) {
        messages[id] = message
    }

    fun diagnostic(context: Context, id: String): String = buildString {
        val plugin = PluginManager.getAllInstallPlugins().firstOrNull { it.id == id }
            ?: throw PluginFailure(R.string.plugins_error_disabled, id)
        fun state(enabled: Boolean) = context.getString(if (enabled) R.string.plugins_state_yes else R.string.plugins_state_no)
        appendLine(context.getString(R.string.plugins_diagnostic_version, "$LYRA_PLUGIN_API", plugin.versionName, "${plugin.versionCode}"))
        val extension = indexedExtension(plugin.id)
        val enabled = plugin.enabled && PluginRecovery.allows(context, PluginRecovery.generation(context), id)
        appendLine(context.getString(R.string.plugins_diagnostic_state, state(enabled), state(PluginManager.getPluginInstance(plugin.id) != null)))
        incompatible[plugin.id]?.let { appendLine(context.pluginError(it)) }
        if (extension != null) {
            val active = extensions()
            appendLine(context.getString(R.string.plugins_diagnostic_active, state(active.any { it.id == plugin.id }), "${extension.priority}"))
            if (extension.dependencies.isNotEmpty()) appendLine(
                context.getString(R.string.plugins_diagnostic_dependencies, extension.dependencies.joinToString { "${it.id} ≥ ${it.minimumVersion}" }),
            )
            val registry = CapabilityRegistry(active)
            for (contribution in extension.capabilities) {
                val kind = contribution.kind
                val mode = context.getString(when (contribution.mode) {
                    ContributionMode.Add -> R.string.plugins_mode_add
                    ContributionMode.Replace -> R.string.plugins_mode_replace
                    ContributionMode.Disable -> R.string.plugins_mode_disable
                })
                appendLine("${kind.id} · ${contribution.key} → ${contribution.target} [$mode]")
                val targets = when {
                    kind == CapabilityKind.Web -> replaceableWebTools
                    kind == CapabilityKind.Tool && contribution.mode != ContributionMode.Add -> setOf(contribution.target)
                    else -> emptySet()
                }
                for (target in targets) registry.toolOverride(target)?.let { appendLine("$target → ${it.plugin.id}") }
            }
        }
        messages[plugin.id]?.let { append(context.pluginError(it)) }
    }

    @Synchronized
    private fun requireSupported(id: String) {
        refreshIndex()
        incompatible[id]?.let { throw it }
        if (index.none { it.id == id }) throw PluginFailure(R.string.plugins_error_disabled, id)
    }

    @Synchronized
    fun indexedExtension(id: String): PluginExtension? {
        refreshIndex()
        return index.firstOrNull { it.id == id }
    }

    @Synchronized
    fun extensions(): List<PluginExtension> {
        val generation = PluginRecovery.generation(application)
        if (PluginRecovery.blocksAll(application, generation)) return emptyList()
        refreshIndex()
        return activePluginExtensions(index, indexedPlugins.filter {
            it.enabled && it.id !in incompatible && PluginRecovery.allows(application, generation, it.id)
        }.associate { it.id to it.versionCode })
    }

    @Synchronized
    fun invalidate() {
        indexedPlugins = emptyList()
        index = emptyList()
        incompatible = emptyMap()
    }

    private fun refreshIndex() {
        val installed = PluginManager.getAllInstallPlugins().sortedBy { it.id }
        if (installed != indexedPlugins) {
            val invalid = mutableMapOf<String, Throwable>()
            index = installed.mapNotNull { plugin ->
                try {
                    val file = File(plugin.path)
                    PluginExtension(plugin.id, plugin.name, readManifest(file), plugin.versionCode, "${file.lastModified()}:${file.length()}", file)
                } catch (e: Exception) {
                    invalid[plugin.id] = e
                    Log.w("LyraPlugins", "Cannot read capabilities for ${plugin.id}", e)
                    null
                }
            }
            incompatible = invalid
            indexedPlugins = installed
        }
    }

    fun readManifest(file: File): JSONObject = ZipFile(file).use { apk ->
        val entry = apk.getEntry("assets/lyra-extension.json") ?: throw PluginFailure(R.string.plugins_manifest_missing)
        require(entry.size in 1..65536) { "Invalid extension manifest size" }
        val bytes = ByteArray(entry.size.toInt())
        java.io.DataInputStream(apk.getInputStream(entry)).use {
            it.readFully(bytes)
            require(it.read() == -1) { "Invalid extension manifest size" }
        }
        JSONObject(bytes.toString(Charsets.UTF_8))
    }

    private fun isIdle(id: String) = id !in activeCalls && PluginManager.getPluginDependentsChain(id).none { it in activeCalls }

    fun checkIdle(id: String) {
        if (!isIdle(id)) throw PluginFailure(R.string.plugins_error_busy, id)
    }

    suspend fun unload(id: String) {
        checkIdle(id)
        PluginManager.getPluginDependentsChain(id).asReversed().forEach { PluginManager.unloadPlugin(it) }
        PluginManager.unloadPlugin(id)
    }

    suspend fun setEnabled(app: Application, id: String, enabled: Boolean, allowFromRecovery: (() -> Unit)? = null) {
        operations.withLock {
            val generation = PluginRecovery.generation(app)
            if (enabled) {
                if (allowFromRecovery == null && !PluginRecovery.allows(app, generation, id)) {
                    throw PluginFailure(R.string.plugins_error_disabled, id)
                }
                requireSupported(id)
                checkIdle(id)
            }
            if (!PluginManager.setPluginEnabled(id, enabled)) throw PluginFailure(R.string.plugins_error_state, id)
            if (enabled) allowFromRecovery?.invoke()
            app.contentResolver.notifyChange(PluginExtensions.uri(app), null)
            if (!enabled && isIdle(id)) unload(id)
        }
    }

    suspend fun <T> invoke(
        app: Application,
        id: String,
        operation: String,
        timeoutMillis: Long,
        chain: List<String> = emptyList(),
        verify: () -> Unit = {},
        callback: (IPluginEntryClass, LyraPluginHost) -> T,
    ): T {
        require(id !in chain && chain.size < 8) { "Recursive plugin call: ${(chain + id).joinToString(" → ")}" }
        require(operation.isNotBlank())
        return try {
            val result = withTimeoutOrNull(timeoutMillis) {
                suspendCancellableCoroutine<Result<T>> { continuation ->
                    val future = workers.submit {
                        try {
                            val value = runBlocking {
                                operations.withLock {
                                    checkAvailable(id)
                                    verify()
                                    activeCalls.add(id)
                                }
                                try {
                                    callback(entry(id), host(app, id, chain + id))
                                } finally {
                                    // Keep this lease until the callback actually returns, even after a deadline.
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                                        operations.withLock { activeCalls.remove(id) }
                                    }
                                }
                            }
                            continuation.resume(Result.success(value))
                        } catch (e: Throwable) {
                            if (e is VirtualMachineError || e is ThreadDeath) throw e
                            continuation.resume(Result.failure(e))
                        }
                    }
                    continuation.invokeOnCancellation { future.cancel(true) }
                }
            } ?: throw PluginFailure(R.string.plugins_error_deadline, operation)
            result.getOrThrow().also {
                report(id, PluginFailure(R.string.plugins_diagnostic_completed, operation))
                Log.i("LyraPlugins", "$id: $operation completed")
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            report(id, PluginFailure(R.string.plugins_diagnostic_failed, operation, e.javaClass.simpleName))
            Log.w("LyraPlugins", "$id: $operation failed (${e.javaClass.simpleName})")
            throw e
        } catch (e: LinkageError) {
            report(id, PluginFailure(R.string.plugins_diagnostic_failed, operation, e.javaClass.simpleName))
            Log.w("LyraPlugins", "$id: $operation failed", e)
            throw e
        }
    }

    private fun host(app: Application, caller: String, chain: List<String>) = object : LyraPluginHost {
        override fun callService(pluginId: String, name: String, minimumVersion: Int, request: JSONObject): JSONObject {
            val from = extensions().firstOrNull { it.id == caller } ?: error("Plugin unavailable: $caller")
            require(from.dependencies.any { it.id == pluginId }) { "Dependency is undeclared: $pluginId" }
            val service = CapabilityRegistry(extensions()).service(pluginId, name, minimumVersion)
                ?: error("Service unavailable: $pluginId/$name v$minimumVersion")
            return runBlocking {
                invokeCapability(app, service, name, request, chain)
            }
        }

        private fun checkControl(pluginId: String) {
            require(pluginId !in chain && indexedExtension(pluginId)?.controllers?.contains(caller) == true) {
                "Plugin control is not authorized: $caller → $pluginId"
            }
        }

        override fun isPluginEnabled(pluginId: String): Boolean {
            checkControl(pluginId)
            return PluginRecovery.allows(app, PluginRecovery.generation(app), pluginId) &&
                PluginManager.getAllInstallPlugins().any { it.id == pluginId && it.enabled }
        }

        override fun setPluginEnabled(pluginId: String, enabled: Boolean) {
            checkControl(pluginId)
            // ComboLite identifies callers from the current stack. Submit the authorized
            // operation on a host dispatcher rather than invoking its HOST API on a plugin stack.
            runBlocking(Dispatchers.IO) { setEnabled(app, pluginId, enabled) }
        }
    }

    suspend fun invokeCapability(
        app: Application,
        binding: CapabilityBinding,
        target: String,
        request: JSONObject,
        chain: List<String> = emptyList(),
    ): JSONObject {
        val capability = binding.capability
        val kind = capability.kind
        require(kind.deadlineMillis > 0) { "Static capability cannot be called: ${kind.id}" }
        if (capability.mode == ContributionMode.Disable) throw PluginFailure(R.string.plugins_error_capability_disabled, target)
        if (request.toString().length > PLUGIN_IPC_CHARS) throw PluginFailure(R.string.plugins_request_too_large)
        val address = binding.address
        return invoke(app, address.pluginId, "${kind.id}/${capability.key}", kind.deadlineMillis, chain, verify = {
            val registry = CapabilityRegistry(extensions())
            val current = registry.find(address)
            if (current == null || !registry.resolves(current, target)) throw PluginFailure(R.string.plugins_error_changed, target)
        }) { entry, host ->
            val adapter = entry as? LyraCapabilityPlugin ?: throw PluginFailure(R.string.plugins_error_entry, address.pluginId)
            val payload = JSONObject(request.toString()).put("target", target)
            val result = if (kind == CapabilityKind.Model) {
                // Transport errors may contain provider credentials.
                try {
                    adapter.invokeCapability(kind.id, capability.key, payload, host)
                } catch (e: Exception) {
                    throw PluginFailure(R.string.plugins_diagnostic_failed, capability.key, e.javaClass.simpleName)
                }
            } else adapter.invokeCapability(kind.id, capability.key, payload, host)
            if (result.toString().length > PLUGIN_IPC_CHARS) throw PluginFailure(R.string.plugins_result_too_large)
            result
        }
    }
}

/** The plugin process owns ComboLite's registry and class loaders. Only this app can call it. */
class PluginExtensionProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle = runBlocking(Dispatchers.IO) {
        val reply = Bundle()
        try {
            val app = requireNotNull(context).applicationContext as Application
            PluginRuntime.initialize(app)
            when (method) {
                "catalog" -> {
                    val entries = JSONArray()
                    val all = PluginRuntime.extensions()
                    val offset = arg?.toIntOrNull()?.coerceIn(0, all.size) ?: 0
                    val batch = all.drop(offset).take(2)
                    batch.forEach {
                        entries.put(JSONObject().put("id", it.id).put("name", it.name).put("manifest", it.manifest)
                            .put("versionCode", it.versionCode).put("revision", it.revision)
                            .put("apkPath", it.apk?.path?.takeIf { _ -> it.translations.isNotEmpty() }))
                    }
                    reply.putString("entries", entries.toString())
                    if (offset + batch.size < all.size) reply.putInt("next", offset + batch.size)
                }
                "capability" -> {
                    val name = requireNotNull(arg)
                    val args = JSONObject(requireNotNull(extras?.getString("arguments")))
                    val binding = CapabilityRegistry(PluginRuntime.extensions()).find(CapabilityAddress.read(args))
                        ?: throw PluginFailure(R.string.plugins_error_changed, name)
                    val result = PluginRuntime.invokeCapability(app, binding, name, args.getJSONObject("request"))
                    reply.putString("result", result.toString())
                }
                else -> error("Unknown plugin operation: $method")
            }
        } catch (e: PluginFailure) {
            reply.putInt("errorId", e.id)
            reply.putStringArray("errorArguments", e.arguments)
        } catch (e: Exception) {
            Log.w("LyraPlugins", "Plugin request failed: $method/$arg", e)
            reply.putInt("errorId", R.string.plugins_error_logs)
            reply.putStringArray("errorArguments", arrayOf(e.javaClass.simpleName))
        } catch (e: LinkageError) {
            reply.putInt("errorId", R.string.plugins_error_logs)
            reply.putStringArray("errorArguments", arrayOf(e.javaClass.simpleName))
        } catch (e: AssertionError) {
            reply.putInt("errorId", R.string.plugins_error_logs)
            reply.putStringArray("errorArguments", arrayOf(e.javaClass.simpleName))
        }
        reply
    }

    override fun getType(uri: Uri): String? = null
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = throw UnsupportedOperationException()
}
