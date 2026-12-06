package com.yukisoffd.lyracode

import android.util.Log
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yukisoffd.lyracode.data.AuditEntry
import com.yukisoffd.lyracode.data.AuditLogDeletion
import com.yukisoffd.lyracode.data.AuditLogStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

private class LogPageRequest(
    val kind: String? = null,
    val query: String = "",
    val beforeId: Long? = null,
    val debounce: Boolean = false,
)

@Composable
internal fun LogScreen(auditLogStore: AuditLogStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val deleting by auditLogStore.activeDeletion.collectAsState()
    var logs by remember { mutableStateOf(emptyList<AuditEntry>()) }
    var kinds by remember { mutableStateOf(emptyList<String>()) }
    var kindsRefresh by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var request by remember { mutableStateOf(LogPageRequest()) }
    var completedRequest by remember { mutableStateOf<LogPageRequest?>(null) }
    var nextBeforeId by remember { mutableStateOf<Long?>(null) }
    var loadFailed by remember { mutableStateOf(false) }
    var deleteMessage by remember { mutableStateOf<Int?>(null) }
    var selectedLog by remember { mutableStateOf<AuditEntry?>(null) }
    var deleteTarget by remember { mutableStateOf<AuditLogDeletion?>(null) }
    val requestedPage = request
    val kind = requestedPage.kind
    val loading = requestedPage !== completedRequest
    val hasLoadedPage = completedRequest != null
    val canEdit = deleting == null

    fun changeFilter(newKind: String?, newQuery: String, debounce: Boolean = false) {
        if (request.kind == newKind && request.query == newQuery) return
        logs = emptyList()
        nextBeforeId = null
        loadFailed = false
        deleteMessage = null
        request = LogPageRequest(newKind, newQuery, debounce = debounce)
    }

    LaunchedEffect(auditLogStore, requestedPage, deleting) {
        if (deleting != null || requestedPage === completedRequest) return@LaunchedEffect
        try {
            if (requestedPage.debounce) delay(200)
            val page = auditLogStore.loadPage(requestedPage.kind, requestedPage.query, requestedPage.beforeId)
            if (requestedPage !== request || auditLogStore.activeDeletion.value != null) return@LaunchedEffect
            if (requestedPage.beforeId == null) {
                logs = page.entries
                listState.requestScrollToItem(0)
            } else {
                logs = logs + page.entries
            }
            nextBeforeId = page.nextBeforeId
            loadFailed = false
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (requestedPage !== request || auditLogStore.activeDeletion.value != null) return@LaunchedEffect
            Log.e("LogScreen", "Could not load audit logs", e)
            loadFailed = true
        }
        completedRequest = requestedPage
    }

    LaunchedEffect(auditLogStore, hasLoadedPage, kindsRefresh, deleting) {
        if (!hasLoadedPage || deleting != null) return@LaunchedEffect
        try {
            kinds = auditLogStore.loadKinds()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.e("LogScreen", "Could not load audit log kinds", e)
        }
    }

    selectedLog?.let { entry ->
        LogDetailDialog(entry, auditLogStore, { selectedLog = null }, { deleteTarget = AuditLogDeletion(entry.id) })
    }
    deleteTarget?.let { target ->
        val clearing = target.id == null
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(context.getString(if (clearing) R.string.cd_clear_log else R.string.action_delete)) },
            text = { Text(context.getString(if (clearing) R.string.log_confirm_clear else R.string.log_confirm_delete)) },
            confirmButton = { TextButton(onClick = {
                if (deleteTarget !== target) return@TextButton
                deleteTarget = null
                selectedLog = null
                deleteMessage = null
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        if (!auditLogStore.deleteInBackground(target)) return@launch
                        ensureActive()
                        if (clearing) {
                            logs = emptyList()
                            kinds = emptyList()
                            nextBeforeId = null
                            loadFailed = false
                            request = LogPageRequest(request.kind, request.query)
                        } else {
                            logs = logs.filterNot { it.id == target.id }
                            if (logs.isEmpty() && nextBeforeId != null) {
                                request = LogPageRequest(request.kind, request.query, nextBeforeId)
                            } else if (request !== completedRequest) {
                                // A fast delete can finish before the pending state reaches composition.
                                request = LogPageRequest(request.kind, request.query, request.beforeId)
                            }
                        }
                        kindsRefresh++
                        deleteMessage = if (clearing) R.string.log_cleared else R.string.log_deleted
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        Log.e("LogScreen", "Could not delete audit logs", e)
                        deleteMessage = R.string.log_delete_failed
                    }
                }
            }) { Text(context.getString(R.string.action_delete)) } },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text(context.getString(R.string.action_cancel)) } },
        )
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(context.getString(R.string.title_audit_log), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            IconButton(enabled = canEdit, onClick = {
                loadFailed = false
                deleteMessage = null
                kindsRefresh++
                request = LogPageRequest(request.kind, request.query)
            }) { Icon(Icons.Default.Refresh, context.getString(R.string.cd_refresh_log)) }
            IconButton(enabled = canEdit, onClick = { deleteTarget = AuditLogDeletion(null) }) {
                Icon(Icons.Default.DeleteSweep, context.getString(R.string.cd_clear_log))
            }
        }
        OutlinedTextField(query, {
            query = it
            changeFilter(kind, it.trim(), debounce = true)
        }, Modifier.fillMaxWidth(), enabled = canEdit, singleLine = true,
            label = { Text(context.getString(R.string.log_search)) }, leadingIcon = { Icon(Icons.Default.Search, null) })
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(kind == null, { changeFilter(null, query.trim()) }, { Text(context.getString(R.string.log_filter_all)) }, enabled = canEdit)
            val filterKinds = remember(kinds, kind) {
                (listOf("command", "proot", "model_http") + kinds + listOfNotNull(kind)).distinct()
            }
            filterKinds.forEach { value ->
                val label = when (value) {
                    "command" -> "Termux"
                    "proot" -> "PRoot"
                    "model_http" -> "HTTP"
                    else -> value
                }
                FilterChip(kind == value, { changeFilter(value, query.trim()) }, { Text(label) }, enabled = canEdit)
            }
        }
        if (!canEdit || loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        val operation = deleting
        val status = when {
            operation != null -> if (operation.id == null) R.string.log_clearing else R.string.log_deleting
            deleteMessage != null -> deleteMessage
            loading && logs.isEmpty() -> R.string.log_loading
            else -> null
        }
        status?.let { message ->
            Text(
                context.getString(message),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = if (message == R.string.log_delete_failed) MaterialTheme.colorScheme.error else LocalContentColor.current,
            )
        }
        if (loadFailed) Text(context.getString(R.string.log_load_failed), color = MaterialTheme.colorScheme.error)
        if (logs.isEmpty() && !loading && canEdit && !loadFailed) Text(context.getString(R.string.notice_no_log))
        LazyColumn(Modifier.weight(1f), state = listState, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(logs, key = { it.id }) { entry -> LogCard(entry, enabled = canEdit) { selectedLog = entry } }
            val beforeId = nextBeforeId
            if (beforeId != null) item(key = "load-more") {
                TextButton(enabled = canEdit && !loading, onClick = {
                    if (request === completedRequest) {
                        loadFailed = false
                        request = LogPageRequest(request.kind, request.query, beforeId)
                    }
                }) { Text(context.getString(R.string.log_load_more)) }
            }
        }
    }
}

@Composable
private fun LogCard(entry: AuditEntry, enabled: Boolean, onClick: () -> Unit) {
    val time = remember(entry.createdAt) { formatTime(entry.createdAt) }
    Card(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick), shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("${entry.kind} · $time", style = MaterialTheme.typography.labelMedium)
            Text(entry.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(entry.detail, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
