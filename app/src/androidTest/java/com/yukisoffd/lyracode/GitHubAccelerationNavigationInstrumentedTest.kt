package com.yukisoffd.lyracode

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.yukisoffd.lyracode.data.AppSettings
import com.yukisoffd.lyracode.data.AppUpdateInfo
import com.yukisoffd.lyracode.data.GitHubAccelerationSettings
import com.yukisoffd.lyracode.data.UpdateCheckChannel
import com.yukisoffd.lyracode.data.UpdateManager
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.File
import java.time.LocalDate

class GitHubAccelerationNavigationInstrumentedTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val sourceUrl = "https://github.com/test/app/releases/download/v99/app.apk"
    private val savedPreferences = mutableMapOf<String, Map<String, *>>()

    private val setup = object : TestWatcher() {
        override fun starting(description: Description) {
            for (name in listOf("lyra_settings", "lyra_update_state", "first_use_consent", "lyra_github_acceleration", "android_compatibility")) {
                savedPreferences[name] = context.getSharedPreferences(name, Context.MODE_PRIVATE).all.toMap()
            }
            FirstUseConsentStore(context).accept()
            context.getSharedPreferences("android_compatibility", Context.MODE_PRIVATE).edit()
                .putBoolean("android_17_local_network_rationale_seen", true).commit()
            AppSettings(context).apply {
                languageMode = if (description.methodName.startsWith("aboutEntry")) AppSettings.LANGUAGE_ZH_CN else AppSettings.LANGUAGE_EN
                fontScaleMode = AppSettings.FONT_SCALE_NORMAL
                predictiveBackEnabled = true
                dynamicColorEnabled = false
                themeMode = "light"
            }
            context.getSharedPreferences("lyra_github_acceleration", Context.MODE_PRIVATE).edit().clear().commit()
            context.getSharedPreferences("lyra_update_state", Context.MODE_PRIVATE).edit().clear().commit()
            val manager = UpdateManager(context)
            context.getSharedPreferences("lyra_update_state", Context.MODE_PRIVATE).edit()
                .putString("last_daily_check_date", LocalDate.now().toString()).commit()
            if (description.methodName.startsWith("startup")) {
                manager.saveLatestAvailableUpdate(
                    AppUpdateInfo("99.0", 999L, sourceUrl, "", "Navigation test release notes", "", "https://github.com/test/app/releases", false),
                )
            }
        }

        override fun finished(description: Description) {
            for ((name, values) in savedPreferences) {
                val editor = context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear()
                for ((key, value) in values) {
                    when (value) {
                        is String -> editor.putString(key, value)
                        is Boolean -> editor.putBoolean(key, value)
                        is Int -> editor.putInt(key, value)
                        is Long -> editor.putLong(key, value)
                        is Float -> editor.putFloat(key, value)
                        is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                    }
                }
                editor.commit()
            }
        }
    }

    @get:Rule val rule: RuleChain = RuleChain.outerRule(setup).around(compose)

    @Before fun dismissUnrelatedFirstLaunchNotice() {
        val title = compose.activity.getString(R.string.local_network_permission_title)
        if (compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty()) {
            val noticeDialog = isDialog() and hasAnyDescendant(hasText(title))
            compose.onNode(hasText(compose.activity.getString(R.string.action_later)) and hasAnyAncestor(noticeDialog)).performClick()
        }
    }

    private fun assertSubpage() {
        compose.onNodeWithText(compose.activity.getString(R.string.github_acceleration_enable)).assertIsDisplayed()
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.cd_back)).assertIsDisplayed()
        if (compose.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty()) {
            fail(compose.onNode(isDialog()).printToString())
        }
    }

    private fun openSettings() {
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.cd_menu)).performClick()
        val settings = compose.activity.getString(R.string.title_settings)
        compose.onNode(SemanticsMatcher(settings) {
            it.config.getOrNull(SemanticsActions.OnClick)?.label == settings
        }).performClick()
    }

    private fun systemBack(destination: String) {
        assertTrue(InstrumentationRegistry.getInstrumentation().uiAutomation
            .performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(destination).fetchSemanticsNodes().size == 1 &&
                compose.onNodeWithText(destination).isDisplayed()
        }
    }

    private fun resumedSettingsWindow(): AppPageActivity? = compose.runOnUiThread {
        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
            .filterIsInstance<AppPageActivity>().singleOrNull()
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        // Allow the completed Compose transition to reach the emulator's display surface.
        SystemClock.sleep(500)
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { bitmap ->
            File(context.getExternalFilesDir(null), name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    @Test fun aboutEntryUsesSettingsSubpageAndBothBackActionsReturnToUpdateManagement() {
        openSettings()
        compose.onNodeWithText(compose.activity.getString(R.string.detail_about)).performScrollTo().performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.update_management_title)).performScrollTo().performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.github_acceleration_title)).performScrollTo().performClick()
        assertSubpage()
        screenshot("github-acceleration-subpage.png")
        val accelerationList = hasScrollToIndexAction() and hasAnyDescendant(hasText(compose.activity.getString(R.string.github_acceleration_test_url)))
        compose.onNode(accelerationList).performScrollToNode(hasText("GH-Proxy"))
        screenshot("github-acceleration-routes.png")
        compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("GH-Proxy"))).performScrollToIndex(0)
        AppSettings(context).themeMode = "dark"
        val page = checkNotNull(resumedSettingsWindow())
        compose.runOnUiThread { page.recreate() }
        compose.waitUntil(10_000) { resumedSettingsWindow()?.let { it !== page } == true }
        assertSubpage()
        screenshot("github-acceleration-subpage-dark.png")
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.cd_back)).performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.update_management_title)).assertIsDisplayed()
        compose.onNodeWithText(compose.activity.getString(R.string.github_acceleration_title)).performScrollTo().performClick()
        assertSubpage()
        systemBack(compose.activity.getString(R.string.update_management_title))
    }

    @Test fun startupUpdateEntryReturnsToOriginalPromptAndRetainsSettings() {
        val title = compose.activity.getString(R.string.title_new_version, "99.0")
        compose.waitUntil(10_000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("GitHub acceleration links").performClick()
        assertSubpage()
        val accelerationList = hasScrollToIndexAction() and hasAnyDescendant(hasText("Automatic fallback") or hasText("GitHub download URL"))
        compose.onNode(accelerationList).performScrollToNode(hasText("GitHub download URL"))
        compose.onNodeWithText(sourceUrl).assertExists()
        compose.onNode(accelerationList).performScrollToNode(hasText("Automatic fallback"))
        compose.onNodeWithContentDescription("Automatic fallback").performClick()
        assertFalse(GitHubAccelerationSettings(context).load().enabled)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText(title).assertIsDisplayed()
        compose.onNodeWithText("GitHub acceleration links").performClick()
        assertSubpage()
        assertFalse(GitHubAccelerationSettings(context).load().enabled)
        systemBack(title)
        compose.onNodeWithText(compose.activity.getString(R.string.action_later)).performClick()
        compose.onNodeWithContentDescription("Menu").assertIsDisplayed()
        compose.onNodeWithText("GitHub acceleration links").assertDoesNotExist()
    }

    @Test fun channelsCanBeReorderedAndReducedToOne() {
        openSettings()
        compose.onNodeWithText(compose.activity.getString(R.string.detail_about)).performScrollTo().performClick()
        compose.onNodeWithText("Update management").performScrollTo().performClick()
        compose.onNodeWithText("Update check channels").performClick()
        compose.onNodeWithContentDescription("Move Official GitHub up").performClick()
        val manager = UpdateManager(context)
        assertEquals(listOf(UpdateCheckChannel.GITHUB, UpdateCheckChannel.MANIFEST), manager.checkChannels())
        compose.onNodeWithContentDescription("Update manifest (JSON)").performClick()
        compose.onNodeWithContentDescription("Official GitHub").assertIsOn().assertIsNotEnabled()
        assertEquals(listOf(UpdateCheckChannel.GITHUB), manager.checkChannels())
        systemBack("Update management")
        compose.onNodeWithText("Update prompts").performClick()
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.label_no_update_prompt)).performClick()
        assertTrue(manager.updatePromptDisabled())
    }

    @Test fun canSelectAndReopenTheBackupManifest() {
        openSettings()
        compose.onNodeWithText(compose.activity.getString(R.string.detail_about)).performScrollTo().performClick()
        compose.onNodeWithText("Update management").performScrollTo().performClick()
        compose.onNodeWithText("Update manifest").performClick()
        compose.onNodeWithText("Default manifest").assertIsSelected()
        compose.onNodeWithText("Backup manifest").performClick().assertIsSelected()
        assertEquals("https://www.lyracode.cn/api/lcupdate.json", UpdateManager(context).manifestUrl())
        systemBack("Update management")
        compose.onNodeWithText("Update management").assertIsDisplayed()
        compose.onNodeWithText("Update manifest").performClick()
        compose.onNodeWithText("Backup manifest").assertIsSelected()
        compose.onNodeWithText("Default manifest").performClick().assertIsSelected()
        assertEquals(BuildConfig.LYRA_UPDATE_MANIFEST_URL.trim(), UpdateManager(context).manifestUrl())
    }
}
