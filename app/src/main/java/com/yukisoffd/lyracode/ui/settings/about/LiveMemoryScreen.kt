package com.yukisoffd.lyracode

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.yukisoffd.lyracode.workspace.WorkspaceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

// Page windows use separate activities. Share the opt-in for the current app session only.
private var showMemoryOverlay by mutableStateOf(false)

@Composable
private fun rememberMemorySample(controller: ChatController, manager: WorkspaceManager): Result<LiveMemorySnapshot>? {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val projects by remember(controller) { derivedStateOf { controller.projects + controller.archivedProjects } }
    var sample by remember { mutableStateOf<Result<LiveMemorySnapshot>?>(null) }
    LaunchedEffect(lifecycle, projects, manager) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val roots = withContext(Dispatchers.IO) { resolveMemoryProjects(manager, projects) }
            while (isActive) {
                val start = SystemClock.elapsedRealtime()
                sample = withContext(Dispatchers.IO) { runCatching { sampleLiveMemory(context, roots) } }
                delay((2000 - (SystemClock.elapsedRealtime() - start)).coerceAtLeast(250))
            }
        }
    }
    return sample
}

private fun Long?.mib(partial: Boolean = false) = if (this == null) "—"
    else (if (partial) "≥" else "") + "%.2f".format(this / 1024.0)

private fun Long?.withUnit(partial: Boolean = false) = if (this == null) "—" else "${mib(partial)} MiB"

@Composable
internal fun LiveMemoryScreen(controller: ChatController, manager: WorkspaceManager) {
    LiveMemoryContent(rememberMemorySample(controller, manager))
}

@Composable
internal fun LiveMemoryContent(result: Result<LiveMemorySnapshot>?) {
    val snapshot = result?.getOrNull()
    val peaks = remember { mutableMapOf<String, Long>() }
    var expandedGroups by rememberSaveable { mutableStateOf(emptySet<String>()) }
    if (snapshot == null) {
        if (result == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else Text(uiText(R.string.live_memory_failed))
        return
    }
    SideEffect {
        snapshot.groups.forEach { group ->
            group.completeRss?.let { peaks[group.key] = maxOf(peaks[group.key] ?: 0L, it) }
        }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item("summary") { MemorySummary(snapshot) }
        item("switch") {
            KimiCardBox {
                Row(
                    Modifier.fillMaxWidth().toggleable(showMemoryOverlay, role = Role.Switch) { showMemoryOverlay = it },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Default.Memory, null, tint = MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f)) {
                        Text(uiText(R.string.live_memory_overlay), style = MaterialTheme.typography.titleSmall)
                        Caption(uiText(R.string.live_memory_overlay_desc))
                    }
                    Switch(checked = showMemoryOverlay, onCheckedChange = null)
                }
            }
        }
        item("projects") { KimiSectionLabel(uiText(R.string.live_memory_projects)) }
        snapshot.groups.forEach { group ->
            val open = group.key in expandedGroups
            item("group:${group.key}") {
                val peak = listOfNotNull(peaks[group.key], group.completeRss).maxOrNull()
                KimiCardBox(Modifier.clickable {
                    expandedGroups = if (open) expandedGroups - group.key else expandedGroups + group.key
                }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(group.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Caption(uiText(R.string.live_memory_group, group.processes.size, peak.withUnit()))
                        }
                        Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
                    }
                    MemoryCounters(group.usage, group.processes)
                }
            }
            if (open) items(group.processes, key = { "pid:${it.pid}" }) { process ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Text("${process.name}  ·  PID ${process.pid}", style = MaterialTheme.typography.titleSmall)
                    Caption("PSS ${process.usage.pss.mib()}    RSS ${process.usage.rss.mib()}    " +
                        "${uiText(R.string.live_memory_swap)} ${process.usage.swap.mib()} MiB")
                }
            }
        }
        item("chart") { MainMemoryChart(snapshot.mainPss) }
    }
}

@Composable
private fun Caption(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun MemorySummary(snapshot: LiveMemorySnapshot) {
    KimiCardBox {
        Caption(uiText(R.string.live_memory_summary, snapshot.processes.size))
        MemoryCounters(snapshot.usage, snapshot.processes, large = true)
        HorizontalDivider()
        Text(uiText(R.string.live_memory_available, snapshot.available.withUnit(), snapshot.capacity.withUnit()),
            style = MaterialTheme.typography.bodyMedium)
        LinearProgressIndicator(
            progress = { (snapshot.available.toFloat() / snapshot.capacity.coerceAtLeast(1L)).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
            color = if (snapshot.lowMemory) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )
        if (snapshot.lowMemory) Text(uiText(R.string.live_memory_low), color = MaterialTheme.colorScheme.error)
        if (snapshot.scanRestricted) Caption(uiText(R.string.live_memory_restricted))
        if (snapshot.processes.any { it.usage.run { rss == null || pss == null || swap == null } }) {
            Caption(uiText(R.string.live_memory_partial))
        }
    }
}

@Composable
private fun MemoryCounters(usage: MemoryUsage, processes: List<MemoryProcess>, large: Boolean = false) {
    val values = listOf(
        "PSS" to usage.pss.mib(processes.any { it.usage.pss == null }),
        "RSS" to usage.rss.mib(processes.any { it.usage.rss == null }),
        uiText(R.string.live_memory_swap) to usage.swap.mib(processes.any { it.usage.swap == null }),
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val narrow = maxWidth.value / LocalDensity.current.fontScale < 270
        if (narrow) {
            Column {
                values.forEach { (label, value) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Caption(label)
                        Text(value, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        } else {
            Row {
                values.forEach { (label, value) ->
                    Column(Modifier.weight(1f)) {
                        Caption(label)
                        Text(value, fontWeight = FontWeight.SemiBold,
                            style = if (large && value.length <= 7) MaterialTheme.typography.titleLarge
                                else MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}

private data class Slice(val key: String, val label: Int, val color: Color)

private val slices = listOf(
    Slice("java-heap", R.string.live_memory_java, Color(0xFF3987DA)),
    Slice("native-heap", R.string.live_memory_native, Color(0xFFD36532)),
    Slice("code", R.string.live_memory_code, Color(0xFF139576)),
    Slice("stack", R.string.live_memory_stack, Color(0xFFCC900E)),
    Slice("graphics", R.string.live_memory_graphics, Color(0xFFD35085)),
    Slice("private-other", R.string.live_memory_private, Color(0xFF9183DE)),
    Slice("system", R.string.live_memory_system, Color(0xFF548937)),
)

@Composable
private fun MainMemoryChart(stats: Map<String, Long>) {
    val values = slices.map { stats["summary.${it.key}"]?.coerceAtLeast(0L) }
    val total = values.filterNotNull().sum()
    KimiCardBox {
        Text(uiText(R.string.live_memory_chart), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (total > 0L) {
            Box(Modifier.align(Alignment.CenterHorizontally).padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(176.dp).padding(12.dp)) {
                    var start = -90f
                    slices.forEachIndexed { i, slice ->
                        val sweep = 360f * (values[i] ?: 0L) / total
                        drawArc(slice.color, start, sweep, useCenter = false, style = Stroke(24.dp.toPx()))
                        start += sweep
                    }
                }
                Text(total.withUnit(), style = MaterialTheme.typography.titleSmall)
            }
        }
        HorizontalDivider()
        slices.forEachIndexed { i, slice ->
            val value = values[i]
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(9.dp).background(slice.color, CircleShape))
                Text(uiText(slice.label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text(value.withUnit(), style = MaterialTheme.typography.bodyMedium)
                Box(Modifier.widthIn(min = 52.dp), contentAlignment = Alignment.CenterEnd) {
                    Caption(if (value != null && total > 0) "%.1f%%".format(100.0 * value / total) else "—")
                }
            }
        }
    }
}

@Composable
internal fun LiveMemoryInformationAction() {
    var open by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { open = true }) {
        Icon(Icons.Default.Info, uiText(R.string.live_memory_info))
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(uiText(R.string.live_memory_info)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(uiText(R.string.live_memory_scope_help))
                listOf(
                    uiText(R.string.live_memory_projects) to R.string.live_memory_project_help,
                    "PSS" to R.string.live_memory_pss_help,
                    "RSS" to R.string.live_memory_rss_help,
                    uiText(R.string.live_memory_swap) to R.string.live_memory_swap_help,
                    uiText(R.string.live_memory_chart) to R.string.live_memory_chart_help,
                ).forEach { (label, help) ->
                    Text(label, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text(uiText(help))
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(uiText(R.string.action_close)) } },
    )
}

@Composable
internal fun LiveMemoryOverlay(controller: ChatController, manager: WorkspaceManager) {
    if (!showMemoryOverlay) return
    val snapshot = rememberMemorySample(controller, manager)?.getOrNull() ?: return
    var expanded by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(mainActivityInsets()).padding(8.dp)) {
        val bounds = constraints
        var position by remember { mutableStateOf(IntOffset(bounds.maxWidth, bounds.maxHeight / 4)) }
        var size by remember { mutableStateOf(IntSize.Zero) }
        fun bounded(offset: IntOffset) = IntOffset(
            offset.x.coerceIn(0, (bounds.maxWidth - size.width).coerceAtLeast(0)),
            offset.y.coerceIn(0, (bounds.maxHeight - size.height).coerceAtLeast(0)),
        )
        Surface(
            modifier = Modifier.offset { bounded(position) }.widthIn(max = 300.dp)
                .onSizeChanged { size = it }
                .pointerInput(bounds) {
                    detectDragGestures { change, delta ->
                        change.consume()
                        position = bounded(bounded(position) + IntOffset(delta.x.toInt(), delta.y.toInt()))
                    }
                }.clickable { expanded = !expanded },
            shape = MaterialTheme.shapes.medium,
            color = if (snapshot.lowMemory) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
            shadowElevation = 5.dp,
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Memory, null, Modifier.size(18.dp))
                    Text("RSS ${snapshot.usage.rss.withUnit(snapshot.processes.any { it.usage.rss == null })}",
                        style = MaterialTheme.typography.labelLarge)
                    if (expanded) IconButton(onClick = { showMemoryOverlay = false }) {
                        Icon(Icons.Default.Close, uiText(R.string.action_close))
                    }
                }
                if (expanded) {
                    Text(uiText(R.string.live_memory_available, snapshot.available.withUnit(), snapshot.capacity.withUnit()),
                        style = MaterialTheme.typography.bodySmall)
                    snapshot.groups.take(3).forEach { group ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(group.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall)
                            Text(group.usage.rss.withUnit(group.processes.any { it.usage.rss == null }),
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}
