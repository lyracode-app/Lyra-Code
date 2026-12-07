package com.yukisoffd.lyracode

import android.content.Context
import androidx.activity.BackEventCompat
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.yukisoffd.lyracode.data.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

class PredictiveBackNavigationInstrumentedTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val settings by lazy { AppSettings(context) }
    private val setup = object : TestWatcher() {
        private var previousEnabled = false

        override fun starting(description: Description) {
            FirstUseConsentStore(context).accept()
            context.getSharedPreferences("android_compatibility", Context.MODE_PRIVATE).edit()
                .putBoolean("android_17_local_network_rationale_seen", true).commit()
            previousEnabled = settings.predictiveBackEnabled
            settings.predictiveBackEnabled = false
        }

        override fun finished(description: Description) {
            settings.predictiveBackEnabled = previousEnabled
        }
    }

    @get:Rule val rule: RuleChain = RuleChain.outerRule(setup).around(compose)

    @Test fun themeSwitchChangesHowSubsequentPagesOpen() {
        openThemeSettings()
        val switch = compose.onNodeWithText(text(R.string.predictive_back_title))
        switch.performScrollTo().assertIsOff().performClick()
        switch.assertIsOn()
        assertTrue(settings.predictiveBackEnabled)
        assertNull(resumedPageWindow())

        val themeMode = compose.onNodeWithText(text(R.string.title_theme_mode))
        themeMode.performScrollTo().performClick()
        compose.waitUntil(10_000) { resumedPageWindow()?.settingsDetail == "theme_mode" }
        val nativePage = checkNotNull(resumedPageWindow())
        compose.runOnUiThread {
            assertFalse(nativePage.onBackPressedDispatcher.hasEnabledCallbacks())
            nativePage.onBackPressedDispatcher.onBackPressed()
        }
        compose.waitUntil(10_000) { resumedPageWindow() == null }

        switch.performScrollTo().assertIsOn().performClick()
        switch.assertIsOff()
        assertFalse(settings.predictiveBackEnabled)

        themeMode.performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.label_dynamic_color)).assertDoesNotExist()
        assertNull(resumedPageWindow())
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        switch.performScrollTo().assertIsOff()
    }

    @Test fun nativeThemeWindowHonorsSwitchWithoutAppDrivenEdgeMotion() {
        compose.runOnUiThread { settings.predictiveBackEnabled = true }
        openThemeSettings()
        compose.waitUntil(10_000) { resumedPageWindow()?.settingsDetail == "theme" }
        val nativePage = checkNotNull(resumedPageWindow())
        val dispatcher = nativePage.onBackPressedDispatcher
        val switch = compose.onNodeWithText(text(R.string.predictive_back_title))
        switch.performScrollTo().assertIsOn()
        val restingX = switch.fetchSemanticsNode().positionInRoot.x

        for (edge in listOf(BackEventCompat.EDGE_LEFT, BackEventCompat.EDGE_RIGHT)) {
            compose.runOnUiThread {
                assertFalse(dispatcher.hasEnabledCallbacks())
                dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 300f, 0f, edge))
                dispatcher.dispatchOnBackProgressed(BackEventCompat(100f, 300f, 0.5f, edge))
            }
            compose.waitForIdle()
            assertEquals(restingX, switch.fetchSemanticsNode().positionInRoot.x, 1f)
            compose.runOnUiThread { dispatcher.dispatchOnBackCancelled() }
            switch.assertIsDisplayed()
        }

        switch.performClick().assertIsOff()
        assertEquals(nativePage, resumedPageWindow())
        compose.runOnUiThread {
            assertTrue(dispatcher.hasEnabledCallbacks())
            dispatcher.onBackPressed()
        }
        compose.waitUntil(10_000) { resumedPageWindow()?.settingsDetail == null }
        compose.onNodeWithText(text(R.string.menu_theme)).performScrollTo().assertIsDisplayed()
    }

    private fun openThemeSettings() {
        compose.onNodeWithContentDescription(text(R.string.cd_menu)).performClick()
        val settingsLabel = text(R.string.title_settings)
        compose.onNode(SemanticsMatcher(settingsLabel) {
            it.config.getOrNull(SemanticsActions.OnClick)?.label == settingsLabel
        }).performClick()
        compose.onNodeWithText(text(R.string.menu_theme)).performScrollTo().performClick()
    }

    private fun text(id: Int) = compose.activity.getString(id)

    private fun resumedPageWindow(): AppPageActivity? = compose.runOnUiThread {
        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
            .filterIsInstance<AppPageActivity>().singleOrNull()
    }
}
