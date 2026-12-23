package com.yukisoffd.lyracode.interaction.mobile

import org.json.JSONArray
import org.json.JSONObject

internal object MobileToolSchema {
    private fun type(kind: String) = JSONObject().put("type", kind)
    private fun choices(values: List<String>) = type("string").put("enum", JSONArray(values))
    private fun array(item: JSONObject) = type("array").put("items", item)
    private val pair get() = array(type("number")).put("minItems", 2).put("maxItems", 2)
    private val path get() = array(pair).put("maxItems", 128)
    private fun schema(props: JSONObject, vararg required: String) = type("object").put("properties", props)
        .put("additionalProperties", false).put("required", JSONArray(required.toList()))
    private fun tool(name: String, description: String, params: JSONObject) = JSONObject().put("type", "function")
        .put("function", JSONObject().put("name", name).put("description", description).put("parameters", params))

    fun definitions(): List<JSONObject> {
        val screen = JSONObject().put("action", choices(listOf("observe", "crop", "zoom", "grid", "pixel",
            "find_text", "find_element", "compare", "wait")))
            .put("frame_id", type("string")).put("region", array(type("integer")).put("minItems", 4).put("maxItems", 4))
            .put("scale", type("number")).put("grid", type("integer")).put("marks", type("boolean"))
            .put("x", type("integer")).put("y", type("integer")).put("query", type("string"))
            .put("question", type("string")).put("timeout_ms", type("integer"))
            .put("until", choices(listOf("changed", "stable", "text_visible")))
        val finger = schema(JSONObject().put("path", path).put("start_ms", type("integer"))
            .put("duration_ms", type("integer")), "path")
        val touch = JSONObject().put("action", choices(TouchPlan.actions)).put("frame_id", type("string"))
            .put("frame_mode", choices(TouchPlan.frameModes))
            .put("element", type("integer")).put("x", type("number")).put("y", type("number"))
            .put("from", pair).put("to", pair).put("center", pair).put("scale", type("number"))
            .put("radius", type("number")).put("degrees", type("number")).put("path", path)
            .put("fingers", array(finger)).put("duration_ms", type("integer")).put("hold_ms", type("integer"))
            .put("contact_interval_ms", type("integer").put("minimum", 0).put("maximum", TouchPlan.MAX_CONTACT_INTERVAL_MS))
            .put("units", choices(listOf("pixels", "normalized"))).put("backend", choices(listOf("accessibility", "shizuku", "shell_drag")))
            .put("return_observation", type("boolean")).put("timeout_ms", type("integer"))
        return listOf(
            tool("device_screen", "Observe the active window as a still image with numbered accessibility nodes and icon proposals. " +
                "observe creates a frame. All other actions need the last frame_id. crop/zoom region=[left,top,right,bottom) in current pixels, scale 0.25..8. " +
                "grid spacing 40..500 px. marks defaults true. pixel uses x,y. find_text/find_element use query. compare measures change. " +
                "wait until stable, changed or text_visible (accessibility text query), timeout_ms up to 10000. Optional question for vision relay.",
                schema(screen, "action")),
            tool("device_touch", "Touch the latest device_screen frame, never absolute Android coordinates. Tap at element id or x,y. " +
                "frame_mode defaults to strict. For a game or animated canvas use frame_mode=dynamic with coordinates only (no element). It permits changing pixels in the same window, skips the stability wait and returns the next observation. Never use for sensitive controls or confirmations. " +
                "Swipe/scroll/drag from [x,y] or element to [x,y] (finger direction). pinch uses center and scale, rotate center and degrees clockwise. " +
                "curve uses path [[x,y],...]. gesture/multi_touch use fingers with path, start_ms and duration_ms. " +
                "Units default pixels or normalized 0..1 (radius stays pixels). For 3+ moving fingers starting at 0, authorized Shizuku spaces contacts 32 ms apart before simultaneous motion. contact_interval_ms=0..200 adjusts this, 0 for exact timing, try 200 for Chrome canvases. Explicit backend=accessibility uses Android strokes. long_press_drag prefers shell_drag (system hold) when authorized and hold_ms omitted. Explicit shizuku supports timed paths. " +
                "Waits for stability and returns next observation by default. Never replay an uncertain gesture.", schema(touch, "action", "frame_id"))
        )
    }
}
