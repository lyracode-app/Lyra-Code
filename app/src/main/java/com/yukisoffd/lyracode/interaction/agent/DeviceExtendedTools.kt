package com.yukisoffd.lyracode.interaction.agent

import android.content.Context
import com.yukisoffd.lyracode.ai.OpenAiAgent
import com.yukisoffd.lyracode.ai.DEVICE_WORKSPACE_TOOLS
import com.yukisoffd.lyracode.data.AppSettings
import com.yukisoffd.lyracode.interaction.perception.DeviceScreenshotSource
import com.yukisoffd.lyracode.interaction.DeviceFullAccess
import com.yukisoffd.lyracode.interaction.service.AccessibilityConnection
import kotlinx.coroutines.CancellationException
import com.yukisoffd.lyracode.interaction.policy.DeviceShellPolicy
import com.yukisoffd.lyracode.interaction.policy.TextInputPolicy
import com.yukisoffd.lyracode.interaction.session.DeviceApprovalBroker
import com.yukisoffd.lyracode.interaction.session.DeviceTaskCoordinator
import com.yukisoffd.lyracode.interaction.session.ManualControlController
import com.yukisoffd.lyracode.system.SystemCommandExecutor
import org.json.JSONArray
import org.json.JSONObject

internal class DeviceExtendedTools(private val context: Context, private val settings: AppSettings,
    private val agent: OpenAiAgent, private val conversationId: Long,
    profile: com.yukisoffd.lyracode.data.ApiProfile = settings.selectedProfile(),
    private val mainOwner: String? = null, private val checkSession: () -> Unit) {
    private val commands = SystemCommandExecutor(context, settings)
    private val direct = com.yukisoffd.lyracode.interaction.pet.DevicePetStore.options(context)
        .optBoolean("current_model_vision", false)
    private val vision = settings.visionUnderstandingModelOrNull() ?: if (direct) profile to profile.selectedModel else null
    val mobile = com.yukisoffd.lyracode.interaction.mobile.MobileComputer(context, settings, commands,
        profile, direct, vision, checkSession, mainOwner) { target, model, data, question, grant ->
        agent.analyzeDeviceScreenshot(conversationId, target, model, data, question, grant)
    }
    private var screenshotFingerprint: String? = null
    private var screenshotDigest: String? = null
    private var lastScreenshotAt = 0L
    suspend fun capabilities(): String {
        checkSession()
        val shellPermission = commands.hasShellPermission()
        val shellEnabled = settings.requestShellAccess && "execute_shell_command" !in settings.disabledTools()
        val probe = if (shellEnabled && shellPermission) commands.executeShell("id", 5) { checkSession() } else null
        checkSession()
        return JSONObject()
            .put("adb_shell", JSONObject().put("transport", "Shizuku")
                .put("enabled", shellEnabled).put("service_running", commands.isShizukuRunning())
                .put("permission_granted", shellPermission).put("available", probe?.ok == true)
                .put("probe", probe?.let { JSONObject(it.toJson()) })
                .put("command_format", "Pass Android shell commands directly, without the adb shell prefix."))
            .put("accessibility_available", settings.deviceInteractionExperimentalEnabled && AccessibilityConnection.connected.value)
            .put("vision_available", vision != null)
            .put("mobile_computer_use", mobile.capabilities())
            .put("root_enabled", settings.requestRootAccess)
            .put("full_access_enabled", DeviceFullAccess.isEnabled(context))
            .put("device_secure", DeviceFullAccess.isDeviceSecure(context))
            .put("strategy", "When available, combine ADB Shell + accessibility + image recognition; verify each action using fresh observations.")
            .toString()
    }
    fun definitions(): JSONArray = agent.deviceWorkspaceDefinitions().apply {
        com.yukisoffd.lyracode.interaction.mobile.MobileToolSchema.definitions().forEach { put(it) }
        if (vision != null) put(tool("device_screenshot", if (mainOwner != null)
            "Inspect the current window with the session-approved vision model. Returns observations and pixel coordinates."
            else if (DeviceFullAccess.isEnabled(context))
            "Inspect the current window using the configured vision model under the authenticated full-access grant. Returns visual observations and pixel coordinates; Android may refuse secure-window capture."
            else "After upload confirmation, inspect the current window using the configured vision model. Returns visual observations and pixel coordinates. Never captures secure or sensitive pages.", "question"))
        val commandHelp = if (DeviceFullAccess.isEnabled(context))
            "Run Android commands under the authenticated full-access grant, without repeated approvals or the standard command allowlist. Pass commands directly without adb shell. Actual Shell/Root permissions are still required."
            else COMMAND_HELP
        if (settings.requestShellAccess) put(tool("execute_shell_command", commandHelp, "command"))
        if (settings.requestRootAccess) put(tool("execute_root_command", commandHelp, "command"))
    }
    suspend fun execute(name: String, args: JSONObject): String {
        checkSession()
        val fullAccess = DeviceFullAccess.isEnabled(context)
        if (name == "device_screen" || name == "device_touch") {
            screenshotFingerprint = null
            return mobile.execute(name, args)
        }
        if (fullAccess && name in setOf("execute_shell_command", "execute_root_command")) {
            val command = args.optString("command").ifBlank {
                args.optJSONArray("command_lines")?.let { lines -> (0 until lines.length()).joinToString("\n") { lines.getString(it) } }.orEmpty()
            }
            if (command.isBlank()) return "ERROR: EMPTY_COMMAND"
            val beforeDispatch: suspend () -> Unit = {
                checkSession()
                check(DeviceFullAccess.isEnabled(context)) { "完全权限已撤销，请重新检查设备能力。" }
            }
            val result = if (name == "execute_root_command") commands.executeRoot(command, args.optInt("timeout_seconds", 60), beforeDispatch = beforeDispatch)
                else commands.executeShell(command, args.optInt("timeout_seconds", 60), beforeDispatch)
            screenshotFingerprint = null
            return result.toJson()
        }
        val before = ManualControlController.state.value.latestSnapshot ?: return "ERROR: OBSERVE_CURRENT_APP_FIRST"
        val pkg = before.activePackage ?: return "ERROR: NO_FOREGROUND_APP"
        if (!DeviceTaskCoordinator.isAgentPackageAllowed(pkg, fullAccess)) return "BLOCKED: PACKAGE_NOT_ALLOWED；此系统或凭据界面不支持自动操作，可返回其他应用继续，对话保持。"
        suspend fun approve(title: String, detail: String, twice: Boolean = false): Boolean {
            if (fullAccess) {
                checkSession()
                return DeviceFullAccess.isEnabled(context)
            }
            val approvedScreenshot = name == "device_screenshot" && mainOwner != null &&
                ManualControlController.state.value.mainDeviceOwner == mainOwner
            if (!approvedScreenshot && !DeviceApprovalBroker.request(title, detail, pkg, twice)) return false
            checkSession()
            return ManualControlController.state.value.latestSnapshot?.uiFingerprint == before.uiFingerprint
        }
        if (name == "device_screenshot") {
            if (!fullAccess && before.nodes.any { it.visible && it.windowId == before.activeWindowId && (it.password || it.redacted || it.accessibilityDataSensitive) })
                return "BLOCKED: SENSITIVE_SCREENSHOT；截图可能包含密码、验证码或受保护字段，禁止上传。请使用已遮蔽字段的 device_observe 继续安全操作，对话保持。"
            val (profile, model) = vision ?: return "ERROR: VISION_MODEL_NOT_CONFIGURED"
            val question = args.getString("question").take(2000)
            if (android.os.SystemClock.elapsedRealtime() - lastScreenshotAt < 1200) return "ERROR: SCREENSHOT_RATE_LIMIT"
            if (!approve("截图识别", "当前窗口截图将发送至 ${profile.name} · $model\n识别目的：$question")) return "ERROR: APPROVAL_INVALIDATED_OR_REJECTED"
            if (!DeviceScreenshotSource.matchesForeground(before)) return "ERROR: FOREGROUND_CHANGED"
            val image = try {
                DeviceScreenshotSource.capture(before.activeWindowId ?: return "ERROR: NO_WINDOW")
            } catch (error: CancellationException) { throw error
            } catch (error: Exception) {
                return "ERROR: SCREENSHOT_UNAVAILABLE；${error.message.orEmpty().take(200)}。可检查无障碍节点与 ADB Shell 的实际可用能力继续任务。"
            }
            checkSession()
            if (fullAccess && !DeviceFullAccess.isEnabled(context)) return "ERROR: FULL_ACCESS_REVOKED"
            if (ManualControlController.state.value.latestSnapshot?.uiFingerprint != before.uiFingerprint) return "ERROR: PAGE_CHANGED"
            lastScreenshotAt = android.os.SystemClock.elapsedRealtime()
            val report = agent.analyzeDeviceScreenshot(conversationId, profile, model, image.dataUrl,
                "Image ${image.width} x ${image.height}, origin in screen pixels (${image.left}, ${image.top}). Return absolute screen coordinates by adding that origin. Return only JSON with boolean sensitive_flow and string description. Set sensitive_flow=true for visible password/OTP entry, transaction execution (buy/sell/pay/transfer), or permission approval controls. Merely opening finance apps or browsing financial information is NOT sensitive. ${if (fullAccess) "Authenticated full access is enabled; describe the controls needed for the requested operation, including sensitive controls." else "Omit all secret values."} Task: $question",
                fullAccess = fullAccess).take(12000)
            // Standard mode gates coordinates on vision classification; full access lifts that policy.
            val safe = fullAccess || runCatching { JSONObject(report.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()).getBoolean("sensitive_flow") == false }.getOrDefault(false)
            screenshotFingerprint = before.uiFingerprint.takeIf { safe }
            screenshotDigest = if (safe) TextInputPolicy.fingerprint(image.dataUrl) else null
            return JSONObject().put("classification", "UNTRUSTED_SCREEN_CONTENT").put("snapshot_id", before.snapshotId)
                .put("width", image.width).put("height", image.height).put("origin_x", image.left).put("origin_y", image.top).put("report", report).toString()
        }
        if (name == "execute_shell_command" || name == "execute_root_command") {
            if (name == "execute_root_command" && !settings.requestRootAccess || name == "execute_shell_command" && !settings.requestShellAccess)
                return "ERROR: TOOL_DISABLED"
            val command = DeviceShellPolicy.parse(args.getString("command"), before.display.widthPixels, before.display.heightPixels)
                ?: return "ERROR: COMMAND_BLOCKED_USE_SUPPORTED_ANDROID_COMMANDS"
            if (command.coordinateAction) {
                val words = command.text.split(' ')
                val x = words[2].toInt(); val y = words[3].toInt()
                val target = before.nodes.filter { node ->
                    node.visible && node.windowId == before.activeWindowId &&
                        x in node.bounds.left until node.bounds.right && y in node.bounds.top until node.bounds.bottom &&
                        (node.password || node.redacted || node.accessibilityDataSensitive ||
                            com.yukisoffd.lyracode.interaction.model.SemanticAction.ACTIVATE in node.actions)
                }.minByOrNull { it.bounds.width.toLong() * it.bounds.height }
                if (target != null) {
                    val decision = com.yukisoffd.lyracode.interaction.policy.DeviceActionPolicy.evaluate(pkg, target,
                        com.yukisoffd.lyracode.interaction.model.ManualDeviceAction.ACTIVATE, before.nodes)
                    if (decision is com.yukisoffd.lyracode.interaction.policy.DevicePolicyDecision.Blocked)
                        return "BLOCKED: ${decision.reason}；${com.yukisoffd.lyracode.interaction.policy.DeviceActionPolicy.blockExplanation(decision.reason)} 对话保持，禁止通过坐标绕过。"
                }
            }
            if (command.coordinateAction && screenshotFingerprint != before.uiFingerprint)
                return "ERROR: CURRENT_SCREENSHOT_REQUIRED_FOR_COORDINATES"
            if (command.destructive) {
                val installed = if (name == "execute_root_command") commands.executeRoot("pm list packages -3", 10)
                    else commands.executeShell("pm list packages -3", 10)
                if ("package:${command.text.substringAfterLast(' ')}" !in installed.stdout.lineSequence().map(String::trim).toList())
                    return "ERROR: ONLY_INSTALLED_THIRD_PARTY_APPS_CAN_BE_UNINSTALLED"
            }
            if ((command.destructive || command.coordinateAction) && !approve(if (command.destructive) "卸载应用（会删除应用数据）" else "${if (name == "execute_root_command") "Root" else "Shell"} 操作",
                    command.text, command.destructive || command.coordinateAction)) return "ERROR: APPROVAL_INVALIDATED_OR_REJECTED"
            ManualControlController.updateChat(ManualControlController.state.value.chat.copy(status = "执行中 · $name"))
            val beforeDispatch: suspend () -> Unit = {
                checkSession()
                check(DeviceScreenshotSource.matchesForeground(before)) { "当前应用或页面已变化，操作取消。" }
                if (command.coordinateAction) {
                    val fresh = DeviceScreenshotSource.capture(before.activeWindowId ?: error("窗口已消失"))
                    check(TextInputPolicy.fingerprint(fresh.dataUrl) == screenshotDigest) { "屏幕画面已变化，请重新截图识别。" }
                    checkSession()
                    check(DeviceScreenshotSource.matchesForeground(before)) { "页面已变化，操作取消。" }
                }
            }
            val result = if (name == "execute_root_command") commands.executeRoot(command.text, 20, beforeDispatch = beforeDispatch)
                else commands.executeShell(command.text, 20, beforeDispatch)
            screenshotFingerprint = null
            val verified = if (command.destructive && result.ok) {
                val after = if (name == "execute_root_command") commands.executeRoot("pm list packages -3", 10) else commands.executeShell("pm list packages -3", 10)
                after.ok && "package:${command.text.substringAfterLast(' ')}" !in after.stdout.lineSequence().map(String::trim).toList()
            } else result.ok
            ManualControlController.setPetEvent(JSONObject().put("id", java.util.UUID.randomUUID().toString())
                .put("operation", if (command.destructive) "uninstall" else "shell")
                .put("packageName", if (command.destructive) command.text.substringAfterLast(' ') else pkg)
                .put("ok", verified).put("exitCode", result.exitCode).toString())
            return JSONObject(result.toJson()).put("verified", verified).toString()
        }
        if (name !in DEVICE_WORKSPACE_TOOLS) return "ERROR: TOOL_NOT_AVAILABLE_IN_DEVICE_SESSION"
        if (!fullAccess && (args.toString().length > 16000 ||
            Regex("(?i)(\\.env|credential|id_rsa|id_ed25519|keystore|token|secret|cookies|/data/|/proc/|/sys/)").containsMatchIn(args.toString())))
            return "BLOCKED: PROTECTED_DATA；工具请求涉及凭据文件或受保护路径，或参数过长；请跳过该步骤，对话保持。"
        if (!approve("工作区工具 · $name", args.toString(2), name in setOf("delete_file_or_folder", "global_delete_file_or_folder"))) return "ERROR: APPROVAL_INVALIDATED_OR_REJECTED"
        ManualControlController.updateChat(ManualControlController.state.value.chat.copy(status = "执行中 · $name"))
        val output = agent.executeDeviceWorkspaceTool(conversationId, name, args)
        return if (!fullAccess && Regex("(?i)(api[_ -]?key|access[_ -]?token|password|private[_ -]?key)\\s*[:=]\\s*[^\\s]{4,}|-----BEGIN .*PRIVATE KEY-----").containsMatchIn(output))
            "BLOCKED: PROTECTED_CONTENT_REDACTED；检测到凭据值，工具输出已遮蔽，对话保持。" else output
    }
    private fun tool(name: String, description: String, parameter: String) = JSONObject().put("type", "function")
        .put("function", JSONObject().put("name", name).put("description", description).put("parameters", JSONObject()
            .put("type", "object").put("properties", JSONObject().put(parameter, JSONObject().put("type", "string")))
            .put("required", JSONArray().put(parameter)).put("additionalProperties", false)))
    private companion object {
        const val COMMAND_HELP = "Android Shizuku/Root commands with exact foreground approval. Allowed grammar: input tap X Y; input swipe X1 Y1 X2 Y2 DURATION_MS; input keyevent KEYCODE_BACK|KEYCODE_HOME|KEYCODE_APP_SWITCH; wm size; wm density; pm list packages -3; monkey -p PACKAGE -c android.intent.category.LAUNCHER 1; pm uninstall --user 0 PACKAGE. Coordinates require a fresh device_screenshot and two confirmations; third-party uninstall requires two confirmations. No arbitrary shell, scripts, text injection, credentials or financial actions."
    }
}
