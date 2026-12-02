package com.yukisoffd.lyracode.plugins

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PluginTranslationsTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun onlyNewCanonicalLocalesCanBeRegistered() {
        assertEquals("ja-JP", pluginLanguageTag("JA-jp"))
        assertEquals("sr-Latn", pluginLanguageTag("sr-latn"))
        for (tag in listOf("en-US", "zh-Hant", "und", "system", "ja_JP", "ja-x-private", "ja-")) {
            assertNull(tag, pluginLanguageTag(tag))
        }
    }

    @Test fun oneLanguageCanUseMultiplePacksInPriorityOrder() {
        val lower = pack("example.a", 0, """{"nav_tab_settings":"設定","nav_tab_files":"ファイル"}""")
        val higher = pack("example.z", 5, """{"nav_tab_settings":"環境設定","nav_tab_files":" ","nav_tab_ai_chat":null}""")
        val registry = CapabilityRegistry(listOf(lower, higher))
        assertEquals(listOf("ja"), registry.languages.map(PluginTranslation::locale))
        val ordered = registry.translations("ja")
        assertEquals("環境設定", ordered.firstNotNullOfOrNull { it.strings["nav_tab_settings"] })
        assertEquals("ファイル", ordered.firstNotNullOfOrNull { it.strings["nav_tab_files"] })
        assertNull(ordered.firstNotNullOfOrNull { it.strings["nav_tab_ai_chat"] })
        assertTrue(registry.translations("en").isEmpty())
        assertTrue(CapabilityRegistry(emptyList()).languages.isEmpty())
    }

    @Test fun formatArgumentsCanBeReorderedAndIncompatibleTemplatesFallBack() {
        val base = "Stored %1\$d files in %2\$s"
        val args = arrayOf<Any>(3, "Lyra")
        assertEquals("Lyra に 3 件保存", formatPluginTranslation(base, "%2\$s に %1\$d 件保存", Locale.JAPANESE, args))
        assertNull(formatPluginTranslation(base, "%2\$s に保存", Locale.JAPANESE, args))
        assertNull(formatPluginTranslation(base, "%2\$s に %1\$s 件保存", Locale.JAPANESE, args))
        assertNull(formatPluginTranslation(base, "%2\$s に %1\$d 件保存 %", Locale.JAPANESE, args))
        assertEquals("命中率 25.0%", formatPluginTranslation("Hit rate %1\$.1f%%", "命中率 %1\$.1f%%", Locale.JAPANESE, arrayOf(25.0)))
    }

    @Test fun unreadableTranslationDoesNotInstall() {
        assertThrows(PluginFailure::class.java) { pack("example.missing", 0, null) }
        assertThrows(PluginFailure::class.java) { pack("example.invalid", 0, "{") }
        assertThrows(IllegalArgumentException::class.java) { pack("example.path", 0, "{}", "../ja.json") }
    }

    private fun pack(id: String, priority: Int, dictionary: String?, assetName: String = "ja.json"): PluginExtension {
        val apk = files.newFile("$id.apk")
        ZipOutputStream(apk.outputStream()).use { zip ->
            if (dictionary != null) {
                zip.putNextEntry(ZipEntry("assets/lyra-translations/ja.json"))
                zip.write(dictionary.toByteArray())
                zip.closeEntry()
            }
        }
        val config = JSONObject().put("type", "ui.translation").put("name", "japanese").put("locale", "ja")
            .put("label", "日本語").put("strings", assetName)
        val manifest = JSONObject().put("version", 3).put("priority", priority).put("capabilities", JSONArray().put(config))
        return PluginExtension(id, id, manifest, apk = apk)
    }
}
