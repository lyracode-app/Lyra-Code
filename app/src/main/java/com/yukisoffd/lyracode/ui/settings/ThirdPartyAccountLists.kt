package com.yukisoffd.lyracode

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import com.yukisoffd.lyracode.data.AppSettings
import com.yukisoffd.lyracode.data.DeepSeekHarnessProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

@Composable
internal fun ThirdPartyAccountChannels(onOpen: (String) -> Unit) {
    KimiCardBox {
        KimiMenuRow(leading = { AiLogoBadge(R.drawable.ai_service_newapi, "New API") },
            title = uiText(R.string.new_api_account), onClick = { onOpen("new_api_accounts") })
    }
    KimiCardBox {
        KimiMenuRow(leading = { AiLogoBadge(R.drawable.ai_service_openai, "ChatGPT") },
            title = "ChatGPT", onClick = { onOpen("chatgpt_accounts") })
    }
    KimiCardBox {
        KimiMenuRow(leading = { AiLogoBadge(R.drawable.ai_service_deepseek, DeepSeekHarnessProtocol.NAME) },
            title = DeepSeekHarnessProtocol.NAME, onClick = { onOpen("deepseek_harness_accounts") })
    }
}

private data class AccountRow(val id: String, val title: String, val subtitle: String, val signedIn: Boolean = true)

@Composable
private fun AccountList(rows: List<AccountRow>, onAdd: () -> Unit, onSelect: (AccountRow) -> Unit) {
    KimiCardBox { KimiMenuRow(Icons.Default.Add, uiText(R.string.third_party_add_account), onClick = onAdd) }
    KimiSectionLabel(uiText(R.string.third_party_saved_accounts))
    KimiCardBox {
        if (rows.isEmpty()) Text(uiText(R.string.third_party_no_accounts), color = KimiMuted)
        rows.forEachIndexed { index, row ->
            if (index > 0) KimiDivider()
            KimiMenuRow(Icons.Default.Person, row.title, row.subtitle, onClick = { onSelect(row) })
        }
    }
}

@Composable
private fun StoredAccountList(
    revision: Int,
    load: () -> List<AccountRow>,
    onAdd: () -> Unit,
    onSelect: (AccountRow) -> Unit,
) {
    var rows by remember { mutableStateOf<List<AccountRow>?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(revision) {
        try {
            rows = withContext(Dispatchers.IO) { load() }
            failed = false
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            failed = true
        }
    }
    val loaded = rows
    when {
        failed -> Text(uiText(R.string.third_party_storage_unavailable), color = MaterialTheme.colorScheme.error)
        loaded == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
        else -> AccountList(loaded, onAdd, onSelect)
    }
}

@Composable
internal fun NewApiAccountList(settings: AppSettings, revision: Int, onServicesChanged: () -> Unit, onOpen: (String, String) -> Unit) {
    var loginId by rememberSaveable { mutableStateOf<String?>(null) }
    StoredAccountList(revision, load = {
        settings.newApiAccountIds().mapNotNull { id ->
            val account = settings.newApiAccount(id)
            val user = account.user
            val saved = account.savedLogin
            if (!account.isLoggedIn && user == null && saved?.autoLogin != true) return@mapNotNull null
            val name = user?.optString("display_name").orEmpty().ifBlank { user?.optString("username").orEmpty() }
                .ifBlank { saved?.username.orEmpty() }.ifBlank { user?.optString("id").orEmpty() }.ifBlank { "New API" }
            AccountRow(id, name, account.siteUrl.orEmpty(), account.isLoggedIn)
        }
    }, onAdd = { loginId = "session:" + UUID.randomUUID() }) { row ->
        if (row.signedIn) onOpen(row.id, "") else loginId = row.id
    }
    loginId?.let { id ->
        key(id) {
            val account = remember(settings, id) { settings.newApiAccount(id) }
            NewApiLoginDialog(settings, account, onServicesChanged,
                onAuthenticated = { notice -> loginId = null; onOpen(id, notice) },
                onDismiss = { loginId = null },
                rememberedAccounts = { enabled -> RememberedNewApiAccounts(settings, id, enabled) { loginId = it } })
        }
    }
}

@Composable
private fun RememberedNewApiAccounts(settings: AppSettings, selectedId: String, enabled: Boolean, onSelect: (String) -> Unit) {
    var rows by remember { mutableStateOf(emptyList<AccountRow>()) }
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(settings, selectedId) {
        rows = try {
            withContext(Dispatchers.IO) {
                settings.newApiAccountIds().filterNot { it == selectedId }.mapNotNull { id ->
                    val account = settings.newApiAccount(id)
                    val saved = account.savedLogin ?: return@mapNotNull null
                    if (account.isLoggedIn || account.user != null || saved.autoLogin) return@mapNotNull null
                    AccountRow(id, saved.username, account.siteUrl.orEmpty())
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            emptyList()
        }
    }
    if (rows.isNotEmpty()) Box {
        TextButton(enabled = enabled, onClick = { expanded = true }) { Text(uiText(R.string.new_api_remembered_accounts)) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            rows.forEach { row ->
                DropdownMenuItem(text = {
                    Column {
                        Text(row.title)
                        Text(row.subtitle, style = MaterialTheme.typography.bodySmall)
                    }
                }, onClick = { expanded = false; onSelect(row.id) })
            }
        }
    }
}

@Composable
internal fun ChatGptAccountList(settings: AppSettings, onAdd: () -> Unit, onSelect: (String) -> Unit) {
    val client = settings.chatGptAccount
    val revision by client.accountsRevision.collectAsState()
    val activeId = settings.selectedProfile().chatGptAccountId
    StoredAccountList(revision, load = {
        client.accounts().filter { it.isLoggedIn }.map { account ->
            val status = if (account.clientId == activeId) R.string.chatgpt_active_account else R.string.chatgpt_connected
            AccountRow(account.clientId, account.label, uiText(status))
        }
    }, onAdd = onAdd) { onSelect(it.id) }
}

@Composable
internal fun DeepSeekHarnessAccountList(settings: AppSettings, onSelect: (String?) -> Unit) {
    val accounts by settings.deepSeekHarnessAccount.accounts.collectAsState()
    val rows = accounts.map { (id, account) ->
        val contact = account.user?.contact.orEmpty()
        val name = account.user?.name.orEmpty().ifBlank { contact }.ifBlank { DeepSeekHarnessProtocol.NAME }
        AccountRow(id, name, contact.takeIf { it.isNotBlank() && it != name } ?: id.takeLast(8))
    }
    AccountList(rows, onAdd = { onSelect(null) }) { onSelect(it.id) }
}
