package com.yukisoffd.lyracode

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import androidx.test.platform.app.InstrumentationRegistry
import com.yukisoffd.lyracode.data.AppSettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ThirdPartyAccountListsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun onlyTheNewApiListShowsItsSavedAccountsAndOpensTheSelectedRow() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        AppStrings.initialize(context)
        val settings = AppSettings(context)
        val prefs = EncryptedSharedPreferences.create(context, "lyra_new_api_account",
            MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
        val ids = listOf("session:${UUID.randomUUID()}", "session:${UUID.randomUUID()}")
        val labels = ids.map { "Fixture ${it.takeLast(8)}" }
        val channel = mutableStateOf("")
        var selected = ""
        try {
            ids.forEachIndexed { index, id ->
                val session = JSONObject().put("site_url", "https://example.invalid/")
                    .put("access_token", "fixture").put("user", JSONObject().put("id", index + 1).put("username", labels[index]))
                check(prefs.edit().putString(id, session.toString()).commit())
            }
            compose.setContent {
                MaterialTheme {
                    Column {
                        when (channel.value) {
                            "new_api_accounts" -> NewApiAccountList(settings, 0, {}) { id, _ -> selected = id }
                            "chatgpt_accounts" -> ChatGptAccountList(settings, {}) { _, _ -> }
                            "deepseek_harness_accounts" -> DeepSeekHarnessAccountList(settings) {}
                            else -> ThirdPartyAccountChannels { channel.value = it }
                        }
                    }
                }
            }
            compose.onNodeWithText(uiText(R.string.new_api_account)).performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText(labels.last()).fetchSemanticsNodes().isNotEmpty() }
            ids.forEachIndexed { index, id ->
                compose.onNodeWithText(labels[index]).performClick()
                assertEquals(id, selected)
            }
            compose.onNodeWithText(uiText(R.string.third_party_add_account)).performClick()
            compose.onNodeWithText(uiText(R.string.new_api_site_url)).assertExists()
            compose.onNodeWithText(uiText(R.string.new_api_close)).performClick()
            for (other in listOf("chatgpt_accounts", "deepseek_harness_accounts")) {
                compose.runOnIdle { channel.value = other }
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithText(uiText(R.string.third_party_add_account)).fetchSemanticsNodes().isNotEmpty()
                }
                labels.forEach { compose.onNodeWithText(it).assertDoesNotExist() }
            }
        } finally {
            val editor = prefs.edit()
            ids.forEach(editor::remove)
            editor.commit()
        }
    }
}
