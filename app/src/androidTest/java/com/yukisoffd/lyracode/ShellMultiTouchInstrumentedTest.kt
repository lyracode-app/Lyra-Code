package com.yukisoffd.lyracode

import android.app.UiAutomation
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Binder
import android.os.Looper
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.yukisoffd.lyracode.interaction.fixture.DeviceTextFixtureActivity
import com.yukisoffd.lyracode.interaction.mobile.*
import com.yukisoffd.lyracode.system.ISystemShellService
import com.yukisoffd.lyracode.system.ShizukuShellUserService
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

private fun drawing(count: Int, duration: Int, vertical: Boolean): TouchPlan {
    val fingers = JSONArray()
    repeat(count) { i ->
        val x = 100 + i * 110
        val y = 290 + i * 120
        val points = if (vertical) "[[$x,300],[$x,600]]"
            else if (i % 2 == 0) "[[120,$y],[420,$y]]" else "[[420,$y],[120,$y]]"
        fingers.put(JSONObject().put("path", JSONArray(points)))
    }
    return TouchPlan.parse(JSONObject().put("action", if (count == 3) "multi_touch" else "gesture")
        .put("duration_ms", duration).put("fingers", fingers), 600, 800)
}

/** Only in the test APK. Runs a fixed test pattern under Android's shell UID on a disposable emulator.
 * Force AIDL serialization even though both ends of the test bridge share this process. */
object ShellTouchFixture {
    @JvmStatic fun main(args: Array<String>) {
        try {
            check(android.os.Process.myUid() == 2000)
            if (Looper.getMainLooper() == null) Looper.prepareMainLooper()
            val service = ShizukuShellUserService()
            val proxy = ISystemShellService.Stub.asInterface(object : Binder() {
                override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
                    service.transact(code, data, reply, flags)
            })
            val count = args[0].toInt()
            val duration = args[1].toInt()
            val plan = drawing(count, duration, args[2] == "true")
            val prepared = if (args[3] == "legacy") plan else plan.withContactSpacing(32)
            var last = -1L
            var peak = 0
            val start = SystemClock.uptimeMillis()
            val moves = runBlocking {
                TouchEngine.inject(prepared, {}) { event ->
                    if (args[3] != "legacy") check(event.eventTime > last)
                    last = event.eventTime
                    peak = maxOf(peak, event.pointerCount)
                    proxy.injectTouch(event)
                }
            }
            println("moves=$moves peak=$peak elapsed=${SystemClock.uptimeMillis() - start}")
        } catch (t: Throwable) {
            t.printStackTrace(System.out)
            System.out.flush()
            kotlin.system.exitProcess(1)
        }
        // This main runs only in a one-shot app_process. Exit before ART tears down the
        // VM while the coroutine delay executor is still active on another thread.
        System.out.flush()
        kotlin.system.exitProcess(0)
    }
}

class ShellMultiTouchInstrumentedTest {
    @Test fun cancelledTimedGestureReleasesAllLiveContacts() = runBlocking {
        val actions = mutableListOf<Int>()
        val pointerIds = mutableListOf<List<Int>>()
        val plan = drawing(4, 800, false).withContactSpacing(32)
        var moves = 0
        val error = runCatching {
            TouchEngine.inject(plan, { check(moves < 2) { "authority lost" } }) { event ->
                actions.add(event.actionMasked)
                pointerIds.add(List(event.pointerCount) { event.getPointerId(it) })
                if (event.actionMasked == MotionEvent.ACTION_MOVE) moves++
                true
            }
        }.exceptionOrNull()
        assertEquals("authority lost", error?.message)
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_CANCEL), actions)
        assertTrue(pointerIds.takeLast(4).all { it == listOf(0, 1, 2, 3) })
    }

    @Test fun pathSamplesIgnoreDotsAndDetectThinLines() {
        val bitmap = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        val canvas = Canvas(bitmap)
        val brush = Paint().apply { color = Color.BLACK; strokeWidth = 2f }
        val samples = ScreenVision.PathSamples(bitmap, drawing(3, 600, false))
        canvas.drawCircle(120f, 290f, 6f, brush)
        canvas.drawLine(420f, 410f, 412f, 410f, brush)
        assertEquals(listOf(0, 0, 0), samples.changes(bitmap))
        canvas.drawLine(120f, 290f, 420f, 290f, brush)
        canvas.drawLine(420f, 410f, 270f, 410f, brush)
        assertEquals(listOf(4, 2, 0), samples.changes(bitmap))
        bitmap.recycle()
    }

    @Test fun shellServiceDeliversIndependentMovesToCanvas() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("disposableTarget") == "true")
        // Optional A/B comparison on a disposable emulator with the previous build.
        val baseline = args.getString("shellBaseline")
        if (baseline != null) require(baseline.matches(Regex("/data/local/tmp/lyra-[a-z0-9-]+[.]apk")))
        val mode = if (baseline != null) "legacy" else "current"
        val inst = InstrumentationRegistry.getInstrumentation()
        val ui = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val cp = (baseline ?: inst.targetContext.packageCodePath) + ":" + inst.context.packageCodePath
        ActivityScenario.launch(DeviceTextFixtureActivity::class.java).use { scenario ->
            for ((count, duration, vertical) in listOf(Triple(2, 250, false), Triple(3, 600, false),
                Triple(4, 800, false), Triple(3, 1500, true))) {
                val paths = List(count) { mutableListOf<Float>() }
                val finished = CompletableDeferred<Int>()
                val bitmap = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.WHITE)
                val samples = ScreenVision.PathSamples(bitmap, drawing(count, duration, vertical))
                val canvas = Canvas(bitmap)
                val paint = Paint().apply { color = Color.BLACK; strokeWidth = 3f }
                scenario.onActivity { activity ->
                    activity.setContentView(object : View(activity) {
                        override fun onDraw(target: Canvas) { target.drawBitmap(bitmap, 0f, 0f, paint) }
                        override fun onTouchEvent(e: MotionEvent): Boolean {
                            if (e.actionMasked == MotionEvent.ACTION_MOVE && e.pointerCount == count) {
                                for (i in 0 until count) {
                                    val id = e.getPointerId(i)
                                    val path = paths[id]
                                    val pos = if (vertical) e.getRawY(i) else e.getRawX(i)
                                    val fixed = if (vertical) e.getRawX(i) else e.getRawY(i)
                                    val previous = path.lastOrNull() ?: pos
                                    if (vertical) canvas.drawLine(fixed, previous, fixed, pos, paint)
                                    else canvas.drawLine(previous, fixed, pos, fixed, paint)
                                    path.add(pos)
                                }
                                invalidate()
                            }
                            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL)
                                finished.complete(e.actionMasked)
                            return true
                        }
                    })
                }
                delay(400)
                val command = "env CLASSPATH=$cp app_process /system/bin " +
                    "com.yukisoffd.lyracode.ShellTouchFixture $count $duration $vertical $mode"
                val sent = ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command))
                    .bufferedReader().use { it.readText().trim() }
                assertTrue(sent, sent.startsWith("moves=${(duration + 15) / 16} peak=$count "))
                val end = withTimeout(4000) { finished.await() }
                val changes = samples.changes(bitmap)
                val distances = paths.map { if (it.isEmpty()) 0f else it.last() - it.first() }
                val trace = "mode=$mode vertical=$vertical $sent end=$end samples=${paths.map { it.distinct().size }} " +
                    "distances=$distances changes=$changes"
                android.util.Log.i("LyraShellTest", trace)
                assertEquals(trace, MotionEvent.ACTION_UP, end)
                assertEquals(trace, List(count) { 4 }, changes)
                distances.forEachIndexed { i, distance ->
                    assertTrue(trace, paths[i].distinct().size >= 6)
                    assertTrue(trace, distance * (if (vertical || i % 2 == 0) 1 else -1) > 250)
                }
            }
        }
    }
}
