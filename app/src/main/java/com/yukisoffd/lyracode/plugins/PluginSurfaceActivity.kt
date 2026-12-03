package com.yukisoffd.lyracode.plugins

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import com.lyracode.plugin.api.LyraPagePlugin
import com.yukisoffd.lyracode.LyraCodeTheme
import com.yukisoffd.lyracode.R
import com.yukisoffd.lyracode.data.AppSettings
import com.yukisoffd.lyracode.predictiveBackTransform
import com.yukisoffd.lyracode.resolveDarkMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Plugin Compose code runs in :plugins even when it supplies an application page. */
class PluginSurfaceActivity : LocalizedPluginActivity() {
    override val supportsPageBackAnimation = true

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val address = runCatching { CapabilityAddress.read(JSONObject(intent.getStringExtra("capability").orEmpty())) }.getOrNull()
        val target = intent.getStringExtra("target")
        val page = intent.getStringExtra("page")
        if (address?.kind != CapabilityKind.Content || target == null || page?.matches(capabilityKey) != true) {
            finish()
            return
        }
        val settings = AppSettings(this)
        val pluginContext = pluginPageContext(this)
        setContent {
            var opened by remember { mutableStateOf<Pair<String, LyraPagePlugin>?>(null) }
            var failure by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(address, target, page) {
                try {
                    opened = withContext(Dispatchers.IO) {
                        PluginRuntime.initialize(application)
                        val registry = CapabilityRegistry(PluginRuntime.extensions())
                        val binding = registry.find(address) ?: throw PluginFailure(R.string.plugins_page_unavailable)
                        if (!registry.resolves(binding, target)) throw PluginFailure(R.string.plugins_page_unavailable)
                        val entry = PluginRuntime.invoke(application, address.pluginId, "ui.page/$page", 5_000, verify = {
                            val current = CapabilityRegistry(PluginRuntime.extensions())
                            if (current.find(address)?.let { current.resolves(it, target) } != true) {
                                throw PluginFailure(R.string.plugins_page_unavailable)
                            }
                        }) { instance, _ -> instance as? LyraPagePlugin ?: throw PluginFailure(R.string.plugins_page_unavailable) }
                        binding.plugin.name to entry
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    android.util.Log.w("LyraPlugins", "Plugin page failed: $page", e)
                    failure = pluginError(e)
                } catch (e: LinkageError) {
                    android.util.Log.w("LyraPlugins", "Plugin page failed: $page", e)
                    failure = pluginError(e)
                }
            }
            val dark = settings.resolveDarkMode(settings.themeMode, isSystemInDarkTheme())
            LyraCodeTheme(dark, settings.dynamicColorEnabled, settings.effectiveFontScale(LocalDensity.current.fontScale), settings, 0, 0) {
                val back = rememberPluginWindowBack()
                Scaffold(
                    modifier = Modifier.predictiveBackTransform(back),
                    topBar = { TopAppBar(title = { Text(opened?.first ?: stringResource(R.string.plugins_title)) },
                        navigationIcon = { TextButton(onClick = ::finish) { Text(stringResource(R.string.cd_back)) } }) },
                ) { insets ->
                    Box(Modifier.fillMaxSize().padding(insets)) {
                        val plugin = opened?.second
                        val error = failure
                        when {
                            plugin != null -> CompositionLocalProvider(LocalContext provides pluginContext) {
                                plugin.Page(page, target)
                            }
                            error != null -> Text(stringResource(R.string.plugins_failed, error), Modifier.align(Alignment.Center))
                            else -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                        }
                    }
                }
            }
        }
    }

    companion object {
        internal fun intent(context: Context, address: CapabilityAddress, target: String, page: String) =
            Intent(context, PluginSurfaceActivity::class.java).putExtra("capability", address.toJson().toString())
                .putExtra("target", target).putExtra("page", page).withPluginPagePreferences(context)
    }
}
