package com.yukisoffd.lyracode.interaction.mobile

import com.yukisoffd.lyracode.interaction.model.ScreenBounds
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

internal data class Point(val x: Int, val y: Int) {
    fun json() = JSONArray(listOf(x, y))
}

/** All views refer back to the original window bitmap. Bounds are half-open. */
internal data class Viewport(val source: ScreenBounds, val width: Int, val height: Int) {
    init {
        require(source.width > 0 && source.height > 0 && width > 0 && height > 0)
    }

    fun point(x: Int, y: Int): Point {
        require(x in 0 until width && y in 0 until height)
        return Point(source.left + ((x + .5) * source.width / width).toInt(),
            source.top + ((y + .5) * source.height / height).toInt())
    }

    fun crop(box: ScreenBounds, scale: Double): Viewport {
        require(box.left >= 0 && box.top >= 0 && box.right <= width && box.bottom <= height)
        require(box.width > 0 && box.height > 0 && scale in 0.25..8.0)
        val region = ScreenBounds(source.left + floor(box.left.toDouble() * source.width / width).toInt(),
            source.top + floor(box.top.toDouble() * source.height / height).toInt(),
            source.left + ceil(box.right.toDouble() * source.width / width).toInt(),
            source.top + ceil(box.bottom.toDouble() * source.height / height).toInt())
        return fit(region, scale * max(box.width, box.height))
    }

    fun project(box: ScreenBounds): ScreenBounds? {
        val l = max(box.left, source.left)
        val t = max(box.top, source.top)
        val r = min(box.right, source.right)
        val b = min(box.bottom, source.bottom)
        if (l >= r || t >= b) return null
        return ScreenBounds((l - source.left) * width / source.width, (t - source.top) * height / source.height,
            ceil((r - source.left).toDouble() * width / source.width).toInt(),
            ceil((b - source.top).toDouble() * height / source.height).toInt())
    }

    companion object {
        fun fit(region: ScreenBounds, longEdge: Double): Viewport {
            val ratio = longEdge.coerceIn(1.0, 2048.0) / max(region.width, region.height)
            return Viewport(region, max(1, (region.width * ratio).roundToInt()), max(1, (region.height * ratio).roundToInt()))
        }
    }
}

internal data class Stroke(val points: List<Point>, val start: Int, val duration: Int, val hold: Int = 0) {
    val end get() = start + duration + hold
    fun map(transform: (Point) -> Point) = copy(points = points.map(transform))
}

internal data class TouchPlan(val strokes: List<Stroke>) {
    init {
        require(strokes.size in 1..10 && strokes.sumOf { it.points.size } <= 512)
        require(strokes.all { it.start in 0..5000 && it.duration in 1..8000 && it.hold in 0..3000 &&
            it.end <= 10000 && it.points.size in 1..128 })
    }
    // Sequential taps do not need the multi-pointer backend. Up precedes down at the same time.
    val peakPointers get() = strokes.maxOf { finger ->
        strokes.count { finger.start >= it.start && finger.start < it.end }
    }

    fun defaultBackend(shellAllowed: Boolean, systemDrag: Boolean): String = when {
        !shellAllowed -> "accessibility"
        systemDrag -> "shell_drag"
        peakPointers >= 3 -> "shizuku"
        else -> "accessibility"
    }

    // Separate contact transitions while keeping all moving fingers on a common clock.
    // Never rewrite a timed sequence, a static chord or an explicit zero interval.
    fun withContactSpacing(intervalMs: Int): TouchPlan {
        require(intervalMs in 0..MAX_CONTACT_INTERVAL_MS)
        if (intervalMs == 0 || strokes.size < 3 || strokes.any { it.start != 0 || it.hold != 0 } ||
            strokes.none { s -> s.points.any { it != s.points.first() } }) return this
        val begin = intervalMs * strokes.lastIndex + min(intervalMs, 32)
        return TouchPlan(strokes.mapIndexed { index, stroke ->
            val down = index * intervalMs
            stroke.copy(start = down, hold = begin - down)
        })
    }

    fun map(transform: (Point) -> Point) = TouchPlan(strokes.map { it.map(transform) })

    companion object {
        const val MAX_CONTACT_INTERVAL_MS = 200
        val frameModes = listOf("strict", "dynamic")

        fun frameMode(args: JSONObject): String {
            val mode = if (args.has("frame_mode")) args.getString("frame_mode") else "strict"
            require(mode in frameModes)
            require(mode != "dynamic" || !args.has("element"))
            return mode
        }

        val actions = listOf("tap", "click", "double_tap", "long_press", "drag", "swipe", "scroll",
            "long_press_drag", "curve", "pinch", "rotate", "multi_touch", "gesture")

        fun parse(args: JSONObject, width: Int, height: Int, target: Point? = null): TouchPlan {
            val action = args.getString("action")
            val units = args.optString("units", "pixels")
            require(units == "pixels" || units == "normalized")
            fun coord(value: Double, extent: Int): Int {
                require(value.isFinite())
                if (units == "normalized") {
                    require(value in 0.0..1.0)
                    return (value * (extent - 1)).roundToInt()
                }
                require(value >= 0 && value < extent)
                return value.toInt()
            }
            fun parsePoint(pair: JSONArray): Point {
                require(pair.length() == 2)
                return Point(coord(pair.getDouble(0), width), coord(pair.getDouble(1), height))
            }
            fun origin() = target ?: args.optJSONArray("from")?.let(::parsePoint)
                ?: Point(coord(args.getDouble("x"), width), coord(args.getDouble("y"), height))
            fun path(array: JSONArray): List<Point> {
                require(array.length() in 1..128)
                return List(array.length()) { parsePoint(array.getJSONArray(it)) }
            }
            val duration = args.optInt("duration_ms", when (action) {
                "tap", "click", "double_tap" -> 60
                "long_press" -> 650
                else -> 450
            })
            val strokes = when (action) {
                "click", "tap", "long_press" -> listOf(Stroke(listOf(origin()), 0, duration))
                "double_tap" -> List(2) { Stroke(listOf(origin()), it * (duration + 85), duration) }
                "swipe", "drag", "scroll", "long_press_drag" -> listOf(Stroke(
                    listOf(origin(), parsePoint(args.getJSONArray("to"))), 0, duration,
                    if (action == "long_press_drag") args.optInt("hold_ms", 650) else 0))
                "curve" -> listOf(Stroke(path(args.getJSONArray("path")), 0, duration))
                "pinch", "rotate" -> {
                    val center = target ?: parsePoint(args.getJSONArray("center"))
                    val room = minOf(center.x, center.y, width - 1 - center.x, height - 1 - center.y)
                    val scale = if (action == "pinch") args.getDouble("scale") else 1.0
                    val angle = if (action == "rotate") args.getDouble("degrees") else 0.0
                    require(scale in 0.1..10.0 && angle in -720.0..720.0)
                    val radius = args.optDouble("radius", room * .8 / max(1.0, scale))
                    require(radius in 1.0..max(width, height).toDouble())
                    List(2) { finger ->
                        Stroke(List(49) { i ->
                            val rad = Math.toRadians(angle * i / 48) + PI * finger
                            val r = radius * (1 + (scale - 1) * i / 48)
                            Point(center.x + (r * cos(rad)).roundToInt(), center.y + (r * sin(rad)).roundToInt())
                        }, 0, duration)
                    }
                }
                "gesture", "multi_touch" -> {
                    val fingers = args.getJSONArray("fingers")
                    require(fingers.length() in 1..10)
                    List(fingers.length()) { index ->
                        val finger = fingers.getJSONObject(index)
                        Stroke(path(finger.getJSONArray("path")), finger.optInt("start_ms", 0),
                            finger.optInt("duration_ms", duration))
                    }
                }
                else -> error("Unknown action")
            }
            require(strokes.all { stroke -> stroke.points.all { it.x in 0 until width && it.y in 0 until height } })
            return TouchPlan(strokes)
        }
    }
}
