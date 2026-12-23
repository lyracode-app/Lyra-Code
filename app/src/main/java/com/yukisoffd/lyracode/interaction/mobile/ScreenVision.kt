package com.yukisoffd.lyracode.interaction.mobile

import android.graphics.*
import com.yukisoffd.lyracode.interaction.model.ScreenBounds
import com.yukisoffd.lyracode.interaction.model.ScreenSnapshot
import com.yukisoffd.lyracode.interaction.perception.DeviceScreenshotSource
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

internal fun ScreenBounds.json() = JSONArray(listOf(left, top, right, bottom))
internal fun Rect.box() = ScreenBounds(left, top, right, bottom)

internal data class Mark(val box: ScreenBounds, val source: String, val label: String, val handle: String? = null) {
    val center get() = Point(box.left + box.width / 2, box.top + box.height / 2)
    fun json(id: Int) = JSONObject().put("id", id).put("source", source).put("label", label.take(128))
        .put("bounds", box.json()).put("center", center.json()).put("handle", handle)
}

internal object ScreenVision {
    fun index(snapshot: ScreenSnapshot, pixels: DeviceScreenshotSource.Pixels): List<Mark> {
        val bitmap = pixels.bitmap
        val viewport = Viewport(pixels.bounds.box(), bitmap.width, bitmap.height)
        val marks = mutableListOf<Mark>()
        snapshot.nodes.filter { it.visible && !it.redacted && it.windowId == snapshot.activeWindowId &&
            it.packageName == snapshot.activePackage }.sortedByDescending { it.actions.isNotEmpty() }.forEach {
            val b = viewport.project(it.bounds) ?: return@forEach
            if (b.width > bitmap.width * .9 && b.height > bitmap.height * .65) return@forEach
            marks.add(Mark(b, "node", it.text ?: it.contentDescription ?: it.hintText ?: it.role, it.handle))
        }
        for (region in iconCandidates(bitmap)) {
            if (marks.none { overlaps(it.box, region) }) marks.add(Mark(region, "visual_candidate", ""))
        }
        return marks.take(300)
    }

    private fun overlaps(a: ScreenBounds, b: ScreenBounds): Boolean {
        val area = max(0, min(a.right, b.right) - max(a.left, b.left)) *
            max(0, min(a.bottom, b.bottom) - max(a.top, b.top))
        return area > .55 * min(a.width * a.height, b.width * b.height)
    }

    /** Connected components of high-contrast edges. Proposals only, never proof of clickability. */
    private fun iconCandidates(image: Bitmap): List<ScreenBounds> {
        val scale = max(1.0, max(image.width, image.height) / 560.0)
        val w = (image.width / scale).roundToInt().coerceAtLeast(1)
        val h = (image.height / scale).roundToInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(image, w, h, true)
        val data = IntArray(w * h)
        small.getPixels(data, 0, w, 0, 0, w, h)
        if (small !== image) small.recycle()
        val edges = BooleanArray(data.size)
        for (i in data.indices) {
            val pixel = data[i]
            data[i] = (Color.red(pixel) + Color.green(pixel) * 2 + Color.blue(pixel)) / 4
            if (i > w && i % w != 0) edges[i] = abs(data[i] - data[i - 1]) + abs(data[i] - data[i - w]) > 55
        }
        val regions = mutableListOf<ScreenBounds>()
        val queue = IntArray(data.size)
        for (i in edges.indices) {
            if (!edges[i]) continue
            queue[0] = i
            edges[i] = false
            var count = 1
            var head = 0
            var left = w
            var right = 0
            var top = h
            var bottom = 0
            while (head < count) {
                val p = queue[head++]
                val x = p % w
                val y = p / w
                left = min(left, x)
                right = max(right, x)
                top = min(top, y)
                bottom = max(bottom, y)
                for (ny in max(0, y - 1)..min(h - 1, y + 1)) for (nx in max(0, x - 1)..min(w - 1, x + 1)) {
                    val n = ny * w + nx
                    if (edges[n]) {
                        edges[n] = false
                        queue[count++] = n
                    }
                }
            }
            if (count >= 20 && right - left in 8..60 && bottom - top in 8..60 &&
                (right - left).toDouble() / (bottom - top) in .55..1.9) {
                regions.add(ScreenBounds((left * scale).toInt(), (top * scale).toInt(),
                    ((right + 1) * scale).toInt(), ((bottom + 1) * scale).toInt()))
                if (regions.size == 64) break
            }
        }
        return regions
    }

    fun render(bitmap: Bitmap, view: Viewport, marks: List<Mark>, grid: Int): String {
        val output = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(output)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val source = view.source
            canvas.drawBitmap(bitmap, Rect(source.left, source.top, source.right, source.bottom),
                Rect(0, 0, view.width, view.height), paint)
            paint.textSize = (view.width / 42f).coerceIn(13f, 24f)
            if (grid > 0) {
                paint.color = 0xb000bfff.toInt()
                paint.strokeWidth = 1.5f
                for (x in 0 until view.width step grid) {
                    canvas.drawLine(x.toFloat(), 0f, x.toFloat(), view.height.toFloat(), paint)
                    canvas.drawText(x.toString(), x + 2f, paint.textSize, paint)
                }
                for (y in 0 until view.height step grid) {
                    canvas.drawLine(0f, y.toFloat(), view.width.toFloat(), y.toFloat(), paint)
                    canvas.drawText(y.toString(), 2f, y - 2f, paint)
                }
            }
            marks.forEachIndexed { i, mark ->
                val label = (i + 1).toString()
                val x = mark.box.left.toFloat()
                val y = max(paint.textSize + 4, mark.box.top.toFloat())
                paint.color = 0xe029318a.toInt()
                canvas.drawRect(x, y - paint.textSize - 4, x + paint.measureText(label) + 6, y, paint)
                paint.color = Color.WHITE
                canvas.drawText(label, x + 3, y - 4, paint)
            }
            return DeviceScreenshotSource.encode(output)
        } finally { output.recycle() }
    }

    /** Only accept a single narrow vertical change inside a known editor. */
    fun caretOnly(original: Bitmap, fresh: Bitmap, editors: List<ScreenBounds>): Boolean {
        if (editors.isEmpty() || original.width != fresh.width || original.height != fresh.height) return false
        val w = original.width
        val h = original.height
        val a = IntArray(w * 32)
        val b = IntArray(a.size)
        var left = w
        var top = h
        var right = -1
        var bottom = -1
        for (y in 0 until h step 32) {
            val rows = min(32, h - y)
            original.getPixels(a, 0, w, 0, y, w, rows)
            fresh.getPixels(b, 0, w, 0, y, w, rows)
            if (a.contentEquals(b)) continue
            for (i in 0 until rows * w) if (a[i] != b[i]) {
                left = min(left, i % w)
                right = max(right, i % w)
                top = min(top, y + i / w)
                bottom = max(bottom, y + i / w)
                if (right - left >= 10 || bottom - top >= 160) return false
            }
        }
        return bottom - top >= 8 && bottom - top >= 3 * (right - left) &&
            editors.any { left >= it.left && right < it.right && top >= it.top && bottom < it.bottom }
    }

    fun unchangedPath(original: Bitmap, fresh: Bitmap, plan: TouchPlan): Boolean {
        if (original.width != fresh.width || original.height != fresh.height) return false
        if (difference(signature(original), signature(fresh)) > .15) return false
        val region = IntArray(32 * 32)
        val check = IntArray(region.size)
        for (s in plan.strokes) for ((index, p) in s.points.withIndex()) {
            val next = s.points.getOrElse(index + 1) { p }
            val steps = max(1, ceil(max(abs(next.x - p.x), abs(next.y - p.y)) / 24.0).toInt())
            for (step in 0 until steps) {
                val x = p.x + (next.x - p.x) * step / steps
                val y = p.y + (next.y - p.y) * step / steps
                val left = max(0, x - 16)
                val top = max(0, y - 16)
                val w = min(32, original.width - left)
                val h = min(32, original.height - top)
                original.getPixels(region, 0, 32, left, top, w, h)
                fresh.getPixels(check, 0, 32, left, top, w, h)
                if (!region.contentEquals(check)) return false
            }
        }
        return true
    }

    /** The 64x64 signature can miss thin strokes. Retain only small patches away from
     * the initial contact. Changed patches are visual evidence, never a delivery receipt. */
    class PathSamples(bitmap: Bitmap, plan: TouchPlan) {
        private val width = bitmap.width
        private val height = bitmap.height
        private data class Patch(val x: Int, val y: Int, val colors: IntArray)
        private fun read(image: Bitmap, x: Int, y: Int): IntArray {
            val l = max(0, x - 3)
            val t = max(0, y - 3)
            val w = min(width, x + 4) - l
            val h = min(height, y + 4) - t
            return IntArray(w * h).also { image.getPixels(it, 0, w, l, t, w, h) }
        }

        private val paths = plan.strokes.map { stroke ->
            val points = stroke.points
            val lengths = points.zipWithNext { a, b -> hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble()) }
            val distance = lengths.sum()
            if (distance < 16) return@map emptyList()
            (1..4).map { step ->
                var remaining = distance * step / 5
                var i = 0
                while (i < lengths.lastIndex && remaining > lengths[i]) remaining -= lengths[i++]
                val fraction = remaining / lengths[i]
                val x = (points[i].x + (points[i + 1].x - points[i].x) * fraction).roundToInt()
                val y = (points[i].y + (points[i + 1].y - points[i].y) * fraction).roundToInt()
                Patch(x, y, read(bitmap, x, y))
            }
        }

        fun changes(image: Bitmap): List<Int?>? {
            if (image.width != width || image.height != height) return null
            return paths.map { patches ->
                if (patches.isEmpty()) null else patches.count {
                    difference(it.colors, read(image, it.x, it.y)) > 0
                }
            }
        }
    }

    fun signature(bitmap: Bitmap): IntArray {
        val sample = Bitmap.createScaledBitmap(bitmap, 64, 64, true)
        val data = IntArray(4096)
        sample.getPixels(data, 0, 64, 0, 0, 64, 64)
        if (sample !== bitmap) sample.recycle()
        return data
    }

    fun difference(a: IntArray, b: IntArray): Double = a.indices.count {
        abs(Color.red(a[it]) - Color.red(b[it])) + abs(Color.green(a[it]) - Color.green(b[it])) +
            abs(Color.blue(a[it]) - Color.blue(b[it])) > 45
    }.toDouble() / a.size
}
