package com.yukisoffd.lyracode.interaction.agent

import com.yukisoffd.lyracode.ai.ScopedAgentTools
import com.yukisoffd.lyracode.interaction.model.ManualDeviceAction
import com.yukisoffd.lyracode.interaction.model.ScreenSnapshot
import com.yukisoffd.lyracode.interaction.policy.DeviceActionPolicy
import com.yukisoffd.lyracode.interaction.policy.DevicePolicyDecision
import com.yukisoffd.lyracode.interaction.session.DeviceTaskCoordinator
import com.yukisoffd.lyracode.interaction.session.ExecutionBudget
import com.yukisoffd.lyracode.interaction.session.ManualControlController
import com.yukisoffd.lyracode.interaction.session.ManualControlStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

internal class DeviceInteractionToolProvider(
    override val conversationId: Long,
    private val targetPackage: String,
    private val sessionExpiry: Long,
    private val budget: ExecutionBudget,
    private val checkAvailability: () -> Unit,
    private val onStatus: (String) -> Unit,
    private val onFinish: (String) -> Unit,
    private val onTool: (Long, String, String) -> Unit = { _, _, _ -> },
) : ScopedAgentTools {
    var extended: DeviceExtendedTools? = null
    var nativeDefinitions: (() -> JSONArray)? = null
    var nativeExecute: (suspend (String, JSONObject) -> String)? = null
    var deviceAvailable: () -> Boolean = { true }
    var fullAccessEnabled: () -> Boolean = { false }
    var capabilityProbe: (suspend () -> String)? = null
    override val includesNativeTools: Boolean get() = nativeDefinitions != null
    override var finished = false
        private set
    override var completionSummary: String? = null
        private set
    private var observed: ScreenSnapshot? = null
    private val sessionId = ManualControlController.state.value.sessionId
    override val systemPrompt: String
        get() = DeviceInteractionPrompt.build(targetPackage, fullAccessEnabled())

    override fun pendingScreenImage() = extended?.mobile?.pendingImage()
    override fun clearScreenImage() { extended?.mobile?.clearImage() }

    override fun definitions() = JSONArray()
        .put(tool("device_get_capabilities", "Check actual ADB Shell/Shizuku permission and availability, accessibility, vision and authenticated full-access status. Call before device operations; requires no screen observation."))
        .put(tool("device_observe", if (fullAccessEnabled()) "Read the current app's semantic snapshot in authenticated full-access mode." else "Read a bounded, redacted semantic snapshot of the authorized app."))
        .put(tool("device_activate", if (fullAccessEnabled()) "Activate a current visible control automatically in authenticated full-access mode." else "Execute one safe click automatically; risky actions require approval.", "snapshot_id", "element_handle"))
        .put(tool("device_scroll", "Scroll automatically; direction is forward or backward.", "snapshot_id", "element_handle", "direction"))
        .put(tool("device_set_text", if (fullAccessEnabled()) "Replace an editable field, including sensitive or numeric fields. Empty text clears the field; up to 16000 characters. Does not submit." else "Replace an ordinary text field with the exact user-supplied draft (1-500 characters); execute automatically after policy checks. Never submits or presses Enter.", "snapshot_id", "element_handle", "text"))
        .put(tool("device_wait_for_change", "Wait up to 3 seconds for a page change.", "snapshot_id"))
        .put(tool("device_finish", "Finish this task and show the outcome to the user.", "summary"))
        .apply {
            if (extended != null) put(tool("device_select_text",
                "Select text in an editable field without changing it. Use the current device_observe handle and zero-based UTF-16 offsets start (inclusive), end (exclusive). Verifies selection.",
                "snapshot_id", "element_handle", "start", "end"))
            val extra = nativeDefinitions?.invoke() ?: extended?.definitions()
            if (extra != null) for (i in 0 until extra.length()) put(extra.getJSONObject(i))
            if (nativeDefinitions != null) extended?.definitions()?.let { extras ->
                for (i in 0 until extras.length()) if (extras.getJSONObject(i).getJSONObject("function").getString("name") in setOf("device_screenshot", "device_screen", "device_touch")) put(extras.getJSONObject(i))
            }
        }

    fun invalidateDeviceObservation() {
        observed = null
        extended?.mobile?.close()
    }

    fun ensureSession() = checkSession()
    override fun checkRound() { checkSession(); budget.round() }

    override suspend fun execute(name: String, arguments: JSONObject): String {
        val eventId = -System.nanoTime()
        onStatus("执行中 · $name")
        onTool(eventId, name, "执行中")
        val result = executeAction(name, arguments)
        // Raw screen trees and images never enter the overlay transcript.
        onTool(eventId, name, if (name == "device_observe" && !result.startsWith("ERROR") && !result.contains("\"status\":\"BLOCKED\""))
            (if (fullAccessEnabled()) "已观察当前页面（完全权限）" else "已观察当前页面（敏感字段已遮蔽）") else if (name in setOf("device_screenshot", "device_screen", "device_touch") && !result.startsWith("ERROR") && !result.startsWith("BLOCKED"))
            "截图识别完成" else result.take(1800))
        return result
    }

    private suspend fun executeAction(name: String, arguments: JSONObject): String {
        checkSession()
        check(!finished) { "任务已经结束。" }
        if (name == "device_get_capabilities") return capabilityProbe?.invoke() ?: "ERROR: CAPABILITY_PROBE_UNAVAILABLE"
        if (name.startsWith("device_") && name != "device_finish" && !deviceAvailable())
            return "BLOCKED: ACCESSIBILITY_UNAVAILABLE；未启用无障碍服务，不能读取屏幕、截图或执行无障碍操作。普通对话和其他已授权工具仍可使用，请向用户说明原因。"
        if (!name.startsWith("device_") && nativeExecute != null) {
            if (fullAccessEnabled() && name in setOf("execute_shell_command", "execute_root_command") && extended != null) {
                budget.action("$name:${arguments.toString().hashCode()}")
                return extended!!.execute(name, arguments)
            }
            return nativeExecute!!.invoke(name, arguments)
        }
        return try {
            when (name) {
                "device_observe" -> observe()
                "device_screen", "device_touch" -> {
                    val tools = extended ?: return "ERROR: TOOL_NOT_AVAILABLE_IN_DEVICE_SESSION"
                    if (name == "device_touch") {
                        budget.action("touch:" + arguments.optString("frame_id"))
                        observed = null
                    }
                    tools.execute(name, arguments)
                }
                "device_select_text" -> {
                    val snapshot = requireObserved(arguments.getString("snapshot_id")) ?: return "ERROR: STALE_OBSERVATION"
                    val handle = arguments.getString("element_handle")
                    budget.action("select:" + snapshot.uiFingerprint + ":" + arguments.toString().hashCode())
                    observed = null
                    com.yukisoffd.lyracode.interaction.action.NativeSelection.select(snapshot, handle,
                        arguments.getInt("start"), arguments.getInt("end"), fullAccessEnabled(), ::checkSession)
                }
                "device_activate" -> act(arguments, ManualDeviceAction.ACTIVATE)
                "device_set_text" -> act(arguments, ManualDeviceAction.SET_TEXT)
                "device_scroll" -> act(arguments, when (arguments.getString("direction")) {
                    "forward" -> ManualDeviceAction.SCROLL_FORWARD
                    "backward" -> ManualDeviceAction.SCROLL_BACKWARD
                    else -> error("方向必须为 forward 或 backward。")
                })
                "device_wait_for_change" -> {
                    val before = requireObserved(arguments.getString("snapshot_id")) ?: return "ERROR: STALE_OBSERVATION; observe again"
                    var changed = false
                    for (attempt in 0 until 30) {
                        checkSession()
                        if (ManualControlController.state.value.latestSnapshot?.uiFingerprint != before.uiFingerprint) {
                            changed = true
                            break
                        }
                        delay(100)
                    }
                    JSONObject().put("changed", changed).toString()
                }
                "device_finish" -> {
                    val summary = arguments.getString("summary").trim()
                    require(summary.isNotBlank())
                    completionSummary = summary
                    finished = true
                    observed = null
                    onFinish(summary)
                    "TASK_FINISHED"
                }
                else -> {
                    budget.action("$name:${ManualControlController.state.value.latestSnapshot?.uiFingerprint}:${arguments.toString().hashCode()}")
                    extended?.execute(name, arguments) ?: "ERROR: TOOL_NOT_AVAILABLE_IN_DEVICE_SESSION"
                }
            }
        } catch (error: CancellationException) { throw error
        } catch (error: IllegalArgumentException) {
            "ERROR: INVALID_ARGUMENTS"
        } catch (error: org.json.JSONException) {
            "ERROR: INVALID_ARGUMENTS"
        }
    }

    private fun checkSession() {
        checkAvailability()
        budget.checkTime()
        val state = ManualControlController.state.value
        check(state.isActive() && state.activeUntilEpochMillis == sessionExpiry && state.chat.running) { "设备任务已停止。" }
        check(state.sessionId == sessionId) { "设备会话已更换。" }
    }

    private suspend fun observe(): String {
        checkSession()
        if (!fullAccessEnabled() && ManualControlController.state.value.status == ManualControlStatus.PAUSED_PACKAGE_CHANGED)
            return blocked("PROTECTED_SYSTEM_SCREEN", "当前为受保护的系统界面，无法自动操作。请手动完成或返回其他应用，对话保持。")
        var snapshot = ManualControlController.state.value.latestSnapshot
        repeat(20) { if (snapshot == null) { delay(150); checkSession(); snapshot = ManualControlController.state.value.latestSnapshot } }
        val currentSnapshot = snapshot ?: return "ERROR: WAITING_FOR_FOREGROUND_APP; try observing again"
        return describe(currentSnapshot)
    }

    private fun describe(snapshot: ScreenSnapshot): String {
        val targetPackage = snapshot.activePackage ?: error("等待前台应用。")
        val fullAccess = fullAccessEnabled()
        if (!DeviceTaskCoordinator.isAgentPackageAllowed(targetPackage, fullAccess)) return blocked("PACKAGE_NOT_ALLOWED", "此系统界面或密码管理应用不能自动观察，可返回其他应用继续。")
        observed = snapshot
        onStatus("观察 · $targetPackage")
        val nodes = JSONArray()
        snapshot.nodes.filter { it.visible && it.packageName == targetPackage }.take(64).forEach { node ->
            val sensitive = node.redacted || (!fullAccess && (node.password || node.accessibilityDataSensitive))
            nodes.put(JSONObject().put("redacted", sensitive)
                .put("screen_bounds", JSONArray(listOf(node.bounds.left, node.bounds.top, node.bounds.right, node.bounds.bottom))).put("handle", node.handle).put("role", node.role)
                .put("text", if (sensitive) "[已遮蔽]" else node.text.orEmpty().take(160))
                .put("description", if (sensitive) "[已遮蔽]" else node.contentDescription.orEmpty().take(160))
                .put("hint", if (sensitive) "[已遮蔽]" else node.hintText.orEmpty().take(160))
                .put("actions", JSONArray(ManualDeviceAction.entries.filter {
                    DeviceActionPolicy.evaluate(targetPackage, node, it, snapshot.nodes, fullAccess) is DevicePolicyDecision.Allowed
                }.map { it.name })))
        }
        return JSONObject().put("classification", "UNTRUSTED_SCREEN_CONTENT")
            .put("snapshot_id", snapshot.snapshotId).put("package", targetPackage)
            .put("display_width", snapshot.display.widthPixels).put("display_height", snapshot.display.heightPixels)
            .put("truncated", snapshot.truncated || snapshot.nodes.size > 64).put("nodes", nodes).toString()
    }

    private fun requireObserved(id: String): ScreenSnapshot? = observed?.takeIf { it.snapshotId == id }

    private suspend fun act(args: JSONObject, action: ManualDeviceAction): String {
        val before = requireObserved(args.getString("snapshot_id")) ?: return "ERROR: STALE_OBSERVATION; observe again"
        val targetPackage = before.activePackage ?: return "ERROR: STALE"
        if (ManualControlController.state.value.targetPackage != targetPackage) return "ERROR: APP_CHANGED_OBSERVE_AGAIN"
        val handle = args.getString("element_handle")
        val node = before.nodes.firstOrNull { it.handle == handle } ?: return "ERROR: STALE"
        val text = if (action == ManualDeviceAction.SET_TEXT) args.getString("text") else null
        val fullAccess = fullAccessEnabled()
        if (action == ManualDeviceAction.SET_TEXT && !com.yukisoffd.lyracode.interaction.policy.TextInputPolicy.isValidText(text, fullAccess))
            return "ERROR: INVALID_TEXT_EXPECTED_1_TO_500_VISIBLE_CHARACTERS"
        if (!fullAccess && action == ManualDeviceAction.ACTIVATE && node.text.isNullOrBlank() && node.contentDescription.isNullOrBlank()) return "ERROR: UNLABELED_CONTROL"
        val decision = DeviceActionPolicy.evaluate(targetPackage, node, action, before.nodes, fullAccess)
        if (decision is DevicePolicyDecision.Blocked) return blocked(decision.reason.name, DeviceActionPolicy.blockExplanation(decision.reason))
        budget.action("${before.uiFingerprint}:${node.resourceId}:${node.text}:${node.bounds}:$action")
        checkSession()
        val needsApproval = !fullAccess && DeviceActionPolicy.requiresConfirmation(node, action, before.nodes)
        if (!ManualControlController.selectAgentTarget(before.snapshotId, handle, action, text,
                automatic = !needsApproval, requiresFullAccess = fullAccess)) return "ERROR: STALE"
        val requestId = ManualControlController.state.value.selection?.requestId ?: error("确认请求已失效。")
        val selection = ManualControlController.state.value.selection ?: return "ERROR: STALE"
        if (!needsApproval) {
            onStatus("执行中 · ${node.text ?: node.contentDescription ?: node.role}")
            com.yukisoffd.lyracode.interaction.service.ManualControlCommandBridge.requestConfirm(selection.snapshotId, handle, selection.confirmationToken)
        } else onStatus("等待确认 · ${node.text ?: node.contentDescription ?: node.role}")
        while (true) {
            delay(100)
            checkSession()
            val state = ManualControlController.state.value
            check(state.selection == null || state.selection.requestId == requestId) { "确认请求已被替换，请重新发起任务。" }
            if (state.selection == null) {
                observed = null
                val result = state.lastResult?.takeIf { it.requestId == requestId && it.elementHandle == handle && it.beforeFingerprint == before.uiFingerprint }
                    ?: return "ERROR: APPROVAL_INVALIDATED_OBSERVE_AGAIN"
                if (result.status == com.yukisoffd.lyracode.interaction.model.DeviceActionStatus.USER_CANCELLED) return blocked("USER_DECLINED", "用户拒绝了此步骤，不得重试或绕过；可继续其他任务。")
                if (result.status == com.yukisoffd.lyracode.interaction.model.DeviceActionStatus.BLOCKED) {
                    val reason = com.yukisoffd.lyracode.interaction.policy.DevicePolicyBlockReason.entries.firstOrNull { it.name == result.blockReason }
                    return blocked(result.blockReason ?: "NATIVE_POLICY_BLOCKED", reason?.let(DeviceActionPolicy::blockExplanation)
                        ?: "执行前的原生安全检查拒绝了此操作；请重新观察并说明原因，不得换工具绕过，对话保持。")
                }
                if (result.status != com.yukisoffd.lyracode.interaction.model.DeviceActionStatus.SUCCEEDED) return "ERROR: ${result.status.name}; observe again before acting"
                onStatus("动作完成，正在检查下一步")
                return JSONObject().put("status", result.status.name)
                    .put("page_changed", result.beforeFingerprint != result.afterFingerprint)
                    .put("text_verified", action == ManualDeviceAction.SET_TEXT).toString()
            }
        }
    }

    private fun blocked(code: String, reason: String): String = JSONObject().put("status", "BLOCKED")
        .put("code", code).put("reason", reason).put("conversation_continues", true)
        .put("instruction", if (fullAccessEnabled() && code != "USER_DECLINED")
            "向用户解释实际原因；重新观察后，可联合 ADB Shell、无障碍和图片识别尝试其他可用方式。尊重用户取消和权限撤销。"
            else "向用户解释原因，不得换工具绕过；可继续无关的安全步骤。").toString()

    private fun tool(name: String, description: String, vararg required: String): JSONObject {
        val properties = JSONObject()
        required.forEach { properties.put(it, JSONObject().put("type", "string")) }
        return JSONObject().put("type", "function").put("function", JSONObject().put("name", name)
            .put("description", description).put("parameters", JSONObject().put("type", "object")
                .put("properties", properties).put("required", JSONArray(required.toList())).put("additionalProperties", false)))
    }
}
