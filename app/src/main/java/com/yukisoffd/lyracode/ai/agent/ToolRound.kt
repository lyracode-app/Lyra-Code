package com.yukisoffd.lyracode.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject

// Only opt in independent reads. Writes, commands, approvals, sessions and unknown
// extensions are barriers even when their apparent paths differ (aliases, symlinks).
private val independentReads = setOf(
    "list_directory", "read_file", "read_file_lines", "search_files", "get_file_info",
    "global_list_directory", "global_read_file", "global_read_file_lines", "global_search_files",
    "list_skill_files", "read_skill_file", "get_current_time", "get_device_hardware_info",
    "list_installed_apps", "read_memories", "web_search", "get_circuit_symbols",
    "get_mini_server_status", "read_mini_server_logs",
)

internal fun ToolCall.isIndependentRead() = name in independentReads ||
    (name == "read_web_page" && !arguments.optBoolean("use_login"))

/** Persist in request order, including before any later side effect can start. */
internal suspend fun runToolRound(
    calls: List<ToolCall>,
    parallel: Boolean,
    execute: suspend (ToolCall) -> String,
    store: suspend (ToolCall, String) -> Unit,
) {
    suspend fun invoke(call: ToolCall): String {
        currentCoroutineContext().ensureActive()
        return try {
            if (call.arguments.length() == 0 && call.rawArguments.isNotBlank()) {
                // A parser fallback must never turn malformed input into a default action.
                JSONObject(call.rawArguments)
            }
            execute(call)
        } catch (cancelled: CancellationException) {
            currentCoroutineContext().ensureActive()
            toolFailure(call, cancelled)
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            toolFailure(call, failure)
        }
    }

    var index = 0
    while (index < calls.size) {
        val start = index++
        if (parallel && calls[start].isIndependentRead()) {
            while (index < calls.size && calls[index].isIndependentRead()) index++
        }
        if (index == start + 1) {
            val call = calls[start]
            val result = invoke(call)
            currentCoroutineContext().ensureActive()
            store(call, result)
        } else coroutineScope {
            val permits = Semaphore(4)
            val pending = calls.subList(start, index).map { call ->
                async(Dispatchers.IO) { permits.withPermit { invoke(call) } }
            }
            pending.forEachIndexed { offset, result ->
                val output = result.await()
                currentCoroutineContext().ensureActive()
                store(calls[start + offset], output)
            }
        }
    }
}

private fun toolFailure(call: ToolCall, error: Exception): String {
    val reason = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
    return ToolExecution("ERROR: $reason", ok = false).toToolOutputJson(call.name, ok = false)
}
