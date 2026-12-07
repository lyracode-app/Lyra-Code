package com.yukisoffd.lyracode

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.yukisoffd.lyracode.ai.NativeWebTab
import com.yukisoffd.lyracode.ai.supportsWebLogin
import com.yukisoffd.lyracode.ai.webOrigin
import com.yukisoffd.lyracode.ai.webUrl
import com.yukisoffd.lyracode.data.AppSettings
import com.yukisoffd.lyracode.data.DeepSeekWebConfig

@Composable
internal fun WebSearchSettings(
    settings: AppSettings,
    externalRevision: Int,
    onOpenBlacklist: () -> Unit,
    onOpenDeepSeekSearch: () -> Unit,
    onOpenDeepSeekFetch: () -> Unit,
    onOpenNativeBrowser: () -> Unit,
) {
    val search = remember(externalRevision) { settings.deepSeekSearchConfig }
    val fetch = remember(externalRevision) { settings.deepSeekFetchConfig }
    KimiCardBox {
        KimiMenuRow(
            Icons.Default.Search, uiText(R.string.deepseek_search_title),
            uiText(if (search.enabled) R.string.deepseek_backend_enabled else R.string.deepseek_backend_disabled),
            onClick = onOpenDeepSeekSearch,
        )
        KimiDivider()
        KimiMenuRow(
            Icons.Default.Description, uiText(R.string.deepseek_fetch_title),
            uiText(if (fetch.enabled) R.string.deepseek_backend_enabled else R.string.deepseek_backend_disabled),
            onClick = onOpenDeepSeekFetch,
        )
        KimiDivider()
        KimiMenuRow(
            Icons.Default.Block, uiText(R.string.title_domain_blacklist),
            uiText(R.string.web_search_blacklist_scope), onClick = onOpenBlacklist,
        )
        KimiDivider()
        KimiMenuRow(
            Icons.Default.Language, uiText(R.string.native_web_settings),
            uiText(R.string.native_web_settings_summary), onClick = onOpenNativeBrowser,
        )
    }
}

@Composable
internal fun NativeWebSettings(settings: AppSettings) {
    val context = LocalContext.current
    val supported = remember { supportsWebLogin() }
    var blockingAds by remember { mutableStateOf(settings.nativeWebAdBlocking) }
    var authorizedOrigin by remember { mutableStateOf(settings.nativeWebLoginOrigin) }
    var address by rememberSaveable { mutableStateOf(authorizedOrigin) }
    var tab by remember { mutableStateOf<NativeWebTab?>(null) }
    var tabOrigin by remember { mutableStateOf("") }
    var location by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    val signIn = tab
    DisposableEffect(signIn) { onDispose { signIn?.close() } }
    KimiCardBox {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(uiText(R.string.native_web_ad_blocking), modifier = Modifier.weight(1f))
            Switch(checked = blockingAds, onCheckedChange = {
                settings.nativeWebAdBlocking = it
                blockingAds = it
            })
        }
        KimiDivider()
        Text(uiText(if (supported) R.string.native_web_login_hint else R.string.native_web_login_unsupported),
            style = MaterialTheme.typography.bodySmall, color = KimiMuted)
        if (authorizedOrigin.isNotEmpty()) {
            Text(uiText(R.string.native_web_login_authorized, authorizedOrigin))
            TextButton(onClick = {
                settings.nativeWebLoginOrigin = ""
                authorizedOrigin = ""
            }) { Text(uiText(R.string.native_web_login_revoke)) }
        }
        if (supported) {
            OutlinedTextField(
                value = address, onValueChange = { address = it; error = "" },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(uiText(R.string.native_web_login_url)) },
                placeholder = { Text("https://example.com") },
            )
            Button(onClick = {
                val target = webUrl(address)
                if (target == null || !target.isHttps) {
                    error = uiText(R.string.native_web_login_invalid)
                } else {
                    error = ""
                    tabOrigin = target.webOrigin()
                    location = target.toString()
                    runCatching {
                        val created = NativeWebTab(context, settings, tabOrigin, manualLogin = true,
                            onLocation = { location = it; error = "" }, onFailure = { error = it })
                        try {
                            created.navigate(location)
                            tab = created
                        } catch (failure: Exception) {
                            created.close()
                            throw failure
                        }
                    }.onFailure { error = it.message.orEmpty() }
                }
            }, shape = KimiPillShape) { Text(uiText(R.string.native_web_login_open)) }
        }
        if (signIn == null && error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
    }
    if (signIn != null) {
        Dialog(onDismissRequest = { tab = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize()) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { tab = null }) { Text(uiText(R.string.native_web_login_close)) }
                        Text(location, modifier = Modifier.weight(1f).padding(end = 12.dp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                    }
                    if (error.isNotBlank()) Text(error, modifier = Modifier.padding(horizontal = 12.dp),
                        color = MaterialTheme.colorScheme.error)
                    AndroidView(factory = { signIn.view }, modifier = Modifier.weight(1f).fillMaxWidth())
                    TextButton(
                        enabled = !signIn.closed && webUrl(location)?.webOrigin() == tabOrigin,
                        onClick = {
                            settings.nativeWebLoginOrigin = tabOrigin
                            authorizedOrigin = tabOrigin
                            address = tabOrigin
                            tab = null
                        },
                    ) { Text(uiText(R.string.native_web_login_allow, tabOrigin)) }
                }
            }
        }
    }
}

@Composable
internal fun DeepSeekWebSettings(
    settings: AppSettings,
    search: Boolean,
    externalRevision: Int,
    onChanged: () -> Unit,
) {
    val config = remember(search, externalRevision) {
        if (search) settings.deepSeekSearchConfig else settings.deepSeekFetchConfig
    }
    var baseUrl by rememberSaveable(search, config.baseUrl) { mutableStateOf(config.baseUrl) }
    var apiKey by remember(search, config.apiKey) { mutableStateOf(config.apiKey) }
    var saved by remember(search) { mutableStateOf(false) }
    var invalidKey by remember(search) { mutableStateOf(false) }
    var invalidUrl by remember(search) { mutableStateOf(false) }
    KimiCardBox {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(uiText(if (search) R.string.deepseek_enable_search else R.string.deepseek_enable_fetch), style = MaterialTheme.typography.titleSmall)
                Text(
                    uiText(if (search) R.string.deepseek_search_description else R.string.deepseek_fetch_description),
                    color = KimiMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(
                checked = config.enabled && config.isConfigured,
                enabled = config.isConfigured,
                onCheckedChange = { enabled ->
                    val current = if (search) settings.deepSeekSearchConfig else settings.deepSeekFetchConfig
                    if (search) settings.deepSeekSearchConfig = current.copy(enabled = enabled)
                    else settings.deepSeekFetchConfig = current.copy(enabled = enabled)
                    onChanged()
                },
            )
        }
        KimiDivider()
        OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it; invalidUrl = false; saved = false },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(uiText(R.string.label_base_url)) },
            placeholder = { Text(DeepSeekWebConfig.DEFAULT_BASE_URL) },
            isError = invalidUrl,
            singleLine = true,
        )
        if (invalidUrl) Text(uiText(R.string.deepseek_invalid_url), color = MaterialTheme.colorScheme.error)
        OutlinedTextField(
            value = apiKey,
            onValueChange = { apiKey = it; invalidKey = false; saved = false },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("API Key") },
            visualTransformation = PasswordVisualTransformation(),
            isError = invalidKey,
            singleLine = true,
        )
        if (invalidKey) Text(uiText(R.string.deepseek_key_required), color = MaterialTheme.colorScheme.error)
        Text(uiText(R.string.deepseek_config_hint), color = KimiMuted, style = MaterialTheme.typography.bodySmall)
        Button(
            onClick = {
                val current = if (search) settings.deepSeekSearchConfig else settings.deepSeekFetchConfig
                val updated = current.copy(baseUrl = baseUrl, apiKey = apiKey).normalized()
                invalidKey = updated.apiKey.any { it.code !in 32..126 }
                invalidUrl = runCatching { updated.endpoint(if (search) "search" else "fetch") }.isFailure
                if (!invalidKey && !invalidUrl) {
                    if (search) settings.deepSeekSearchConfig = updated else settings.deepSeekFetchConfig = updated
                    baseUrl = updated.baseUrl
                    apiKey = updated.apiKey
                    saved = true
                    onChanged()
                }
            },
            shape = KimiPillShape,
        ) { Text(uiText(R.string.file_editor_save)) }
        if (saved) Text(uiText(R.string.deepseek_config_saved), color = MaterialTheme.colorScheme.primary)
    }
}
