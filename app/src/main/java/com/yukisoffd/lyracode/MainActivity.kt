package com.yukisoffd.lyracode

import android.Manifest
import android.app.Activity
import android.app.WallpaperManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.LocaleList
import android.os.Looper
import android.os.StrictMode
import android.provider.Settings
import android.provider.MediaStore
import android.util.Base64
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.MediaController
import android.widget.VideoView
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.core.content.edit
import com.yukisoffd.lyracode.ai.ChatRecord
import com.yukisoffd.lyracode.ai.TodoItem
import com.yukisoffd.lyracode.data.ApiProfile
import com.yukisoffd.lyracode.data.AppSettings
import com.yukisoffd.lyracode.data.AuditEntry
import com.yukisoffd.lyracode.data.BackupManager
import com.yukisoffd.lyracode.data.BackupOptions
import com.yukisoffd.lyracode.data.Conversation
import com.yukisoffd.lyracode.data.McpServerConfig
import com.yukisoffd.lyracode.data.McpToolDefinition
import com.yukisoffd.lyracode.data.SkillPack
import com.yukisoffd.lyracode.data.SshServerConfig
import com.yukisoffd.lyracode.data.WebDavServerConfig
import com.yukisoffd.lyracode.filetransfer.FileTransferClient
import com.yukisoffd.lyracode.mcp.LocalMcpServerManager
import com.yukisoffd.lyracode.mcp.McpClientManager
import com.yukisoffd.lyracode.server.MiniServerManager
import com.yukisoffd.lyracode.ssh.SshExecutor
import com.yukisoffd.lyracode.ssh.SshTerminalSessionManager
import com.yukisoffd.lyracode.ssh.LocalProotTerminalSessionManager
import com.yukisoffd.lyracode.system.SystemCommandExecutor
import com.yukisoffd.lyracode.tasks.DownloadTaskManager
import com.yukisoffd.lyracode.tasks.ScheduledTaskManager
import com.yukisoffd.lyracode.termux.TermuxExecutor
import com.yukisoffd.lyracode.webdav.TransferProgress
import com.yukisoffd.lyracode.webdav.WebDavClient
import com.yukisoffd.lyracode.workspace.UploadedFile
import com.yukisoffd.lyracode.workspace.UploadedFileManager
import com.yukisoffd.lyracode.workspace.WorkspaceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import com.yukisoffd.lyracode.plugins.PluginContentOutlet
import com.yukisoffd.lyracode.plugins.publishPluginLauncherShortcut
import com.yukisoffd.lyracode.plugins.PluginExtensions
import com.yukisoffd.lyracode.plugins.pluginLanguageTag
import com.yukisoffd.lyracode.plugins.withPluginTranslations
import java.text.SimpleDateFormat
import java.io.File
import java.io.FileOutputStream
import java.net.URL
import java.util.Date
import java.util.Locale
import kotlin.math.min
import kotlin.math.max
import kotlin.math.abs
import android.graphics.Canvas as AndroidCanvas

open class MainActivity : ComponentActivity() {
    private var appearanceRefresh by mutableIntStateOf(0)
    private var attachedLanguageMode: String? = null
    private var webAccessManager: com.yukisoffd.lyracode.webaccess.WebAccessManager? = null
    private var controller: ChatController? = null
    internal var chatRuntime: ChatRuntime? = null
        private set
    private var miniServerManager: MiniServerManager? = null
    private var localMcpServerManager: LocalMcpServerManager? = null
    private var sshTerminalSessionManager: SshTerminalSessionManager? = null
    private var localProotTerminalSessionManager: LocalProotTerminalSessionManager? = null
    private val localNetworkPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) localMcpServerManager?.syncWithSettings()
    }

    override fun attachBaseContext(newBase: Context) {
        val languageMode = AppSettings(newBase).languageMode
        attachedLanguageMode = languageMode
        super.attachBaseContext(newBase.localizedContext(languageMode))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val pageWindow = this as? AppPageActivity
        if (pageWindow == null) setTheme(AppIcon.fromId(AppSettings(this).appIconId).splashTheme)
        super.onCreate(savedInstanceState)
        if (pageWindow?.replacingLocalPage == true && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
        }
        if (pageWindow == null) AppIconManager.onActivityCreated(this, restoringActivity = savedInstanceState != null)
        enableEdgeToEdge()
        if (!FirstUseConsentStore(this).isAccepted) {
            AppStrings.initialize(this)
            setContent {
                LyraCodeTheme(
                    darkMode = isSystemInDarkTheme(),
                    dynamicColor = false,
                    fontScale = LocalDensity.current.fontScale,
                    settings = AppSettings(this),
                    settingsRevision = 0,
                    dynamicColorRevision = 0,
                ) {
                    MainActivityWindow(this@MainActivity) {
                        FirstUseConsentScreen(
                            onAccepted = { recreate() },
                            onDeclined = { finishAndRemoveTask() },
                        )
                    }
                }
            }
            return
        }
        UpdateManifestEasterEggRuntime.initialize(this)
        if (pageWindow == null && savedInstanceState == null) UpdateManifestEasterEggRuntime.beginFreshAppTask()
        enableAndroid17CompatibilityDiagnostics()
        val settings = AppSettings(this)
        val startupLanguage = settings.languageMode
        val startupTranslations = PluginExtensions.registry.translations(startupLanguage)
        if (pageWindow == null) publishPluginLauncherShortcut(this)
        val compatibilityPreferences = getSharedPreferences(COMPATIBILITY_PREFERENCES, MODE_PRIVATE)
        AppStrings.initialize(this)
        if (pageWindow == null && savedInstanceState == null) settings.clearChatInputDrafts()
        val runtime = ChatRuntime.get(applicationContext)
        val owner = if (pageWindow != null) runtime.attachedActivity() else null
        if (owner == null) runtime.attach(this)
        chatRuntime = runtime
        val auditLogStore = runtime.auditLogStore
        val workspaceManager = runtime.workspaceManager
        val uploadedFileManager = runtime.uploadedFileManager
        val termuxExecutor = runtime.termuxExecutor
        val mcpClientManager = runtime.mcpClientManager
        val sshExecutor = runtime.sshExecutor
        val systemCommandExecutor = runtime.systemCommandExecutor
        val webDavClient = runtime.webDavClient
        val fileTransferClient = runtime.fileTransferClient
        val backupManager = runtime.backupManager
        val miniServerManager = runtime.miniServerManager
        val localMcpServerManager = runtime.localMcpServerManager
        val downloadTaskManager = runtime.downloadTaskManager
        val scheduledTaskManager = runtime.scheduledTaskManager
        val chatController = runtime.controller
        controller = chatController
        this.miniServerManager = miniServerManager
        this.localMcpServerManager = localMcpServerManager
        if (Android17Compatibility.hasLocalNetworkAccess(this)) {
            localMcpServerManager.syncWithSettings()
        }
        val sshTerminalSessionManager = owner?.sshTerminalSessionManager
            ?: SshTerminalSessionManager(sshExecutor).also { this.sshTerminalSessionManager = it }
        val localProotTerminalSessionManager = owner?.localProotTerminalSessionManager
            ?: LocalProotTerminalSessionManager(this) { workspaceManager.termuxRootPath() }
                .also { this.localProotTerminalSessionManager = it }
        val webAccessManager = owner?.webAccessManager
            ?: com.yukisoffd.lyracode.webaccess.WebAccessManager(this, settings,
                com.yukisoffd.lyracode.webaccess.WebAccessBridge(this, settings, chatController, workspaceManager, uploadedFileManager, mcpClientManager))
                .also { this.webAccessManager = it }

        setContent {
            var themeMode by remember(appearanceRefresh) { mutableStateOf(settings.themeMode) }
            var dynamicColorEnabled by remember(appearanceRefresh) { mutableStateOf(settings.dynamicColorEnabled) }
            var languageMode by remember(appearanceRefresh) { mutableStateOf(settings.languageMode) }
            var refreshRateMode by remember(appearanceRefresh) { mutableStateOf(settings.refreshRateMode) }
            var fontScaleMode by remember(appearanceRefresh) { mutableStateOf(settings.fontScaleMode) }
            var customFontScale by remember(appearanceRefresh) { mutableStateOf(settings.customFontScale) }
            var wallpaperColorRevision by remember { mutableIntStateOf(0) }
            var showLocalNetworkPermissionRationale by rememberSaveable {
                mutableStateOf(
                    Android17Compatibility.requiresLocalNetworkPermission() &&
                        !Android17Compatibility.hasLocalNetworkAccess(this@MainActivity) &&
                        !compatibilityPreferences.getBoolean(LOCAL_NETWORK_RATIONALE_SEEN, false),
                )
            }
            val systemDark = isSystemInDarkTheme()
            val systemFontScale = LocalDensity.current.fontScale
            val settingsRevision = chatController.settingsRevision.intValue
            var predictiveBackEnabled by remember(appearanceRefresh, settingsRevision) { mutableStateOf(settings.predictiveBackEnabled) }
            var predictiveBackStyle by remember(appearanceRefresh, settingsRevision) { mutableStateOf(settings.predictiveBackStyle) }
            if (pluginLanguageTag(startupLanguage) != null) {
                LaunchedEffect(startupLanguage) {
                    PluginExtensions.active.collect { catalog ->
                        if (catalog == null || settings.languageMode != startupLanguage) return@collect
                        val translations = PluginExtensions.registry.translations(startupLanguage)
                        if (translations.isEmpty()) {
                            settings.languageMode = AppSettings.LANGUAGE_EN
                            recreate()
                        } else if (translations != startupTranslations) {
                            recreate()
                        }
                    }
                }
            }
            LaunchedEffect(refreshRateMode) {
                applyPreferredRefreshRate(refreshRateMode)
            }
            DisposableEffect(dynamicColorEnabled) {
                if (dynamicColorEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val wallpaperManager = WallpaperManager.getInstance(this@MainActivity)
                    val listener = WallpaperManager.OnColorsChangedListener { _, _ -> wallpaperColorRevision++ }
                    wallpaperManager.addOnColorsChangedListener(listener, Handler(Looper.getMainLooper()))
                    onDispose { wallpaperManager.removeOnColorsChangedListener(listener) }
                } else {
                    onDispose { }
                }
            }
            val effectiveFontScale = when (fontScaleMode) {
                AppSettings.FONT_SCALE_SMALL -> 0.9f
                AppSettings.FONT_SCALE_NORMAL -> 1.0f
                AppSettings.FONT_SCALE_LARGE -> 1.12f
                AppSettings.FONT_SCALE_EXTRA_LARGE -> 1.25f
                AppSettings.FONT_SCALE_CUSTOM -> customFontScale
                else -> systemFontScale
            }.coerceIn(AppSettings.MIN_FONT_SCALE, AppSettings.MAX_FONT_SCALE)
            val darkMode = settings.resolveDarkMode(themeMode, systemDark)
            CompositionLocalProvider(
                LocalPredictiveBackStyle provides predictiveBackStyle,
                LocalActivityResultRegistryOwner provides this@MainActivity,
                LocalOnBackPressedDispatcherOwner provides this@MainActivity,
            ) {
                LyraCodeTheme(
                    darkMode = darkMode,
                    dynamicColor = dynamicColorEnabled,
                    fontScale = effectiveFontScale,
                    settings = settings,
                    settingsRevision = settingsRevision,
                    dynamicColorRevision = wallpaperColorRevision,
                ) {
                    val webColors = MaterialTheme.colorScheme
                    androidx.compose.runtime.SideEffect { webAccessManager.updateTheme(darkMode, webColors) }
                    MainActivityWindow(this@MainActivity, edgeToEdgeContent = true) {
                        PluginContentOutlet(
                            "app.shell",
                            page = true,
                            contributionsModifier = Modifier.windowInsetsPadding(mainActivityInsets().only(WindowInsetsSides.Vertical)),
                        ) {
                            LyraCodeApp(
                                settings = settings,
                                auditLogStore = auditLogStore,
                                workspaceManager = workspaceManager,
                                termuxExecutor = termuxExecutor,
                                mcpClientManager = mcpClientManager,
                                sshExecutor = sshExecutor,
                                sshTerminalSessionManager = sshTerminalSessionManager,
                                localProotTerminalSessionManager = localProotTerminalSessionManager,
                                systemCommandExecutor = systemCommandExecutor,
                                webDavClient = webDavClient,
                                fileTransferClient = fileTransferClient,
                                backupManager = backupManager,
                                miniServerManager = miniServerManager,
                                localMcpServerManager = localMcpServerManager,
                                webAccessManager = webAccessManager,
                                downloadTaskManager = downloadTaskManager,
                                scheduledTaskManager = scheduledTaskManager,
                                controller = chatController,
                                themeMode = themeMode,
                                onThemeModeChange = {
                                    themeMode = it
                                    settings.themeMode = it
                                    settings.darkMode = it == AppSettings.THEME_DARK
                                },
                                dynamicColorEnabled = dynamicColorEnabled,
                                onDynamicColorChange = {
                                    dynamicColorEnabled = it
                                    settings.dynamicColorEnabled = it
                                },
                                predictiveBackEnabled = predictiveBackEnabled,
                                onPredictiveBackChange = {
                                    predictiveBackEnabled = it
                                    settings.predictiveBackEnabled = it
                                },
                                onPredictiveBackStyleChange = {
                                    settings.predictiveBackStyle = it
                                    predictiveBackStyle = it
                                },
                                languageMode = languageMode,
                                onLanguageModeChange = {
                                    val normalized = AppSettings.normalizeLanguageMode(it)
                                    if (normalized != languageMode) {
                                        languageMode = normalized
                                        settings.languageMode = normalized
                                        recreate()
                                    }
                                },
                                refreshRateMode = refreshRateMode,
                                onRefreshRateModeChange = {
                                    refreshRateMode = it
                                    settings.refreshRateMode = it
                                },
                                fontScaleMode = fontScaleMode,
                                customFontScale = customFontScale,
                                onFontScaleModeChange = {
                                    fontScaleMode = it
                                    settings.fontScaleMode = it
                                },
                                onCustomFontScaleChange = {
                                    customFontScale = it
                                    settings.customFontScale = it
                                },
                                windowPage = pageWindow?.page,
                                windowSettingsDetail = pageWindow?.settingsDetail,
                                openPageWindow = { page, detail, replacingLocalPage ->
                                    startActivity(AppPageActivity.intent(this@MainActivity, page, detail, replacingLocalPage))
                                },
                                closePageWindow = ::finish,
                            )
                        }
                        if (showLocalNetworkPermissionRationale) {
                            AlertDialog(
                                onDismissRequest = {
                                    showLocalNetworkPermissionRationale = false
                                    compatibilityPreferences.edit {
                                        putBoolean(LOCAL_NETWORK_RATIONALE_SEEN, true)
                                    }
                                },
                                title = { Text(uiText(R.string.local_network_permission_title)) },
                                text = { Text(uiText(R.string.local_network_permission_rationale)) },
                                confirmButton = {
                                    TextButton(
                                        onClick = {
                                            showLocalNetworkPermissionRationale = false
                                            compatibilityPreferences.edit {
                                                putBoolean(LOCAL_NETWORK_RATIONALE_SEEN, true)
                                            }
                                            requestLocalNetworkPermission()
                                        },
                                    ) { Text(uiText(R.string.action_enable)) }
                                },
                                dismissButton = {
                                    TextButton(
                                        onClick = {
                                            showLocalNetworkPermissionRationale = false
                                            compatibilityPreferences.edit {
                                                putBoolean(LOCAL_NETWORK_RATIONALE_SEEN, true)
                                            }
                                        },
                                    ) { Text(uiText(R.string.action_later)) }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    internal fun requestLocalNetworkPermission() {
        if (Android17Compatibility.requiresLocalNetworkPermission() &&
            !Android17Compatibility.hasLocalNetworkAccess(this)
        ) {
            localNetworkPermissionLauncher.launch(
                Android17Compatibility.ACCESS_LOCAL_NETWORK_PERMISSION,
            )
        }
    }

    private fun enableAndroid17CompatibilityDiagnostics() {
        if (BuildConfig.DEBUG && Build.VERSION.SDK_INT >= Android17Compatibility.API_LEVEL) {
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder(StrictMode.getVmPolicy())
                    .detectImplicitUriPermissionGrant()
                    .penaltyLog()
                    .build(),
            )
        }
    }

    override fun onResume() {
        super.onResume()
        appearanceRefresh++
        if (attachedLanguageMode != AppSettings(this).languageMode) recreate()
    }

    override fun onStop() {
        super.onStop()
        if (this !is AppPageActivity && !isChangingConfigurations) {
            AppIconManager.syncSplashTheme(this)
            AppIconManager.applySavedIcon(applicationContext)
        }
    }

    override fun onDestroy() {
        webAccessManager?.stop()
        chatRuntime?.detach(this)
        chatRuntime = null
        sshTerminalSessionManager?.close()
        localProotTerminalSessionManager?.close()
        if (this !is AppPageActivity && isFinishing && controller != null) {
            AppSettings(this).clearChatInputDrafts()
        }
        super.onDestroy()
    }

    private fun applyPreferredRefreshRate(mode: String) {
        val preferredRate = when (mode) {
            AppSettings.REFRESH_RATE_30 -> 30f
            AppSettings.REFRESH_RATE_60 -> 60f
            AppSettings.REFRESH_RATE_90 -> 90f
            AppSettings.REFRESH_RATE_120 -> 120f
            else -> 0f
        }
        val attrs = window.attributes
        if (attrs.preferredRefreshRate != preferredRate) {
            attrs.preferredRefreshRate = preferredRate
            window.attributes = attrs
        }
    }

    companion object {
        internal const val TERMUX_RUN_COMMAND_PERMISSION = "com.termux.permission.RUN_COMMAND"
        private const val COMPATIBILITY_PREFERENCES = "android_compatibility"
        private const val LOCAL_NETWORK_RATIONALE_SEEN = "android_17_local_network_rationale_seen"
    }
}

internal fun Context.localizedContext(languageMode: String): Context {
    val locale = when (AppSettings.normalizeLanguageMode(languageMode)) {
        AppSettings.LANGUAGE_ZH_CN -> Locale.SIMPLIFIED_CHINESE
        AppSettings.LANGUAGE_ZH_TW -> Locale.TRADITIONAL_CHINESE
        AppSettings.LANGUAGE_EN -> Locale.ENGLISH
        else -> pluginLanguageTag(languageMode.trim())?.let(Locale::forLanguageTag)
    } ?: return this
    val configuration = Configuration(resources.configuration)
    configuration.setLocales(LocaleList(locale))
    return createConfigurationContext(configuration).withPluginTranslations()
}






