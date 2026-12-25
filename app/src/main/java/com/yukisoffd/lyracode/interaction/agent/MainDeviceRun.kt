package com.yukisoffd.lyracode.interaction.agent

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import com.yukisoffd.lyracode.R
import com.yukisoffd.lyracode.ai.OpenAiAgent
import com.yukisoffd.lyracode.ai.ToolApprovalDecision
import com.yukisoffd.lyracode.ai.ToolApprovalRequest
import com.yukisoffd.lyracode.data.ApiProfile
import com.yukisoffd.lyracode.data.AppSettings
import com.yukisoffd.lyracode.interaction.DeviceFullAccess
import com.yukisoffd.lyracode.interaction.overlay.MainDeviceOverlay
import com.yukisoffd.lyracode.interaction.perception.DeviceScreenshotSource
import com.yukisoffd.lyracode.interaction.service.AccessibilityConnection
import com.yukisoffd.lyracode.interaction.session.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** A grant applies to one session. Only a refusal or timeout blocks another prompt this turn. */
internal class MainDeviceGate(private val timeout: Long = 60_000L) {
    var blocked = false
        private set

    suspend fun ask(request: ToolApprovalRequest, approval: suspend (ToolApprovalRequest) -> ToolApprovalDecision): Boolean {
        if (blocked) return false
        blocked = true
        val granted = withTimeoutOrNull(timeout) { approval(request).approved } == true
        blocked = !granted
        return granted
    }
}

internal class MainDeviceRun(
    private val app: Context, private val settings: AppSettings, private val agent: OpenAiAgent,
    private val id: Long, private val profile: ApiProfile,
    private val approval: suspend (ToolApprovalRequest) -> ToolApprovalDecision,
) {
    // A model may batch calls. Only one may bind, consume a frame, inject or release at once.
    private val operations = Mutex()
    private val gate = MainDeviceGate()
    private var owner: String? = null
    private var overlay: MainDeviceOverlay? = null
    private var service: AccessibilityService? = null
    private var initialFull = false
    private var provider: DeviceInteractionToolProvider? = null
    private val budget = ExecutionBudget(SystemClock::elapsedRealtime)
    val active get() = provider != null
    val prompt get() = if (!active) "" else DeviceInteractionPrompt.build("the current foreground application", initialFull, mainChat = true) +
        "\nThis is MAIN chat. The current grant covers consecutive observations, navigation and routine actions across model rounds. Do not restart after each step. Use device_navigate for Home, Back, Recents or launching an app. " +
        "device_finish releases control immediately and you can continue the conversation. Do not interact with your own approval UI."

    private fun tool(name: String, description: String, key: String): JSONObject {
        val parameters = JSONObject().put("type", "object").put("required", JSONArray(listOf(key)))
            .put("properties", JSONObject().put(key, JSONObject().put("type", "string"))).put("additionalProperties", false)
        return JSONObject().put("type", "function").put("function", JSONObject().put("name", name)
            .put("description", description).put("parameters", parameters))
    }

    fun appendTo(tools: JSONArray): JSONArray {
        if (!settings.deviceInteractionExperimentalEnabled || "device_start" in settings.disabledTools()) return tools
        val live = provider?.takeIf { sessionFailure() == null }
        if (live == null) {
            if (!gate.blocked) tools.put(tool("device_start",
                "Request explicit user approval to operate Android apps with screen observation, touch and gestures. " +
                    "Only for requested phone tasks. Explain the purpose and target app in reason. Do not retry a denial or use shell to bypass it.", "reason"))
        } else {
            val definitions = live.definitions()
            for (i in 0 until definitions.length()) {
                val entry = definitions.getJSONObject(i)
                val name = entry.getJSONObject("function").getString("name")
                if (name.startsWith("device_") && name !in settings.disabledTools()) tools.put(entry)
            }
            tools.put(tool("device_navigate", "Use target home, back, recents, or an installed app package name.", "target"))
        }
        return tools
    }

    private fun sessionFailure(): String? {
        val state = ManualControlController.state.value
        return when {
            !settings.deviceInteractionExperimentalEnabled -> "DEVICE_DISABLED"
            "device_start" in settings.disabledTools() -> "TOOL_DISABLED"
            owner == null || state.mainDeviceOwner != owner -> "SESSION_RELEASED"
            !state.isActive() || !state.chat.running -> "SESSION_STOPPED"
            initialFull != DeviceFullAccess.isEnabled(app) -> "ACCESS_MODE_CHANGED"
            !initialFull && !app.getSystemService(PowerManager::class.java).isInteractive -> "SCREEN_OFF"
            !initialFull && app.getSystemService(KeyguardManager::class.java).isKeyguardLocked -> "SCREEN_LOCKED"
            else -> null
        }
    }

    private fun revocation(): String? = sessionFailure() ?: when {
        DeviceScreenshotSource.service == null -> if (AccessibilityConnection.isEnabledInSystem(app))
            "ACCESSIBILITY_ENABLED_BUT_DISCONNECTED" else "ACCESSIBILITY_DISABLED"
        service !== DeviceScreenshotSource.service -> "ACCESSIBILITY_REBOUND"
        else -> null
    }

    private fun usable() = revocation() == null

    private suspend fun revoked(reason: String): String {
        release()
        return "BLOCKED: DEVICE_CONTROL_REVOKED ($reason). Verify prior actions. Use device_start for fresh approval."
    }

    fun pendingImage() = try {
        provider?.takeIf { usable() }?.pendingScreenImage()
    } catch (e: CancellationException) { throw e } catch (_: IllegalStateException) {
        // Stop or a mode change may race with the second permission check during request assembly.
        null
    }
    fun clearImage() { provider?.clearScreenImage() }

    suspend fun execute(name: String, args: JSONObject): String = operations.withLock {
        executeLocked(name, args)
    }

    private suspend fun executeLocked(name: String, args: JSONObject): String {
        if (name == "device_finish") {
            release()
            return "DEVICE_CONTROL_FINISHED"
        }
        val live = provider
        if (live == null) return if (name == "device_start") start(args.optString("reason").trim().take(1000))
            else "BLOCKED: DEVICE_APPROVAL_REQUIRED"
        sessionFailure()?.let { return revoked(it) }
        // Android can replace a bound service without changing the user's grant. Invalidate
        // all cached coordinates/handles and never replay an in-flight gesture on a new binder.
        if (service !== DeviceScreenshotSource.service) {
            live.invalidateDeviceObservation()
            val connected = DeviceScreenshotSource.service
            if (!AccessibilityConnection.isEnabledInSystem(app)) return revoked("ACCESSIBILITY_DISABLED")
            if (connected == null) return "BLOCKED: ACCESSIBILITY_ENABLED_BUT_DISCONNECTED. Session paused. Wait for reconnection."
            service = connected
        }
        revocation()?.let { return revoked(it) }
        if (name == "device_start") return "DEVICE_CONTROL_ALREADY_ACTIVE"
        return try {
            currentCoroutineContext().ensureActive()
            if (name == "device_navigate") return navigate(args.getString("target"))
            val result = withTimeoutOrNull(120_000) { live.execute(name, args) }
            if (result == null) {
                live.invalidateDeviceObservation()
                "BLOCKED: DEVICE_STEP_TIMED_OUT; verify before retrying"
            } else result
        } catch (e: CancellationException) { throw e } catch (_: Exception) {
            live.invalidateDeviceObservation()
            val reason = revocation()
            if (reason == "ACCESSIBILITY_ENABLED_BUT_DISCONNECTED" || reason == "ACCESSIBILITY_REBOUND")
                return "BLOCKED: $reason. Observe again before acting."
            if (reason != null) return revoked(reason)
            "ERROR: DEVICE_STEP_FAILED; verify any outstanding operation before retrying"
        }
    }

    private suspend fun start(reason: String): String {
        if (reason.isBlank() || !settings.deviceInteractionExperimentalEnabled || "device_start" in settings.disabledTools())
            return "BLOCKED: DEVICE_DISABLED_OR_MISSING_REASON"
        val connected = DeviceScreenshotSource.service ?: return if (AccessibilityConnection.isEnabledInSystem(app))
            "ERROR: ACCESSIBILITY_ENABLED_BUT_DISCONNECTED" else "ERROR: ACCESSIBILITY_DISABLED"
        val mode = DeviceFullAccess.isEnabled(app)
        val token = UUID.randomUUID().toString()
        // Freeze the image recipients before asking. Later settings changes cannot add a recipient.
        val tools = DeviceExtendedTools(app, settings, agent, id, profile, token) {
            check(owner == token)
            checkNotNull(provider).ensureSession()
        }
        val request = ToolApprovalRequest(id, "device_start", tools.mobile.recipients + "\n" + reason,
            app.getString(R.string.main_device_title), app.getString(R.string.main_device_risk))
        if (!gate.ask(request, approval)) return "BLOCKED: DEVICE_DENIED_OR_TIMED_OUT; no retry this turn"
        currentCoroutineContext().ensureActive()
        if (!DeviceTaskCoordinator.claimMain(token)) return "BLOCKED: DEVICE_BUSY"
        owner = token
        initialFull = mode
        service = connected
        try {
            check(usable())
            withContext(Dispatchers.Main.immediate) {
                overlay = MainDeviceOverlay(app, token).also { it.show() }
            }
            val live = DeviceInteractionToolProvider(id, "foreground", ManualControlController.state.value.activeUntilEpochMillis,
                budget, checkAvailability = { check(usable()) }, onStatus = {}, onFinish = {})
            live.nativeDefinitions = { JSONArray() }
            live.deviceAvailable = ::usable
            live.fullAccessEnabled = { initialFull && usable() }
            live.extended = tools
            live.capabilityProbe = { tools.capabilities() }
            provider = live
            return "DEVICE_CONTROL_ACTIVE; check device_get_capabilities, then navigate or observe. Call device_finish when done."
        } catch (e: CancellationException) { release(); throw e } catch (_: Exception) {
            release()
            return "BLOCKED: DEVICE_CONTROL_UNAVAILABLE"
        }
    }

    private fun navigate(target: String): String {
        budget.action("navigate:" + target + ":" + ManualControlController.state.value.latestSnapshot?.uiFingerprint)
        val connected = requireNotNull(service)
        check(usable())
        val accepted = when (target) {
            "home" -> connected.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            "back" -> connected.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            "recents" -> connected.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            else -> {
                if (target == app.packageName || !DeviceTaskCoordinator.isAgentPackageAllowed(target, initialFull))
                    return "BLOCKED: PACKAGE_NOT_ALLOWED"
                val launch = app.packageManager.getLaunchIntentForPackage(target) ?: return "ERROR: APP_NOT_FOUND"
                connected.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }
        }
        if (accepted) ManualControlController.invalidateObservation()
        return if (accepted) "NAVIGATION_REQUESTED; observe to verify foreground" else "ERROR: NAVIGATION_REJECTED"
    }

    suspend fun close() = withContext(NonCancellable) { operations.withLock { release() } }

    private suspend fun release() {
        val token = owner ?: return
        owner = null
        provider?.extended?.mobile?.close()
        provider = null
        service = null
        ManualControlController.releaseMain(token)
        withContext(NonCancellable + Dispatchers.Main.immediate) { overlay?.close() }
        overlay = null
    }
}
