package com.yukisoffd.lyracode.plugins

import android.app.Application
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.system.Os
import android.util.Log
import com.combo.core.model.PluginInfo
import com.combo.core.runtime.PluginManager
import com.combo.core.runtime.installer.InstallerManager.InstallResult
import com.yukisoffd.lyracode.BuildConfig
import com.yukisoffd.lyracode.R
import kotlinx.coroutines.sync.withLock
import java.io.File

internal class PluginInstaller(private val app: Application) {
    private val rollbackDirectory = app.noBackupFilesDir.resolve("plugin-rollbacks")

    private fun rollback(id: String) = rollbackDirectory.resolve("${Uri.encode(id)}.apk")

    fun canRestore(plugin: PluginInfo): Boolean {
        val saved = rollback(plugin.id)
        return saved.isFile && app.packageManager.getPackageArchiveInfo(saved.path, 0)?.let {
            it.packageName == plugin.id && it.pluginVersionCode < plugin.versionCode
        } == true
    }

    suspend fun importApk(uri: Uri, debugReload: Boolean, generation: String?, updateId: String?) = withTemporaryApk { apk ->
        val input = app.contentResolver.openInputStream(uri) ?: throw PluginFailure(R.string.plugins_error_read_apk)
        input.use { source -> apk.outputStream().use { source.copyTo(it) } }
        install(apk, generation, debugReload = debugReload, updateId = updateId)
    }

    suspend fun download(plugin: CatalogPlugin, generation: String?, update: Boolean) = withTemporaryApk { apk ->
        check(plugin.isCompatible() && plugin.downloadUrl != null)
        PluginCatalog.download(plugin, apk)
        install(apk, generation, expected = plugin, updateId = plugin.metadata.packageName.takeIf { update })
    }

    suspend fun restore(plugin: PluginInfo, generation: String?) {
        val file = rollback(plugin.id)
        if (!file.isFile) throw PluginFailure(R.string.plugins_error_no_restore)
        install(file, generation, restoreId = plugin.id)
    }

    suspend fun remove(plugin: PluginInfo) = PluginRuntime.operations.withLock {
        val generation = PluginRecovery.generation(app)
        if (PluginRecovery.allows(app, generation, plugin.id)) PluginRuntime.unload(plugin.id)
        if (!PluginManager.installerManager.uninstallPlugin(plugin.id)) {
            throw PluginFailure(R.string.plugins_error_uninstall, plugin.id)
        }
        PluginRuntime.invalidate()
        rollback(plugin.id).delete()
        PluginRecovery.forget(app, generation, plugin.id)
    }

    private inline fun <T> withTemporaryApk(action: (File) -> T): T {
        val apk = File.createTempFile("combo-", ".apk", app.cacheDir)
        try {
            return action(apk)
        } finally {
            apk.delete()
        }
    }

    private suspend fun install(
        apk: File,
        generation: String?,
        debugReload: Boolean = false,
        expected: CatalogPlugin? = null,
        updateId: String? = null,
        restoreId: String? = null,
    ) = PluginRuntime.operations.withLock {
        if (PluginRecovery.generation(app) != generation) throw PluginFailure(R.string.plugins_error_recovery_changed)
        val archive = signedArchive(apk) ?: throw PluginFailure(R.string.plugins_error_invalid_apk)
        val id = archive.packageName
        val versionCode = archive.pluginVersionCode
        val installed = PluginManager.getAllInstallPlugins().firstOrNull { it.id == id }
        val restoring = restoreId != null
        if (restoring && (id != restoreId || installed == null || versionCode >= installed.versionCode)) {
            throw PluginFailure(R.string.plugins_error_no_restore)
        }
        if (expected != null && (id != expected.metadata.packageName || versionCode != expected.metadata.versionCode)) {
            throw PluginFailure(R.string.plugins_error_catalog_apk)
        }
        if (updateId != null && id != updateId) throw PluginFailure(R.string.plugins_error_update_package, updateId)
        if (updateId != null && installed == null) throw PluginFailure(R.string.plugins_error_disabled, id)
        if (debugReload && (!BuildConfig.DEBUG || installed == null)) {
            throw PluginFailure(R.string.plugins_error_reload_installed)
        }
        if (installed != null && !restoring && !debugReload && versionCode <= installed.versionCode) {
            throw PluginFailure(R.string.plugins_error_version_not_newer)
        }

        val signers = archive.apkSigners()
        if (signers.isEmpty()) throw PluginFailure(R.string.plugins_error_invalid_apk)
        if (installed != null && signers != signedArchive(File(installed.path))?.apkSigners()) {
            throw PluginFailure(R.string.plugins_error_signer)
        }
        val appInfo = archive.applicationInfo ?: throw PluginFailure(R.string.plugins_error_invalid_apk)
        if (appInfo.minSdkVersion > Build.VERSION.SDK_INT) {
            throw PluginFailure(R.string.plugins_error_min_android, "${appInfo.minSdkVersion}")
        }
        PluginExtension(id, id, PluginRuntime.readManifest(apk), apk = apk)
        PluginRuntime.checkIdle(id)
        val wasLoaded = PluginManager.getPluginInstance(id) != null
        val keepPreviousVersion = installed != null && !debugReload && !restoring
        // Stage beside the saved APK so publishing the completed update uses an atomic rename.
        val previous = if (installed != null && (wasLoaded || keepPreviousVersion)) {
            check(rollbackDirectory.mkdirs() || rollbackDirectory.isDirectory)
            rollbackDirectory.resolve("${Uri.encode(id)}.pending.apk")
        } else null
        try {
            if (previous != null) File(requireNotNull(installed).path).copyTo(previous, overwrite = true)
            val result = installWithComboLite(apk, forceOverwrite = debugReload || restoring)
            if (installed == null) PluginRecovery.allow(app, generation, id)
            PluginRuntime.invalidate()
            if (wasLoaded && PluginRecovery.allows(app, PluginRecovery.generation(app), id) && !PluginManager.launchPlugin(id)) {
                recoverFailedLaunch(id, previous)
            }
            when {
                keepPreviousVersion -> Os.rename(requireNotNull(previous).path, rollback(id).path)
                restoring || installed == null -> rollback(id).delete()
            }
            PluginRuntime.report(id, when {
                restoring -> PluginFailure(R.string.plugins_report_restored, result.versionName)
                debugReload -> PluginFailure(R.string.plugins_report_reloaded)
                else -> PluginFailure(R.string.plugins_report_installed, result.versionName)
            })
        } finally {
            previous?.delete()
        }
    }

    private suspend fun installWithComboLite(apk: File, forceOverwrite: Boolean): PluginInfo =
        when (val result = PluginManager.installerManager.installPlugin(apk, forceOverwrite = forceOverwrite)) {
            is InstallResult.Success -> result.pluginInfo
            is InstallResult.Failure -> {
                Log.w("LyraPlugins", "ComboLite installation failed: ${result.reason}", result.exception)
                throw PluginFailure(R.string.plugins_error_install)
            }
        }

    private suspend fun recoverFailedLaunch(id: String, previous: File?): Nothing {
        val restored = previous != null &&
            PluginManager.installerManager.installPlugin(previous, forceOverwrite = true) is InstallResult.Success
        PluginRuntime.invalidate()
        val restarted = restored && PluginManager.launchPlugin(id)
        if (!restarted) PluginManager.setPluginEnabled(id, false)
        throw PluginFailure(when {
            !restored -> R.string.plugins_error_rollback_failed
            !restarted -> R.string.plugins_error_rollback_disabled
            else -> R.string.plugins_error_rollback_restored
        })
    }

    @Suppress("DEPRECATION")
    private fun signedArchive(apk: File): PackageInfo? {
        val flags = PackageManager.GET_SIGNATURES or if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else 0
        return app.packageManager.getPackageArchiveInfo(apk.path, flags)
    }

    @Suppress("DEPRECATION")
    private fun PackageInfo.apkSigners() = if (Build.VERSION.SDK_INT >= 28 && signingInfo != null) {
        signingInfo?.apkContentsSigners.orEmpty().toSet()
    } else signatures.orEmpty().toSet()
}
