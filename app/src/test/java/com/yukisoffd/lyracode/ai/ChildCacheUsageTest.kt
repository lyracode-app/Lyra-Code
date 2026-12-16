package com.yukisoffd.lyracode.ai

import com.yukisoffd.lyracode.data.ChatMessage
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ChildCacheUsageTest {
    @Test fun messagesUsageMergesCountersBeforeComputingRate() {
        val start = JSONObject("""{"input_tokens":12,"cache_creation_input_tokens":8}""").modelUsage()
        val delta = JSONObject("""{"cache_read_input_tokens":80,"output_tokens":16}""").modelUsage()
        val final = JSONObject("""{"input_tokens":0,"cache_read_input_tokens":0,"output_tokens":24}""").modelUsage()
        val usage = start.merge(delta).merge(final)
        assertEquals(100L, usage.input)
        assertEquals(24L, usage.output)
        assertEquals(80.0, usage.cacheHitPercent)
    }

    @Test fun distinguishMissingCountersFromActualMiss() {
        val empty = JSONObject("""{"prompt_cache_hit_tokens":0,"prompt_cache_miss_tokens":0}""")
        assertNull(deepSeekCacheHitRate(empty))
        assertNull(deepSeekCacheHitRate(empty.put("prompt_tokens", 100)))
        assertEquals(75.0, deepSeekCacheHitRate(empty.put("prompt_tokens_details", JSONObject().put("cached_tokens", 75))))
        assertEquals(0.0, deepSeekCacheHitRate(empty.put("prompt_cache_miss_tokens", 100)))
        assertEquals(0.0, deepSeekCacheHitRate(JSONObject("""{"input_tokens":100,"cache_read_input_tokens":0}""")))
        assertNull(deepSeekCacheHitRate(JSONObject("""{"input_tokens":100}""")))
    }

    @Test fun legacyTaskDisplaysOnlyDelegatedTextAndPreservesMalformedRecords() {
        val prefix = "LYRA_SUB_AGENT_TASK_JSON_V2\n"
        val task = "计算总和\n并核对结果"
        val envelope = JSONObject().put("expected_output", "short").put("task", task).toString()
        assertEquals(task, legacySubAgentTaskText(prefix + envelope))
        assertEquals(envelope, legacySubAgentTaskText(envelope))
        assertEquals(prefix + "{", legacySubAgentTaskText(prefix + "{"))
    }

    @Test fun oldHarnessHistoryCanRecoverStoredRate() {
        val usage = JSONObject().put("cacheHitPercent", 75.0)
        fun record() = ChatMessage(1L, 2L, "assistant", "done", "", "deepseek-harness:test", "deepseek-flash",
            null, JSONObject().put(LYRA_USAGE_KEY, usage).toString(), createdAt = 0L).toRecord()
        assertEquals(75.0, record().deepSeekCacheHitRate)
        usage.put("localCache", true)
        assertNull(record().deepSeekCacheHitRate)
    }
}
