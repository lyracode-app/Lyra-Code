package com.yukisoffd.lyracode.interaction.ui

import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.CancellationSignal
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yukisoffd.lyracode.KimiCardBox
import com.yukisoffd.lyracode.KimiDivider
import com.yukisoffd.lyracode.KimiMuted
import com.yukisoffd.lyracode.R
import com.yukisoffd.lyracode.data.AppSettings
import com.yukisoffd.lyracode.interaction.DeviceInteractionAvailability
import com.yukisoffd.lyracode.interaction.DeviceFullAccess
import com.yukisoffd.lyracode.interaction.overlay.OverlayPermission
import com.yukisoffd.lyracode.interaction.pet.DevicePetStore
import com.yukisoffd.lyracode.interaction.service.AccessibilityConnection
import com.yukisoffd.lyracode.interaction.session.ManualControlController
import com.yukisoffd.lyracode.interaction.session.DeviceTaskCoordinator

@Composable
internal fun DeviceInteractionSettings(
    settings: AppSettings,
    onOpenManualControl: () -> Unit,
) {
    val context = LocalContext.current
    val supported = remember { DeviceInteractionAvailability.isSupported() }
    var experimentEnabled by remember {
        mutableStateOf(supported && settings.deviceInteractionExperimentalEnabled)
    }
    var permissionRevision by remember { mutableIntStateOf(0) }
    var authentication by remember { mutableStateOf<CancellationSignal?>(null) }
    var authenticating by remember { mutableStateOf(false) }
    var authenticationError by remember { mutableStateOf<String?>(null) }
    val connected by AccessibilityConnection.connected.collectAsState()

    ObserveAccessibilitySetting(context) { permissionRevision++ }
    ObservePermissionResume { permissionRevision++ }
    DisposableEffect(context) {
        onDispose { authentication?.cancel() }
    }

    var directImages by remember(permissionRevision) {
        mutableStateOf(DevicePetStore.options(context).optBoolean("current_model_vision", false))
    }
    val deviceSecure = remember(permissionRevision) { DeviceFullAccess.isDeviceSecure(context) }
    val fullAccessEnabled = remember(permissionRevision, experimentEnabled) { DeviceFullAccess.isEnabled(context) }

    val serviceEnabled = remember(permissionRevision, connected) {
        AccessibilityConnection.isEnabledInSystem(context)
    }
    val overlayGranted = remember(permissionRevision) { OverlayPermission.isGranted(context) }
    val statusText = when {
        !supported -> context.getString(R.string.device_interaction_status_unsupported)
        !experimentEnabled -> context.getString(R.string.device_interaction_status_experiment_off)
        connected && serviceEnabled -> context.getString(R.string.device_interaction_status_connected)
        serviceEnabled -> context.getString(R.string.device_interaction_status_enabled_not_connected)
        else -> context.getString(R.string.device_interaction_status_service_off)
    }

    KimiCardBox {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.AccessibilityNew,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    context.getString(R.string.device_interaction_experiment_title),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    if (supported) {
                        context.getString(R.string.device_interaction_experiment_desc)
                    } else {
                        context.getString(
                            R.string.device_interaction_android_version_requirement,
                            DeviceInteractionAvailability.MIN_SUPPORTED_SDK,
                        )
                    },
                    color = KimiMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(
                checked = experimentEnabled,
                enabled = supported,
                onCheckedChange = { enabled ->
                    experimentEnabled = enabled
                    settings.deviceInteractionExperimentalEnabled = enabled
                    if (!enabled) {
                        authentication?.cancel()
                        authenticating = false
                        DeviceFullAccess.disable(context)
                        DeviceTaskCoordinator.pause()
                        ManualControlController.clearDeviceState()
                    }
                },
            )
        }
        KimiDivider()
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(context.getString(R.string.pet_vision_supported), style = MaterialTheme.typography.titleSmall)
                Text(context.getString(R.string.mobile_computer_hint), color = KimiMuted, style = MaterialTheme.typography.bodySmall)
            }
            Switch(
                checked = directImages,
                enabled = supported && experimentEnabled,
                onCheckedChange = { enabled ->
                    DevicePetStore.saveOptions(context, DevicePetStore.options(context).put("current_model_vision", enabled))
                    directImages = enabled
                },
            )
        }
        KimiDivider()
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    context.getString(R.string.device_interaction_accessibility_title),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(statusText, color = KimiMuted, style = MaterialTheme.typography.bodySmall)
            }
        }
        OutlinedButton(
            onClick = { openAccessibilitySettings(context) },
            modifier = Modifier.fillMaxWidth(),
            enabled = supported && experimentEnabled,
        ) {
            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(context.getString(R.string.device_interaction_open_accessibility_settings))
        }
        OutlinedButton(
            onClick = { openAppDetails(context) },
            modifier = Modifier.fillMaxWidth(),
            enabled = supported && experimentEnabled,
        ) {
            Text(context.getString(R.string.device_interaction_open_app_details))
        }
        Text(
            context.getString(R.string.device_interaction_restricted_settings_notice),
            color = KimiMuted,
            style = MaterialTheme.typography.bodySmall,
        )
        KimiDivider()
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Layers, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    context.getString(R.string.device_interaction_overlay_title),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    context.getString(
                        if (overlayGranted) {
                            R.string.device_interaction_overlay_granted
                        } else {
                            R.string.device_interaction_overlay_required
                        },
                    ),
                    color = KimiMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        OutlinedButton(
            onClick = { OverlayPermission.openSettings(context) },
            modifier = Modifier.fillMaxWidth(),
            enabled = supported && experimentEnabled,
        ) {
            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(context.getString(R.string.device_interaction_open_overlay_settings))
        }
    }

    KimiCardBox {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(context.getString(R.string.device_full_access_title), style = MaterialTheme.typography.titleSmall)
                Text(
                    context.getString(if (fullAccessEnabled) R.string.device_full_access_enabled else R.string.device_full_access_desc),
                    color = KimiMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(
                checked = fullAccessEnabled,
                modifier = Modifier.semantics { contentDescription = context.getString(R.string.device_full_access_title) },
                enabled = supported && experimentEnabled && deviceSecure && !authenticating,
                onCheckedChange = { enabled ->
                    authenticationError = null
                    if (!enabled) {
                        authentication?.cancel()
                        DeviceFullAccess.disable(context)
                        DeviceTaskCoordinator.pause()
                        ManualControlController.clearDeviceState()
                        permissionRevision++
                    } else {
                        authenticating = true
                        authentication = DeviceFullAccess.authenticate(context) { granted, error ->
                            authenticating = false
                            authenticationError = error
                            if (granted) {
                                DeviceTaskCoordinator.pause()
                                ManualControlController.clearDeviceState()
                            }
                            permissionRevision++
                        }
                    }
                },
            )
        }
        if (!deviceSecure) Text(
            context.getString(R.string.device_full_access_requires_lock),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
        if (authenticating) Text(
            context.getString(R.string.device_full_access_auth_pending),
            color = KimiMuted,
            style = MaterialTheme.typography.bodySmall,
        )
        authenticationError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }

    KimiCardBox {
        Text(
            context.getString(R.string.device_interaction_scope_title),
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            context.getString(R.string.device_interaction_scope_desc),
            color = KimiMuted,
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedButton(
            onClick = onOpenManualControl,
            modifier = Modifier.fillMaxWidth(),
            enabled = supported,
        ) {
            Text(context.getString(R.string.device_interaction_open_manual_control))
        }
    }

    Text(
        context.getString(R.string.device_interaction_privacy_notice),
        color = KimiMuted,
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun ObservePermissionResume(onResume: () -> Unit) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) onResume()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

@Composable
private fun ObserveAccessibilitySetting(context: Context, onChanged: () -> Unit) {
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                onChanged()
            }
        }
        context.contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
            false,
            observer,
        )
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
}

internal fun openAccessibilitySettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }.onFailure {
        openAppDetails(context)
    }
}

private fun openAppDetails(context: Context) {
    runCatching {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                "package:${context.packageName}".toUri(),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
