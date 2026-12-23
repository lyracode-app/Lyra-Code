package com.yukisoffd.lyracode.interaction.mobile

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.graphics.Path
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import kotlinx.coroutines.*
import kotlin.coroutines.resume

internal object TouchEngine {
    private fun Stroke.path() = Path().apply {
        moveTo(points.first().x.toFloat(), points.first().y.toFloat())
        for (p in points.drop(1)) lineTo(p.x.toFloat(), p.y.toFloat())
    }

    suspend fun dispatch(service: AccessibilityService, plan: TouchPlan, guard: () -> Unit): Boolean {
        require(plan.strokes.size <= GestureDescription.getMaxStrokeCount())
        suspend fun send(strokes: List<StrokeDescription>): Boolean {
            val gesture = GestureDescription.Builder().apply { strokes.forEach { addStroke(it) } }.build()
            guard()
            return withTimeoutOrNull(gestureDuration(plan) + 2500L) {
                suspendCancellableCoroutine { result ->
                    val callback = object : AccessibilityService.GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription) {
                            if (result.isActive) result.resume(true)
                        }
                        override fun onCancelled(gestureDescription: GestureDescription) {
                            if (result.isActive) result.resume(false)
                        }
                    }
                    if (!service.dispatchGesture(gesture, callback, null)) result.resume(false)
                }
            } == true
        }
        val drag = plan.strokes.singleOrNull()?.takeIf { it.hold > 0 }
        if (drag != null) {
            val hold = StrokeDescription(drag.copy(points = drag.points.take(1)).path(), 0, drag.hold.toLong(), true)
            var holding = false
            return try {
                if (!send(listOf(hold))) return false
                holding = true
                send(listOf(hold.continueStroke(drag.path(), 0, drag.duration.toLong(), false))).also {
                    if (it) holding = false
                }
            } finally {
                // Release the continued pointer if authorization or the task ended between strokes.
                if (holding || !currentCoroutineContext().isActive) runCatching { release(service, hold, drag) }
            }
        }
        return send(plan.strokes.map { StrokeDescription(it.path(), it.start.toLong(), it.duration.toLong()) })
    }

    private fun release(service: AccessibilityService, hold: StrokeDescription, drag: Stroke) {
        val up = hold.continueStroke(drag.copy(points = drag.points.take(1)).path(), 0, 1, false)
        service.dispatchGesture(GestureDescription.Builder().addStroke(up).build(), null, null)
    }

    private fun gestureDuration(plan: TouchPlan) = plan.strokes.maxOf { it.end }

    /** One binder call per event allows cancellation/permission checks during long paths. */
    suspend fun inject(plan: TouchPlan, guard: () -> Unit, injectEvent: (MotionEvent) -> Boolean): Int = withContext(Dispatchers.IO) {
        var moves = 0
        val active = mutableListOf<Int>()
        var start = SystemClock.uptimeMillis()
        var down = start
        var lastSent = 0L
        var elapsed = 0

        fun send(action: Int) {
            val properties = Array(active.size) { i -> MotionEvent.PointerProperties().apply {
                id = active[i]
                toolType = MotionEvent.TOOL_TYPE_FINGER
            } }
            val coords = Array(active.size) { i ->
                val finger = plan.strokes[active[i]]
                val fraction = ((elapsed - finger.start - finger.hold).toFloat() / finger.duration).coerceIn(0f, 1f)
                val pos = fraction * finger.points.lastIndex
                val a = finger.points[pos.toInt()]
                val b = finger.points[minOf(pos.toInt() + 1, finger.points.lastIndex)]
                MotionEvent.PointerCoords().apply {
                    x = a.x + (pos - pos.toInt()) * (b.x - a.x)
                    y = a.y + (pos - pos.toInt()) * (b.y - a.y)
                    pressure = 1f
                    size = .1f
                }
            }
            lastSent = SystemClock.uptimeMillis()
            if (action == MotionEvent.ACTION_DOWN) down = lastSent
            val event = MotionEvent.obtain(down, lastSent, action, active.size, properties,
                coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            try { check(injectEvent(event)) { "TOUCH_INJECTION_DENIED" } } finally { event.recycle() }
        }

        try {
            // One clock for all contacts. Include every transition, even on sub-frame paths.
            val firstMotion = plan.strokes.minOf { it.start + it.hold }
            val times = sortedSetOf<Int>()
            for (t in firstMotion + 16 until gestureDuration(plan) step 16) times.add(t)
            plan.strokes.forEach { finger ->
                times.add(finger.start)
                times.add(finger.end)
            }
            for (time in times) {
                val moving = active.any { time > plan.strokes[it].start + plan.strokes[it].hold }
                // Never dump queued MOVE events with identical timestamps after a slow IPC.
                val earliest = maxOf(start + time, lastSent + if (moving) 6L else 1L)
                delay(earliest - SystemClock.uptimeMillis())
                currentCoroutineContext().ensureActive()
                guard()
                if (lastSent == 0L) start = SystemClock.uptimeMillis() - time
                elapsed = time
                if (moving) {
                    send(MotionEvent.ACTION_MOVE)
                    moves++
                }
                for (i in active.indices.reversed()) {
                    if (plan.strokes[active[i]].end != time) continue
                    delay(lastSent + 1L - SystemClock.uptimeMillis())
                    currentCoroutineContext().ensureActive()
                    guard()
                    send(if (active.size == 1) MotionEvent.ACTION_UP else MotionEvent.ACTION_POINTER_UP or
                        (i shl MotionEvent.ACTION_POINTER_INDEX_SHIFT))
                    active.removeAt(i)
                }
                plan.strokes.forEachIndexed { index, finger ->
                    if (finger.start == time) {
                        delay(lastSent + 1L - SystemClock.uptimeMillis())
                        currentCoroutineContext().ensureActive()
                        guard()
                        active.add(index)
                        send(if (active.size == 1) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_POINTER_DOWN or
                            (active.lastIndex shl MotionEvent.ACTION_POINTER_INDEX_SHIFT))
                    }
                }
            }
            moves
        } finally {
            if (active.isNotEmpty()) runCatching { send(MotionEvent.ACTION_CANCEL) }
        }
    }
}
