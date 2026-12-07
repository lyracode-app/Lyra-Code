package com.yukisoffd.lyracode.plugins

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import com.combo.core.model.PluginInfo
import com.yukisoffd.lyracode.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.util.concurrent.TimeUnit

internal data class CatalogPlugin(
    val metadata: PluginMetadata,
    val developer: String,
    val source: HttpUrl,
    val link: HttpUrl,
    val logoUrl: HttpUrl?,
    val downloadUrl: HttpUrl?,
) {
    val key = "${source}|${metadata.packageName}|${metadata.versionCode}"

    fun matches(query: String): Boolean =
        listOf(metadata.name, metadata.packageName, metadata.description.orEmpty(), developer)
            .any { it.contains(query, ignoreCase = true) }

    fun isCompatible(
        androidSdk: Int = Build.VERSION.SDK_INT,
        supportsVersion: (String) -> Boolean = { supportsLyraVersion(it) },
    ): Boolean =
        metadata.apiVersion == LYRA_PLUGIN_API && androidSdk >= requireNotNull(metadata.minAndroidSdk) &&
            supportsVersion(requireNotNull(metadata.minLyraCodeVersion))
}

internal data class PluginSourceResult(
    val source: HttpUrl,
    val plugins: List<CatalogPlugin> = emptyList(),
    val invalidEntries: Int = 0,
    val error: Exception? = null,
) {
    fun problem(context: Context): String? {
        val detail = when (error) {
            null -> return if (invalidEntries == 0) null
                else context.getString(R.string.plugins_source_invalid_entries, source.toString(), invalidEntries)
            is PluginFailure -> context.pluginError(error)
            is java.io.IOException -> context.getString(R.string.plugins_source_unreachable)
            else -> context.getString(R.string.plugins_source_bad_json)
        }
        return context.getString(R.string.plugins_source_failed, source.toString(), detail)
    }
}

internal fun pluginWebUrl(value: String): HttpUrl? = value.trim().toHttpUrlOrNull()
    ?.takeIf { it.username.isEmpty() && it.password.isEmpty() }

internal fun parsePluginSource(source: HttpUrl, content: String): PluginSourceResult {
    val reader = JSONTokener(content.removePrefix("\uFEFF"))
    val entries = when (val root = reader.nextValue()) {
        is JSONArray -> root
        is JSONObject -> root.getJSONArray("plugins")
        else -> error("Expected a plugins array")
    }
    require(reader.nextClean() == '\u0000') { "Unexpected content after the catalog" }
    var invalid = 0
    val plugins = buildList {
        for (index in 0 until entries.length()) {
            try {
                add(entries.getJSONObject(index).readCatalogPlugin(source))
            } catch (_: org.json.JSONException) {
                invalid++
            } catch (_: IllegalArgumentException) {
                invalid++
            }
        }
    }
    return PluginSourceResult(source, plugins.distinctBy(CatalogPlugin::key), invalidEntries = invalid)
}

private val packagePattern = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")

private fun JSONObject.readCatalogPlugin(source: HttpUrl): CatalogPlugin {
    fun text(key: String): String = (get(key) as? String)?.trim()?.takeIf { it.isNotEmpty() }
        ?: throw IllegalArgumentException("Invalid $key")
    fun positiveLong(key: String): Long = when (val value = get(key)) {
        is Int, is Long -> (value as Number).toLong().also { require(it > 0) }
        else -> throw IllegalArgumentException("Invalid $key")
    }
    fun positiveInt(key: String) = positiveLong(key).also { require(it <= Int.MAX_VALUE) }.toInt()
    fun url(key: String) = requireNotNull(pluginWebUrl(text(key)))

    val link = url("link")
    return CatalogPlugin(
        metadata = PluginMetadata(
            name = text("name"),
            packageName = text("packageName").also { require(packagePattern.matches(it)) },
            versionName = text("versionName"),
            versionCode = positiveLong("versionCode"),
            sizeBytes = positiveLong("sizeBytes"),
            apiVersion = positiveInt("apiVersion"),
            minLyraCodeVersion = text("minLyraCodeVersion").also { require(isLyraVersion(it)) },
            minAndroidSdk = positiveInt("minAndroidSdk"),
            description = if (isNull("description")) null else (get("description") as? String
                ?: throw IllegalArgumentException("Invalid description")).trim().takeIf { it.isNotEmpty() },
        ),
        developer = text("developer"),
        source = source,
        link = link,
        logoUrl = if (isNull("logoUrl")) null else url("logoUrl"),
        downloadUrl = if (isNull("downloadUrl")) {
            link.takeIf { it.encodedPath.endsWith(".apk", ignoreCase = true) }
        } else url("downloadUrl"),
    )
}

internal fun List<CatalogPlugin>.pluginUpdates(
    installed: List<PluginInfo>,
    requireDownload: Boolean = true,
    compatible: (CatalogPlugin) -> Boolean = { it.isCompatible() },
): List<CatalogPlugin> {
    val versions = installed.associate { it.id to it.versionCode }
    return filter { plugin ->
        val installedVersion = versions[plugin.metadata.packageName]
        installedVersion != null && plugin.metadata.versionCode > installedVersion &&
            (!requireDownload || plugin.downloadUrl != null) && compatible(plugin)
    }.sortedWith(compareByDescending<CatalogPlugin> { it.metadata.versionCode }.thenByDescending { it.downloadUrl != null })
        .distinctBy { it.metadata.packageName }
}

internal object PluginCatalog {
    private val client = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()
    private val downloads = client.newBuilder().callTimeout(5, TimeUnit.MINUTES).build()

    suspend fun load(sources: List<HttpUrl>): List<PluginSourceResult> = coroutineScope {
        sources.map { source ->
            async {
                try {
                    val content = client.read(source) { it.limitedBytes(2_097_152) }
                    parsePluginSource(source, content.toString(Charsets.UTF_8))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    PluginSourceResult(source, error = e)
                }
            }
        }.awaitAll()
    }

    fun logo(url: HttpUrl): Bitmap? {
        val bytes = client.read(url) { it.limitedBytes(1_048_576) }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 192) options.inSampleSize *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    suspend fun download(plugin: CatalogPlugin, file: File) {
        val size = requireNotNull(plugin.metadata.sizeBytes)
        val context = currentCoroutineContext()
        downloads.read(requireNotNull(plugin.downloadUrl)) { body ->
            if (body.contentLength() >= 0 && body.contentLength() != size) {
                throw PluginFailure(R.string.plugins_error_download_size)
            }
            val source = body.source()
            file.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var written = 0L
                while (true) {
                    context.ensureActive()
                    val count = source.read(buffer)
                    if (count < 0) break
                    if (count > size - written) throw PluginFailure(R.string.plugins_error_download_size)
                    output.write(buffer, 0, count)
                    written += count
                }
                if (written != size) throw PluginFailure(R.string.plugins_error_download_size)
            }
        }
    }

    private inline fun <T> OkHttpClient.read(url: HttpUrl, consume: (ResponseBody) -> T): T =
        newCall(Request.Builder().url(url).build()).execute().use {
            if (!it.isSuccessful) throw PluginFailure(R.string.plugins_source_http, "${it.code}")
            consume(requireNotNull(it.body))
        }

    private fun ResponseBody.limitedBytes(limit: Long): ByteArray {
        val input = source()
        if (input.request(limit + 1)) throw PluginFailure(R.string.plugins_source_too_large)
        return input.readByteArray()
    }
}
