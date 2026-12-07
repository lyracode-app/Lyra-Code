package com.yukisoffd.lyracode.plugins

import android.app.Application
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.combo.core.api.IPluginEntryClass
import com.combo.core.model.PluginInfo
import com.combo.core.runtime.PluginManager
import com.yukisoffd.lyracode.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import org.json.JSONArray

internal class PluginManagerViewModel(private val app: Application) : AndroidViewModel(app) {
    private val installer = PluginInstaller(app)
    private val preferences = app.getSharedPreferences("plugin_sources", Application.MODE_PRIVATE)
    private var refreshJob: Job? = null

    var plugins by mutableStateOf(emptyList<PluginInfo>())
        private set
    var sources by mutableStateOf(readSources())
        private set
    var sourceResults by mutableStateOf<List<PluginSourceResult>?>(null)
        private set
    var loadingSources by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var messages by mutableStateOf(emptyList<String>())
        private set
    var error by mutableStateOf<Throwable?>(null)
        private set
    var opened by mutableStateOf<Pair<PluginInfo, IPluginEntryClass>?>(null)
        private set
    var diagnostics by mutableStateOf<String?>(null)
        private set

    val catalog: List<CatalogPlugin>
        get() = sourceResults.orEmpty().flatMap { it.plugins }
    val updates: List<CatalogPlugin>
        get() = catalog.pluginUpdates(plugins, requireDownload = false)

    private val catalogObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refreshPlugins()
    }

    init {
        app.contentResolver.registerContentObserver(PluginExtensions.uri(app), false, catalogObserver)
        perform {}
    }

    override fun onCleared() {
        app.contentResolver.unregisterContentObserver(catalogObserver)
        super.onCleared()
    }

    private fun readSources(): List<HttpUrl> {
        val saved = preferences.getString("sources", null) ?: return emptyList()
        return try {
            val array = JSONArray(saved)
            List(array.length()) { pluginWebUrl(array.getString(it)) }.filterNotNull()
        } catch (e: org.json.JSONException) {
            Log.w("LyraPlugins", "Invalid saved plugin sources", e)
            emptyList()
        }
    }

    fun saveSources(urls: List<HttpUrl>) {
        if (urls == sources) return
        sources = urls
        preferences.edit().putString("sources", JSONArray(urls.map(HttpUrl::toString)).toString()).apply()
        messages = emptyList()
        sourceResults = null
        refreshSources()
    }

    fun refreshSources() {
        refreshJob?.cancel()
        val urls = sources
        loadingSources = urls.isNotEmpty()
        refreshJob = viewModelScope.launch {
            sourceResults = withContext(Dispatchers.IO) { PluginCatalog.load(urls) }
            loadingSources = false
        }
    }

    fun ensureSources() {
        if (sourceResults == null && !loadingSources && !busy) refreshSources()
    }

    private fun refreshPlugins() {
        if (!PluginManager.isInitialized) return
        val generation = PluginRecovery.generation(app)
        plugins = PluginManager.getAllInstallPlugins().map {
            if (it.enabled && !PluginRecovery.allows(app, generation, it.id)) it.copy(enabled = false) else it
        }.sortedBy { it.name }
        val openInfo = opened?.first ?: return
        if (plugins.none { it.enabled && it.id == openInfo.id && it.versionCode == openInfo.versionCode }) opened = null
    }

    private fun perform(changesCatalog: Boolean = false, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        messages = emptyList()
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    PluginRuntime.initialize(app)
                    action()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reportError(e)
            } catch (e: LinkageError) {
                reportError(e)
            } catch (e: AssertionError) {
                reportError(e)
            } finally {
                refreshPlugins()
                if (changesCatalog) app.contentResolver.notifyChange(PluginExtensions.uri(app), null)
                busy = false
            }
        }
    }

    private fun reportError(failure: Throwable) {
        Log.w("LyraPlugins", "Plugin manager operation failed", failure)
        error = failure
    }

    fun install(uri: Uri, debugReload: Boolean = false, updateId: String? = null) {
        val generation = PluginRecovery.generation(app)
        perform(changesCatalog = true) { installer.importApk(uri, debugReload, generation, updateId) }
    }

    fun download(plugin: CatalogPlugin, update: Boolean) {
        val generation = PluginRecovery.generation(app)
        perform(changesCatalog = true) { installer.download(plugin, generation, update) }
    }

    private fun runWithFreshSources(changesCatalog: Boolean = false, action: suspend (List<PluginSourceResult>) -> Unit) {
        if (busy) return
        val urls = sources
        refreshJob?.cancel()
        loadingSources = false
        perform(changesCatalog = changesCatalog) {
            val results = PluginCatalog.load(urls)
            withContext(Dispatchers.Main.immediate) { sourceResults = results }
            action(results)
        }
    }

    fun checkUpdates(context: Context) = runWithFreshSources { results ->
        val updates = results.flatMap { it.plugins }
            .pluginUpdates(PluginManager.getAllInstallPlugins(), requireDownload = false)
        val summary = when {
            results.none { it.error == null } -> context.getString(R.string.plugins_check_failed)
            updates.isEmpty() -> context.getString(R.string.plugins_check_none)
            else -> context.getString(R.string.plugins_check_found, updates.size)
        }
        val sourceProblems = results.mapNotNull { it.problem(context) }
        withContext(Dispatchers.Main.immediate) { messages = listOf(summary) + sourceProblems }
    }

    fun updateAll(context: Context) {
        val generation = PluginRecovery.generation(app)
        runWithFreshSources(changesCatalog = true) { results ->
            val updates = results.flatMap { it.plugins }.pluginUpdates(PluginManager.getAllInstallPlugins())
            val failures = mutableListOf<String>()
            var completed = 0
            for (plugin in updates) {
                try {
                    installer.download(plugin, generation, update = true)
                    completed++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("LyraPlugins", "Update failed for ${plugin.metadata.packageName}", e)
                    failures += context.getString(R.string.plugins_update_item_failed, plugin.metadata.name, context.pluginError(e))
                }
            }
            val summary = if (updates.isEmpty()) context.getString(R.string.plugins_no_updates)
                else context.getString(R.string.plugins_update_summary, completed, updates.size)
            val sourceProblems = results.mapNotNull { it.problem(context) }
            withContext(Dispatchers.Main.immediate) { messages = listOf(summary) + failures + sourceProblems }
        }
    }

    fun canRestore(plugin: PluginInfo) = installer.canRestore(plugin)

    fun restore(plugin: PluginInfo) {
        val generation = PluginRecovery.generation(app)
        perform(changesCatalog = true) { installer.restore(plugin, generation) }
    }

    fun open(plugin: PluginInfo) = perform {
        val entry = PluginRuntime.invoke(app, plugin.id, "open", 5_000) { instance, _ -> instance }
        withContext(Dispatchers.Main.immediate) { opened = plugin to entry }
    }

    fun closePlugin() { opened = null }
    fun closeDiagnostics() { diagnostics = null }
    fun showDiagnostics(context: Context, plugin: PluginInfo) = perform {
        val detail = PluginRuntime.diagnostic(context, plugin.id)
        withContext(Dispatchers.Main.immediate) { diagnostics = detail }
    }

    fun setEnabled(plugin: PluginInfo, enabled: Boolean) {
        val generation = PluginRecovery.generation(app)
        perform {
            PluginRuntime.setEnabled(app, plugin.id, enabled) { PluginRecovery.allow(app, generation, plugin.id) }
        }
    }

    fun remove(plugin: PluginInfo) = perform(changesCatalog = true) { installer.remove(plugin) }
}
