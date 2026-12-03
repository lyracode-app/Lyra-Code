package com.yukisoffd.lyracode.plugins

import com.yukisoffd.lyracode.data.ApiProfile

internal sealed interface ModelProvider {
    enum class BuiltIn(val id: String, val label: String) : ModelProvider {
        OpenAi(ApiProfile.API_FORMAT_OPENAI, "OpenAI"),
        Anthropic(ApiProfile.API_FORMAT_ANTHROPIC, "Anthropic"),
        Gemini(ApiProfile.API_FORMAT_GEMINI, "Gemini"),
    }

    data class Plugin(val binding: CapabilityBinding) : ModelProvider
}

internal fun CapabilityRegistry.modelProvider(format: String): ModelProvider? {
    ModelProvider.BuiltIn.entries.find { it.id == format }?.let { return it }
    find(CapabilityKind.Model, format)?.let { return ModelProvider.Plugin(it) }
    // Older settings can contain a built-in alias. Plugin IDs never fall back to another transport.
    return if (format.startsWith("plugin_")) null else ModelProvider.BuiltIn.OpenAi
}
