package com.yukisoffd.lyracode.plugins

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.combo.core.model.PluginInfo
import com.yukisoffd.lyracode.BuildConfig
import com.yukisoffd.lyracode.LyraCodeTheme
import com.yukisoffd.lyracode.KimiCardBox
import com.yukisoffd.lyracode.KimiMenuRow
import com.yukisoffd.lyracode.KimiSectionLabel
import com.yukisoffd.lyracode.R
import com.yukisoffd.lyracode.data.AppSettings
import com.yukisoffd.lyracode.predictiveBackTransform
import com.yukisoffd.lyracode.rememberPredictiveBackGestureState
import com.yukisoffd.lyracode.resolveDarkMode

class PluginManagerActivity : LocalizedPluginActivity() {
    override val supportsPageBackAnimation = true
    private val model by viewModels<PluginManagerViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = AppSettings(this)
        setContent {
            val dark = settings.resolveDarkMode(settings.themeMode, isSystemInDarkTheme())
            LyraCodeTheme(dark, settings.dynamicColorEnabled, settings.effectiveFontScale(LocalDensity.current.fontScale),
                settings, 0, 0) {
                WithDefaultPluginContent {
                    PluginManagerScreen(model, this@PluginManagerActivity)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ACTION_MANAGE_PLUGINS) {
            model.closePlugin()
            model.closeDiagnostics()
        }
    }

    companion object {
        private const val ACTION_MANAGE_PLUGINS = "com.yukisoffd.lyracode.action.MANAGE_PLUGINS"

        internal fun managementIntent(context: Context) =
            Intent(context, PluginManagerActivity::class.java).setAction(ACTION_MANAGE_PLUGINS).withPluginPagePreferences(context)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PluginManagerScreen(model: PluginManagerViewModel, activity: PluginManagerActivity) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(model::install)
    }
    val debugPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { model.install(it, debugReload = true) }
    }
    var removing by remember { mutableStateOf<PluginInfo?>(null) }
    val opened = model.opened
    val listState = rememberLazyListState()
    val extensions = LocalPluginExtensions.current.associateBy { it.id }
    val windowBack = activity.rememberPluginWindowBack(enabled = opened == null)
    val openedBack = rememberPredictiveBackGestureState(
        enabled = activity.followsBackEdge && opened != null,
        onBack = model::closePlugin,
    )
    BackHandler(enabled = !activity.followsBackEdge && opened != null, onBack = model::closePlugin)
    val renderPage: @Composable (Boolean) -> Unit = { showPlugin ->
        val pluginPage = opened?.takeIf { showPlugin }
        Scaffold(modifier = Modifier.predictiveBackTransform(if (showPlugin) openedBack else windowBack), topBar = {
            TopAppBar(
                expandedHeight = 56.dp,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background,
                    navigationIconContentColor = MaterialTheme.colorScheme.primary),
                title = { Text(pluginPage?.first?.name ?: stringResource(R.string.plugins_title)) },
                navigationIcon = {
                    IconButton(onClick = if (pluginPage == null) activity::finish else model::closePlugin) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.cd_back))
                    }
                },
            )
        }) { insets ->
            Box(Modifier.fillMaxSize().padding(insets)) {
                if (pluginPage != null) {
                    val pluginContext = remember(context, pluginPage) { pluginPageContext(context) }
                    Column {
                        model.error?.let { Text(stringResource(R.string.plugins_failed, context.pluginError(it)), color = MaterialTheme.colorScheme.error) }
                        CompositionLocalProvider(LocalContext provides pluginContext) { pluginPage.second.Content() }
                    }
                } else {
                    LazyColumn(state = listState, contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        item {
                            KimiCardBox {
                                KimiMenuRow(Icons.Default.FileOpen, stringResource(R.string.plugins_import), enabled = !model.busy) {
                                    picker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream"))
                                }
                                if (BuildConfig.DEBUG && model.plugins.isNotEmpty()) {
                                    KimiMenuRow(Icons.Default.FileOpen, stringResource(R.string.plugins_debug_reload), enabled = !model.busy) {
                                        debugPicker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream"))
                                    }
                                }
                                Text(stringResource(R.string.plugins_trust), color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (model.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        model.error?.let { detail -> item {
                            Text(stringResource(R.string.plugins_failed, context.pluginError(detail)), color = MaterialTheme.colorScheme.error)
                        } }
                        item { KimiSectionLabel(stringResource(R.string.plugins_installed)) }
                        if (!model.busy && model.plugins.isEmpty()) item {
                            KimiCardBox { Text(stringResource(R.string.plugins_empty), style = MaterialTheme.typography.bodyMedium) }
                        }
                        items(model.plugins, key = { it.id }) { plugin ->
                            val extension = extensions[plugin.id]
                            KimiCardBox {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(plugin.name, style = MaterialTheme.typography.titleMedium)
                                        Text("${plugin.id} · ${plugin.versionName}", style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Switch(checked = plugin.enabled, enabled = !model.busy,
                                        onCheckedChange = { model.setEnabled(plugin, it) },
                                        modifier = Modifier.semantics { contentDescription = plugin.name })
                                    IconButton(enabled = !model.busy, onClick = { model.showDiagnostics(context, plugin) }) {
                                        Icon(Icons.Default.Info, stringResource(R.string.plugins_diagnostics))
                                    }
                                    IconButton(enabled = !model.busy, onClick = { removing = plugin }) {
                                        Icon(Icons.Default.DeleteOutline, stringResource(R.string.plugins_remove))
                                    }
                                }
                                val capabilities = listOfNotNull(
                                    if (extension?.theme != null) stringResource(R.string.plugins_app_theme) else null,
                                    if (extension != null && extension.tools.isNotEmpty()) stringResource(R.string.plugins_tool_count, extension.tools.size) else null,
                                )
                                if (capabilities.isNotEmpty()) Text(capabilities.joinToString(" · "),
                                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                KimiMenuRow(Icons.Default.Extension, stringResource(R.string.plugins_open), plugin.description,
                                    enabled = !model.busy && plugin.enabled) { model.open(plugin) }
                            }
                        }
                    }
                }
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
        if (opened == null || openedBack.isInProgress) renderPage(false)
        if (opened != null) renderPage(true)
    }
    model.diagnostics?.let { detail ->
        AlertDialog(onDismissRequest = model::closeDiagnostics,
            title = { Text(stringResource(R.string.plugins_diagnostics)) },
            text = { Text(detail) },
            confirmButton = { TextButton(onClick = model::closeDiagnostics) { Text(stringResource(android.R.string.ok)) } },
        )
    }
    removing?.let { plugin ->
        AlertDialog(onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.plugins_remove_confirm, plugin.name)) },
            confirmButton = { TextButton(onClick = { removing = null; model.remove(plugin) }) {
                Text(stringResource(R.string.plugins_remove))
            } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.action_cancel)) } })
    }
}
