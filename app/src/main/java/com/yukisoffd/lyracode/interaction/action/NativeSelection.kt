package com.yukisoffd.lyracode.interaction.action

import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.yukisoffd.lyracode.interaction.DeviceFullAccess
import com.yukisoffd.lyracode.interaction.model.*
import com.yukisoffd.lyracode.interaction.perception.DeviceScreenshotSource
import com.yukisoffd.lyracode.interaction.policy.*
import com.yukisoffd.lyracode.interaction.session.DeviceTaskCoordinator
import kotlinx.coroutines.delay

internal object NativeSelection {
    suspend fun select(snapshot: ScreenSnapshot, handle: String, start: Int, end: Int,
        full: Boolean, checkSession: () -> Unit): String {
        val pkg = snapshot.activePackage ?: return "ERROR: NO_PACKAGE"
        val expected = snapshot.nodes.firstOrNull { it.handle == handle } ?: return "ERROR: STALE_OBSERVATION"
        if (!DeviceTaskCoordinator.isAgentPackageAllowed(pkg, full) ||
            DeviceActionPolicy.evaluate(pkg, expected, ManualDeviceAction.SET_TEXT, snapshot.nodes, full)
                !is DevicePolicyDecision.Allowed) return "BLOCKED: TEXT_SELECTION_NOT_ALLOWED"
        val service = DeviceScreenshotSource.service ?: return "ERROR: ACCESSIBILITY_UNAVAILABLE"
        val resolved = SemanticNodeResolver(service).resolve(expected, pkg, ManualDeviceAction.SET_TEXT)
            as? NodeResolution.Resolved ?: return "ERROR: STALE_OR_AMBIGUOUS"
        val node = resolved.node
        val text = node.text?.toString() ?: return "ERROR: EMPTY_FIELD"
        require(start >= 0 && start < end && end <= text.length)
        require(!text[start].isLowSurrogate() && (end == text.length || !text[end].isLowSurrogate()))
        if (node.actionList.none { it.id == AccessibilityNodeInfo.ACTION_SET_SELECTION })
            return "ERROR: SELECTION_UNSUPPORTED"
        checkSession()
        if (full != DeviceFullAccess.isEnabled(service) || !DeviceScreenshotSource.matchesForeground(snapshot))
            return "ERROR: STALE_OBSERVATION"
        val args = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, start)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, end)
        }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args)) return "ERROR: SELECTION_REJECTED"
        repeat(6) {
            delay(60)
            checkSession()
            if (node.refresh() && node.text?.toString() == text && node.textSelectionStart == start &&
                node.textSelectionEnd == end) return """{"status":"SUCCEEDED","selection_verified":true}"""
        }
        return "ERROR: SELECTION_NOT_VERIFIED"
    }
}
