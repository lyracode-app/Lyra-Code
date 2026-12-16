package com.yukisoffd.lyracode.ai

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ToolRoundTest {
    private fun calls(vararg names: String) = names.mapIndexed { i, name -> ToolCall("$i", name, JSONObject(), "{}") }

    @Test fun repeatedAndMixedReadsOverlapButResultsAndBarriersStayOrdered() = runBlocking {
        val calls = calls("read_file", "read_file", "web_search", "edit_file", "read_file")
        val stored = mutableListOf<String>()
        val running = AtomicInteger()
        val ready = CompletableDeferred<Unit>()
        withTimeout(5000) {
            runToolRound(calls, parallel = true, execute = {
                when (it.id) {
                    "3" -> assertEquals(listOf("0", "1", "2"), stored)
                    "4" -> assertEquals("3", stored.last())
                    else -> {
                        if (running.incrementAndGet() == 3) ready.complete(Unit)
                        ready.await()
                        if (it.id == "1") error("missing file")
                    }
                }
                it.id
            }, store = { call, result ->
                if (call.id == "1") {
                    assertFalse(JSONObject(result).getBoolean("ok"))
                    assertTrue(JSONObject(result).getString("error").contains("missing file"))
                } else assertEquals(call.id, result)
                stored += call.id
            })
        }
        assertEquals(calls.map { it.id }, stored)
    }

    @Test fun unknownAndAuthenticatedCallsAreExclusiveAndInvalidArgumentsNeverRun() = runBlocking {
        val calls = calls("read_file", "custom", "read_web_page", "run_command", "read_file").toMutableList()
        calls[2].arguments.put("use_login", true)
        calls[3] = calls[3].copy(rawArguments = "{broken")
        val stored = mutableListOf<String>()
        runToolRound(calls, true, execute = {
            assertNotEquals("3", it.id)
            assertEquals(it.id.toInt(), stored.size)
            "done"
        }, store = { call, result ->
            if (call.id == "3") assertFalse(JSONObject(result).getBoolean("ok"))
            stored += call.id
        })
        assertEquals(5, stored.size)
    }

    @Test fun concurrencyIsBoundedAndParentCancellationStopsWorkers() = runBlocking {
        val running = AtomicInteger()
        val full = CompletableDeferred<Unit>()
        val job = launch {
            runToolRound(calls(*Array(12) { "web_search" }), true, execute = {
                val count = running.incrementAndGet()
                assertTrue(count <= 4)
                if (count == 4) full.complete(Unit)
                try { awaitCancellation() } finally { running.decrementAndGet() }
            }, store = { _, _ -> fail("Cancellation must not persist a fake result") })
        }
        withTimeout(5000) { full.await() }
        job.cancelAndJoin()
        assertEquals(0, running.get())
    }
}
