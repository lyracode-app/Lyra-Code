package com.yukisoffd.lyracode.plugins

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.combo.core.model.AuthorizationRequest
import com.combo.core.security.auth.IAuthorizationHandler
import com.yukisoffd.lyracode.LyraCodeTheme
import com.yukisoffd.lyracode.R
import com.yukisoffd.lyracode.data.AppSettings
import com.yukisoffd.lyracode.resolveDarkMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal class PluginAuthorization(private val app: Application) : IAuthorizationHandler {
    override suspend fun onAuthorizationRequest(request: AuthorizationRequest): Boolean = withContext(Dispatchers.Main.immediate) {
        val token = UUID.randomUUID().toString()
        val response = CompletableDeferred<Boolean>()
        requests[token] = Pending(request, response)
        try {
            try {
                app.startActivity(Intent(app, PluginAuthorizationActivity::class.java)
                    .putExtra("token", token).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: RuntimeException) {
                Log.w("LyraPlugins", "Unable to show plugin authorization", e)
                return@withContext false
            }
            withTimeoutOrNull(120_000) { response.await() } ?: false
        } finally {
            requests.remove(token)
        }
    }

    internal data class Pending(val request: AuthorizationRequest, val response: CompletableDeferred<Boolean>)

    companion object {
        private val requests = ConcurrentHashMap<String, Pending>()
        fun pending(token: String?): Pending? = token?.let(requests::get)
    }
}

class PluginAuthorizationActivity : LocalizedPluginActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pending = PluginAuthorization.pending(intent.getStringExtra("token")) ?: run {
            finish()
            return
        }
        val request = pending.request
        val install = request.type == AuthorizationRequest.RequestType.INSTALL_PERMISSION
        val details = request.details
        val name = details[AuthorizationRequest.KEY_PLUGIN_NAME] ?: request.callingPluginId
        val settings = AppSettings(this)
        fun finishWith(allowed: Boolean) {
            pending.response.complete(allowed)
            finish()
        }
        setContent {
            BackHandler { finishWith(false) }
            val dark = settings.resolveDarkMode(settings.themeMode, isSystemInDarkTheme())
            LyraCodeTheme(dark, settings.dynamicColorEnabled, settings.effectiveFontScale(LocalDensity.current.fontScale), settings, 0, 0) {
                AlertDialog(
                    onDismissRequest = { finishWith(false) },
                    title = { Text(stringResource(if (install) R.string.plugins_auth_install else R.string.plugins_auth_operation)) },
                    text = {
                        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (install) {
                                Text(stringResource(R.string.plugins_auth_package, name, details[AuthorizationRequest.KEY_PLUGIN_VERSION_NAME].orEmpty()))
                                if (name != request.callingPluginId) Text(request.callingPluginId)
                                details[AuthorizationRequest.KEY_PLUGIN_DESCRIPTION]?.takeIf { it.isNotBlank() }?.let { Text(it) }
                                Text(stringResource(R.string.plugins_auth_fingerprint, details[AuthorizationRequest.KEY_SIGNATURE_HASH].orEmpty()))
                                Text(stringResource(R.string.plugins_trust))
                            } else {
                                Text(stringResource(R.string.plugins_auth_details, request.callingPluginId, details[AuthorizationRequest.KEY_API_METHOD_NAME].orEmpty()))
                                val target = details[AuthorizationRequest.KEY_TARGET_PLUGIN_ID]
                                    ?.takeUnless { it == "宿主" } ?: stringResource(R.string.plugins_auth_host)
                                Text(stringResource(R.string.plugins_auth_scope, target, details[AuthorizationRequest.KEY_PERMISSION_LEVEL].orEmpty()))
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { finishWith(true) }) { Text(stringResource(R.string.plugins_auth_allow)) } },
                    dismissButton = { TextButton(onClick = { finishWith(false) }) { Text(stringResource(R.string.action_cancel)) } },
                )
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) PluginAuthorization.pending(intent.getStringExtra("token"))?.response?.complete(false)
        super.onDestroy()
    }
}
