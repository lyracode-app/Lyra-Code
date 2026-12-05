package com.yukisoffd.lyracode.plugins

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import com.combo.core.model.PluginInfo
import com.lyracode.plugin.api.LyraPluginManifest
import com.yukisoffd.lyracode.BuildConfig
import com.yukisoffd.lyracode.R
import org.json.JSONObject
import java.io.File

internal data class PluginMetadata(
    val name: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val sizeBytes: Long?,
    val apiVersion: Int?,
    val minLyraCodeVersion: String?,
    val minAndroidSdk: Int?,
    val description: String?,
)

internal data class InstalledPluginDetails(
    val metadata: PluginMetadata,
    val icon: Drawable?,
    val priority: Int?,
)

internal fun readInstalledPluginDetails(context: Context, plugin: PluginInfo): InstalledPluginDetails {
    val file = File(plugin.path)
    val pm = context.packageManager
    val app = pm.getPackageArchiveInfo(file.path, PackageManager.GET_META_DATA)?.applicationInfo?.apply {
        sourceDir = file.path
        publicSourceDir = file.path
    }
    val manifest = try {
        PluginRuntime.readManifest(file)
    } catch (_: Exception) {
        null // The diagnostics action reports invalid or missing manifests.
    }
    val description = app?.metaData?.getString(LyraPluginManifest.DESCRIPTION)?.takeIf { it.isNotBlank() }
        ?: plugin.description.takeIf { it.isNotBlank() }
    val icon = app?.takeIf { it.icon != 0 }?.let { pm.getDrawable(it.packageName, it.icon, it) }
    return InstalledPluginDetails(
        metadata = PluginMetadata(
            name = app?.loadLabel(pm)?.toString() ?: plugin.name,
            packageName = plugin.id,
            versionName = plugin.versionName,
            versionCode = plugin.versionCode,
            sizeBytes = file.length().takeIf { it > 0 },
            apiVersion = manifest?.optInt("version")?.takeIf { it > 0 },
            minLyraCodeVersion = manifest?.optString(LyraPluginManifest.MIN_LYRA_CODE_VERSION)?.takeIf { it.isNotBlank() },
            minAndroidSdk = app?.minSdkVersion,
            description = description,
        ),
        icon = icon,
        priority = manifest?.optInt(LyraPluginManifest.PRIORITY),
    )
}

@Suppress("DEPRECATION")
internal val PackageInfo.pluginVersionCode: Long
    get() = if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()

private val versionPattern = Regex("[0-9]{1,9}\\.[0-9]{1,9}\\.[0-9]{1,9}")

internal fun isLyraVersion(value: String) = versionPattern.matches(value)

internal fun supportsLyraVersion(minimum: String, host: String = BuildConfig.VERSION_NAME): Boolean {
    val hostVersion = host.substringBefore('-').substringBefore('+')
    if (!isLyraVersion(minimum) || !isLyraVersion(hostVersion)) return false
    val minimumParts = minimum.split('.').map(String::toInt)
    val hostParts = hostVersion.split('.').map(String::toInt)
    for (index in minimumParts.indices) {
        if (hostParts[index] != minimumParts[index]) return hostParts[index] > minimumParts[index]
    }
    return true
}

internal fun JSONObject.requireCompatibleLyraVersion() {
    if (!has(LyraPluginManifest.MIN_LYRA_CODE_VERSION)) return
    val minimum = opt(LyraPluginManifest.MIN_LYRA_CODE_VERSION) as? String
    if (minimum == null || !isLyraVersion(minimum)) throw PluginFailure(R.string.plugins_error_min_lyra_format)
    if (!supportsLyraVersion(minimum)) throw PluginFailure(R.string.plugins_error_min_lyra, minimum)
}
