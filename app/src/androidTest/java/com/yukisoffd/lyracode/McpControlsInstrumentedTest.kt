package com.yukisoffd.lyracode

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.inspector.WindowInspector
import android.widget.TextView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.filters.SdkSuppress
import com.yukisoffd.lyracode.data.AppSettings
import com.yukisoffd.lyracode.interaction.overlay.OverlayPermission
import com.yukisoffd.lyracode.mcp.LocalMcpServerManager
import com.yukisoffd.lyracode.mcp.McpBubbleService
import com.yukisoffd.lyracode.mcp.McpProtocol
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.net.ServerSocket

class McpControlsInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun screenshot(name: String) {
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { bitmap ->
            File(context.getExternalFilesDir(null), name).outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
    }

    @Test fun screenOnFollowsWorkAndRestoresThePreviousViewSetting() {
        var visible by mutableStateOf(true)
        var working by mutableStateOf(false)
        lateinit var host: View
        compose.setContent {
            host = LocalView.current
            if (visible) KeepScreenOnDuringChat(working)
        }
        compose.runOnIdle { assertFalse(host.keepScreenOn); working = true }
        compose.runOnIdle { assertTrue(host.keepScreenOn); working = false }
        compose.runOnIdle { assertFalse(host.keepScreenOn); working = true }
        compose.runOnIdle { assertTrue(host.keepScreenOn); visible = false }
        compose.runOnIdle { assertFalse(host.keepScreenOn); host.keepScreenOn = true; visible = true }
        compose.runOnIdle { working = false }
        compose.runOnIdle { assertTrue(host.keepScreenOn); host.keepScreenOn = false }
    }

    @Test fun settingsFollowExternalTogglesAndHideRawCredentialsUntilExpanded() {
        AppStrings.initialize(context.localizedContext(AppSettings.LANGUAGE_ZH_CN))
        val settings = AppSettings(context)
        val original = settings.localMcpServerConfig()
        val manager = LocalMcpServerManager(settings)
        try {
            val port = ServerSocket(0).use { it.localPort }
            manager.save(original.copy(host = "127.0.0.1", port = port, authKey = "sample-key", enabled = false))
            compose.setContent {
                MaterialTheme {
                    Box(Modifier.systemBarsPadding()) { SettingsDetailPage { LocalMcpServerSettings(manager, 0) } }
                }
            }
            compose.onNodeWithText("http://127.0.0.1:$port/mcp").assertExists()
            compose.onNodeWithText(uiText(R.string.mcp_no_confirmation)).assertIsDisplayed()
            compose.onNodeWithText(uiText(R.string.mcp_lan)).assertDoesNotExist()
            compose.onNodeWithText("sample-key", substring = true).assertDoesNotExist()
            assertTrue(manager.toggle().running)
            compose.onNodeWithText(uiText(R.string.label_server_running)).assertExists()
            compose.onNodeWithText(uiText(R.string.mcp_no_confirmation)).assertIsDisplayed()
            screenshot("local-mcp-server.png")
            assertFalse(manager.toggle().running)
            compose.onNodeWithText(uiText(R.string.notice_server_stopped)).assertExists()
            compose.onNodeWithText(uiText(R.string.mcp_advanced)).performScrollTo().performClick()
            compose.onNodeWithText(McpProtocol.MODERN).performScrollTo().performClick()
            compose.onNodeWithText("sample-key", substring = true)
                .assert(hasText(McpProtocol.MODERN, substring = true))
            compose.onNodeWithText(uiText(R.string.mcp_tool_compatibility)).performScrollTo().assertIsDisplayed()
        } finally {
            manager.close()
            settings.saveLocalMcpServerConfig(original)
        }
    }

    @SdkSuppress(minSdkVersion = 30)
    @Test fun dragMovesBubbleAndTapTogglesSharedServer() {
        assumeTrue(OverlayPermission.isGranted(context))
        AppStrings.initialize(context.localizedContext(AppSettings.LANGUAGE_ZH_CN))
        val runtime = compose.runOnIdle { ChatRuntime.get(context) }
        val manager = runtime.localMcpServerManager
        val original = runtime.settings.localMcpServerConfig()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        try {
            val port = ServerSocket(0).use { it.localPort }
            manager.save(original.copy(host = "127.0.0.1", port = port, authKey = "sample-key", enabled = false))
            compose.setContent {
                MaterialTheme {
                    Box(Modifier.systemBarsPadding()) { SettingsDetailPage { LocalMcpServerSettings(manager, 0) } }
                }
            }
            compose.onNodeWithText(uiText(R.string.mcp_bubble)).performScrollTo().performClick()
            compose.waitUntil(8_000) { McpBubbleService.active.value }
            val bubble = compose.runOnIdle {
                WindowInspector.getGlobalWindowViews().filterIsInstance<TextView>().single { it.text.startsWith("MCP") }
            }
            fun center() = compose.runOnIdle {
                val pos = IntArray(2)
                bubble.getLocationOnScreen(pos)
                pos[0] + bubble.width / 2f to pos[1] + bubble.height / 2f
            }
            fun touch(dx: Float) {
                val (x, y) = center()
                val down = SystemClock.uptimeMillis()
                fun send(action: Int, at: Float) {
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at, y, 0)
                    instrumentation.sendPointerSync(event)
                    event.recycle()
                }
                send(MotionEvent.ACTION_DOWN, x)
                if (dx != 0f) send(MotionEvent.ACTION_MOVE, x + dx)
                send(MotionEvent.ACTION_UP, x + dx)
                instrumentation.waitForIdleSync()
            }
            val initial = center()
            touch(-initial.first / 2)
            compose.waitUntil(3_000) { center().first < initial.first * 0.8f }
            assertFalse(manager.state.value.status.running)
            touch(0f)
            compose.waitUntil(5_000) { manager.state.value.status.running }
            compose.onNodeWithText(uiText(R.string.label_server_running)).assertExists()
            screenshot("local-mcp-bubble.png")
            val automation = instrumentation.uiAutomation
            // Use a normal client window. Android Settings may suppress third-party overlays.
            val clock = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage("com.android.deskclock").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(clock)
            } catch (_: android.content.ActivityNotFoundException) {
                context.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            compose.waitUntil(5_000) {
                automation.rootInActiveWindow?.packageName?.let { it != context.packageName } == true
            }
            try {
                automation.waitForIdle(300, 5_000)
                touch(0f)
                compose.waitUntil(5_000) { !manager.state.value.status.running }
                touch(0f)
                compose.waitUntil(5_000) { manager.state.value.status.running }
            } finally {
                automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            }
            compose.waitUntil(5_000) { automation.rootInActiveWindow?.packageName == context.packageName }
            compose.onNodeWithText(uiText(R.string.label_server_running)).assertExists()
            compose.onNodeWithText(uiText(R.string.mcp_bubble)).performClick()
            compose.waitUntil(5_000) { !McpBubbleService.active.value }
        } finally {
            McpBubbleService.hide(context)
            manager.stop()
            runtime.settings.saveLocalMcpServerConfig(original)
        }
    }

    @Test fun failedStartReportsErrorAndCanRetryAfterPortIsReleased() {
        val settings = AppSettings(context)
        val original = settings.localMcpServerConfig()
        val manager = LocalMcpServerManager(settings)
        try {
            ServerSocket(0).use { occupied ->
                manager.save(original.copy(host = "127.0.0.1", port = occupied.localPort, enabled = true))
                assertNotNull(manager.state.value.error)
                assertFalse(manager.state.value.status.running)
            }
            assertTrue(manager.toggle().running)
            assertNull(manager.state.value.error)
            assertTrue(manager.restart().running)
            assertFalse(manager.toggle().running)
            assertFalse(settings.localMcpServerConfig().enabled)
        } finally {
            manager.close()
            settings.saveLocalMcpServerConfig(original)
        }
    }
}
