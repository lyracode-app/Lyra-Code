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
    val deepSeekCacheHitRate: Double? = null,
    val fromCache: Boolean = false,
    val providerUsage: ModelUsage? = null,
)

internal data class ModelUsage(
    val input: Long? = null,
    val output: Long? = null,
    val cached: Long? = null,
) {
    fun merge(update: ModelUsage) = ModelUsage(update.input ?: input, update.output ?: output, update.cached ?: cached)

    val cacheHitPercent: Double?
        get() = if (input != null && input > 0 && cached != null) (100.0 * cached / input).coerceIn(0.0, 100.0) else null
}

internal const val LYRA_USAGE_KEY = "_lyra_usage"

internal fun JSONObject.modelUsage(): ModelUsage {
    fun count(vararg names: String) = names.firstNotNullOfOrNull { optLong(it, -1).takeIf { value -> value >= 0 } }
    val input = count("input_tokens", "prompt_tokens", "promptTokenCount")
    val read = count("cache_read_input_tokens")
    val created = count("cache_creation_input_tokens")
    val cached = read ?: count("cached_input_tokens", "prompt_cache_hit_tokens", "cachedContentTokenCount")
        ?: (optJSONObject("input_tokens_details") ?: optJSONObject("prompt_tokens_details"))
            ?.optLong("cached_tokens", -1)?.takeIf { it >= 0 }
    val totalInput = if (input != null && (read != null || created != null)) {
        input.toDouble().plus(read ?: 0).plus(created ?: 0).toLong()
    } else input
    return ModelUsage(totalInput, count("output_tokens", "completion_tokens", "candidatesTokenCount"), cached)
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
)

