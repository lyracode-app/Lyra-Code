package com.yukisoffd.lyracode.plugins

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import androidx.annotation.StringRes
import com.combo.core.runtime.PluginManager
import com.yukisoffd.lyracode.R
import org.json.JSONObject
import java.util.Locale

/** A literal or a table of BCP 47 translations with a required default. */
internal data class PluginText(val default: String, val translations: Map<String, String> = emptyMap()) {
    val hasText: Boolean get() = default.isNotBlank()

    fun resolve(locale: Locale): String {
        val language = locale.language
        for (tag in listOfNotNull(
            locale.toLanguageTag(),
            locale.country.takeIf { it.isNotEmpty() }?.let { "$language-$it" },
            locale.script.takeIf { it.isNotEmpty() }?.let { "$language-$it" },
            language,
        )) {
            translations[tag.lowercase(Locale.ROOT)]?.let { return it }
        }
        return default
    }

    companion object {
        fun read(value: Any?): PluginText = when (value) {
            null -> PluginText("")
            is String -> PluginText(value)
            is JSONObject -> PluginText(
                value.getString("default"),
                value.keys().asSequence().filter { it != "default" }.associate { it.lowercase(Locale.ROOT) to value.getString(it) },
            )
            else -> error("Plugin text must be a string or a translation table")
        }
    }
}

internal class PluginFailure(@StringRes val id: Int, vararg val arguments: String) :
    IllegalArgumentException("Plugin error $id: ${arguments.joinToString()}")

internal fun Context.pluginError(error: Throwable): String = if (error is PluginFailure) {
    getString(error.id, *error.arguments)
} else {
    getString(R.string.plugins_error_logs, error.javaClass.simpleName)
}

/** Apply Lyra's selected locale to ComboLite's merged resources in the plugin process. */
internal fun pluginPageContext(base: Context) = object : ContextWrapper(base) {
    @Suppress("DEPRECATION")
    override fun getResources(): android.content.res.Resources {
        val merged = PluginManager.resourcesManager.getResources()
        val locales = base.resources.configuration.locales
        if (merged.configuration.locales != locales) {
            val configuration = Configuration(merged.configuration).apply { setLocales(locales) }
            merged.updateConfiguration(configuration, null)
        }
        return merged
    }

    override fun getAssets() = resources.assets
}
