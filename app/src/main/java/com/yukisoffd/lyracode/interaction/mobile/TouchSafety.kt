package com.yukisoffd.lyracode.interaction.mobile

import com.yukisoffd.lyracode.interaction.model.*
import com.yukisoffd.lyracode.interaction.policy.*

/** Test every segment, including both fingers and the release point. */
internal fun TouchPlan.intersects(bounds: ScreenBounds): Boolean = strokes.any { stroke ->
    stroke.points.indices.any { i ->
        val a = stroke.points[i]
        val b = stroke.points.getOrElse(i + 1) { a }
        var low = 0.0
        var high = 1.0
        fun clips(origin: Int, delta: Int, start: Int, end: Int): Boolean {
            if (delta == 0) return origin in start until end
            val x = (start - origin).toDouble() / delta
            val y = (end - 1 - origin).toDouble() / delta
            low = maxOf(low, minOf(x, y))
            high = minOf(high, maxOf(x, y))
            return low <= high
        }
        clips(a.x, b.x - a.x, bounds.left, bounds.right) &&
            clips(a.y, b.y - a.y, bounds.top, bounds.bottom)
    }
}

internal fun TouchPlan.blockedBy(snapshot: ScreenSnapshot): String? {
    val pkg = snapshot.activePackage ?: return "NO_PACKAGE"
    for (node in snapshot.nodes) {
        if (!node.visible || !intersects(node.bounds)) continue
        if (node.password || node.redacted || node.accessibilityDataSensitive) return "SENSITIVE_NODE"
        if (SemanticAction.ACTIVATE !in node.actions) continue
        val decision = DeviceActionPolicy.evaluate(pkg, node, ManualDeviceAction.ACTIVATE, snapshot.nodes)
        if (decision is DevicePolicyDecision.Blocked) return decision.reason.name
    }
    return null
}

/** Session consent covers routine touches only. Inspect every segment, including multi-touch. */
internal fun TouchPlan.requiresConfirmation(snapshot: ScreenSnapshot): Boolean =
    snapshot.nodes.any { node ->
        node.visible && node.windowId == snapshot.activeWindowId && intersects(node.bounds) &&
            DeviceActionPolicy.requiresConfirmation(node, ManualDeviceAction.ACTIVATE, snapshot.nodes)
    }
