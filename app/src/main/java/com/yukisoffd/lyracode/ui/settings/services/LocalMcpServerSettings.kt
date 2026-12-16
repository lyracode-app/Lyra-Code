package com.yukisoffd.lyracode

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yukisoffd.lyracode.interaction.overlay.OverlayPermission
import com.yukisoffd.lyracode.mcp.LocalMcpServerManager
import com.yukisoffd.lyracode.mcp.McpBubbleService
import com.yukisoffd.lyracode.mcp.McpProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LocalMcpServerSettings(manager: LocalMcpServerManager, externalRevision: Int) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val state by manager.state.collectAsState()
    val config = state.config
    val status = state.status
    val authenticated = config.authKey.isNotBlank()
    var editing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var version by rememberSaveable { mutableStateOf(McpProtocol.LEGACY) }
    val json = remember(config, status.url, status.lanUrls, version) {
        buildLocalMcpExternalConnectionJson(config, status.url, status.lanUrls, version)
    }

    LaunchedEffect(manager, externalRevision) {
        withContext(Dispatchers.IO) { manager.syncWithSettings() }
    }

    fun changeServer(action: () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
            } finally {
                busy = false
            }
        }
    }

    fun copy(text: String, sensitive: Boolean = false) {
        val clip = ClipData.newPlainText("MCP", text)
        if (sensitive && Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        }
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, uiText(R.string.mcp_copy_done), Toast.LENGTH_SHORT).show()
    }

    if (editing) {
        LocalMcpServerDialog(config, onDismiss = { editing = false }) {
            editing = false
            changeServer { manager.save(it) }
        }
    }

    KimiCardBox {
        Row(
            Modifier.fillMaxWidth().toggleable(status.running, enabled = !busy, role = Role.Switch) { enable ->
                changeServer { if (enable) manager.start() else manager.stop() }
            },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            McpSymbol(Icons.Default.Hub)
            Text(uiText(R.string.title_local_mcp_as_server), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Switch(status.running, onCheckedChange = null, enabled = !busy)
        }
        McpHint(uiText(R.string.local_mcp_desc))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Default.Info, null, Modifier.size(18.dp), tint = colors.primary)
            McpHint(uiText(R.string.mcp_no_confirmation), colors.onSurface)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            McpBadge(
                uiText(if (status.running) R.string.label_server_running else R.string.notice_server_stopped),
                if (status.running) KimiGreen.copy(alpha = 0.20f).compositeOver(colors.surface) else colors.surfaceContainerHigh,
                if (status.running) KimiGreen.copy(alpha = 0.36f).compositeOver(colors.onSurface) else colors.onSurfaceVariant,
                Icons.Default.Circle,
            )
            McpBadge(
                uiText(if (authenticated) R.string.mcp_auth_on else R.string.mcp_auth_off),
                if (authenticated) colors.primaryContainer else colors.errorContainer,
                if (authenticated) colors.onPrimaryContainer else colors.onErrorContainer,
                if (authenticated) Icons.Default.Key else Icons.Default.LockOpen,
            )
            McpBadge(":${status.port}", colors.surfaceContainerHigh, colors.onSurfaceVariant)
        }
        if (!authenticated) McpHint(uiText(R.string.notice_auth_key_risk), colors.error)
        state.error?.let { McpHint(it, colors.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { editing = true }, Modifier.weight(1f), enabled = !busy, contentPadding = PaddingValues(8.dp)) {
                Icon(Icons.Default.Settings, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(uiText(R.string.action_configure))
            }
            FilledTonalButton(
                onClick = { changeServer { if (status.running) manager.restart() else manager.start() } },
                modifier = Modifier.weight(1f), enabled = !busy, contentPadding = PaddingValues(8.dp),
            ) {
                Icon(if (status.running) Icons.Default.RestartAlt else Icons.Default.PlayArrow, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(uiText(if (status.running) R.string.action_restart else R.string.action_start))
            }
        }
        HorizontalDivider(color = colors.outlineVariant)
        McpBubbleControl()
    }

    KimiSectionLabel(uiText(R.string.mcp_addresses))
    KimiCardBox {
        val local = config.host in setOf("0.0.0.0", "::", "localhost", "::1") || config.host.startsWith("127.")
        (listOf(status.url) + status.lanUrls).forEachIndexed { index, url ->
            if (index > 0) KimiDivider()
            val lan = index > 0 || !local
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                McpSymbol(if (lan) Icons.Default.Lan else Icons.Default.PhoneAndroid)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(uiText(if (lan) R.string.mcp_lan else R.string.mcp_device), style = MaterialTheme.typography.titleSmall)
                    if (lan) McpHint(uiText(R.string.mcp_lan_warning), colors.error)
                    Text(url, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
                IconButton(onClick = { copy(url) }) {
                    Icon(Icons.Default.ContentCopy, uiText(R.string.action_copy) + " " + url, tint = colors.primary)
                }
            }
        }
        if (!Android17Compatibility.hasLocalNetworkAccess(context)) {
            TextButton(onClick = { context.findMainActivity()?.requestLocalNetworkPermission() }) {
                Text(uiText(R.string.permission_local_network))
            }
        }
    }

    KimiSectionLabel(uiText(R.string.mcp_client_setup))
    KimiCardBox {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            McpSymbol(Icons.Default.DataObject)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(uiText(R.string.mcp_json), style = MaterialTheme.typography.titleSmall)
                McpHint(uiText(if (authenticated) R.string.mcp_json_auth else R.string.mcp_json_hint))
            }
            OutlinedButton(onClick = { copy(json, authenticated) }, contentPadding = PaddingValues(horizontal = 16.dp)) {
                Text(uiText(R.string.action_copy))
            }
        }
    }

    KimiSectionLabel(uiText(R.string.ui_advanced))
    KimiCardBox {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Default.Tune, null, tint = colors.primary)
            Text(uiText(R.string.mcp_advanced), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
        }
        if (expanded) {
            McpHint(uiText(R.string.mcp_local_protocol_hint))
            MaterialButtonGroup(
                options = listOf(McpProtocol.LEGACY to McpProtocol.LEGACY, McpProtocol.MODERN to McpProtocol.MODERN),
                selected = version, onSelect = { version = it },
            )
            CommandCopyCard(json, uiText(R.string.ui_copy_external_connection_json)) { copy(json, authenticated) }
            McpHint(uiText(R.string.ui_the_copied_config_only_includes_mcp_protocol_version_and))
        }
    }

    KimiSectionLabel(uiText(R.string.title_external_usage))
    KimiCardBox {
        McpHint(uiText(R.string.mcp_tool_compatibility), colors.onSurface)
        McpHint(uiText(R.string.external_usage_desc))
    }
}

@Composable
private fun McpBubbleControl() {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val active by McpBubbleService.active.collectAsState()
    var requesting by rememberSaveable { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, context, colors) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val granted = OverlayPermission.isGranted(context)
                if (requesting) {
                    requesting = false
                    if (granted) McpBubbleService.show(context, colors)
                    else Toast.makeText(context, uiText(R.string.mcp_bubble_failed), Toast.LENGTH_LONG).show()
                } else if (!granted && McpBubbleService.active.value) {
                    McpBubbleService.hide(context)
                }
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    Row(
        Modifier.fillMaxWidth().toggleable(active, role = Role.Switch) { enabled ->
            when {
                !enabled -> McpBubbleService.hide(context)
                OverlayPermission.isGranted(context) -> McpBubbleService.show(context, colors)
                else -> {
                    requesting = true
                    OverlayPermission.openSettings(context)
                }
            }
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Default.PictureInPictureAlt, null, tint = colors.primary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(uiText(R.string.mcp_bubble), style = MaterialTheme.typography.titleSmall)
            McpHint(uiText(R.string.mcp_bubble_hint))
        }
        Switch(active, onCheckedChange = null)
    }
}

@Composable
private fun McpHint(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)
}

@Composable
private fun McpSymbol(icon: ImageVector) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)),
    ) {
        Icon(icon, null, Modifier.size(42.dp).padding(10.dp))
    }
}

@Composable
private fun McpBadge(text: String, background: Color, foreground: Color, icon: ImageVector? = null) {
    Surface(shape = MaterialTheme.shapes.small, color = background, contentColor = foreground) {
        Row(Modifier.padding(horizontal = 9.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (icon != null) Icon(icon, null, Modifier.size(12.dp))
            Text(text, style = MaterialTheme.typography.labelMedium)
        }
    }
}
