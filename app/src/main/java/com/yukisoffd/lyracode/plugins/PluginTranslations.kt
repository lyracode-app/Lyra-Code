package com.yukisoffd.lyracode.plugins

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import com.yukisoffd.lyracode.R
import org.json.JSONObject
import java.io.File
import java.util.IllformedLocaleException
import java.util.IllegalFormatException
import java.util.Locale
import java.util.zip.ZipFile

private const val MAX_DICTIONARY_BYTES = 1024 * 1024
private const val MAX_DICTIONARY_ENTRIES = 10_000
private val dictionaryName = Regex("[a-zA-Z0-9_-]{1,48}\\.json")
private val resourceName = Regex("[a-zA-Z][a-zA-Z0-9_]{0,127}")

internal fun pluginLanguageTag(value: String): String? {
    if (value.isBlank() || value.length > 63 || value.substringBefore('-').length !in 2..3) return null
    val locale = try {
        Locale.Builder().setLanguageTag(value).build()
    } catch (_: IllformedLocaleException) {
        return null
    }
    return locale.takeIf { it.language.isNotEmpty() && it.language !in setOf("en", "zh", "und") && !it.hasExtensions() }
        ?.toLanguageTag()
}

internal data class PluginTranslation(
    val locale: String,
    val label: PluginText,
    val strings: Map<String, String>,
)

internal fun validateTranslationCapability(entry: JSONObject): String {
    val locale = pluginLanguageTag(entry.getString("locale"))
        ?: throw PluginFailure(R.string.plugins_translation_locale, entry.optString("locale").take(63))
    val label = PluginText.read(entry.get("label"))
    require(label.hasText && label.default.length <= 100 && label.translations.values.all { it.length <= 100 })
    require(entry.getString("strings").matches(dictionaryName))
    return locale
}

internal fun readPluginTranslations(capabilities: List<Capability>, apk: File?): List<PluginTranslation> {
    val declarations = capabilities.filter { it.kind == CapabilityKind.Translation }
    if (declarations.isEmpty()) return emptyList()
    require(declarations.size <= 8 && declarations.distinctBy { it.target }.size == declarations.size)
    return ZipFile(requireNotNull(apk)).use { zip ->
        declarations.map { capability ->
            val name = capability.config.getString("strings")
            val strings = try {
                val asset = requireNotNull(zip.getEntry("assets/lyra-translations/$name"))
                require(asset.size in 1..MAX_DICTIONARY_BYTES.toLong())
                val bytes = ByteArray(asset.size.toInt())
                java.io.DataInputStream(zip.getInputStream(asset)).use { data ->
                    data.readFully(bytes)
                    require(data.read() == -1)
                }
                parseTranslationDictionary(JSONObject(bytes.toString(Charsets.UTF_8)))
            } catch (e: Exception) {
                throw PluginFailure(R.string.plugins_translation_dictionary, name).apply { initCause(e) }
            }
            PluginTranslation(capability.target, PluginText.read(capability.config.get("label")), strings)
        }
    }
}

internal fun parseTranslationDictionary(json: JSONObject): Map<String, String> {
    require(json.length() <= MAX_DICTIONARY_ENTRIES)
    return buildMap {
        for (key in json.keys()) {
            val value = json.opt(key)
            if (key.matches(resourceName) && value is String && value.isNotBlank() && value.length <= 16_000) put(key, value)
        }
    }.also { require(it.isNotEmpty()) }
}

private val formatToken = Regex("%(?:([0-9]+)\\$)?([-#+ 0,(<]*)(?:[0-9]+)?(?:\\.[0-9]+)?([tT][a-zA-Z]|[a-zA-Z%])")

private fun argumentTypes(template: String): Map<Pair<Int, String>, Int> {
    var implicitIndex = 0
    var previousIndex = 0
    return formatToken.findAll(template).mapNotNull { token ->
        val conversion = token.groupValues[3].lowercase(Locale.ROOT)
        if (conversion == "%" || conversion == "n") return@mapNotNull null
        previousIndex = when {
            '<' in token.groupValues[2] -> previousIndex
            token.groupValues[1].isNotEmpty() -> token.groupValues[1].toIntOrNull() ?: 0
            else -> ++implicitIndex
        }
        previousIndex to conversion
    }.groupingBy { it }.eachCount()
}

internal fun formatPluginTranslation(base: String, translated: String, locale: Locale, args: Array<out Any?>): String? {
    if (argumentTypes(base) != argumentTypes(translated)) return null
    if (args.isEmpty()) return translated
    return try {
        String.format(locale, translated, *args)
    } catch (_: IllegalFormatException) {
        null
    }
}

internal fun Context.withPluginTranslations(): Context {
    val locale = resources.configuration.locales[0] ?: return this
    if (pluginLanguageTag(locale.toLanguageTag()) == null) return this
    val translated = TranslationResources(resources, locale)
    return object : ContextWrapper(this) {
        override fun getResources(): Resources = translated
    }
}

@Suppress("DEPRECATION")
private class TranslationResources(private val source: Resources, private val locale: Locale) :
    Resources(source.assets, source.displayMetrics, source.configuration) {

    private fun translated(id: Int, base: CharSequence, args: Array<out Any?> = emptyArray()): String? {
        // APK resource package IDs other than 0x7f belong to Android or to a plugin.
        if (id ushr 24 != 0x7f) return null
        val packs = PluginExtensions.registry.translations(locale.toLanguageTag())
        if (packs.isEmpty()) return null
        val key = source.getResourceEntryName(id)
        return packs.firstNotNullOfOrNull { pack ->
            pack.strings[key]?.let { formatPluginTranslation(base.toString(), it, locale, args) }
        }
    }

    override fun getText(id: Int): CharSequence = source.getText(id).let { translated(id, it) ?: it }

    override fun getText(id: Int, def: CharSequence?): CharSequence? =
        source.getText(id, null)?.let { translated(id, it) ?: it } ?: def

    override fun getString(id: Int): String = getText(id).toString()

    override fun getString(id: Int, vararg formatArgs: Any?): String =
        translated(id, source.getText(id), formatArgs) ?: source.getString(id, *formatArgs)
}
