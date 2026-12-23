package com.yukisoffd.lyracode

import android.app.UiAutomation
import android.content.Intent
import com.yukisoffd.lyracode.interaction.overlay.ManualControlActionReceiver
import com.yukisoffd.lyracode.interaction.overlay.ManualControlOverlayProtocol
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Color
import android.view.MotionEvent
import android.view.View
import com.yukisoffd.lyracode.data.AppSettings
import com.yukisoffd.lyracode.data.ConversationStore
import com.yukisoffd.lyracode.interaction.agent.DeviceAgentFactory
import com.yukisoffd.lyracode.interaction.agent.MainDeviceRun
import com.yukisoffd.lyracode.ai.ToolApprovalDecision
import com.yukisoffd.lyracode.data.ApiProfile
import com.yukisoffd.lyracode.interaction.mobile.*
import com.yukisoffd.lyracode.interaction.perception.ActionSnapshotSource
import com.yukisoffd.lyracode.interaction.perception.SnapshotCaptureResult
import com.yukisoffd.lyracode.interaction.session.*
import com.yukisoffd.lyracode.system.SystemCommandExecutor
import com.yukisoffd.lyracode.interaction.model.ScreenBounds
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger
import android.os.SystemClock
import android.util.Base64
import android.view.WindowManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yukisoffd.lyracode.interaction.fixture.DeviceTextFixtureActivity
import com.yukisoffd.lyracode.interaction.perception.DeviceScreenshotSource
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Uses only the synthetic fixture, never uploads a screenshot or reads a user's app. */
@RunWith(AndroidJUnit4::class)
class DeviceScreenshotInstrumentedTest {
    private suspend fun exerciseFrameSession(startAnimation: () -> Unit) = coroutineScope {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = AppSettings(app)
        val original = settings.deviceInteractionExperimentalEnabled
        val snapshot = (ActionSnapshotSource(requireNotNull(DeviceScreenshotSource.service)).capture()
            as SnapshotCaptureResult.Success).snapshot
        assertEquals(app.packageName, snapshot.activePackage)
        val profile = ApiProfile("fake", "offline fixture", "", "", selectedModel = "test", savedModels = listOf("test"))
        var classification = """{"sensitive_flow":false,"confirm_touch":false}"""
        val mobile = MobileComputer(app, settings, SystemCommandExecutor(app, settings), profile,
            true, profile to "test", {}) { _, _, _, _, _ -> classification }
        settings.deviceInteractionExperimentalEnabled = true
        ManualControlController.start()
        ManualControlController.publish(snapshot)
        ManualControlController.updateChat(DeviceChatState(running = true))
        val approvals = launch {
            while (isActive) {
                ManualControlController.state.value.approval?.let {
                    check(it.packageName == app.packageName)
                    DeviceApprovalBroker.respond(it.id, true)
                }
                delay(30)
            }
        }
        try {
            withTimeout(30000) {
                val raw = mobile.execute("device_screen", JSONObject().put("action", "observe"))
                assertTrue(raw, raw.startsWith("{"))
                assertTrue(raw, JSONObject(raw).getBoolean("touch_allowed"))
                val frame = JSONObject(raw).getString("frame_id")
                assertEquals(frame, mobile.pendingImage()?.frameId)
                assertFalse(raw.contains("base64"))
                val crop = JSONObject(mobile.execute("device_screen", JSONObject(
                    """{"action":"zoom","region":[50,150,250,350],"scale":2}""").put("frame_id", frame)))
                val tap = JSONObject("""{"action":"tap","x":200,"y":200}""").put("frame_id", frame)
                assertTrue(mobile.execute("device_touch", tap).contains("STALE_FRAME"))
                tap.put("frame_id", crop.getString("frame_id"))
                val reply = mobile.execute("device_touch", tap)
                assertTrue(reply, reply.startsWith("{"))
                val result = JSONObject(reply)
                assertEquals(reply, "DISPATCH_COMPLETED", result.optString("status"))
                assertTrue(reply, result.optJSONObject("verification")?.optBoolean("stable") == true)
                assertTrue(reply, result.has("observation"))
                assertTrue(mobile.execute("device_touch", tap).contains("STALE_FRAME"))
                val nextId = result.getJSONObject("observation").getString("frame_id")
                val moving = JSONObject("""{"action":"swipe","from":[120,300],"to":[360,300]}""")
                    .put("frame_id", nextId)
                startAnimation()
                delay(450)
                val strict = mobile.execute("device_touch", moving)
                assertTrue(strict, strict.contains("STALE_FRAME") && strict.contains("PIXELS_CHANGED"))
                moving.put("frame_mode", "dynamic")
                assertTrue(mobile.execute("device_touch", moving.put("frame_id", frame)).contains("STALE_FRAME"))
                moving.put("frame_id", nextId)
                classification = """{"sensitive_flow":true,"confirm_touch":false}"""
                assertTrue(mobile.execute("device_touch", moving).contains("SENSITIVE_OR_UNCLASSIFIED_SCREEN"))
                classification = """{"sensitive_flow":false,"confirm_touch":true}"""
                assertTrue(mobile.execute("device_touch", moving).contains("STRICT_FRAME_REQUIRED"))
                classification = """{"sensitive_flow":false,"confirm_touch":false}"""
                val response = mobile.execute("device_touch", moving)
                assertTrue(response, response.startsWith("{"))
                val game = JSONObject(response)
                assertEquals(response, "DISPATCHED_UNVERIFIED", game.getString("status"))
                assertEquals("dynamic", game.getString("frame_mode"))
                assertTrue(game.getJSONObject("verification").getBoolean("stability_wait_skipped"))
                assertFalse(game.getJSONObject("verification").getBoolean("foreground_changed"))
                val next = game.getJSONObject("observation").getString("frame_id")
                assertNotEquals(nextId, next)
                assertEquals(next, mobile.pendingImage()?.frameId)
                assertTrue(mobile.execute("device_touch", moving).contains("STALE_FRAME"))
                val fingers = org.json.JSONArray()
                for (x in listOf(100, 220, 340)) {
                    fingers.put(JSONObject().put("path", org.json.JSONArray("[[$x,300],[$x,500]]")))
                }
                val chord = JSONObject().put("frame_mode", "dynamic").put("action", "multi_touch")
                    .put("fingers", fingers).put("backend", "accessibility").put("frame_id", next)
                    .put("return_observation", false)
                val multi = JSONObject(mobile.execute("device_touch", chord))
                assertEquals(multi.toString(), "DISPATCHED_UNVERIFIED", multi.getString("status"))
                assertEquals(3, multi.getInt("planned_peak_pointers"))
                assertFalse(multi.has("observation"))
                assertNull(mobile.pendingImage())
            }
        } finally {
            approvals.cancelAndJoin()
            mobile.close()
            ManualControlController.stop()
            settings.deviceInteractionExperimentalEnabled = original
        }
    }

    @Test fun caretAndAnimationDoNotHideTargetChanges() {
        val source = Bitmap.createBitmap(500, 700, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.WHITE)
        val after = source.copy(Bitmap.Config.ARGB_8888, true)
        val paint = Paint().apply { color = Color.BLACK }
        val canvas = Canvas(after)
        canvas.drawRect(60f, 40f, 63f, 90f, paint)
        val fields = listOf(ScreenBounds(10, 20, 400, 110))
        assertTrue(ScreenVision.caretOnly(source, after, fields))
        assertFalse(ScreenVision.caretOnly(source, after, emptyList()))
        val plan = TouchPlan(listOf(Stroke(listOf(Point(240, 500)), 0, 60)))
        canvas.drawRect(100f, 160f, 300f, 230f, paint)
        assertFalse(ScreenVision.caretOnly(source, after, fields))
        assertTrue(ScreenVision.unchangedPath(source, after, plan))
        canvas.drawRect(230f, 498f, 255f, 510f, paint)
        assertFalse(ScreenVision.unchangedPath(source, after, plan))
        source.recycle()
        after.recycle()
    }

    private suspend fun exerciseMainApproval() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = AppSettings(app)
        val original = settings.deviceInteractionExperimentalEnabled
        val profile = ApiProfile("fixture", "offline", "", "", selectedModel = "test", savedModels = listOf("test"))
        val store = ConversationStore(app)
        val agent = DeviceAgentFactory.create(app, settings, store, null)
        var approvals = 0
        val run = MainDeviceRun(app, settings, agent, 100, profile) {
            approvals++
            ToolApprovalDecision(true)
        }
        settings.deviceInteractionExperimentalEnabled = true
        try {
            val args = JSONObject().put("reason", "test fixture")
            assertTrue(run.execute("device_observe", JSONObject()).startsWith("BLOCKED"))
            assertEquals(0, approvals)
            val starts = coroutineScope {
                List(2) { async(Dispatchers.Default) { run.execute("device_start", args) } }.awaitAll()
            }
            assertEquals(1, starts.count { it.startsWith("DEVICE_CONTROL_ACTIVE") })
            assertEquals(1, starts.count { it == "DEVICE_CONTROL_ALREADY_ACTIVE" })
            assertEquals(1, approvals)
            val token = requireNotNull(ManualControlController.state.value.mainDeviceOwner)
            val caps = JSONObject(run.execute("device_get_capabilities", JSONObject()))
            assertTrue(caps.toString(), caps.getJSONObject("mobile_computer_use").getBoolean("still_frames"))
            // Standard mode does not publish Lyra's own foreground window. Waiting for the
            // initial frame may time out after 2.2 s; that must not release control.
            if (!caps.optBoolean("full_access_enabled") && ManualControlController.state.value.latestSnapshot == null) {
                val waiting = run.execute("device_screen", JSONObject().put("action", "observe"))
                assertTrue(waiting, waiting.contains("NO_FOREGROUND_SNAPSHOT"))
            }
            delay(2500)
            val receiver = ManualControlActionReceiver()
            receiver.onReceive(app, Intent(ManualControlOverlayProtocol.SERVICE_STATE)
                .putExtra(ManualControlOverlayProtocol.EXTRA_RUNNING, false))
            receiver.onReceive(app, Intent(ManualControlOverlayProtocol.COMMAND_STOP))
            receiver.onReceive(app, Intent(ManualControlOverlayProtocol.COMMAND_PAUSE))
            delay(2500)
            assertEquals(token, ManualControlController.state.value.mainDeviceOwner)
            assertEquals("DEVICE_CONTROL_ALREADY_ACTIVE", run.execute("device_start", args))
            assertEquals(1, approvals)
            val automation = InstrumentationRegistry.getInstrumentation()
                .getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
            val screenshot = automation.takeScreenshot()
            val software = screenshot.copy(Bitmap.Config.ARGB_8888, false)
            val color = software.getPixel(1, software.height / 2)
            software.recycle()
            screenshot.recycle()
            if (android.provider.Settings.canDrawOverlays(app)) {
                assertTrue("Blue edge missing: " + Integer.toHexString(color), Color.blue(color) - Color.red(color) > 50)
            }
            val service = requireNotNull(DeviceScreenshotSource.service)
            assertFalse(service.windows.any { it.title == "LyraDeviceEdge" &&
                it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY })
            assertTrue(com.yukisoffd.lyracode.interaction.service.AccessibilityConnection.isEnabledInSystem(app))

            // The synthetic test activity belongs to Lyra, so publish its snapshot explicitly.
            val snapshot = (ActionSnapshotSource(service).capture() as SnapshotCaptureResult.Success).snapshot
            assertEquals(app.packageName, snapshot.activePackage)
            ManualControlController.publish(snapshot)
            val mobile = MobileComputer(app, settings, SystemCommandExecutor(app, settings), profile,
                true, profile to "test", { check(ManualControlController.state.value.mainDeviceOwner == token) },
                token) { _, _, _, _, _ -> """{"sensitive_flow":false,"confirm_touch":false}""" }
            val previousFrame = try {
                withTimeout(20_000) {
                    // No approval responder is present. An accidental per-step dialog times out here.
                    var observation = JSONObject(mobile.execute("device_screen", JSONObject().put("action", "observe")))
                    repeat(2) {
                        delay(2500)
                        val tap = JSONObject("""{"action":"tap","x":200,"y":250}""")
                            .put("frame_id", observation.getString("frame_id"))
                        val raw = mobile.execute("device_touch", tap)
                        assertTrue(raw, raw.startsWith("{"))
                        val result = JSONObject(raw)
                        assertEquals(raw, "DISPATCH_COMPLETED", result.optString("status"))
                        observation = result.getJSONObject("observation")
                    }
                    observation.getString("frame_id")
                }
            } finally { mobile.close() }
            assertEquals(1, approvals)
            // This tool instance has never seen the offline test driver's frame. It must
            // produce a new frame of its own and must not dispatch the stale tap.
            val staleOnFixture = JSONObject(run.execute("device_touch",
                JSONObject("""{"action":"tap","x":150,"y":350}""").put("frame_id", previousFrame)))
            assertEquals("STALE_FRAME", staleOnFixture.getString("status"))
            assertFalse(staleOnFixture.getBoolean("dispatched"))
            assertTrue(staleOnFixture.toString(), staleOnFixture.has("observation"))
            val oldFrame = staleOnFixture.getJSONObject("observation").getString("frame_id")
            assertNotEquals(previousFrame, oldFrame)
            assertSame(service, DeviceScreenshotSource.service)
            val concurrent = coroutineScope {
                listOf("device_get_capabilities", "device_observe").map { tool ->
                    async(Dispatchers.Default) { run.execute(tool, JSONObject()) }
                }.awaitAll()
            }
            assertTrue(concurrent.first().contains("mobile_computer_use"))
            assertTrue(concurrent.last().contains("UNTRUSTED_SCREEN_CONTENT"))
            if (InstrumentationRegistry.getArguments().getString("disposableTarget") == "true") {
                val home = run.execute("device_navigate", JSONObject().put("target", "home"))
                assertTrue(home, home.startsWith("NAVIGATION_REQUESTED"))
                withTimeout(7000) {
                    while (ManualControlController.state.value.latestSnapshot?.activePackage?.let { it != app.packageName } != true) delay(100)
                }
                delay(3000)
                val output = run.execute("device_observe", JSONObject())
                assertTrue(output.take(80), output.contains("UNTRUSTED_SCREEN_CONTENT"))
            }
            run.execute("device_finish", JSONObject())
            assertNull(ManualControlController.state.value.mainDeviceOwner)
            assertFalse(run.active)
            assertTrue(run.execute("device_start", args).startsWith("DEVICE_CONTROL_ACTIVE"))
            assertNotEquals(token, ManualControlController.state.value.mainDeviceOwner)
            assertEquals(2, approvals)
            if (InstrumentationRegistry.getArguments().getString("disposableTarget") == "true") {
                withTimeout(7000) { while (ManualControlController.state.value.latestSnapshot == null) delay(100) }
                val stale = JSONObject(run.execute("device_touch",
                    JSONObject("""{"action":"tap","x":150,"y":350}""").put("frame_id", oldFrame)))
                assertEquals("STALE_FRAME", stale.getString("status"))
                assertFalse(stale.getBoolean("dispatched"))
                assertTrue(stale.toString(), stale.has("observation"))
                assertNotEquals(oldFrame, stale.getJSONObject("observation").getString("frame_id"))
                assertEquals(2, approvals)
            }
            ManualControlController.stop()
            val stopped = run.execute("device_get_capabilities", JSONObject())
            assertTrue(stopped, stopped.contains("DEVICE_CONTROL_REVOKED (SESSION_RELEASED)"))
            assertTrue(run.execute("device_start", args).startsWith("DEVICE_CONTROL_ACTIVE"))
            assertEquals(3, approvals)
        } finally {
            run.close()
            settings.deviceInteractionExperimentalEnabled = original
            store.close()
        }
    }

    /** Exercise the real main-chat loop with a local streaming model slower than the reported 2.2 s. */
    private suspend fun exerciseModelRounds() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = AppSettings(app)
        val original = settings.deviceInteractionExperimentalEnabled
        val pure = settings.purePromptMode
        fun call(id: String, name: String, args: JSONObject = JSONObject()) =
            JSONObject().put("content", "").put("tool_calls", org.json.JSONArray().put(JSONObject()
                .put("index", 0).put("id", id).put("type", "function")
                .put("function", JSONObject().put("name", name).put("arguments", args.toString()))))
        val responses = listOf(
            call("a", "device_start", JSONObject().put("reason", "Check the test launcher")),
            call("b", "device_get_capabilities"),
            call("c", "device_observe"),
            call("d", "device_finish", JSONObject().put("summary", "done")),
            JSONObject().put("content", "done"),
        )
        try {
            settings.deviceInteractionExperimentalEnabled = true
            settings.purePromptMode = false
            ModelFixture(responses, responseDelayMs = 2800).use { server ->
                ConversationStore(app, inMemory = true).use { store ->
                    val profile = ApiProfile("rounds", "local", "", "http://127.0.0.1:${server.port}/v1",
                        selectedModel = "fixture", savedModels = listOf("fixture"), enabledModels = listOf("fixture"))
                    val id = store.createConversation(profile.id, profile.selectedModel)
                    val agent = DeviceAgentFactory.create(app, settings, store, null)
                    var approvals = 0
                    agent.mainDeviceApproval = { request ->
                        assertEquals("device_start", request.toolName)
                        approvals++
                        ToolApprovalDecision(true)
                    }
                    agent.chat(id, "Check the launcher", profile, profile.selectedModel, propagateErrors = true) {}
                    val outputs = store.messages(id).filter { it.role == "tool" }.map { it.content }
                    assertEquals(1, approvals)
                    assertEquals(4, outputs.size)
                    assertTrue(outputs[0].startsWith("DEVICE_CONTROL_ACTIVE"))
                    assertTrue(outputs[1].contains("mobile_computer_use"))
                    assertTrue(outputs[2].take(80), outputs[2].contains("UNTRUSTED_SCREEN_CONTENT"))
                    assertTrue(outputs[3].contains("DEVICE_CONTROL_FINISHED"))
                    assertNull(ManualControlController.state.value.mainDeviceOwner)
                    assertEquals(5, server.requests.size)
                }
            }
        } finally {
            settings.purePromptMode = pure
            settings.deviceInteractionExperimentalEnabled = original
        }
    }

    @Test fun zoomOnSyntheticImage() {
        val source = Bitmap.createBitmap(800, 240, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(source)
        canvas.drawColor(Color.WHITE)
        canvas.drawText("Lyra 123", 90f, 135f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 86f
            color = Color.BLACK
        })
        val view = Viewport(ScreenBounds(0, 0, 800, 240), 800, 240)
            .crop(ScreenBounds(50, 0, 550, 200), 2.0)
        val rendered = ScreenVision.render(source, view, emptyList(), 100)
        val bytes = Base64.decode(rendered.substringAfter(','), Base64.NO_WRAP)
        val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertEquals(1000, image.width)
        assertEquals(400, image.height)
        image.recycle()
        source.recycle()
    }

    private suspend fun exerciseMultiTouch(scenario: ActivityScenario<DeviceTextFixtureActivity>, automation: UiAutomation) {
        val service = requireNotNull(DeviceScreenshotSource.service)
        for (timed in listOf(false, true)) {
            for ((count, distance, duration) in listOf(Triple(2, 40, 250), Triple(3, 40, 250),
                Triple(3, 200, 600), Triple(4, 200, 600))) {
                val paths = mutableMapOf<Int, MutableList<Float>>()
                val endpoints = mutableMapOf<Int, Float>()
                val finished = CompletableDeferred<Int>()
                scenario.onActivity { activity ->
                    activity.setContentView(View(activity).apply {
                        setBackgroundColor(Color.WHITE)
                        setOnTouchListener { _, event ->
                            val action = event.actionMasked
                            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
                                val i = event.actionIndex
                                paths[event.getPointerId(i)] = mutableListOf(event.getY(i))
                            }
                            if (action == MotionEvent.ACTION_MOVE && event.pointerCount == count) {
                                for (i in 0 until count) {
                                    val path = paths.getValue(event.getPointerId(i))
                                    for (h in 0 until event.historySize) path.add(event.getHistoricalY(i, h))
                                    path.add(event.getY(i))
                                }
                            }
                            if (action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_UP) {
                                val i = event.actionIndex
                                endpoints[event.getPointerId(i)] = event.getY(i)
                            }
                            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) finished.complete(action)
                            true
                        }
                    })
                }
                delay(200)
                val fingers = org.json.JSONArray()
                repeat(count) {
                    val x = 90 + 110 * it
                    fingers.put(JSONObject().put("path", org.json.JSONArray("[[$x,300],[$x,${300 + distance}]]")))
                }
                val plan = TouchPlan.parse(JSONObject().put("action", "multi_touch").put("fingers", fingers)
                    .put("duration_ms", duration), 600, 800)
                if (timed) {
                    val prepared = if (duration == 600) plan.withContactSpacing(200) else plan
                    val moves = TouchEngine.inject(prepared, {}) { event -> automation.injectInputEvent(event, true) }
                    assertEquals((duration + 15) / 16, moves)
                } else assertTrue(TouchEngine.dispatch(service, plan) {})
                val end = withTimeout(3000) { finished.await() }
                val trace = "timed=$timed fingers=$count distance=$distance duration=$duration end=$end " +
                    paths.values.map { "samples=${it.distinct().size} dy=${it.last() - it.first()}" }
                android.util.Log.i("LyraTouchTest", trace)
                assertEquals(trace, MotionEvent.ACTION_UP, end)
                assertEquals(trace, count, paths.size)
                paths.forEach { (id, path) ->
                    assertTrue(trace, path.distinct().size >= 6)
                    assertTrue(trace, path.last() - path.first() >= distance * .85f)
                    assertEquals(trace, distance.toFloat(), endpoints.getValue(id) - path.first(), 2f)
                }
            }
        }
    }

    @Test fun capturesOnlyTargetWindowAndRejectsSecureWindow() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val resolver = instrumentation.targetContext.contentResolver
        val key = android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        val original = android.provider.Settings.Secure.getString(resolver, key).orEmpty()
        val component = "${instrumentation.targetContext.packageName}/com.yukisoffd.lyracode.interaction.service.LyraAccessibilityService"
        assertTrue("Enable Lyra accessibility before running screenshot integration tests", component in original.split(':'))
        automation.adoptShellPermissionIdentity(android.Manifest.permission.WRITE_SECURE_SETTINGS)
        try {
            // Instrumentation force-stops the target process, leaving this already-enabled service
            // in Android's crashed set. Rebind it without changing any other enabled service.
            android.provider.Settings.Secure.putString(resolver, key, original.split(':').filterNot { it == component }.joinToString(":"))
            SystemClock.sleep(350)
        } finally {
            android.provider.Settings.Secure.putString(resolver, key, original)
            automation.dropShellPermissionIdentity()
        }
        ActivityScenario.launch(DeviceTextFixtureActivity::class.java).use { scenario ->
            withTimeout(8000) { while (DeviceScreenshotSource.service == null) delay(100) }
            SystemClock.sleep(600)
            val root = automation.rootInActiveWindow
            assertEquals(instrumentation.targetContext.packageName, root.packageName.toString())
            val windowId = root.windowId
            val frame = withTimeout(5000) { DeviceScreenshotSource.capture(windowId) }
            val bytes = Base64.decode(frame.dataUrl.substringAfter(','), Base64.NO_WRAP)
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            assertNotNull(bitmap)
            assertEquals(bitmap.width, frame.width)
            assertEquals(bitmap.height, frame.height)
            assertTrue(frame.width > 0 && frame.height > 0)
            bitmap.recycle()
            scenario.onActivity { it.findViewById<android.widget.EditText>(R.id.device_fixture_draft).requestFocus() }
            delay(500)
            val native = (ActionSnapshotSource(requireNotNull(DeviceScreenshotSource.service)).capture()
                as SnapshotCaptureResult.Success).snapshot
            val field = native.nodes.first { it.resourceId?.endsWith("device_fixture_draft") == true }
            val selected = com.yukisoffd.lyracode.interaction.action.NativeSelection.select(native, field.handle,
                0, 2, false) {}
            assertTrue(selected, selected.contains("selection_verified"))
            scenario.onActivity {
                val editor = it.findViewById<android.widget.EditText>(R.id.device_fixture_draft)
                assertEquals(0, editor.selectionStart)
                assertEquals(2, editor.selectionEnd)
                assertEquals("原始内容", editor.text.toString())
            }
            val maxPointers = AtomicInteger()
            val upCount = AtomicInteger()
            scenario.onActivity { activity ->
                activity.setContentView(View(activity).apply {
                    setBackgroundColor(Color.WHITE)
                    setOnTouchListener { _, event ->
                        maxPointers.updateAndGet { maxOf(it, event.pointerCount) }
                        if (event.actionMasked == MotionEvent.ACTION_UP) upCount.incrementAndGet()
                        true
                    }
                })
            }
            delay(600)
            val service = requireNotNull(DeviceScreenshotSource.service)
            val pinch = TouchPlan.parse(JSONObject("""{"action":"pinch","center":[200,400],"scale":2,"radius":60}"""),
                frame.width, frame.height)
            assertTrue(TouchEngine.dispatch(service, pinch) {})
            delay(200)
            assertEquals(2, maxPointers.get())
            assertEquals(1, upCount.get())
            val drag = TouchPlan.parse(JSONObject("""{"action":"long_press_drag","from":[150,300],"to":[300,450]}"""),
                frame.width, frame.height)
            assertTrue(TouchEngine.dispatch(service, drag) {})
            delay(200)
            assertEquals(2, upCount.get())
            val gameUps = AtomicInteger()
            val gamePointers = AtomicInteger()
            exerciseFrameSession {
                scenario.onActivity { activity ->
                    activity.setContentView(object : View(activity) {
                        override fun onDraw(canvas: Canvas) {
                            canvas.drawColor(Color.rgb(0, (SystemClock.uptimeMillis() % 256).toInt(), 90))
                            postInvalidateOnAnimation()
                        }
                        override fun onTouchEvent(event: MotionEvent): Boolean {
                            gamePointers.updateAndGet { maxOf(it, event.pointerCount) }
                            if (event.actionMasked == MotionEvent.ACTION_UP) gameUps.incrementAndGet()
                            return true
                        }
                    })
                }
            }
            assertEquals(3, upCount.get())
            withTimeout(2000) { while (gameUps.get() < 2) delay(20) }
            assertEquals(2, gameUps.get())
            assertEquals(3, gamePointers.get())
            exerciseMultiTouch(scenario, automation)
            scenario.onActivity { it.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) }
            SystemClock.sleep(1500)
            val denied = runCatching { withTimeout(5000) { DeviceScreenshotSource.capture(windowId) } }
            assertTrue("Secure windows must never have a screenshot fallback", denied.isFailure)
            assertFalse(denied.exceptionOrNull() is TimeoutCancellationException)
            scenario.onActivity { it.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
            delay(400)
            exerciseMainApproval()
            if (InstrumentationRegistry.getArguments().getString("disposableTarget") == "true") exerciseModelRounds()
        }
    }
}
