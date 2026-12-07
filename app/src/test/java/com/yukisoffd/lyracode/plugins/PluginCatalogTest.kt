package com.yukisoffd.lyracode.plugins

import com.combo.core.model.PluginInfo
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PluginCatalogTest {
    private val source = "https://example.org/plugins.json".toHttpUrl()

    @Test fun acceptsBothCatalogShapesAndKeepsValidEntries() {
        val valid = release(6, link = "https://example.org/releases/plugin.apk?token=demo")
        val invalid = release(7).put("versionCode", 7.5)
        val parsed = parsePluginSource(source, """{"plugins":[$invalid,$valid]}""")
        val plugin = parsed.plugins.single()
        assertEquals(1, parsed.invalidEntries)
        assertEquals(6L, plugin.metadata.versionCode)
        assertEquals(plugin.link, plugin.downloadUrl)
        assertNull(plugin.logoUrl)
        assertTrue(plugin.matches("example.plugin"))
        assertTrue(plugin.matches("MAINTAINER"))
        assertFalse(plugin.matches("other"))
        assertEquals(listOf(plugin), parsePluginSource(source, "[$valid]").plugins)
        assertThrows(IllegalArgumentException::class.java) { parsePluginSource(source, "[$valid] trailing") }
    }

    @Test fun detectsLinkOnlyUpdatesAndUsesDownloadableReleasesForBulkUpdates() {
        val entries = listOf(
            release(4).put("downloadUrl", "https://example.org/v4.apk"),
            release(6).put("downloadUrl", "https://example.org/v6.apk"),
            release(7).put("minAndroidSdk", 36).put("downloadUrl", "https://example.org/v7.apk"),
            release(8).put("apiVersion", 4).put("downloadUrl", "https://example.org/v8.apk"),
            release(9).put("minLyraCodeVersion", "4.10.0").put("downloadUrl", "https://example.org/v9.apk"),
            release(10),
            release(11).put("packageName", "org.uninstalled.plugin").put("downloadUrl", "https://example.org/v11.apk"),
        )
        val parsed = parsePluginSource(source, entries.joinToString(",", "[", "]"))
        val installed = PluginInfo("org.example.plugin", "Example", 0, 4, "1.0", "", "", "", false, 0)
        val compatible: (CatalogPlugin) -> Boolean = {
            it.isCompatible(androidSdk = 35) { required -> supportsLyraVersion(required, "4.4.0-beta.1") }
        }
        val detected = parsed.plugins.pluginUpdates(listOf(installed), requireDownload = false, compatible = compatible)
        val downloadable = parsed.plugins.pluginUpdates(listOf(installed), compatible = compatible)
        assertEquals(10L, detected.single().metadata.versionCode)
        assertNull(detected.single().downloadUrl)
        assertEquals(6L, downloadable.single().metadata.versionCode)
        assertTrue(parsed.plugins.pluginUpdates(listOf(installed.copy(versionCode = 10)), requireDownload = false,
            compatible = compatible).isEmpty())
    }

    @Test fun validatesMinimumLyraVersionWhileSupportingExistingApi3Plugins() {
        assertTrue(supportsLyraVersion("4.4.0", "4.4.0-debug"))
        assertTrue(supportsLyraVersion("4.9.0", "4.10.1"))
        assertFalse(supportsLyraVersion("4.10.0", "4.9.9"))
        assertFalse(supportsLyraVersion("4.4", "4.4.0"))
        PluginExtension("org.example.plugin", "Example", JSONObject("""{"version":3}"""))
        val future = assertThrows(PluginFailure::class.java) {
            PluginExtension("org.example.plugin", "Example", JSONObject("""{"version":3,"minLyraCodeVersion":"999.0.0"}"""))
        }
        assertEquals(com.yukisoffd.lyracode.R.string.plugins_error_min_lyra, future.id)
    }

    private fun release(code: Int, link: String = "https://example.org/releases") = JSONObject(
        """{"name":"Example","packageName":"org.example.plugin","versionName":"1.$code","versionCode":$code,
            "sizeBytes":1024,"apiVersion":3,"minLyraCodeVersion":"4.4.0","minAndroidSdk":26,
            "developer":"Maintainer","link":"$link"}""",
    )
}
