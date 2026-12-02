package com.yukisoffd.lyracode.plugins

import com.yukisoffd.lyracode.ai.modelUsage
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class PluginExtensionTest {
    private val manifest = """{"version":3,"capabilities":[{"type":"agent.tool","name":"power_status","description":"Read Android power state",
        "parameters":{"type":"object","properties":{"mode":{"type":"string"}}}}]}"""

    @Test fun toolIdentitySurvivesReloadAndSeparatesPackages() {
        fun tool(id: String, label: String) = PluginExtension(id, label, JSONObject(manifest)).tools.single()
        val first = tool("example.one", "Original")
        assertEquals(first.name, tool("example.one", "Renamed").name)
        assertNotEquals(first.name, tool("example.two", "Original").name)
        assertTrue(first.name.matches(Regex("plugin_[a-f0-9]{16}_power_status")))
        assertEquals("power_status", first.key)
        assertEquals("string", first.function.getJSONObject("parameters").getJSONObject("properties")
            .getJSONObject("mode").getString("type"))
    }

    @Test fun rejectsDuplicateAndInvalidToolNames() {
        val data = JSONObject(manifest)
        val tools = data.getJSONArray("capabilities")
        tools.put(tools.getJSONObject(0))
        assertThrows(IllegalArgumentException::class.java) { PluginExtension("example.one", "Example", data) }
        assertThrows(IllegalArgumentException::class.java) {
            PluginExtension("example.one", "Example", JSONObject(manifest.replace("power_status", "bad.name")))
        }
    }

    @Test fun themeOnlyPluginsNeedNoExecutableExtensions() {
        val ext = extension("example.theme", """{"version":3,"capabilities":[
            {"type":"ui.theme","name":"theme","value":{"light":{"primary":"#005B54"}}}]}""")
        assertTrue(ext.tools.isEmpty())
        assertEquals("#005B54", ext.theme!!.getJSONObject("light").getString("primary"))
    }

    @Test fun onlyApi3ManifestsAreAccepted() {
        assertThrows(PluginFailure::class.java) { extension("future", """{"version":3,"minHostApi":4}""") }
        assertThrows(PluginFailure::class.java) { extension("old", """{"version":1}""") }
        assertThrows(PluginFailure::class.java) { extension("old", """{"version":2}""") }
        assertThrows(PluginFailure::class.java) { extension("missing", """{}""") }
        assertThrows(PluginFailure::class.java) { extension("invalid", """{"version":3,"minHostApi":2}""") }
        assertThrows(PluginFailure::class.java) { extension("unknown", """{"version":3,"capabilities":[{"type":"future.example","name":"future"}]}""") }
        assertTrue(extension("current", """{"version":3,"minHostApi":3}""").capabilities.isEmpty())
    }

    @Test fun conflictingOverridesHaveOneStableWinner() {
        val replace = extension("a", """{"version":3,"capabilities":[{"type":"agent.tool","target":"web_search","mode":"replace","name":"lookup"}]}""")
        val disable = extension("b", """{"version":3,"capabilities":[{"type":"agent.tool","target":"web_search","mode":"disable","name":"pause"}]}""")
        val prioritised = extension("c", """{"version":3,"priority":1,"capabilities":[{"type":"agent.tool","target":"web_search","mode":"disable","name":"pause"}]}""")
        assertEquals("lookup", CapabilityRegistry(listOf(disable, replace)).toolOverride(WEB_SEARCH_TOOL)?.capability?.key)
        assertEquals(ContributionMode.Disable, CapabilityRegistry(listOf(replace, prioritised, disable)).toolOverride(WEB_SEARCH_TOOL)?.capability?.mode)
        assertEquals("a", CapabilityRegistry(listOf(replace)).toolOverride(WEB_SEARCH_TOOL)?.plugin?.id)
    }

    @Test fun dependenciesRequireEnabledCompatibleVersionsAndRejectCycles() {
        val bridge = extension("bridge", """{"version":3,"dependencies":[{"id":"base","minVersionCode":2}]}""")
        val consumer = extension("consumer", """{"version":3,"dependencies":[{"id":"bridge"}]}""")
        val cycle1 = extension("cycle1", """{"version":3,"dependencies":[{"id":"cycle2"}]}""")
        val cycle2 = extension("cycle2", """{"version":3,"dependencies":[{"id":"cycle1"}]}""")
        val candidates = listOf(consumer, bridge, cycle1, cycle2)
        val enabled = candidates.associate { it.id to 1L }
        assertTrue(activePluginExtensions(candidates, enabled).isEmpty())
        assertTrue(activePluginExtensions(candidates, enabled + ("base" to 1L)).isEmpty())
        assertEquals(listOf("bridge", "consumer"), activePluginExtensions(candidates, enabled + ("base" to 2L)).map { it.id })
    }

    @Test fun protocolIdsAreStableAndConfinedToThePackage() {
        val manifest = """{"version":3,"capabilities":[{"type":"model.provider","name":"chat","label":"Demo","defaultPath":"/reply"}]}"""
        val protocol = extension("example.one", manifest).protocols.single()
        assertEquals(protocol.id, extension("example.one", manifest.replace("Demo", "Renamed")).protocols.single().id)
        assertNotEquals(protocol.id, extension("example.two", manifest).protocols.single().id)
        assertEquals("/reply", protocol.defaultPath)
        assertThrows(IllegalArgumentException::class.java) { extension("invalid", manifest.replace("/reply", "//example.com")) }
    }

    @Test fun providerUsageSeparatesMissingCountsFromReportedZero() {
        val start = JSONObject("""{"input_tokens":5,"cache_read_input_tokens":10,"cache_creation_input_tokens":5}""").modelUsage()
        val end = JSONObject("""{"output_tokens":0}""").modelUsage()
        val usage = start.merge(end)
        assertEquals(20L, usage.input)
        assertEquals(0L, usage.output)
        assertEquals(50.0, usage.cacheHitPercent)
        assertNull(JSONObject("""{"prompt_tokens":12}""").modelUsage().cacheHitPercent)
        assertEquals(25.0, JSONObject("""{"promptTokenCount":16,"cachedContentTokenCount":4}""").modelUsage().cacheHitPercent)
    }

    @Test fun sharedWebProviderSuppliesSearchAndFetchAlongsideIndividualToolRules() {
        val browser = extension("browser", """{"version":3,"capabilities":[{"type":"web.provider","name":"web"}]}""")
        val singleTool = extension("policy", """{"version":3,"priority":5,"capabilities":[
            {"type":"agent.tool","name":"pause_search","target":"web_search","mode":"disable"},
            {"type":"agent.tool","name":"replace_list","target":"list_directory","mode":"replace"}]}""")
        val registry = CapabilityRegistry(listOf(browser, singleTool))
        assertEquals(ContributionMode.Disable, registry.toolOverride(WEB_SEARCH_TOOL)?.capability?.mode)
        assertEquals(browser.id, registry.toolOverride(WEB_READ_TOOL)?.plugin?.id)
        assertEquals(singleTool.id, registry.toolOverride("list_directory")?.plugin?.id)
        assertNull(registry.toolOverride("read_file"))
    }

    @Test fun capabilityAddressChangesOnSameVersionReload() {
        val initial = extension("test", """{"version":3,"capabilities":[{"type":"web.provider","name":"web"}]}""").copy(versionCode = 4, revision = "a")
        val replacement = initial.copy(revision = "b")
        val first = CapabilityRegistry(listOf(initial)).toolOverride(WEB_SEARCH_TOOL)!!
        val after = CapabilityRegistry(listOf(replacement))
        assertEquals(first.address, CapabilityAddress.read(first.address.toJson()))
        assertNull(after.find(first.address))
        assertFalse(after.resolves(first, WEB_SEARCH_TOOL))
    }

    @Test fun contentWildcardRespectsPriorityAndExactMatches() {
        val wild = extension("aa.wild", """{"version":3,"capabilities":[
            {"type":"ui.content","name":"all","target":"settings.*","mode":"replace","content":{"type":"text","text":"wild"}},
            {"type":"ui.content","name":"notice","target":"settings.*","content":{"type":"text","text":"added"}}]}""")
        val exact = extension("bb.exact", """{"version":3,"capabilities":[
            {"type":"ui.content","name":"model","target":"settings.model","mode":"replace","content":{"type":"text","text":"exact"}}]}""")
        val registry = CapabilityRegistry(listOf(wild, exact))
        assertEquals(listOf("model", "notice"), registry.content("settings.model").map { it.capability.key })
        assertEquals(listOf("all", "notice"), registry.content("settings.storage").map { it.capability.key })
        assertTrue(registry.content("app.page.chat").isEmpty())
    }

    @Test fun unknownContentAndUndeclaredOperationsFailValidation() {
        assertThrows(IllegalArgumentException::class.java) {
            extension("bad", """{"version":3,"capabilities":[
                {"type":"ui.content","name":"bad","target":"app.shell","content":{"type":"unknown"}}]}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            extension("bad", """{"version":3,"capabilities":[
                {"type":"operation.hook","name":"bad","target":"unknown.internal","events":["before"]}]}""")
        }
    }

    @Test fun contentTemplatesUseHostDataAndBoundExpansion() {
        val data = JSONObject().put("text", "answer").put("role", "assistant")
        assertEquals("assistant: answer", contentText("{{role}}: {{text}}", data))
        assertEquals(16_000, contentText("{{text}}".repeat(4000), data).length)
    }

    @Test fun localizedTextUsesRegistryPriorities() {
        val language = extension("locale", """{"version":3,"priority":4,"capabilities":[
            {"type":"ui.text","name":"english","target":"nav_tab_settings","locale":"en","value":"Preferences"}]}""")
        val fallback = extension("default", """{"version":3,"capabilities":[
            {"type":"ui.text","name":"default","target":"nav_tab_settings","value":"Settings fallback"}]}""")
        val registry = CapabilityRegistry(listOf(fallback, language))
        assertEquals("Preferences", registry.text("nav_tab_settings", Locale.US))
        assertEquals("Settings fallback", registry.text("nav_tab_settings", Locale.CHINESE))
    }

    @Test fun labelTablesUseLanguageAndRegionWithADefaultFallback() {
        val label = PluginText.read(JSONObject("""{"default":"Example","zh-CN":"简体","zh-TW":"繁體","en":"Sample"}"""))
        assertEquals("简体", label.resolve(Locale.SIMPLIFIED_CHINESE))
        assertEquals("繁體", label.resolve(Locale.forLanguageTag("zh-Hant-TW")))
        assertEquals("Sample", label.resolve(Locale.US))
        assertEquals("Example", label.resolve(Locale.FRANCE))
    }

    private fun extension(id: String, manifest: String) = PluginExtension(id, id, JSONObject(manifest))
}
