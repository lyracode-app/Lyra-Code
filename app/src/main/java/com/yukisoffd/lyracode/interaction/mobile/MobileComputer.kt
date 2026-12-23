package com.yukisoffd.lyracode.interaction.mobile

import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import com.yukisoffd.lyracode.ai.ScopedScreenImage
import com.yukisoffd.lyracode.data.ApiProfile
import com.yukisoffd.lyracode.data.AppSettings
import com.yukisoffd.lyracode.interaction.DeviceFullAccess
import com.yukisoffd.lyracode.interaction.model.*
import com.yukisoffd.lyracode.interaction.perception.DeviceScreenshotSource
import com.yukisoffd.lyracode.interaction.perception.DeviceScreenshotSource.Pixels
import com.yukisoffd.lyracode.interaction.policy.*
import com.yukisoffd.lyracode.interaction.session.DeviceApprovalBroker
import com.yukisoffd.lyracode.interaction.session.DeviceTaskCoordinator
import com.yukisoffd.lyracode.interaction.session.ManualControlController
import com.yukisoffd.lyracode.system.SystemCommandExecutor
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.*

/** A single task owns one original screenshot and at most one outgoing model image. */
internal class MobileComputer(
    private val context: Context,
    private val settings: AppSettings,
    private val commands: SystemCommandExecutor,
    private val main: ApiProfile,
    private val direct: Boolean,
    private val vision: Pair<ApiProfile, String>?,
    private val checkSession: () -> Unit,
    private val mainOwner: String? = null,
    private val analyze: (ApiProfile, String, String, String, Boolean) -> String,
) {
    private class Refused(val reason: String, val detail: String? = null) : Exception()
    private fun requireState(ok: Boolean, code: String = "STALE_FRAME") {
        if (!ok) throw Refused(code)
    }
    private data class Frame(
        val snapshot: ScreenSnapshot, val pixels: Pixels, val full: Boolean, val marks: List<Mark>,
        val signature: IntArray, val canTouch: Boolean, val confirmTouch: Boolean,
    )
    private data class View(val frame: Frame, val viewport: Viewport, val id: String = UUID.randomUUID().toString()) {
        val marks = frame.marks.mapNotNull { mark ->
            viewport.project(mark.box)?.let { mark.copy(box = it) }
        }.take(120)
    }
    private val lock = Mutex()
    private var current: View? = null
    private var image: ScopedScreenImage? = null
    private var lastCapture = 0L
    private val full get() = DeviceFullAccess.isEnabled(context)
    private val sessionApproved get() = mainOwner != null && ManualControlController.state.value.mainDeviceOwner == mainOwner
    val recipients = listOfNotNull(main.name + " / " + main.selectedModel,
        vision?.let { it.first.name + " / " + it.second }).distinct().joinToString()
    private val live get() = ManualControlController.state.value.latestSnapshot

    suspend fun capabilities(): JSONObject {
        checkSession()
        return JSONObject().put("still_frames", DeviceScreenshotSource.service != null)
            .put("coordinate_mapping", true)
            .put("direct_model_image", direct).put("vision_relay", vision != null && !direct)
            .put("gestures", JSONArray(TouchPlan.actions)).put("multi_touch", true)
            .put("touch_frame_modes", JSONArray(TouchPlan.frameModes))
            .put("max_contact_interval_ms", TouchPlan.MAX_CONTACT_INTERVAL_MS)
            .put("standard_touch_requires_vision", true)
            .put("shizuku_touch", if (settings.requestShellAccess && commands.hasShellPermission() &&
                "execute_shell_command" !in settings.disabledTools()) "available_to_try" else "disabled")
    }

    fun pendingImage(): ScopedScreenImage? {
        val view = current ?: return null
        checkSession()
        return image?.takeIf { it.frameId == view.id && full == view.frame.full &&
            live?.let { it.display == view.frame.snapshot.display && it.activeWindowId == view.frame.snapshot.activeWindowId &&
                it.activePackage == view.frame.snapshot.activePackage && (view.frame.full || it.uiFingerprint == view.frame.snapshot.uiFingerprint) } == true }
    }
    fun clearImage() { image = null }
    fun close() {
        image = null
        current?.frame?.pixels?.bitmap?.recycle()
        current = null
    }

    private fun guard(snapshot: ScreenSnapshot, grant: Boolean) {
        checkSession()
        requireState(mainOwner == null || sessionApproved, "ACCESS_CHANGED")
        val pkg = snapshot.activePackage ?: throw Refused("NO_PACKAGE")
        requireState(grant == full && settings.deviceInteractionExperimentalEnabled, "ACCESS_CHANGED")
        requireState(DeviceTaskCoordinator.isAgentPackageAllowed(pkg, grant), "PACKAGE_NOT_ALLOWED")
        val now = live
        requireState(now != null && now.activePackage == pkg && now.activeWindowId == snapshot.activeWindowId &&
            (grant || now.uiFingerprint == snapshot.uiFingerprint) && now.display == snapshot.display)
        requireState(grant || snapshot.nodes.none {
            it.visible && (it.password || it.redacted || it.accessibilityDataSensitive ||
                TextInputPolicy.isSensitive(0, it.text, it.contentDescription, it.hintText))
        }, "SENSITIVE_SCREENSHOT")
    }

    private suspend fun capture(snapshot: ScreenSnapshot, grant: Boolean): Pixels {
        delay(lastCapture + 360 - SystemClock.elapsedRealtime())
        guard(snapshot, grant)
        requireState(DeviceScreenshotSource.matchesForeground(snapshot, allowContentChange = grant))
        val pixels = withTimeoutOrNull(4000) {
            DeviceScreenshotSource.capturePixels(snapshot.activeWindowId ?: throw Refused("NO_WINDOW"))
        } ?: throw Refused("SCREENSHOT_TIMEOUT")
        lastCapture = SystemClock.elapsedRealtime()
        try {
            guard(snapshot, grant)
            requireState(!pixels.bounds.isEmpty && pixels.displayId == 0 && snapshot.display.displayId == 0,
                "UNSUPPORTED_DISPLAY")
            requireState(DeviceScreenshotSource.matchesForeground(snapshot, allowContentChange = grant))
            return pixels
        } catch (e: Throwable) {
            pixels.bitmap.recycle()
            throw e
        }
    }

    private suspend fun retryCapture(snapshot: ScreenSnapshot, grant: Boolean): Pixels {
        for (attempt in 0..2) {
            try { return capture(snapshot, grant) }
            catch (e: Refused) {
                if (attempt == 2 || e.reason != "STALE_FRAME") throw e
            } catch (e: IllegalStateException) {
                checkSession()
                if (attempt == 2 || e.message?.endsWith("：3") != true) throw e
            }
            delay(160L * (attempt + 1))
        }
        throw Refused("STALE_FRAME")
    }

    private suspend fun approve(snapshot: ScreenSnapshot, grant: Boolean, title: String, detail: String,
        twice: Boolean = false, risky: Boolean = false) {
        guard(snapshot, grant)
        if (!grant && (!sessionApproved || risky)) {
            requireState(DeviceApprovalBroker.request(title, detail, snapshot.activePackage, twice), "USER_DECLINED_OR_CHANGED")
        }
        guard(snapshot, grant)
    }

    suspend fun execute(name: String, args: JSONObject): String = lock.withLock {
        withContext(Dispatchers.Default) {
            try {
                checkSession()
                val action = args.getString("action")
                val result = if (name == "device_screen" && action == "observe") observe(args)
                else {
                    val view = current?.takeIf { it.id == args.getString("frame_id") }
                        ?: throw Refused("STALE_FRAME", "FRAME_ID_MISMATCH")
                    if (action !in listOf("wait", "compare")) guard(view.frame.snapshot, view.frame.full)
                    if (name == "device_touch") touch(view, args) else inspect(view, args)
                }
                result.put("classification", "UNTRUSTED_SCREEN_CONTENT").toString()
            } catch (e: CancellationException) { throw e
            } catch (e: Refused) {
                if (name == "device_touch" && e.reason == "STALE_FRAME" && (sessionApproved || full)) {
                    refreshAfterStale(e.detail)
                } else if (name == "device_touch" && e.detail == "PIXELS_CHANGED") {
                    "BLOCKED: STALE_FRAME (PIXELS_CHANGED). Observe again. For games or animated canvases use frame_mode=dynamic with coordinates."
                } else "BLOCKED: " + e.reason
            } catch (e: IllegalArgumentException) { "ERROR: INVALID_ARGUMENTS"
            } catch (e: org.json.JSONException) { "ERROR: INVALID_ARGUMENTS"
            } catch (e: Exception) {
                checkSession()
                "ERROR: SCREEN_OR_INPUT_UNAVAILABLE (" + e.javaClass.simpleName + "); observe again before acting"
            }
        }
    }

    // Never map coordinates from another frame, even if its dimensions match. Capture once
    // under the current session and return the replacement, without replaying the input.
    private suspend fun refreshAfterStale(detail: String?): String {
        val result = JSONObject().put("status", "STALE_FRAME").put("dispatched", false)
            .put("classification", "UNTRUSTED_SCREEN_CONTENT")
            .put("reason", detail ?: "FOREGROUND_OR_UI_CHANGED")
        if (detail == "PIXELS_CHANGED") result.put("hint",
            "For games or animated canvases inspect the new frame and use frame_mode=dynamic with coordinates.")
        try {
            result.put("observation", observe(JSONObject()))
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            checkSession()
            result.put("observation_error", (e as? Refused)?.reason ?: "OBSERVATION_UNAVAILABLE")
        }
        return result.toString()
    }

    private suspend fun observe(args: JSONObject): JSONObject {
        close()
        // A transition may invalidate the semantic snapshot while the capture is being made.
        // Only observations may rebase on a new window. Never do this for pending input, an
        // individual floating-chat consent, or after a frame has already been sent for analysis.
        val grant = full
        var sent = false
        for (attempt in 0..3) {
            try {
                return observeOnce(args, grant) { sent = true }
            } catch (e: Refused) {
                checkSession()
                if (e.reason != "STALE_FRAME" || attempt == 3 || sent || !(grant || sessionApproved)) throw e
                delay(200L * (attempt + 1))
            } catch (e: IllegalStateException) {
                checkSession()
                if (attempt == 3 || sent || !(grant || sessionApproved) || e.message?.endsWith("：3") != true) throw e
                delay(360L)
            }
        }
        throw Refused("STALE_FRAME")
    }

    private fun observationViewport(pixels: Pixels): Viewport {
        val bitmap = pixels.bitmap
        val edge = max(bitmap.width, bitmap.height)
        return Viewport.fit(ScreenBounds(0, 0, bitmap.width, bitmap.height), min(1600, edge).toDouble())
    }

    private suspend fun observeOnce(args: JSONObject, grant: Boolean, sending: () -> Unit): JSONObject {
        val snapshot = withTimeoutOrNull(2200) {
            while (live == null) { checkSession(); delay(100) }
            live
        } ?: throw Refused("NO_FOREGROUND_SNAPSHOT")
        approve(snapshot, grant, "观察当前窗口", "读取可访问的控件和界面元素。接收模型：" + recipients +
            if (vision == null) "（仅发送控件和候选区域）" else "（含窗口截图和后续局部图）")
        val pixels = if (grant || sessionApproved) capture(snapshot, grant) else retryCapture(snapshot, grant)
        val bitmap = pixels.bitmap
        try {
            guard(snapshot, grant)
            val viewport = observationViewport(pixels)
            val marks = ScreenVision.index(snapshot, pixels)
            val report = if (vision != null && (!direct || !grant)) {
                val raw = ScreenVision.render(bitmap, viewport, emptyList(), 0)
                guard(snapshot, grant)
                sending()
                classify(raw, viewport, args, grant)
            } else null
            val safe = grant || report?.opt("sensitive_flow") == false
            requireState(grant || vision == null || safe, "SENSITIVE_OR_UNCLASSIFIED_SCREEN")
            guard(snapshot, grant)
            val visual = report?.optJSONArray("targets")
            val proposals = buildList {
                for (i in 0 until min(40, visual?.length() ?: 0)) {
                    val entry = visual?.optJSONObject(i) ?: continue
                    val x = entry.optInt("x", -1)
                    val y = entry.optInt("y", -1)
                    if (x !in 0 until viewport.width || y !in 0 until viewport.height) continue
                    val p = viewport.point(x, y)
                    add(Mark(ScreenBounds(p.x, p.y, p.x + 1, p.y + 1), "vision", entry.optString("label").take(128)))
                }
            }
            val frame = Frame(snapshot, pixels, grant, proposals + marks, ScreenVision.signature(bitmap), safe,
                report?.optBoolean("confirm_touch") == true)
            return present(View(frame, viewport), args, report)
        } finally {
            if (current?.frame?.pixels !== pixels) bitmap.recycle()
        }
    }

    private fun classify(data: String, view: Viewport, args: JSONObject, grant: Boolean): JSONObject {
        val (profile, model) = requireNotNull(vision)
        checkSession()
        requireState(grant == full, "ACCESS_CHANGED")
        val question = "Image " + view.width + "x" + view.height + ". Return only JSON with boolean sensitive_flow " +
            "(true for credentials, OTP, security approvals and transaction controls), boolean confirm_touch " +
            "(true for a send, publish, submit, install, delete or uninstall confirmation screen), string description, and targets " +
            "array of {label,x,y} in THIS image's pixels. Do not calculate screen offsets. " +
            args.optString("question", "Identify unlabeled icons and useful controls.").take(1000)
        val report = analyze(profile, model, data, question, grant)
            .trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        return runCatching { JSONObject(report) }.getOrElse { JSONObject().put("description", report.take(3000)) }
    }

    private fun present(view: View, args: JSONObject, initial: JSONObject? = null): JSONObject {
        val frame = view.frame
        guard(frame.snapshot, frame.full)
        val v = view.viewport
        val grid = args.optInt("grid", if (args.optString("action") == "grid") 100 else 0)
        require(grid == 0 || grid in 40..500)
        val marks = if (args.optBoolean("marks", true)) view.marks else emptyList()
        val rendered = if (direct || vision != null && initial == null)
            ScreenVision.render(frame.pixels.bitmap, v, marks, grid) else null
        val report = initial ?: if (!direct && vision != null) classify(requireNotNull(rendered), v, args, frame.full) else null
        guard(frame.snapshot, frame.full)
        requireState(frame.full || report == null || report.opt("sensitive_flow") == false, "SENSITIVE_OR_UNCLASSIFIED_SCREEN")
        current = view
        image = if (direct) ScopedScreenImage(view.id, requireNotNull(rendered)) else null
        val result = JSONObject().put("frame_id", view.id).put("width", v.width).put("height", v.height)
            .put("package", frame.snapshot.activePackage).put("rotation", frame.snapshot.display.rotation)
            .put("touch_allowed", frame.canTouch).put("image_attached", direct)
            .put("elements", JSONArray(view.marks.mapIndexed { i, mark -> mark.json(i + 1).apply {
                if (!frame.full) key(frame.snapshot, mark)?.let { put("previous_change_after", hints.getString(it, null)) }
            } }))
        if (report != null) result.put("report", report.toString().take(6000))
        return result
    }

    private suspend fun inspect(view: View, args: JSONObject): JSONObject {
        val frame = view.frame
        val v = view.viewport
        val action = args.getString("action")
        val output = JSONObject().put("frame_id", view.id)
        return when (action) {
            "crop", "zoom", "grid" -> {
                val region = args.optJSONArray("region")?.let {
                    require(it.length() == 4)
                    ScreenBounds(it.getInt(0), it.getInt(1), it.getInt(2), it.getInt(3))
                } ?: ScreenBounds(0, 0, v.width, v.height)
                present(View(frame, v.crop(region, args.optDouble("scale", if (action == "zoom") 2.0 else 1.0))), args)
            }
            "pixel" -> {
                val p = v.point(args.getInt("x"), args.getInt("y"))
                output.put("argb", "#%08X".format(frame.pixels.bitmap.getPixel(p.x, p.y)))
            }
            "find_element", "find_text" -> {
                val query = args.getString("query").trim()
                require(query.isNotBlank())
                val matches = view.marks.mapIndexedNotNull { i, m ->
                    if (m.label.contains(query, true) || (action == "find_element" && m.source == query)) m.json(i + 1) else null
                }
                output.put("matches", JSONArray(matches))
            }
            "compare", "wait" -> waitFor(frame, args, action == "compare")
            else -> throw IllegalArgumentException()
        }
    }

    private suspend fun touch(view: View, args: JSONObject): JSONObject {
        val frame = view.frame
        val before = frame.snapshot
        val mode = TouchPlan.frameMode(args)
        val dynamic = mode == "dynamic"
        val service = DeviceScreenshotSource.service ?: throw Refused("ACCESSIBILITY_UNAVAILABLE")
        requireState(frame.canTouch, "VISION_CLASSIFICATION_REQUIRED")
        val element = if (args.has("element")) view.marks.getOrNull(args.getInt("element") - 1)
            ?: throw Refused("UNKNOWN_ELEMENT") else null
        val drag = args.getString("action") == "long_press_drag"
        val canShell = settings.requestShellAccess && "execute_shell_command" !in settings.disabledTools() &&
            commands.isShizukuRunning() && commands.hasShellPermission()
        val v = view.viewport
        val local = TouchPlan.parse(args, v.width, v.height, element?.center)
        val backend = args.optString("backend", local.defaultBackend(canShell, drag && !args.has("hold_ms")))
        require(backend == "accessibility" || backend == "shizuku" || backend == "shell_drag" && drag)
        requireState(backend == "accessibility" || canShell, "SHELL_UNAVAILABLE")
        val original = frame.pixels.bitmap
        val window = Viewport(frame.pixels.bounds.box(), original.width, original.height)
        val bitmapPlan = local.map { p -> v.point(p.x, p.y) }
        val physical = bitmapPlan.map { pixel -> window.point(pixel.x, pixel.y) }
        val plan = if (backend == "shizuku") physical.withContactSpacing(args.optInt("contact_interval_ms", 32))
            else physical
        requireState(plan.strokes.all { s -> s.points.all { it.x in 0 until before.display.widthPixels &&
            it.y in 0 until before.display.heightPixels } }, "OUTSIDE_DISPLAY")
        if (!frame.full) plan.blockedBy(before)?.let { throw Refused(it) }
        val confirmation = !frame.full && (frame.confirmTouch || plan.requiresConfirmation(before))
        requireState(!dynamic || !confirmation, "STRICT_FRAME_REQUIRED")
        val notice = if (dynamic && !frame.full)
            "动态画面允许像素变化，画面改变时将当前窗口截图交给视觉模型复核。接收模型：$recipients\n" else ""
        approve(before, frame.full, "触屏操作 · " + args.getString("action"),
            notice + backend + " · " + before.activePackage + "\n" + plan.strokes.joinToString("\n") {
                "起始 " + it.start + "ms，停留 " + it.hold + "ms，持续 " + it.duration + "ms " +
                    it.points.joinToString { point -> point.json().toString() }
            }, twice = true, risky = sessionApproved && confirmation)
        val remote = if (backend == "shizuku") commands.touchService() else null
        val fresh = retryCapture(before, frame.full)
        try {
            if (fresh.bounds != frame.pixels.bounds || fresh.bitmap.width != original.width ||
                fresh.bitmap.height != original.height) throw Refused("STALE_FRAME", "GEOMETRY_CHANGED")
            if (dynamic) {
                // Standard consent covers only a visually classified, non-sensitive screen.
                // Check the full window even if coordinates came from a crop.
                if (!frame.full && !original.sameAs(fresh.bitmap)) {
                    val whole = observationViewport(fresh)
                    val raw = ScreenVision.render(fresh.bitmap, whole, emptyList(), 0)
                    guard(before, false)
                    val report = classify(raw, whole, JSONObject(), false)
                    requireState(report.opt("sensitive_flow") == false, "SENSITIVE_OR_UNCLASSIFIED_SCREEN")
                    requireState(report.opt("confirm_touch") == false, "STRICT_FRAME_REQUIRED")
                    guard(before, false)
                    requireState(DeviceScreenshotSource.matchesForeground(before))
                }
            } else if (!original.sameAs(fresh.bitmap)) {
                val editors = before.nodes.filter { it.visible && it.editable && !it.redacted }
                    .mapNotNull { window.project(it.bounds) }
                val caret = live?.uiFingerprint == before.uiFingerprint &&
                    ScreenVision.caretOnly(original, fresh.bitmap, editors)
                if (!caret && !(frame.full && ScreenVision.unchangedPath(original, fresh.bitmap, bitmapPlan)))
                    throw Refused("STALE_FRAME", "PIXELS_CHANGED")
            }
        } finally { fresh.bitmap.recycle() }
        val windows = service.windows
        val target = windows.firstOrNull { it.id == before.activeWindowId } ?: throw Refused("WINDOW_GONE")
        if (target.displayId != frame.pixels.displayId || Rect().also { target.getBoundsInScreen(it) } != frame.pixels.bounds)
            throw Refused("STALE_FRAME", "GEOMETRY_CHANGED")
        for (w in windows) {
            if (w.displayId != target.displayId || w.layer <= target.layer || w.id == target.id) continue
            val bounds = Rect().also { w.getBoundsInScreen(it) }
            requireState(!plan.intersects(bounds.box()), "OCCLUDED_TARGET")
        }
        fun stillAuthorized() {
            checkSession()
            requireState(full == frame.full && DeviceScreenshotSource.service === service &&
                settings.deviceInteractionExperimentalEnabled, "ACCESS_CHANGED")
            val now = live
            requireState(now?.activeWindowId == before.activeWindowId && now?.activePackage == before.activePackage &&
                now?.display == before.display, "FOREGROUND_CHANGED")
            if (backend != "accessibility") requireState(settings.requestShellAccess && commands.hasShellPermission() &&
                "execute_shell_command" !in settings.disabledTools(), "SHELL_REVOKED")
        }
        guard(before, frame.full)
        val multi = plan.peakPointers >= 3
        val samples = if (multi && !dynamic) ScreenVision.PathSamples(original, bitmapPlan) else null
        // Consume the frame even on a partial/failed injection. Never automatically replay a gesture.
        close()
        val result = JSONObject().put("backend", backend).put("planned_peak_pointers", plan.peakPointers)
            .put("frame_mode", mode)
        if (multi || dynamic) {
            result.put("delivery_verified", false).put("verify_before_retry", true)
            if (multi && remote != null) result.put("contact_interval_ms", if (plan === physical) 0 else plan.strokes[1].start)
        }
        try {
            if (backend == "shell_drag") {
                val stroke = plan.strokes.single()
                val a = stroke.points.first()
                val b = stroke.points.last()
                val command = "input draganddrop ${a.x} ${a.y} ${b.x} ${b.y} ${stroke.duration}"
                val response = commands.executeShell(command, 15) {
                    stillAuthorized()
                    guard(before, frame.full)
                }
                if (!response.ok) return result.put("status", "SHELL_DRAG_FAILED").put("verify_before_retry", true)
            } else if (remote != null) {
                val moves = TouchEngine.inject(plan, ::stillAuthorized, remote::injectTouch)
                // Counts accepted by the input service, not proof the application received them.
                result.put("injected_move_events", moves)
            } else if (!TouchEngine.dispatch(service, plan, ::stillAuthorized)) {
                return result.put("status", "CANCELLED_OR_REJECTED").put("verify_before_retry", true)
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            checkSession()
            return result.put("status", "INPUT_INTERRUPTED_OR_DENIED").put("verify_before_retry", true)
                .put("reason", (e as? Refused)?.reason ?: "INJECTION_UNAVAILABLE")
        }
        result.put("status", if (multi || dynamic) "DISPATCHED_UNVERIFIED" else "DISPATCH_COMPLETED")
        try {
            if (dynamic) {
                // Reuse the next observation. An animated frame cannot establish stability or delivery.
                val verification = JSONObject().put("stability_wait_skipped", true)
                result.put("verification", verification)
                if (args.optBoolean("return_observation", true)) {
                    requireState(frame.full == full, "ACCESS_CHANGED")
                    result.put("observation", observe(JSONObject()))
                    val next = checkNotNull(current).frame
                    val switched = next.snapshot.activePackage != before.activePackage ||
                        next.snapshot.activeWindowId != before.activeWindowId || next.snapshot.display != before.display
                    verification.put("foreground_changed", switched)
                    if (!switched) verification.put("changed_fraction", ScreenVision.difference(frame.signature, next.signature))
                }
                return result
            }
            val outcome = waitFor(frame, args, samples = samples)
            result.put("verification", outcome)
            if (element != null && outcome.optBoolean("changed") && !frame.full)
                remember(before, element, args.getString("action"))
            if (args.optBoolean("return_observation", true)) {
                requireState(frame.full == full, "ACCESS_CHANGED")
                result.put("observation", observe(JSONObject()))
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            checkSession()
            result.put("observation_error", (e as? Refused)?.reason ?: "OBSERVATION_UNAVAILABLE")
        }
        return result
    }

    // Remember only an opaque app/control identity and a gesture name. Never persist screenshots,
    // typed values, screen labels, coordinates, or authorizations. Hints never execute.
    private val hints = context.getSharedPreferences("mobile_control_hints", Context.MODE_PRIVATE)
    private fun key(snapshot: ScreenSnapshot, mark: Mark): String? {
        val node = snapshot.nodes.firstOrNull { it.handle == mark.handle } ?: return null
        val resource = node.resourceId?.takeIf { it.isNotBlank() } ?: return null
        if (node.editable || node.redacted || node.password || node.accessibilityDataSensitive) return null
        return TextInputPolicy.fingerprint(snapshot.activePackage + "|" + resource + "|" + node.role)
    }
    private fun remember(snapshot: ScreenSnapshot, mark: Mark, action: String) {
        val key = key(snapshot, mark) ?: return
        val edit = hints.edit()
        if (hints.all.size >= 256) edit.remove(hints.all.keys.first())
        edit.putString(key, action).apply()
    }

    private suspend fun waitFor(frame: Frame, args: JSONObject, once: Boolean = false,
        samples: ScreenVision.PathSamples? = null): JSONObject {
        var pathChanges: List<Int?>? = null
        var switchedWindow = false
        val condition = args.optString("until", "stable")
        val query = args.optString("query")
        require(condition in listOf("changed", "stable", "text_visible") && (condition != "text_visible" || query.isNotBlank()))
        val end = SystemClock.elapsedRealtime() + args.optInt("timeout_ms", 2500).coerceIn(400, 10000)
        var previous: IntArray? = null
        var changed = false
        var stable = false
        var matched = false
        var difference = 0.0
        do {
            checkSession()
            val snapshot = live
            if (snapshot == null) {
                if (once) throw Refused("FOREGROUND_UNAVAILABLE")
                delay(100)
                continue
            }
            if (snapshot.activePackage != frame.snapshot.activePackage || snapshot.activeWindowId != frame.snapshot.activeWindowId) {
                switchedWindow = true
                pathChanges = null
                changed = true
                matched = condition == "changed"
                break
            }
            val pixels = try { capture(snapshot, frame.full) } catch (e: Refused) {
                if (e.reason != "STALE_FRAME" || once) throw e
                previous = null
                delay(100)
                continue
            }
            try {
                val sig = ScreenVision.signature(pixels.bitmap)
                difference = ScreenVision.difference(frame.signature, sig)
                pathChanges = if (samples != null && pixels.bounds == frame.pixels.bounds &&
                    snapshot.display == frame.snapshot.display) samples.changes(pixels.bitmap) else null
                changed = difference > 0 || snapshot.uiFingerprint != frame.snapshot.uiFingerprint ||
                    pathChanges?.any { (it ?: 0) > 0 } == true
                stable = previous?.let { ScreenVision.difference(it, sig) < .003 } == true
                previous = sig
                matched = when (condition) {
                    "changed" -> changed
                    "text_visible" -> snapshot.nodes.any { node ->
                        node.visible && !node.redacted && node.windowId == snapshot.activeWindowId &&
                            node.packageName == snapshot.activePackage &&
                            listOf(node.text, node.contentDescription, node.hintText).any { it?.contains(query, true) == true }
                    }
                    else -> stable
                }
            } finally { pixels.bitmap.recycle() }
        } while (!once && !matched && SystemClock.elapsedRealtime() < end)
        return JSONObject().put("changed", changed).put("stable", stable).put("matched", matched)
            .put("changed_fraction", difference).put("timed_out", !once && !matched).apply {
                if (samples != null) {
                    put("foreground_changed", switchedWindow)
                    pathChanges?.let { put("changed_path_samples", JSONArray(it)).put("samples_per_path", 4) }
                }
            }
    }
}
