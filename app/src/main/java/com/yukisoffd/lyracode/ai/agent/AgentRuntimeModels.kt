package com.yukisoffd.lyracode.ai

import com.yukisoffd.lyracode.data.SubAgentConfig
import org.json.JSONObject

internal data class ToolCall(
    val id: String,
    val name: String,
    val arguments: JSONObject,
    val rawArguments: String,
) {
    fun toJson(): JSONObject {
        return JSONObject()
            .put("id", id)
            .put("type", "function")
            .put(
                "function",
                JSONObject()
                    .put("name", name)
                    .put("arguments", rawArguments),
            )
    }
}

internal data class StreamingResult(
    val content: String,
    val thinking: String,
    val rawMessage: JSONObject,
    val toolCalls: List<ToolCall>,
    val tokensPerSecond: Double = 0.0,
    val fromCache: Boolean = false,
    val providerUsage: ModelUsage? = null,
)

// Messages reports uncached input separately from cache reads/writes. Chat Completions
// and Responses include cached tokens in their total. Keep the counters separate until
// all SSE events have arrived, since usage may be split between start and delta.
internal data class ModelUsage(
    private val reportedInput: Long? = null,
    val output: Long? = null,
    private val includedCache: Long? = null,
    private val read: Long? = null,
    private val created: Long? = null,
    private val hit: Long? = null,
    private val miss: Long? = null,
) {
    fun merge(update: ModelUsage) = ModelUsage(
        // Input counters describe a fixed prompt. Output-only events sometimes zero-fill them.
        reportedInput.withCounter(update.reportedInput),
        update.output ?: output,
        includedCache.withCounter(update.includedCache),
        read.withCounter(update.read),
        created.withCounter(update.created),
        hit.withCounter(update.hit),
        miss.withCounter(update.miss),
    )

    private fun Long?.withCounter(next: Long?): Long? =
        if (next == null || (next == 0L && this != null)) this else next

    // A 0/0 pair is not evidence of a miss. Some gateways also supply usable details.
    private val nativeTotal = if (hit != null && miss != null) (hit + miss).takeIf { it > 0 } else null
    val input = nativeTotal ?: reportedInput?.let { it + (read ?: 0L) + (created ?: 0L) }
    val cached = when {
        nativeTotal != null -> hit
        read != null -> read
        hit != null && miss == null -> hit
        else -> includedCache
    }
    val cacheHitPercent: Double?
        get() = if (input != null && input > 0 && cached != null && cached <= input) 100.0 * cached / input else null
}

internal const val LYRA_USAGE_KEY = "_lyra_usage"

internal fun JSONObject.modelUsage(): ModelUsage {
    fun count(vararg names: String) = names.firstNotNullOfOrNull { optLong(it, -1).takeIf { value -> value >= 0 } }
    val included = count("cached_input_tokens", "cachedContentTokenCount")
        ?: (optJSONObject("input_tokens_details") ?: optJSONObject("prompt_tokens_details"))
            ?.optLong("cached_tokens", -1)?.takeIf { it >= 0 }
    return ModelUsage(
        reportedInput = count("input_tokens", "prompt_tokens", "promptTokenCount"),
        output = count("output_tokens", "completion_tokens", "candidatesTokenCount"),
        includedCache = included,
        read = count("cache_read_input_tokens"),
        created = count("cache_creation_input_tokens"),
        hit = count("prompt_cache_hit_tokens"),
        miss = count("prompt_cache_miss_tokens"),
    )
}

internal class ToolCallBuilder {
    var id: String = ""
    var name: String = ""
    val arguments = StringBuilder()

    fun toToolCall(index: Int): ToolCall? {
        if (name.isBlank()) return null
        val raw = arguments.toString().ifBlank { "{}" }
        val parsed = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
        return ToolCall(id.ifBlank { "tool_$index" }, name, parsed, raw)
    }

    fun toJson(): JSONObject {
        return JSONObject()
            .put("id", id)
            .put("type", "function")
            .put(
                "function",
                JSONObject()
                    .put("name", name)
                    .put("arguments", arguments.toString()),
            )
    }
}

internal class AnthropicBlockBuilder {
    var type: String = ""
    var id: String = ""
    var name: String = ""
    val text = StringBuilder()
    val thinking = StringBuilder()
    val input = StringBuilder()
}

internal data class ToolExecution(
    val content: String,
    val fileChanges: List<FileDiff> = emptyList(),
    val ok: Boolean = true,
)

internal data class SubAgentExecutionContext(
    val owner: SubAgentWriteOwner,
    val agent: SubAgentConfig,
    val readOnly: Boolean,
    val writePaths: Set<String>,
    val reasoningEffort: String = "",
    val capabilityHint: String = "",
    val expectedOutput: String = "",
)

