package com.yukisoffd.lyracode.interaction

import com.yukisoffd.lyracode.ai.ScopedScreenImage
import com.yukisoffd.lyracode.interaction.mobile.*
import com.yukisoffd.lyracode.interaction.model.ScreenBounds
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MobileComputerTest {
    @Test fun nestedCropMapsToOriginalWindowWithoutAccumulatingOffsets() {
        val view = Viewport(ScreenBounds(0, 0, 1440, 3200), 720, 1600)
        val zoom = view.crop(ScreenBounds(500, 0, 720, 240), 4.0)
        assertEquals(880, zoom.width)
        assertEquals(Point(1220, 240), zoom.point(440, 480))
        val nested = zoom.crop(ScreenBounds(400, 400, 480, 560), 2.0)
        assertEquals(Point(1220, 240), nested.point(80, 160))
        val window = Viewport(ScreenBounds(12, 80, 1452, 3280), 1440, 3200)
        assertEquals(Point(1232, 320), window.point(1220, 240))
        assertEquals(ScreenBounds(0, 0, 160, 320), nested.project(nested.source))
        assertNull(nested.project(ScreenBounds(0, 0, 100, 100)))
        assertThrows(IllegalArgumentException::class.java) { zoom.point(880, 0) }
        assertThrows(IllegalArgumentException::class.java) { zoom.crop(ScreenBounds(0, 0, 881, 2), 1.0) }
    }

    private fun parse(json: String) = TouchPlan.parse(JSONObject(json), 400, 600)
    @Test fun pinchAndRotationUseTwoSimultaneousPointers() {
        val pinch = parse("""{"action":"pinch","center":[200,300],"scale":2,"radius":50}""")
        assertEquals(2, pinch.strokes.size)
        assertEquals(Point(300, 300), pinch.strokes[0].points.last())
        assertEquals(Point(100, 300), pinch.strokes[1].points.last())
        val rotate = parse("""{"action":"rotate","center":[200,300],"degrees":90,"radius":50}""")
        assertEquals(Point(200, 350), rotate.strokes[0].points.last())
        assertEquals(Point(200, 250), rotate.strokes[1].points.last())
    }

    @Test fun onlyOverlappingThreeOrMoreFingersPreferAuthorizedTimedInjection() {
        fun stroke(start: Int) = Stroke(listOf(Point(1, 1), Point(1, 41)), start, 250)
        val two = TouchPlan(listOf(stroke(0), stroke(0), stroke(250)))
        assertEquals(2, two.peakPointers)
        assertEquals("accessibility", two.defaultBackend(true, false))
        val three = TouchPlan(listOf(stroke(0), stroke(0), stroke(249)))
        assertEquals(3, three.peakPointers)
        assertEquals("shizuku", three.defaultBackend(true, false))
        assertEquals("accessibility", three.defaultBackend(false, false))
    }

    @Test fun spacedContactsKeepMovementAlignedAndRespectExplicitSequences() {
        fun stroke(x: Int) = Stroke(listOf(Point(x, 20), Point(x, 220)), 0, 600)
        val plan = TouchPlan(List(4) { stroke(20 + 50 * it) })
        val adjusted = plan.withContactSpacing(32)
        assertEquals(listOf(0, 32, 64, 96), adjusted.strokes.map { it.start })
        assertTrue(adjusted.strokes.all { it.start + it.hold == 128 && it.duration == 600 && it.end == 728 })
        assertEquals(4, adjusted.peakPointers)
        assertEquals(plan.strokes.map { it.points }, adjusted.strokes.map { it.points })
        assertSame(plan, plan.withContactSpacing(0))
        val timed = TouchPlan(plan.strokes.dropLast(1) + stroke(200).copy(start = 100))
        assertSame(timed, timed.withContactSpacing(32))
        val two = TouchPlan(plan.strokes.take(2))
        assertSame(two, two.withContactSpacing(32))
        val taps = TouchPlan(plan.strokes.map { it.copy(points = it.points.take(1)) })
        assertSame(taps, taps.withContactSpacing(32))
        assertThrows(IllegalArgumentException::class.java) { plan.withContactSpacing(-1) }
        val chrome = plan.withContactSpacing(200)
        assertEquals(listOf(0, 200, 400, 600), chrome.strokes.map { it.start })
        assertTrue(chrome.strokes.all { it.start + it.hold == 632 && it.duration == 600 })
        assertThrows(IllegalArgumentException::class.java) { plan.withContactSpacing(201) }
    }

    @Test fun dynamicFrameModeIsExplicitAndCoordinateOnly() {
        assertEquals("strict", TouchPlan.frameMode(JSONObject()))
        val args = JSONObject().put("frame_mode", "dynamic")
        assertEquals("dynamic", TouchPlan.frameMode(args))
        assertThrows(IllegalArgumentException::class.java) { TouchPlan.frameMode(args.put("element", 1)) }
        assertThrows(IllegalArgumentException::class.java) { TouchPlan.frameMode(JSONObject().put("frame_mode", "skip")) }
    }

    @Test fun timeAndCoordinateValidationRejectUnsafePaths() {
        for (json in listOf(
            """{"action":"gesture","fingers":[]}""",
            """{"action":"tap","x":1,"y":600}""",
            """{"action":"curve","path":[[20,30],[-5,80]]}""",
            """{"action":"long_press_drag","from":[5,6],"to":[9,10],"duration_ms":-1}""",
            """{"action":"pinch","center":[0,0],"scale":5}""",
            """{"action":"gesture","fingers":[{"start_ms":5000,"duration_ms":6000,"path":[[20,30]]}]}"""
        )) assertThrows(IllegalArgumentException::class.java) { parse(json) }
        assertEquals(Point(399, 599), parse("""{"action":"click","x":1,"y":1,"units":"normalized"}""").strokes.single().points.single())
    }

    @Test fun allFingersAndSegmentsAreChecked() {
        val plan = parse("""{"action":"multi_touch","fingers":[{"path":[[0,0]]},{"start_ms":20,"path":[[50,50],[300,300]]}]}""")
        assertEquals(20, plan.strokes.last().start)
        assertTrue(plan.intersects(ScreenBounds(155,155,157,157)))
        assertTrue(plan.intersects(ScreenBounds(300,300,320,320)))
        assertFalse(plan.intersects(ScreenBounds(155,100,157,120)))
        assertTrue(plan.intersects(ScreenBounds(0,0,1,1)))
    }

    @Test fun schemaExposesScreenAndTouchWithRequiredFrame() {
        val definitions = MobileToolSchema.definitions().map { it.getJSONObject("function") }
        assertEquals(listOf("device_screen", "device_touch"), definitions.map { it.getString("name") })
        val schema = definitions.last().getJSONObject("parameters")
        assertEquals("frame_id", schema.getJSONArray("required").getString(1))
        assertEquals("array", schema.getJSONObject("properties").getJSONObject("fingers").getString("type"))
        val props = schema.getJSONObject("properties")
        assertEquals(200, props.getJSONObject("contact_interval_ms").getInt("maximum"))
        assertEquals("dynamic", props.getJSONObject("frame_mode").getJSONArray("enum").getString(1))
    }

    @Test fun requestImagesAreProviderSpecificAndPreserveToolResults() {
        val image = ScopedScreenImage("frame-1", "data:image/png;base64,QUJD")
        val chat = JSONArray()
        image.appendOpenAi(chat)
        assertTrue(chat.toString().contains("frame-1"))
        assertTrue(chat.toString().contains("image_url"))
        val anthropic = JSONArray("""[{"role":"user","content":[{"type":"tool_result"}]}]""")
        image.appendAnthropic(anthropic)
        assertEquals(1, anthropic.length())
        val parts = anthropic.getJSONObject(0).getJSONArray("content")
        assertEquals("tool_result", parts.getJSONObject(0).getString("type"))
        assertEquals("QUJD", parts.getJSONObject(2).getJSONObject("source").getString("data"))
        val gemini = JSONArray()
        image.appendGemini(gemini)
        assertTrue(gemini.toString().contains("inlineData"))
        assertFalse(gemini.toString().contains("base64,"))
        for (parts in listOf(chat, anthropic, gemini)) {
            assertFalse(com.yukisoffd.lyracode.ai.deviceAuditBody(parts.toString()).contains("QUJD"))
        }
    }
}
