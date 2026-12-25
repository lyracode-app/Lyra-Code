package com.yukisoffd.lyracode

import com.yukisoffd.lyracode.plugins.PluginContentOutlet

import com.yukisoffd.lyracode.widgets.WidgetHost
import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.DisplayMetrics
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.material.icons.filled.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.content.ContextCompat
import com.yukisoffd.lyracode.data.AppSettings
import com.yukisoffd.lyracode.data.ConversationStore
import com.yukisoffd.lyracode.chat.pending.PendingInputSnapshot
import com.yukisoffd.lyracode.interaction.session.ManualControlController
import com.yukisoffd.lyracode.termux.TermuxExecutor
import com.yukisoffd.lyracode.workspace.WorkspaceFileReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max


@Composable
internal fun rememberAnimatedKeyboardAvoidanceOffsetPx(): Int {
    val targetOffsetPx = rememberKeyboardAvoidanceOffsetPx()
    val bottomOffsetPx by animateIntAsState(
        targetValue = targetOffsetPx,
        animationSpec = tween(durationMillis = 180),
        label = "keyboardAvoidanceOffset",
    )
    return bottomOffsetPx
}

/**
 * The minimized user-question button, at the bottom end of the conversation list. It moves up
 * by the same keyboard lift as the composer, which is drawn over the bottom of the list.
 */
@Composable
internal fun BoxScope.MinimizedUserQuestionSlot(liftPx: Int, onRestore: () -> Unit) {
    MinimizedUserQuestionButton(
        onRestore = onRestore,
        modifier = Modifier.align(Alignment.BottomEnd).keyboardAwareInputOffset(liftPx).padding(8.dp),
    )
}

internal fun Modifier.keyboardAwareInputOffset(bottomOffsetPx: Int): Modifier {
    return offset { IntOffset(x = 0, y = -bottomOffsetPx) }
}

@Composable
internal fun rememberKeyboardAvoidanceOffsetPx(): Int {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val composeImeBottom = WindowInsets.ime.getBottom(density)
    val navigationBottom = WindowInsets.navigationBars.getBottom(density)
    var legacyMetrics by remember(view, context) { mutableStateOf(KeyboardAvoidanceMetrics()) }

    DisposableEffect(view, context) {
        val visibleFrame = Rect()
        val listener = android.view.ViewTreeObserver.OnGlobalLayoutListener {
            val rootView = view.rootView ?: view
            val rootHeight = rootView.height.takeIf { it > 0 } ?: view.height
            if (rootHeight <= 0) {
                legacyMetrics = KeyboardAvoidanceMetrics()
                return@OnGlobalLayoutListener
            }
            rootView.getWindowVisibleDisplayFrame(visibleFrame)
            val composeViewHeight = view.height.takeIf { it > 0 } ?: rootHeight
            val realHeight = context.realDisplayHeightPx().takeIf { it > 0 } ?: rootHeight
            val keyboardThreshold = (realHeight * LEGACY_IME_VISIBLE_THRESHOLD).toInt()
            val windowResizedByIme =
                realHeight - rootHeight > keyboardThreshold ||
                    realHeight - composeViewHeight > keyboardThreshold ||
                    rootHeight - composeViewHeight > keyboardThreshold
            val rootHiddenBottom = (rootHeight - visibleFrame.bottom).coerceAtLeast(0)
            val realHiddenBottom = (realHeight - visibleFrame.bottom).coerceAtLeast(0)
            val frameHiddenBottom = if (windowResizedByIme) {
                0
            } else {
                max(rootHiddenBottom, realHiddenBottom)
            }
            val compatImeBottom = ViewCompat.getRootWindowInsets(rootView)
                ?.getInsets(WindowInsetsCompat.Type.ime())
                ?.bottom
                ?: 0
            legacyMetrics = KeyboardAvoidanceMetrics(
                frameHiddenBottom = frameHiddenBottom,
                compatImeBottom = compatImeBottom,
                windowResizedByIme = windowResizedByIme,
            )
        }
        view.viewTreeObserver.addOnGlobalLayoutListener(listener)
        listener.onGlobalLayout()
        onDispose {
            if (view.viewTreeObserver.isAlive) {
                view.viewTreeObserver.removeOnGlobalLayoutListener(listener)
            }
        }
    }

    if (legacyMetrics.windowResizedByIme) {
        return 0
    }
    val keyboardBottom = max(composeImeBottom, max(legacyMetrics.compatImeBottom, legacyMetrics.frameHiddenBottom))
    val minKeyboardBottom = with(density) { LEGACY_IME_MIN_BOTTOM_DP.dp.roundToPx() }
    if (keyboardBottom < minKeyboardBottom) {
        return 0
    }
    return (keyboardBottom - navigationBottom).coerceAtLeast(0)
}

private const val LEGACY_IME_VISIBLE_THRESHOLD = 0.15f
private const val LEGACY_IME_MIN_BOTTOM_DP = 80

private data class KeyboardAvoidanceMetrics(
    val frameHiddenBottom: Int = 0,
    val compatImeBottom: Int = 0,
    val windowResizedByIme: Boolean = false,
)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun Context.realDisplayHeightPx(): Int {
    val activity = findActivity()
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && activity != null) {
        activity.windowManager.currentWindowMetrics.bounds.height()
    } else {
        @Suppress("DEPRECATION")
        val display = activity?.windowManager?.defaultDisplay
        if (display != null) {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            display.getRealMetrics(metrics)
            metrics.heightPixels
        } else {
            resources.displayMetrics.heightPixels
        }
    }
}

@Composable
internal fun ChatBackdrop(
    settings: AppSettings,
    modifier: Modifier = Modifier,
    extendBehindSystemBars: Boolean = false,
) {
    val background = MaterialTheme.colorScheme.background
    val wallpaperPath = settings.chatBackgroundPath
    val wallpaper = remember(wallpaperPath) {
        wallpaperPath?.let { BitmapFactory.decodeFile(it)?.asImageBitmap() }
    }
    Box(modifier.background(background)) {
        if (wallpaper != null) {
            Image(
                bitmap = wallpaper,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
            val maskAlpha = 1f - settings.chatBackgroundMaskOpacity.coerceIn(0f, 1f)
            Box(Modifier.matchParentSize().background(background.copy(alpha = maskAlpha)))
            if (extendBehindSystemBars) {
                val insets = mainActivityInsets()
                Box(Modifier.matchParentSize().drawWithCache {
                    val top = (insets.getTop(this) + 20.dp.toPx()).coerceAtMost(size.height / 2f)
                    val bottom = (insets.getBottom(this) + 20.dp.toPx()).coerceAtMost(size.height / 2f)
                    val tint = background.copy(alpha = 0.62f)
                    val clear = background.copy(alpha = 0f)
                    val topTint = Brush.verticalGradient(listOf(tint, clear), endY = top)
                    val bottomTint = Brush.verticalGradient(listOf(clear, tint), startY = size.height - bottom, endY = size.height)
                    onDrawBehind {
                        drawRect(topTint, size = Size(size.width, top))
                        drawRect(bottomTint, topLeft = Offset(0f, size.height - bottom), size = Size(size.width, bottom))
                    }
                })
            }
        }
    }
}

private fun Modifier.fadeChatScrollEdges(state: LazyListState): Modifier = graphicsLayer {
    compositingStrategy = if (state.canScrollBackward || state.canScrollForward) {
        CompositingStrategy.Offscreen
    } else {
        CompositingStrategy.Auto
    }
}.drawWithCache {
    val edge = 14.dp.toPx().coerceAtMost(size.height / 2f)
    val topFade = Brush.verticalGradient(listOf(Color.Transparent, Color.Black), endY = edge)
    val bottomFade = Brush.verticalGradient(
        listOf(Color.Black, Color.Transparent), startY = size.height - edge, endY = size.height,
    )
    onDrawWithContent {
        drawContent()
        if (edge > 0 && state.canScrollBackward) {
            drawRect(topFade, size = Size(size.width, edge), blendMode = BlendMode.DstIn)
        }
        if (edge > 0 && state.canScrollForward) {
            drawRect(bottomFade, topLeft = Offset(0f, size.height - edge),
                size = Size(size.width, edge), blendMode = BlendMode.DstIn)
        }
    }
}

@Composable
internal fun KeepScreenOnDuringChat(running: Boolean) {
    if (!running) return
    // Let Android scope the request to this visible window, independently of web access.
    val view = LocalView.current
    DisposableEffect(view) {
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }
}

@Composable
internal fun ChatScreen(
    controller: ChatController,
    settings: AppSettings,
    termuxExecutor: TermuxExecutor,
    keyboardLiftPx: Int? = null,
    edgeToEdge: Boolean = false,
) {
    val context = LocalContext.current
    var input by rememberSaveable { mutableStateOf("") }
    var actionStatus by remember { mutableStateOf("") }
    var attachmentMenuOpen by rememberSaveable { mutableStateOf(false) }
    var attachmentMenuPage by rememberSaveable { mutableStateOf("root") }
    var attachmentMenuSearch by rememberSaveable { mutableStateOf("") }
    var contextInfoOpen by rememberSaveable { mutableStateOf(false) }
    var cropUploadUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val previewPins = remember(controller.activeConversationId.value) { RichPreviewPins() }
    var selectedWorkspaceFiles by remember { mutableStateOf<List<WorkspaceFileReference>>(emptyList()) }
    var workspaceFileMatches by remember { mutableStateOf<List<WorkspaceFileReference>>(emptyList()) }
    var workspaceFileSearchLoading by remember { mutableStateOf(false) }
    val fileUploadLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) controller.attachUploadedFile(uri)
    }
    val imageUploadLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) cropUploadUri = uri
    }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap: Bitmap? ->
        if (bitmap != null) cropUploadUri = saveTemporaryUploadImage(context, bitmap)
    }
    fun launchCamera() {
        runCatching { cameraLauncher.launch(null) }
            .onFailure { actionStatus = context.getString(R.string.notice_camera_unavailable) }
    }
    val cameraPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            launchCamera()
        } else {
            actionStatus = context.getString(R.string.notice_camera_permission_required)
        }
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val resolvedKeyboardLiftPx = if (keyboardLiftPx == null) {
        rememberAnimatedKeyboardAvoidanceOffsetPx()
    } else {
        keyboardLiftPx
    }
    val keyboardLiftDp = with(LocalDensity.current) { resolvedKeyboardLiftPx.toDp() }
    val messageSnapshot = controller.messages.value
    val pendingUploads = controller.pendingUploads
    val isRunning = controller.isActiveConversationRunning()
    KeepScreenOnDuringChat(isRunning)
    val isGenerating = controller.isActiveConversationGenerating()
    val isCompressing = controller.isActiveHistoryCompressionRunning()
    // A scoped device-control task runs its persisted conversation outside ChatController's
    // job registry. Read its running flag so this screen recomposes when a task starts or
    // ends, including the empty-queue case. The busy decision stays per-conversation in the
    // controller, so an unrelated visible conversation is not blocked.
    val deviceControlState by ManualControlController.state.collectAsState()
    val mainDeviceActive = deviceControlState.mainDeviceOwner != null && deviceControlState.chat.running
    val runActiveForComposer = controller.isActiveConversationBusy()
    val renderItems = remember(messageSnapshot, isRunning, controller.settingsRevision.intValue) {
        chatRenderItems(messageSnapshot, isStreaming = isRunning, foldedReplies = settings.foldedReplies)
    }
    val hasWorkspace = controller.hasWorkspace()
    var forcedSkillIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val installedSkills = settings.installedSkills()
    val featureEnabled = settings.composerDeliveryEnabled
    val composerEditable = !runActiveForComposer || featureEnabled
    val hasSendableContent = composerHasSendableContent(input, pendingUploads.size, selectedWorkspaceFiles.size)
    // The queue dock uses the availability policy to decide whether a queued message can steer.
    val steerAvailability = controller.activeSteerAvailability()
    val steerAccepted = steerAvailability.acceptsSteer()
    // A mid-run send always queues; steering is a per-message action in the queue dock.
    val sendAction = composerSendAction(
        hasSendableContent = hasSendableContent,
        runActive = runActiveForComposer,
        featureEnabled = featureEnabled,
    )
    val canSend = sendAction != ComposerSendAction.BLOCKED
    fun submit(action: ComposerSendAction) {
        val delivered = when (action) {
            ComposerSendAction.QUEUE, ComposerSendAction.SEND -> controller.send(
                input,
                forcedSkillIds,
                selectedWorkspaceFiles,
            ) != SendOutcome.BLOCKED
            ComposerSendAction.BLOCKED -> false
        }
        if (delivered) {
            controller.clearInputDraft()
            input = ""
            forcedSkillIds = emptyList()
            selectedWorkspaceFiles = emptyList()
            workspaceFileMatches = emptyList()
            attachmentMenuOpen = false
        }
    }
    val queueSnapshots by controller.pendingInputSnapshots.collectAsState()
    val activeQueueSnapshot = queueSnapshots[controller.activeConversationId.value]
    LaunchedEffect(featureEnabled) {
        // Turning the feature off must not leave items eligible for automatic delivery.
        if (!featureEnabled) controller.parkAllQueuedForDisabledFeature()
    }
    val draftKey = controller.inputDraftKey()
    var loadedDraftKey by remember { mutableStateOf("") }
    LaunchedEffect(draftKey) {
        input = controller.loadInputDraft()
        selectedWorkspaceFiles = emptyList()
        workspaceFileMatches = emptyList()
        workspaceFileSearchLoading = false
        loadedDraftKey = draftKey
    }
    LaunchedEffect(input, loadedDraftKey) {
        if (loadedDraftKey == draftKey) controller.saveInputDraft(input)
    }
    LaunchedEffect(input, controller.activeConversationId.value, controller.settingsRevision.intValue) {
        val query = workspaceFilePickerQuery(input)
        if (query == null || !hasWorkspace) {
            workspaceFileMatches = emptyList()
            workspaceFileSearchLoading = false
            return@LaunchedEffect
        }
        workspaceFileSearchLoading = true
        try {
            delay(120L)
            workspaceFileMatches = withContext(Dispatchers.IO) {
                controller.searchWorkspaceFiles(query)
            }
        } finally {
            workspaceFileSearchLoading = false
        }
    }
    var autoFollowOutput by remember(controller.activeConversationId.value) { mutableStateOf(true) }
    var navigationVisible by remember(controller.activeConversationId.value) { mutableStateOf(false) }
    var navigationRevealToken by remember(controller.activeConversationId.value) { mutableIntStateOf(0) }
    val navigationSwipeGuard = remember { NavigationSwipeGuard() }
    LaunchedEffect(navigationRevealToken) {
        if (navigationRevealToken <= 0) return@LaunchedEffect
        navigationVisible = true
        val token = navigationRevealToken
        delay(2600L)
        if (navigationRevealToken == token) navigationVisible = false
    }
    val conversation = controller.activeConversation()
    val isSubAgent = conversation?.mode == ConversationStore.MODE_SUBAGENT
    val widgetHost = remember(conversation?.id, conversation?.workspaceUri, controller) {
        conversation?.let { chat ->
            WidgetHost(
                readFile = { controller.readHtmlPreview(chat.workspaceUri, it) },
                repair = { controller.requestWidgetRepair(chat.id, it) },
            )
        }
    }
    val isInterrupted = conversation?.status == ConversationStore.STATUS_INTERRUPTED
    val showInterruptedAction = !isSubAgent && showContinueConversation(isInterrupted, runActiveForComposer, messageSnapshot.isNotEmpty())
    // This is the declarative index of the final anchor, independent of the
    // previous LazyColumn measurement kept in listState.layoutInfo.
    val bottomAnchorIndex = renderItems.size + if (showInterruptedAction) 1 else 0
    if (!isSubAgent && contextInfoOpen) {
        ContextWindowInfoDialog(
            controller = controller,
            settings = settings,
            isGenerating = isGenerating,
            isCompressing = isCompressing,
            onDismiss = { contextInfoOpen = false },
        )
    }
    controller.pendingToolApproval.value?.let { pending ->
        ToolApprovalDialog(
            pending = pending,
            onApprove = { rememberConversation ->
                controller.answerToolApproval(pending.id, approved = true, rememberForConversation = rememberConversation, feedback = "")
            },
            onReject = { feedback ->
                controller.answerToolApproval(pending.id, approved = false, rememberForConversation = false, feedback = feedback)
            },
        )
    }
    controller.pendingUserQuestion.value?.let { pending ->
        UserQuestionDialog(
            pending = pending,
            onActivity = { controller.markUserQuestionInteraction(pending.id) },
            onMinimize = { controller.minimizeUserQuestion(pending.id) },
            onSubmit = { selectedOptions, freeText ->
                controller.answerUserQuestion(selectedOptions, freeText)
            },
        )
    }
    cropUploadUri?.let { uri ->
        ImageCropUploadDialog(
            uri = uri,
            onDismiss = { cropUploadUri = null },
            onUseOriginal = {
                controller.attachUploadedFile(uri)
                cropUploadUri = null
            },
            onCropped = { cropped ->
                controller.attachUploadedFile(cropped)
                cropUploadUri = null
            },
        )
    }
    if (!isSubAgent && attachmentMenuOpen) {
        AttachmentActionBottomSheet(
            controller = controller,
            settings = settings,
            page = attachmentMenuPage,
            search = attachmentMenuSearch,
            onPageChange = {
                attachmentMenuPage = it
                attachmentMenuSearch = ""
            },
            onSearchChange = { attachmentMenuSearch = it },
            onDismiss = {
                attachmentMenuOpen = false
                attachmentMenuPage = "root"
                attachmentMenuSearch = ""
            },
            onPickFile = {
                attachmentMenuOpen = false
                runCatching { fileUploadLauncher.launch("*/*") }
                    .onFailure { actionStatus = context.getString(R.string.notice_file_picker_unavailable) }
            },
            onPickImage = {
                attachmentMenuOpen = false
                runCatching {
                    imageUploadLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                }.onFailure { actionStatus = context.getString(R.string.notice_album_unavailable) }
            },
            onTakePhoto = {
                attachmentMenuOpen = false
                val hasCameraPermission = runCatching {
                    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                }.getOrDefault(false)
                if (hasCameraPermission) {
                    launchCamera()
                } else {
                    runCatching { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) }
                        .onFailure { actionStatus = context.getString(R.string.notice_camera_permission_required) }
                }
            },
        )
    }
    LaunchedEffect(actionStatus) {
        val currentStatus = actionStatus
        if (currentStatus.isNotBlank()) {
            kotlinx.coroutines.delay(2400L)
            if (actionStatus == currentStatus) {
                actionStatus = ""
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Leave room for messages and the composer even on short windows.
        val changesListMaxHeight = (maxHeight * 0.3f).coerceAtMost(240.dp)
        if (!edgeToEdge) ChatBackdrop(settings, Modifier.matchParentSize())
        val bottomInsets = if (edgeToEdge) {
            Modifier.windowInsetsPadding(mainActivityInsets().only(WindowInsetsSides.Bottom))
        } else Modifier
        Column(
            Modifier
                .fillMaxSize()
                .then(bottomInsets)
                .padding(start = 18.dp, end = 18.dp, bottom = 8.dp),
        ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TodoProgressPanel(settings, controller.activeConversationId.value, controller.todoItems)
            ConversationChangesPanel(settings, controller.activeConversationId.value, messageSnapshot, changesListMaxHeight)
        }
        val isNearOutputEnd by remember {
            derivedStateOf {
                val total = listState.layoutInfo.totalItemsCount
                if (total == 0) {
                    true
                } else {
                    val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()
                    val bottomDistance = if (last != null && last.index == total - 1) {
                        listState.layoutInfo.viewportEndOffset - (last.offset + last.size)
                    } else {
                        Int.MIN_VALUE
                    }
                    !listState.canScrollForward || bottomDistance >= -220
                }
            }
        }
        val keyboardShouldLiftOutput = rememberKeyboardOutputLift(
            conversationKey = controller.activeConversationId.value,
            liftPx = resolvedKeyboardLiftPx,
            nearOutputEnd = isNearOutputEnd,
        )
        LaunchedEffect(isRunning) {
            if (isRunning) autoFollowOutput = true
        }
        LaunchedEffect(listState.isScrollInProgress, listState.canScrollForward) {
            val userSettledAtBottom = !listState.isScrollInProgress && !listState.canScrollForward
            if (userSettledAtBottom) {
                autoFollowOutput = true
            }
        }
        LaunchedEffect(controller.activeConversationId.value, bottomAnchorIndex) {
            val guard = ChatOutputFollowGuard()
            snapshotFlow {
                val layout = listState.layoutInfo
                val last = layout.visibleItemsInfo.lastOrNull()
                Triple(
                    ChatOutputGeometry(layout.totalItemsCount, layout.viewportStartOffset,
                        layout.viewportEndOffset, layout.viewportSize.height,
                        last?.index, last?.offset, last?.size),
                    listState.isScrollInProgress,
                    autoFollowOutput,
                )
            }.collect { (geometry, scrolling, following) ->
                if (guard.shouldScroll(geometry, bottomAnchorIndex, following, scrolling, listState.canScrollForward)) {
                    // Yield to input/draw between measurements, even if scrolling makes no progress.
                    withFrameNanos { }
                    if (autoFollowOutput && !listState.isScrollInProgress &&
                        listState.layoutInfo.viewportSize.height > 0 &&
                        bottomAnchorIndex < listState.layoutInfo.totalItemsCount) {
                        listState.scrollToItem(bottomAnchorIndex)
                    }
                }
            }
        }
        LaunchedEffect(resolvedKeyboardLiftPx, keyboardShouldLiftOutput) {
            if (resolvedKeyboardLiftPx > 0 && messageSnapshot.isNotEmpty() && keyboardShouldLiftOutput) {
                listState.scrollToItem(bottomAnchorIndex)
            }
        }
        val blankTapInteraction = remember { MutableInteractionSource() }
        val activeProcessKey = if (isRunning) {
            renderItems.lastOrNull { it.process.isNotEmpty() }?.key
        } else {
            null
        }
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .then(if (mainDeviceActive) Modifier.border(BorderStroke(2.dp,
                    Brush.linearGradient(listOf(Color(0xFF53E5FF), Color(0xFF0864FF), Color(0xFF373CFF)))))
                    else Modifier)
                .observeLeftSwipe(controller.activeConversationId.value, navigationSwipeGuard) { navigationRevealToken++ }
                .clickable(
                    interactionSource = blankTapInteraction,
                    indication = null,
                    onClick = { focusManager.clearFocus() },
                ),
        ) {
            CompositionLocalProvider(LocalNavigationSwipeGuard provides navigationSwipeGuard, LocalRichPreviewPins provides previewPins) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .fadeChatScrollEdges(listState)
                    .nestedScroll(remember(listState, controller.activeConversationId.value) {
                        object : NestedScrollConnection {
                            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                                if (source == NestedScrollSource.UserInput && available.y != 0f) {
                                    autoFollowOutput = false
                                }
                                return Offset.Zero
                            }

                            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                                // Latch the bottom during the gesture, before another
                                // streaming frame can move it away on finger release.
                                if ((consumed.y < 0f || available.y < 0f) && !listState.canScrollForward) {
                                    autoFollowOutput = true
                                }
                                return Offset.Zero
                            }
                        }
                    }),
                contentPadding = PaddingValues(
                    top = 8.dp,
                    bottom = 8.dp + (if (keyboardShouldLiftOutput) keyboardLiftDp else 0.dp) +
                        (if (controller.pendingUserQuestion.value?.isMinimized == true) 64.dp else 0.dp),
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(renderItems, key = { it.key }) { item ->
                    if (item.process.isNotEmpty()) {
                        AgentProcessSummary(
                            messages = item.process,
                            active = item.key == activeProcessKey,
                            streamingAnimationMode = settings.streamingAnimationMode,
                            startedAtOverride = item.processStartedAt,
                            finishedAtOverride = item.processFinishedAt,
                        )
                    } else if (item.message != null) {
                        MessageCard(
                            message = item.message,
                            widgetHost = widgetHost,
                            streamingAnimationMode = settings.streamingAnimationMode,
                            isStreaming = isRunning && item.message.id == messageSnapshot.lastOrNull { it.role == "assistant" }?.id,
                            onEditAndRegenerate = if (isSubAgent) null else controller::editAndRegenerateUserMessage,
                            onCreateBranch = if (isSubAgent) null else controller::createConversationBranch,
                        )
                    }
                }
                if (showInterruptedAction) {
                    item(key = "continue-interrupted") {
                        ContinueInterruptedRow(onContinue = { controller.continueActive() })
                    }
                }
                item(key = "bottom-anchor") {
                    Spacer(Modifier.height(1.dp))
                }
            }
            }
            if (controller.messagesLoading.value && messageSnapshot.isEmpty()) {
                CircularProgressIndicator(Modifier.align(Alignment.Center))
            }
            ConversationNavigationVisibility(
                visible = navigationVisible && messageSnapshot.isNotEmpty(),
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 8.dp),
            ) {
                val userItemIndices = remember(renderItems) {
                    renderItems.mapIndexedNotNull { index, item -> index.takeIf { item.message?.role == "user" } }
                }
                ConversationNavigationControls(
                    onInteraction = { navigationRevealToken++ },
                    onTop = { autoFollowOutput = false; scope.launch { listState.animateScrollToItem(0) } },
                    onPreviousUser = {
                        autoFollowOutput = false
                        val target = userItemIndices.lastOrNull { it < listState.firstVisibleItemIndex } ?: 0
                        scope.launch { listState.animateScrollToItem(target) }
                    },
                    onNextUser = {
                        autoFollowOutput = false
                        val target = userItemIndices.firstOrNull { it > listState.firstVisibleItemIndex }
                            ?: (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                        scope.launch { listState.animateScrollToItem(target) }
                    },
                    onBottom = {
                        scope.launch {
                            listState.animateScrollToItem(bottomAnchorIndex)
                            autoFollowOutput = true
                        }
                    },
                )
            }
            controller.pendingUserQuestion.value?.takeIf { it.isMinimized }?.let { pending ->
                MinimizedUserQuestionSlot(
                    liftPx = resolvedKeyboardLiftPx,
                    onRestore = { controller.restoreUserQuestion(pending.id) },
                )
            }
        }
        val statusLine = if (isSubAgent) {
            when (conversation?.status) {
                ConversationStore.STATUS_RUNNING -> controller.status.value
                ConversationStore.STATUS_INTERRUPTED -> uiText(R.string.status_interrupted)
                else -> uiText(R.string.status_done)
            }
        } else listOf(controller.status.value, controller.uploadingStatus.value, actionStatus)
            .filter { it.isNotBlank() && it != uiText(R.string.status_done) }
            .joinToString(" ")
        ConversationDock(status = statusLine, liftPx = if (isSubAgent) 0 else resolvedKeyboardLiftPx) {
            if (isSubAgent) return@ConversationDock
            val children = controller.visibleSubAgents()
            if (children.isNotEmpty()) {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 156.dp)) {
                    items(children, key = { it.id }) { child ->
                        val state = when (child.status) {
                            ConversationStore.STATUS_RUNNING -> uiText(R.string.ui_generating)
                            ConversationStore.STATUS_INTERRUPTED -> uiText(R.string.status_interrupted)
                            else -> uiText(R.string.status_done)
                        }
                        Column(Modifier.fillMaxWidth().clickable { controller.selectConversation(child.id) }
                            .padding(horizontal = 12.dp, vertical = 6.dp)) {
                            Text(
                                "${uiText(R.string.label_sub_agent_short)} · ${child.model} · $state",
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Text(child.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            Card(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (featureEnabled) {
                        ComposerQueueSection(
                            snapshot = activeQueueSnapshot,
                            runActive = runActiveForComposer,
                            steerAccepted = steerAccepted,
                            onRemove = controller::removeQueued,
                            onSendParked = controller::sendQueuedNow,
                            onSteerQueued = controller::steerQueued,
                        )
                    }
                    ForcedSkillControls(
                        input = input,
                        installedSkills = installedSkills,
                        forcedSkillIds = forcedSkillIds,
                        enabled = composerEditable,
                        onSkillIdsChange = { forcedSkillIds = it },
                        onInputChange = { input = it },
                    )
                    WorkspaceFileMentionPicker(
                        input = input,
                        matches = workspaceFileMatches,
                        selected = selectedWorkspaceFiles,
                        enabled = composerEditable,
                        hasWorkspace = hasWorkspace,
                        loading = workspaceFileSearchLoading,
                        onToggle = { file ->
                            selectedWorkspaceFiles = if (selectedWorkspaceFiles.any { it.relativePath == file.relativePath }) {
                                selectedWorkspaceFiles.filterNot { it.relativePath == file.relativePath }
                            } else {
                                (selectedWorkspaceFiles + file).distinctBy { it.relativePath }.take(24)
                            }
                        },
                        onRemove = { file ->
                            selectedWorkspaceFiles = selectedWorkspaceFiles.filterNot { it.relativePath == file.relativePath }
                        },
                        onDone = {
                            input = removeWorkspaceMentionPrefix(input)
                            workspaceFileMatches = emptyList()
                        },
                    )
                    if (pendingUploads.isNotEmpty()) {
                        PendingUploadStrip(pendingUploads, onRemove = controller::removePendingUpload)
                    }
                    PluginContentOutlet(
                        "chat.composer",
                        hostActions = mapOf(
                            "send" to { values ->
                                if (composerEditable) {
                                    input = values.optString("message", input)
                                    val sendable = composerHasSendableContent(input, pendingUploads.size, selectedWorkspaceFiles.size)
                                    submit(composerSendAction(sendable, controller.isActiveConversationBusy(), featureEnabled))
                                }
                            },
                            "stop" to { controller.stopActive() },
                        ),
                    ) {
                        ChatMessageComposer(
                            controller = controller,
                            settings = settings,
                            value = input,
                            onValueChange = { input = it },
                            enabled = composerEditable,
                            canSend = canSend,
                            isRunning = isRunning,
                            stopVisible = runActiveForComposer,
                            sendWhileRunning = featureEnabled,
                            sendAction = sendAction,
                            onOpenMenu = {
                                attachmentMenuPage = "root"
                                attachmentMenuOpen = !attachmentMenuOpen
                            },
                            onStop = { controller.stopActive() },
                            onOpenReasoning = {
                                attachmentMenuPage = "reasoning"
                                attachmentMenuOpen = true
                            },
                            onOpenContextInfo = {
                                controller.refreshContextWindowUsage()
                                contextInfoOpen = true
                            },
                            onSend = { submit(sendAction) },
                        )
                    }
                }
            }
        }
    }
}
}

/**
 * Wires one conversation's queue snapshot into the dock. Kept internal so the
 * instrumentation test can mount the wired surface without the whole chat screen.
 */
@Composable
internal fun ComposerQueueSection(
    snapshot: PendingInputSnapshot?,
    runActive: Boolean,
    steerAccepted: Boolean,
    onRemove: (String) -> Unit,
    onSendParked: (String) -> Unit,
    onSteerQueued: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val current = snapshot ?: return
    ComposerQueueDock(
        conversationId = current.conversationId,
        items = remember(current) {
            composerQueueRowUis(current)
        },
        runActive = runActive,
        steerAccepted = steerAccepted,
        onRemove = onRemove,
        onSendParked = onSendParked,
        onSteer = onSteerQueued,
        modifier = modifier,
    )
}

/**
 * Whether the output list reserves the keyboard lift below its last item. The lift is kept
 * while the keyboard is open once the list was near its end, and is dropped when the
 * keyboard closes away from the end. The state is per conversation, and a new conversation
 * decides again at once, because the first message creates it while the keyboard is open.
 */
@Composable
internal fun rememberKeyboardOutputLift(conversationKey: Any?, liftPx: Int, nearOutputEnd: Boolean): Boolean {
    var lift by remember(conversationKey) { mutableStateOf(false) }
    LaunchedEffect(conversationKey, liftPx, nearOutputEnd) {
        if (liftPx == 0) {
            lift = nearOutputEnd
        } else if (nearOutputEnd) {
            lift = true
        }
    }
    return lift
}

@Composable
internal fun ConversationDock(status: String, liftPx: Int, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().keyboardAwareInputOffset(liftPx),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (status.isNotBlank()) {
            AnimatedConversationStatus(status)
        }
        content()
    }
}

@Composable
private fun AnimatedConversationStatus(status: String) {
    val transition = rememberInfiniteTransition(label = "conversation-status-glow")
    // Keep the animated value read inside the draw pass so every frame only
    // invalidates the border, rather than recomposing the status contents.
    val phase = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = LinearEasing),
        ),
        label = "conversation-status-glow-phase",
    )
    val accent = MaterialTheme.colorScheme.primary
    val glowColors = remember(accent) {
        listOf(
            accent,
            accent.copy(alpha = 0.48f),
            Color.Transparent,
        )
    }
    val shape = RoundedCornerShape(11.dp)
    Box(
        Modifier
            .testTag("conversationStatus")
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f), shape)
            .drawWithContent {
                drawContent()
                val inset = 2.dp.toPx()
                val cornerRadius = 11.dp.toPx()
                val horizontalLength = (size.width - inset * 2).coerceAtLeast(0f)
                val verticalLength = (size.height - inset * 2).coerceAtLeast(0f)
                val perimeter = (horizontalLength + verticalLength) * 2f
                val travel = phase.value * perimeter
                val glowCenter = when {
                    travel <= horizontalLength -> Offset(inset + travel, inset)
                    travel <= horizontalLength + verticalLength ->
                        Offset(size.width - inset, inset + travel - horizontalLength)
                    travel <= horizontalLength * 2f + verticalLength ->
                        Offset(
                            size.width - inset - (travel - horizontalLength - verticalLength),
                            size.height - inset,
                        )
                    else ->
                        Offset(
                            inset,
                            size.height - inset - (travel - horizontalLength * 2f - verticalLength),
                        )
                }
                val glowBrush = Brush.radialGradient(
                    colors = glowColors,
                    center = glowCenter,
                    radius = 42.dp.toPx(),
                )
                drawRoundRect(
                    color = accent.copy(alpha = 0.10f),
                    topLeft = Offset(inset, inset),
                    size = Size(
                        (size.width - inset * 2).coerceAtLeast(0f),
                        (size.height - inset * 2).coerceAtLeast(0f),
                    ),
                    cornerRadius = CornerRadius(cornerRadius, cornerRadius),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()),
                )
                drawRoundRect(
                    brush = glowBrush,
                    topLeft = Offset(inset, inset),
                    size = Size(
                        (size.width - inset * 2).coerceAtLeast(0f),
                        (size.height - inset * 2).coerceAtLeast(0f),
                    ),
                    cornerRadius = CornerRadius(cornerRadius, cornerRadius),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 4.dp.toPx()),
                    alpha = 0.22f,
                )
                drawRoundRect(
                    brush = glowBrush,
                    topLeft = Offset(inset, inset),
                    size = Size(
                        (size.width - inset * 2).coerceAtLeast(0f),
                        (size.height - inset * 2).coerceAtLeast(0f),
                    ),
                    cornerRadius = CornerRadius(cornerRadius, cornerRadius),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.2.dp.toPx()),
                )
            }
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = status,
            color = KimiMuted,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
}

