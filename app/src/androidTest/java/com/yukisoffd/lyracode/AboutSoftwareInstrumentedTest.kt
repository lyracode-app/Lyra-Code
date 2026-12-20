package com.yukisoffd.lyracode

import android.content.ContextWrapper
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AboutSoftwareInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun aboutLinksAndCommunityActionsOpenTheirDestinations() {
        val launched = mutableListOf<Intent>()
        val context = object : ContextWrapper(compose.activity) {
            override fun startActivity(intent: Intent) { launched += intent }
        }
        AppStrings.initialize(context)
        val opened = mutableListOf<String>()
        val handler = object : UriHandler {
            override fun openUri(uri: String) { opened += uri }
        }
        var sponsorOpened = false
        compose.setContent {
            CompositionLocalProvider(LocalContext provides context, LocalUriHandler provides handler) {
                MaterialTheme {
                    AboutSoftwareScreen(
                        updateAvailable = false,
                        onUpdateAvailabilityChange = {},
                        onOpenDeviceInfo = {},
                        onOpenServiceAgreements = {},
                        onOpenLicenses = {},
                        onOpenGitHubAcceleration = {},
                        onOpenUpdateManagement = {},
                        onOpenSponsorDevelopment = { sponsorOpened = true },
                        showUpdateDialog = false,
                    )
                }
            }
        }

        val links = listOf(
            uiText(R.string.label_website) to "https://lyracode.app",
            uiText(R.string.label_documentation) to "https://docs.lyracode.app/",
            "GitHub" to "https://github.com/lyracode-app/Lyra-Code",
            "Gitee" to "https://gitee.com/yukisoffd/lyra-code",
        )
        val positions = links.map { (label, _) ->
            compose.onNodeWithText(label).assertDoesNotExist()
            val button = compose.onNodeWithContentDescription(label)
            val position = button.fetchSemanticsNode().positionInRoot
            button.performClick()
            position
        }
        assertEquals(1, positions.map { it.y }.distinct().size)
        assertTrue(positions.zipWithNext().all { (left, right) -> left.x < right.x })
        assertEquals(links.map { it.second }, opened)

        compose.onNodeWithText(context.getString(R.string.section_community)).assertExists()
        compose.onNodeWithText("contact@lyracode.cn").performScrollTo().performClick()
        val chooser = launched.single()
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val email = requireNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        assertEquals(Intent.ACTION_SENDTO, email.action)
        assertEquals("mailto:contact@lyracode.cn", email.dataString)
        compose.onNodeWithText(context.getString(R.string.sponsor_development_title)).performScrollTo().performClick()
        assertTrue(sponsorOpened)
    }
}
