package com.yukisoffd.lyracode.plugins

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.combo.core.api.IPluginEntryClass
import com.combo.core.model.PluginInfo
import com.combo.core.runtime.PluginManager
import com.yukisoffd.lyracode.R
import com.yukisoffd.lyracode.BuildConfig
import kotlinx.coroutines.sync.withLock
import com.combo.core.runtime.installer.InstallerManager.InstallResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal class PluginManagerViewModel(private val app: Application) : AndroidViewModel(app) {
    var plugins by mutableStateOf(emptyList<PluginInfo>())
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<Throwable?>(null)
        private set
    var opened by mutableStateOf<Pair<PluginInfo, IPluginEntryClass>?>(null)
        private set
    var diagnostics by mutableStateOf<String?>(null)
        private set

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
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    PluginRuntime.initialize(app)
                    action()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("LyraPlugins", "Plugin manager operation failed", e)
                error = e
            } catch (e: LinkageError) {
                android.util.Log.w("LyraPlugins", "Plugin manager linkage error", e)
                error = e
            } catch (e: AssertionError) {
                android.util.Log.w("LyraPlugins", "Plugin manager assertion failed", e)
                error = e
            } finally {
                refreshPlugins()
                if (changesCatalog) app.contentResolver.notifyChange(PluginExtensions.uri(app), null)
                busy = false
            }
        }
    }

    @Suppress("DEPRECATION")
    fun install(uri: Uri, debugReload: Boolean = false, generation: String? = PluginRecovery.generation(app)) = perform(changesCatalog = true) {
        val apk = File.createTempFile("combo-", ".apk", app.cacheDir)
        try {
            val input = app.contentResolver.openInputStream(uri) ?: throw PluginFailure(R.string.plugins_error_read_apk)
            input.use { source -> apk.outputStream().use { source.copyTo(it) } }
            val pm = app.packageManager
            val archive = pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNATURES)
                ?: throw PluginFailure(R.string.plugins_error_invalid_apk)
            val id = archive.packageName
            PluginExtension(id, id, PluginRuntime.readManifest(apk), apk = apk)
            PluginRuntime.operations.withLock {
                PluginRuntime.checkIdle(id)
                val installed = PluginManager.getAllInstallPlugins().firstOrNull { it.id == id }
                if (debugReload && (!BuildConfig.DEBUG || installed == null)) throw PluginFailure(R.string.plugins_error_reload_installed)
                val wasLoaded = PluginManager.getPluginInstance(id) != null
                if (installed != null) {
                    val old = pm.getPackageArchiveInfo(installed.path, PackageManager.GET_SIGNATURES)
                    val signatures = archive.signatures.orEmpty().toSet()
                    if (signatures.isEmpty() || signatures != old?.signatures?.toSet()) {
                        throw PluginFailure(R.string.plugins_error_signer)
                    }
                }
                val backup = if (wasLoaded && installed != null) {
                    File.createTempFile("combo-rollback-", ".apk", app.cacheDir).also { File(installed.path).copyTo(it, overwrite = true) }
                } else null
                try {
                    when (val result = PluginManager.installerManager.installPlugin(apk, forceOverwrite = debugReload)) {
                        is InstallResult.Failure -> {
                            android.util.Log.w("LyraPlugins", "ComboLite installation failed: ${result.reason}", result.exception)
                            throw PluginFailure(R.string.plugins_error_install)
                        }
                        is InstallResult.Success -> {
                            if (installed == null) PluginRecovery.allow(app, generation, id)
                            PluginRuntime.invalidate()
                            if (wasLoaded && !PluginManager.launchPlugin(id)) {
                                val restored = backup != null &&
                                    PluginManager.installerManager.installPlugin(backup, forceOverwrite = true) is InstallResult.Success
                                PluginRuntime.invalidate()
                                val restarted = restored && PluginManager.launchPlugin(id)
                                if (restored && !restarted) PluginManager.setPluginEnabled(id, false)
                                throw PluginFailure(when {
                                    !restored -> R.string.plugins_error_rollback_failed
                                    !restarted -> R.string.plugins_error_rollback_disabled
                                    else -> R.string.plugins_error_rollback_restored
                                })
                            }
                            PluginRuntime.report(id, if (debugReload) PluginFailure(R.string.plugins_report_reloaded)
                                else PluginFailure(R.string.plugins_report_installed, result.pluginInfo.versionName))
                        }
                    }
                } finally {
                    backup?.delete()
                }
            }
        } finally {
            apk.delete()
        }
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

    fun remove(plugin: PluginInfo) = perform(changesCatalog = true) {
        PluginRuntime.operations.withLock {
            val generation = PluginRecovery.generation(app)
            if (PluginRecovery.allows(app, generation, plugin.id)) PluginRuntime.unload(plugin.id)
            if (!PluginManager.installerManager.uninstallPlugin(plugin.id)) throw PluginFailure(R.string.plugins_error_uninstall, plugin.id)
            PluginRecovery.forget(app, generation, plugin.id)
        }
    }
}
