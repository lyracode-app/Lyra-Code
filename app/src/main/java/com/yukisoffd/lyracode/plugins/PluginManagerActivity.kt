package com.yukisoffd.lyracode.plugins

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yukisoffd.lyracode.BuildConfig
import com.yukisoffd.lyracode.KimiCardBox
import com.yukisoffd.lyracode.LyraCodeTheme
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

private enum class PluginTab(val label: Int) {
    Installed(R.string.plugins_installed),
    Catalog(R.string.plugins_catalog),
}

private val pluginApkMimeTypes = arrayOf("application/vnd.android.package-archive", "application/octet-stream")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PluginManagerScreen(model: PluginManagerViewModel, activity: PluginManagerActivity) {
    val context = LocalContext.current
    var pendingUpdate by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val updateId = pendingUpdate
        pendingUpdate = null
        uri?.let { model.install(it, updateId = updateId) }
    }
    val debugPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { model.install(it, debugReload = true) }
    }
    var tab by rememberSaveable { mutableStateOf(PluginTab.Installed) }
    var showMenu by remember { mutableStateOf(false) }
    var showSources by rememberSaveable { mutableStateOf(false) }
    var installedId by rememberSaveable { mutableStateOf<String?>(null) }
    var catalogKey by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    val opened = model.opened
    val windowBack = activity.rememberPluginWindowBack(enabled = opened == null)
    val openedBack = rememberPredictiveBackGestureState(
        enabled = activity.followsBackEdge && opened != null,
        onBack = model::closePlugin,
    )
    BackHandler(enabled = !activity.followsBackEdge && opened != null, onBack = model::closePlugin)
    LaunchedEffect(tab, model.busy) {
        if (tab == PluginTab.Catalog) model.ensureSources()
    }

    val renderPage: @Composable (Boolean) -> Unit = { showPlugin ->
        val pluginPage = opened?.takeIf { showPlugin }
        Scaffold(
            modifier = Modifier.predictiveBackTransform(if (showPlugin) openedBack else windowBack),
            topBar = {
                TopAppBar(
                    expandedHeight = 56.dp,
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        navigationIconContentColor = MaterialTheme.colorScheme.primary,
                    ),
                    title = { Text(pluginPage?.first?.name ?: stringResource(R.string.plugins_title)) },
                    navigationIcon = {
                        IconButton(onClick = if (pluginPage == null) activity::finish else model::closePlugin) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.cd_back))
                        }
                    },
                    actions = {
                        if (pluginPage == null) {
                            if (tab == PluginTab.Catalog && model.sources.isNotEmpty()) {
                                IconButton(onClick = model::refreshSources, enabled = !model.busy && !model.loadingSources) {
                                    Icon(Icons.Default.Refresh, stringResource(R.string.plugins_refresh_sources))
                                }
                            }
                            Box {
                                IconButton(onClick = { showMenu = true }) {
                                    Icon(Icons.Default.MoreVert, stringResource(R.string.plugins_more))
                                }
                                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.plugins_import)) }, enabled = !model.busy, onClick = {
                                        showMenu = false
                                        pendingUpdate = null
                                        picker.launch(pluginApkMimeTypes)
                                    })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.plugins_set_sources)) }, enabled = !model.busy, onClick = {
                                        showMenu = false
                                        showSources = true
                                    })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.plugins_check_updates)) }, enabled = !model.busy, onClick = {
                                        showMenu = false
                                        if (model.sources.isEmpty()) showSources = true else {
                                            tab = PluginTab.Installed
                                            model.checkUpdates(context)
                                        }
                                    })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.plugins_update_all)) }, enabled = !model.busy, onClick = {
                                        showMenu = false
                                        if (model.sources.isEmpty()) showSources = true else {
                                            tab = PluginTab.Installed
                                            model.updateAll(context)
                                        }
                                    })
                                    if (BuildConfig.DEBUG && model.plugins.isNotEmpty()) {
                                        DropdownMenuItem(text = { Text(stringResource(R.string.plugins_debug_reload)) }, enabled = !model.busy, onClick = {
                                            showMenu = false
                                            debugPicker.launch(pluginApkMimeTypes)
                                        })
                                    }
                                }
                            }
                        }
                    },
                )
            },
        ) { insets ->
            Box(Modifier.fillMaxSize().padding(insets)) {
                if (pluginPage != null) {
                    val pluginContext = remember(context, pluginPage) { pluginPageContext(context) }
                    Column {
                        model.error?.let { Text(stringResource(R.string.plugins_failed, context.pluginError(it)), color = MaterialTheme.colorScheme.error) }
                        CompositionLocalProvider(LocalContext provides pluginContext) { pluginPage.second.Content() }
                    }
                } else {
                    Column {
                        PrimaryTabRow(selectedTabIndex = tab.ordinal, containerColor = MaterialTheme.colorScheme.background) {
                            for (page in PluginTab.entries) {
                                Tab(selected = page == tab, onClick = { tab = page }, text = {
                                    Text(stringResource(page.label), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                })
                            }
                        }
                        if (model.busy || (tab == PluginTab.Catalog && model.loadingSources)) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        key(tab) {
                            PluginManagerList(
                                model, tab, query, { query = it }, { showSources = true },
                                { installedId = it }, { catalogKey = it },
                            )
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

    model.plugins.firstOrNull { it.id == installedId }?.let { plugin ->
        InstalledPluginDialog(model, plugin, onDismiss = { installedId = null }) {
            pendingUpdate = plugin.id
            installedId = null
            picker.launch(pluginApkMimeTypes)
        }
    }
    model.catalog.firstOrNull { it.key == catalogKey }?.let { plugin ->
        CatalogPluginDialog(model, plugin, onDismiss = { catalogKey = null })
    }
    if (showSources) {
        PluginSourcesDialog(model.sources, { showSources = false }) {
            showSources = false
            model.saveSources(it)
        }
    }
    model.diagnostics?.let { detail ->
        AlertDialog(
            onDismissRequest = model::closeDiagnostics,
            title = { Text(stringResource(R.string.plugins_diagnostics)) },
            text = { Text(detail, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = model::closeDiagnostics) { Text(stringResource(R.string.action_close)) } },
        )
    }
}

@Composable
private fun PluginManagerList(
    model: PluginManagerViewModel,
    tab: PluginTab,
    query: String,
    onSearch: (String) -> Unit,
    onSources: () -> Unit,
    onInstalled: (String) -> Unit,
    onCatalog: (String) -> Unit,
) {
    val context = LocalContext.current
    val state = rememberLazyListState()
    LaunchedEffect(model.error, model.messages, query) {
        if (state.firstVisibleItemIndex > 0) state.scrollToItem(0)
    }
    LazyColumn(
        state = state,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        model.error?.let { error ->
            item { Text(stringResource(R.string.plugins_failed, context.pluginError(error)), color = MaterialTheme.colorScheme.error) }
        }
        when (tab) {
            PluginTab.Installed -> {
                items(model.messages) { Text(it, style = MaterialTheme.typography.bodyMedium) }
                if (!model.busy && model.plugins.isEmpty()) item { PluginEmptyMessage(R.string.plugins_empty) }
                val updatedPackages = model.updates.mapTo(HashSet()) { it.metadata.packageName }
                items(model.plugins, key = { it.id }) { plugin ->
                    KimiCardBox(Modifier.clickable { onInstalled(plugin.id) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                plugin.name, Modifier.weight(1f).padding(end = 12.dp),
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (plugin.id in updatedPackages) {
                                Badge(
                                    modifier = Modifier.align(Alignment.Top).padding(end = 8.dp),
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ) {
                                    Text(stringResource(R.string.plugins_update_badge), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            val switchLabel = stringResource(R.string.plugins_enabled_switch, plugin.name)
                            Switch(
                                checked = plugin.enabled, enabled = !model.busy,
                                onCheckedChange = { model.setEnabled(plugin, it) },
                                modifier = Modifier.semantics { contentDescription = switchLabel },
                            )
                        }
                    }
                }
            }
            PluginTab.Catalog -> {
                if (model.sources.isEmpty()) item {
                    KimiCardBox {
                        Text(stringResource(R.string.plugins_no_sources))
                        TextButton(onClick = onSources) { Text(stringResource(R.string.plugins_set_sources)) }
                    }
                } else {
                    item {
                        OutlinedTextField(
                            value = query, onValueChange = onSearch, singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.plugins_search)) },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            trailingIcon = if (query.isEmpty()) null else ({
                                IconButton(onClick = { onSearch("") }) {
                                    Icon(Icons.Default.Close, stringResource(R.string.plugins_clear_search))
                                }
                            }),
                        )
                    }
                    val problems = model.sourceResults.orEmpty().mapNotNull { it.problem(context) }
                    items(problems) { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
                    val plugins = model.catalog.filter { it.matches(query.trim()) }.sortedBy { it.metadata.name.lowercase() }
                    if (plugins.isEmpty() && model.sourceResults != null && !model.loadingSources && !model.busy &&
                        model.sourceResults.orEmpty().any { it.error == null }
                    ) item {
                        PluginEmptyMessage(if (query.isNotBlank()) R.string.plugins_search_empty else R.string.plugins_catalog_empty)
                    }
                    items(plugins, key = { it.key }) { plugin ->
                        CatalogPluginCard(plugin, model.plugins.firstOrNull { it.id == plugin.metadata.packageName }) { onCatalog(plugin.key) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginEmptyMessage(message: Int) {
    KimiCardBox { Text(stringResource(message), style = MaterialTheme.typography.bodyMedium) }
}
