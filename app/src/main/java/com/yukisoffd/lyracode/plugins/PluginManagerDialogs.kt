package com.yukisoffd.lyracode.plugins

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.combo.core.model.PluginInfo
import com.yukisoffd.lyracode.KimiCardBox
import com.yukisoffd.lyracode.KimiMenuRow
import com.yukisoffd.lyracode.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import java.io.IOException

private enum class PluginAction { Restore, Remove, Update }

@Composable
internal fun InstalledPluginDialog(
    model: PluginManagerViewModel,
    plugin: PluginInfo,
    onDismiss: () -> Unit,
    onLocalUpdate: () -> Unit,
) {
    val context = LocalContext.current
    val details by produceState<InstalledPluginDetails?>(null, plugin, context) {
        value = withContext(Dispatchers.IO) { readInstalledPluginDetails(context, plugin) }
    }
    val canRestore by produceState(false, plugin) {
        value = withContext(Dispatchers.IO) { model.canRestore(plugin) }
    }
    var action by rememberSaveable(plugin.id) { mutableStateOf<PluginAction?>(null) }

    when (action) {
        PluginAction.Remove, PluginAction.Restore -> {
            val restoring = action == PluginAction.Restore
            val label = if (restoring) R.string.plugins_restore else R.string.plugins_remove
            AlertDialog(
                onDismissRequest = { action = null },
                title = { Text(stringResource(if (restoring) R.string.plugins_restore_confirm else R.string.plugins_remove_confirm, plugin.name)) },
                text = if (restoring) ({ Text(stringResource(R.string.plugins_restore_description)) }) else null,
                confirmButton = {
                    TextButton(onClick = {
                        onDismiss()
                        if (restoring) model.restore(plugin) else model.remove(plugin)
                    }) { Text(stringResource(label)) }
                },
                dismissButton = { TextButton(onClick = { action = null }) { Text(stringResource(R.string.action_cancel)) } },
            )
        }
        PluginAction.Update -> {
            val update = model.updates.firstOrNull { it.metadata.packageName == plugin.id }
            AlertDialog(
                onDismissRequest = { action = null },
                title = { Text(stringResource(R.string.plugins_update)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (model.loadingSources) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        } else {
                            Text(if (update == null) stringResource(R.string.plugins_update_local_help)
                                else stringResource(R.string.plugins_update_to, update.metadata.versionName))
                            val problems = model.sourceResults.orEmpty().mapNotNull { it.problem(context) }
                            if (update == null && problems.isNotEmpty()) {
                                Text(problems.first(), color = MaterialTheme.colorScheme.error, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        OutlinedButton(onClick = onLocalUpdate) { Text(stringResource(R.string.plugins_select_update_apk)) }
                    }
                },
                confirmButton = {
                    if (update != null) {
                        TextButton(enabled = !model.busy, onClick = {
                            if (update.downloadUrl == null) {
                                context.openPluginLink(update.link)
                            } else {
                                onDismiss()
                                model.download(update, update = true)
                            }
                        }) {
                            Text(stringResource(if (update.downloadUrl == null) R.string.plugins_visit_link else R.string.plugins_update))
                        }
                    }
                },
                dismissButton = { TextButton(onClick = { action = null }) { Text(stringResource(R.string.action_cancel)) } },
            )
        }
        null -> {
            val info = details
            val logo = remember(info?.icon) { info?.icon?.toBitmap(width = 128, height = 128)?.asImageBitmap() }
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { PluginDetailTitle(info?.metadata?.name ?: plugin.name, plugin.versionName, logo) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (info != null) {
                            PluginMetadataFields(info.metadata)
                            PluginMetadataField(R.string.plugins_meta_priority, info.priority?.toString())
                            PluginDescription(info.metadata.description)
                        } else {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        HorizontalDivider(Modifier.padding(vertical = 4.dp))
                        KimiMenuRow(Icons.Default.Info, stringResource(R.string.plugins_diagnostics), enabled = !model.busy) {
                            onDismiss()
                            model.showDiagnostics(context, plugin)
                        }
                        KimiMenuRow(Icons.Default.Restore, stringResource(R.string.plugins_restore),
                            value = if (info != null && !canRestore) stringResource(R.string.plugins_no_restore) else "",
                            enabled = !model.busy && canRestore) { action = PluginAction.Restore }
                        KimiMenuRow(Icons.Default.SystemUpdate, stringResource(R.string.plugins_update), enabled = !model.busy) {
                            model.ensureSources()
                            action = PluginAction.Update
                        }
                        KimiMenuRow(Icons.Default.DeleteOutline, stringResource(R.string.plugins_remove), enabled = !model.busy) {
                            action = PluginAction.Remove
                        }
                    }
                },
                confirmButton = {
                    TextButton(enabled = !model.busy && plugin.enabled, onClick = {
                        onDismiss()
                        model.open(plugin)
                    }) { Text(stringResource(R.string.plugins_open_page)) }
                },
                dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
            )
        }
    }
}

@Composable
internal fun CatalogPluginCard(plugin: CatalogPlugin, installed: PluginInfo?, onClick: () -> Unit) {
    val context = LocalContext.current
    val metadata = plugin.metadata
    val logo = catalogLogo(plugin.logoUrl)
    KimiCardBox(Modifier.clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            logo?.let { PluginLogo(it, 40) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(metadata.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(
                        metadata.versionName,
                        metadata.sizeBytes?.let { Formatter.formatShortFileSize(context, it) },
                        plugin.developer,
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                metadata.description?.let { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium) }
                if (installed != null) {
                    Text(stringResource(R.string.plugins_installed_version, installed.versionName),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
internal fun CatalogPluginDialog(model: PluginManagerViewModel, plugin: CatalogPlugin, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val metadata = plugin.metadata
    val installed = model.plugins.firstOrNull { it.id == metadata.packageName }
    val compatible = plugin.isCompatible()
    val canDownload = compatible && plugin.downloadUrl != null && (installed == null || installed.versionCode < metadata.versionCode)
    val logo = catalogLogo(plugin.logoUrl)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { PluginDetailTitle(metadata.name, metadata.versionName, logo) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PluginMetadataFields(metadata)
                PluginMetadataField(R.string.plugins_meta_developer, plugin.developer)
                PluginMetadataField(R.string.plugins_meta_source, plugin.source.toString())
                installed?.let { PluginMetadataField(R.string.plugins_installed, it.versionName) }
                PluginDescription(metadata.description)
                if (!compatible) Text(stringResource(R.string.plugins_catalog_incompatible), color = MaterialTheme.colorScheme.error)
                if (canDownload) Text(stringResource(R.string.plugins_trust), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { context.openPluginLink(plugin.link) }) {
                    Text(stringResource(R.string.plugins_visit_link))
                }
            }
        },
        confirmButton = {
            if (canDownload) {
                TextButton(enabled = !model.busy, onClick = {
                    onDismiss()
                    model.download(plugin, update = installed != null)
                }) { Text(stringResource(if (installed == null) R.string.plugins_install else R.string.plugins_update)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
}

private fun Context.openPluginLink(link: HttpUrl) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link.toString())).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, R.string.plugins_error_link, Toast.LENGTH_SHORT).show()
    }
}

@Composable
internal fun PluginSourcesDialog(sources: List<HttpUrl>, onDismiss: () -> Unit, onSave: (List<HttpUrl>) -> Unit) {
    var urls by rememberSaveable(sources) { mutableStateOf(ArrayList(sources.map(HttpUrl::toString))) }
    var input by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<Int?>(null) }
    fun addSource(): Boolean {
        val url = pluginWebUrl(input)?.newBuilder()?.fragment(null)?.build()?.toString()
        if (url == null || url in urls) {
            error = if (url == null) R.string.plugins_source_invalid_url else R.string.plugins_source_duplicate
            return false
        }
        urls = ArrayList(urls + url)
        input = ""
        error = null
        return true
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.plugins_set_sources)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.plugins_source_url_help), style = MaterialTheme.typography.bodyMedium)
                for (url in urls) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(url, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        IconButton(onClick = { urls = ArrayList(urls - url); error = null }) {
                            Icon(Icons.Default.Close, stringResource(R.string.plugins_remove_source, url))
                        }
                    }
                }
                OutlinedTextField(
                    value = input, onValueChange = { input = it; error = null },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, isError = error != null,
                    label = { Text(stringResource(R.string.plugins_source_url)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    supportingText = error?.let { id -> { Text(stringResource(id)) } },
                )
                TextButton(onClick = { addSource() }, enabled = input.isNotBlank()) { Text(stringResource(R.string.action_add)) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (input.isBlank() || addSource()) onSave(urls.mapNotNull(::pluginWebUrl))
            }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

private val catalogLogos = android.util.LruCache<HttpUrl, ImageBitmap>(32)

@Composable
private fun catalogLogo(url: HttpUrl?): ImageBitmap? {
    if (url == null) return null
    val logo by produceState(catalogLogos.get(url), url) {
        value = catalogLogos.get(url) ?: withContext(Dispatchers.IO) {
            try {
                PluginCatalog.logo(url)?.asImageBitmap()?.also { catalogLogos.put(url, it) }
            } catch (_: IOException) {
                null
            } catch (_: PluginFailure) {
                null
            }
        }
    }
    return logo
}

@Composable
private fun PluginLogo(image: ImageBitmap, size: Int) {
    Image(image, contentDescription = null, modifier = Modifier.size(size.dp).clip(RoundedCornerShape(10.dp)))
}

@Composable
private fun PluginDetailTitle(name: String, version: String, logo: ImageBitmap?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        logo?.let { PluginLogo(it, 48) }
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.headlineSmall)
            Text(version, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PluginMetadataFields(plugin: PluginMetadata) {
    val context = LocalContext.current
    PluginMetadataField(R.string.plugins_meta_package, plugin.packageName)
    PluginMetadataField(R.string.plugins_meta_version_code, plugin.versionCode.toString())
    PluginMetadataField(R.string.plugins_meta_size, plugin.sizeBytes?.let { Formatter.formatShortFileSize(context, it) })
    PluginMetadataField(R.string.plugins_meta_api, plugin.apiVersion?.toString())
    PluginMetadataField(R.string.plugins_meta_min_lyra, plugin.minLyraCodeVersion)
    PluginMetadataField(R.string.plugins_meta_min_android, plugin.minAndroidSdk?.let { api ->
        val version = when (api) {
            21 -> "5.0"
            22 -> "5.1"
            23 -> "6.0"
            24 -> "7.0"
            25 -> "7.1"
            26 -> "8.0"
            27 -> "8.1"
            28 -> "9"
            29 -> "10"
            30 -> "11"
            31 -> "12"
            32 -> "12L"
            in 33..37 -> (api - 20).toString()
            else -> null
        }
        if (version == null) stringResource(R.string.plugins_meta_android_api, api)
        else stringResource(R.string.plugins_meta_android_release, version, api)
    })
}

@Composable
private fun PluginMetadataField(label: Int, value: String?) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(label), Modifier.weight(0.45f), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value ?: stringResource(R.string.plugins_meta_unspecified), Modifier.weight(0.55f),
            style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun PluginDescription(description: String?) {
    description?.let { Text(it, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium) }
}
