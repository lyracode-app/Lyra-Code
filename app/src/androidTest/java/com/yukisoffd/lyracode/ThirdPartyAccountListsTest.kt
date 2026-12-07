package com.yukisoffd.lyracode

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import androidx.test.platform.app.InstrumentationRegistry
import com.yukisoffd.lyracode.data.AppSettings
import com.yukisoffd.lyracode.data.EncryptedAccountStore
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
        val revision = mutableIntStateOf(0)
        var selected = ""
        try {
            ids.forEachIndexed { index, id ->
                val session = JSONObject().put("site_url", "https://127.0.0.1:1/")
                    .put("access_token", "fixture").put("user", JSONObject().put("id", index + 1).put("username", labels[index]))
                session.put("saved_login", JSONObject().put("username", labels[index]).put("password", "fixture"))
                check(prefs.edit().putString(id, session.toString()).commit())
            }
            compose.setContent {
                MaterialTheme {
                    Column {
                        when (channel.value) {
                            "new_api_accounts" -> NewApiAccountList(settings, revision.intValue, {}) { id, _ -> selected = id }
                            "chatgpt_accounts" -> ChatGptAccountList(settings, {}) {}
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

            val signedOut = settings.newApiAccount(ids.first())
            runCatching { signedOut.logout() } // The loopback fixture clears its local session even without a remote endpoint.
            compose.runOnIdle { revision.intValue++ }
            compose.waitUntil(10_000) { compose.onAllNodesWithText(labels.first()).fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithText(labels.last()).assertExists()
            compose.onNodeWithText(uiText(R.string.third_party_add_account)).performClick()
            val rememberedAccounts = uiText(R.string.new_api_remembered_accounts)
            compose.waitUntil(10_000) { compose.onAllNodesWithText(rememberedAccounts).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(rememberedAccounts).performClick()
            compose.onNodeWithText(labels.first()).performClick()
            compose.onNode(hasSetTextAction() and hasText(labels.first())).assertExists()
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

    @Test fun chatGptSignOutRemovesOnlyTheSignedOutRow() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        AppStrings.initialize(context)
        val settings = AppSettings(context)
        val store = EncryptedAccountStore(context, "chatgpt", "lyra_chatgpt_sessions_v1", "LyraCode.ChatGPT.v1")
        val ids = List(2) { "oaiapp_${UUID.randomUUID()}" }
        val emails = ids.map { "${it.takeLast(8)}@example.invalid" }
        val labels = ids.zip(emails) { id, email -> "$email · ${id.takeLast(8)}" }
        try {
            store.transaction { root ->
                val accounts = root.optJSONObject("accounts") ?: JSONObject().also { root.put("accounts", it) }
                ids.zip(emails).forEach { (id, email) ->
                    accounts.put(id, JSONObject().put("client_id", id).put("email", email).put("id_token", "fixture"))
                }
            }
            compose.setContent { MaterialTheme { Column { ChatGptAccountList(settings, {}) {} } } }
            compose.waitUntil(10_000) { compose.onAllNodesWithText(labels.first()).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(labels.last()).assertExists()

            settings.chatGptAccount.signOut(ids.first())

            compose.waitUntil(10_000) { compose.onAllNodesWithText(labels.first()).fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithText(labels.last()).assertExists()
        } finally {
            store.transaction { root -> root.optJSONObject("accounts")?.let { accounts -> ids.forEach(accounts::remove) } }
        }
    }
}
