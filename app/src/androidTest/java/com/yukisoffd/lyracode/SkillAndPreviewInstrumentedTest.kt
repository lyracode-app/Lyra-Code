package com.yukisoffd.lyracode

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.platform.app.InstrumentationRegistry
import com.yukisoffd.lyracode.ai.AgentConfigToolHandler
import com.yukisoffd.lyracode.data.AppSettings
import com.yukisoffd.lyracode.filetransfer.FileTransferClient
import com.yukisoffd.lyracode.mcp.McpClientManager
import com.yukisoffd.lyracode.webdav.WebDavClient
import com.yukisoffd.lyracode.widgets.InteractiveFence
import com.yukisoffd.lyracode.widgets.LocalWidgetHost
import com.yukisoffd.lyracode.widgets.WidgetHost
import com.yukisoffd.lyracode.widgets.WIDGET_FENCE
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SkillAndPreviewInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun agentUpdatesFilesInPlaceAndKeepsDisabledState() = runBlocking {
        val settings = AppSettings(context)
        val original = settings.importSkillMarkdown("old.md", "# old").getOrThrow()
        try {
            settings.setSkillEnabled(original.id, false)
            val bytes = ByteArrayOutputStream()
            ZipOutputStream(bytes).use { zip ->
                zip.putNextEntry(ZipEntry("docs/current.md"))
                zip.write("# New version".toByteArray())
                zip.putNextEntry(ZipEntry("scripts/demo.py"))
                zip.write("print(123)".toByteArray())
            }
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(bytes.toByteArray().toResponseBody()).build()
            }.build()
            val handler = AgentConfigToolHandler(settings, McpClientManager(context, settings), WebDavClient(),
                FileTransferClient(context), client, emptyList()) {}
            val args = JSONObject().put("target", "skill").put("action", "update").put("id", original.id)
                .put("description", "Updated description").put("zip_url", "https://example.invalid/skill.zip")
            val response = JSONObject(handler.manageAppConfig(args)).getJSONObject("payload")
            assertTrue(response.getBoolean("files_replaced"))
            val updated = settings.installedSkills().single { it.id == original.id }
            assertFalse(updated.enabled)
            assertEquals("New version", updated.name)
            assertEquals("Updated description", updated.description)
            assertTrue(settings.activeSkillsPrompt(listOf(original.id)).contains("docs/current.md"))
            assertTrue(settings.readSkillFile(original.id, "SKILL.md").isFailure)
            assertEquals("print(123)", settings.readSkillFile(original.id, "scripts/demo.py").getOrThrow())
            args.remove("zip_url")
            args.put("description", "Metadata only")
            assertFalse(JSONObject(handler.manageAppConfig(args)).getJSONObject("payload").getBoolean("files_replaced"))
            assertEquals("# New version", settings.readSkillFile(original.id, updated.entryPath).getOrThrow())
        } finally {
            settings.deleteSkill(original.id)
        }
    }

    @Test fun togglingBorderlessHidesAndRestoresPreviewControls() {
        AppStrings.initialize(context)
        val borderless = mutableStateOf(false)
        val host = WidgetHost({ "" }, { false })
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalBorderlessComponents provides borderless.value, LocalWidgetHost provides host) {
                    Column {
                        MarkdownMediaPreview("Test SVG", """<svg xmlns="http://www.w3.org/2000/svg" width="8" height="1"/>""")
                        ChartBlock("mermaid", "flowchart LR\n A --> B")
                        InteractiveFence(WIDGET_FENCE, "<p>Demo</p>", true, false, 0, true, "Test widget")
                    }
                }
            }
        }
        for (hidden in listOf(false, true, false)) {
            compose.runOnIdle { borderless.value = hidden }
            val count = if (hidden) 0 else 1
            compose.onAllNodesWithText("Test SVG").assertCountEquals(count)
            compose.onAllNodesWithText(uiText(R.string.file_editor_save)).assertCountEquals(count)
            compose.onAllNodesWithText("Test widget").assertCountEquals(count)
            compose.onAllNodesWithContentDescription(uiText(R.string.chart_save)).assertCountEquals(count)
            compose.onAllNodesWithContentDescription(uiText(R.string.chart_fullscreen)).assertCountEquals(count * 2)
        }
    }
}
