package com.yukisoffd.lyracode

import android.app.Activity
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yukisoffd.lyra.x11.AudioBackend
import com.yukisoffd.lyra.x11.DisplayBackend
import com.yukisoffd.lyra.x11.GraphicsBackend
import com.yukisoffd.lyra.x11.GuiOptions
import com.yukisoffd.lyra.x11.GuiStatus
import com.yukisoffd.lyra.x11.X11Activity
import com.yukisoffd.lyracode.x11.LyraX11Activity
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LinuxGpuBenchmarkTest {
    @Test fun benchmark() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.containsKey("gpuBenchmark"))
        val graphics = GraphicsBackend.valueOf(args.getString("gpuBenchmark")!!)
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val sessions = LyraX11Activity.getSessions(context)
        val env = sessions.runtime.environments().first { it.id == "debian" }
        val session = sessions.start(env.id, GuiOptions(
            width = 1280, height = 720, framesPerSecond = 120,
            desktopCommand = "startlxde", audio = AudioBackend.OFF,
            graphics = graphics, displayBackend = DisplayBackend.NATIVE
        ))
        var activity: Activity? = null
        try {
            activity = inst.startActivitySync(Intent(context, LyraX11Activity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(X11Activity.EXTRA_SESSION, session.id))
            val deadline = SystemClock.elapsedRealtime() + 65000
            while (SystemClock.elapsedRealtime() < deadline && session.status != GuiStatus.ERROR) {
                if (session.status == GuiStatus.CONNECTED && session.hasFrame &&
                    session.mediaDiagnostics()["graphics"] !in setOf("validating", "interrupted")) break
                SystemClock.sleep(250)
            }
            SystemClock.sleep(1500)
            fun report(text: String) = Log.i("LyraBench", "$graphics $text")
            val media = session.mediaDiagnostics()
            report("status=${session.status} display=${session.displayDiagnostics()}")
            report("graphics=${media["graphics"]} vulkan=${media["vulkan"]} probe=${media["graphics_probe"]}")
            check(session.status == GuiStatus.CONNECTED && session.hasFrame) { session.logText().takeLast(2500) }
            if (graphics != GraphicsBackend.SOFTWARE) check(media["graphics"] == "virgl")
            if (graphics == GraphicsBackend.VENUS) check(media["vulkan"] == "venus")
            val script = inst.context.assets.open("linux-gpu-benchmark.sh").bufferedReader().use { it.readText() }
            val command = session.environmentExports() + "\n" + script.replace("\r\n", "\n")
            fun frames() = session.displayDiagnostics()["presented_frames"] as Long
            val initial = frames()
            checkNotNull(sessions.runtime.launchGraphicsProbe(env.id, command)).use { p ->
                p.output.close()
                val result = java.util.concurrent.FutureTask<String> {
                    p.input.bufferedReader().use { it.readText() }
                }
                kotlin.concurrent.thread { result.run() }
                var count = initial
                var start = SystemClock.elapsedRealtime()
                val stop = start + 40000
                while (p.isAlive && SystemClock.elapsedRealtime() < stop) {
                    SystemClock.sleep(1000)
                    val now = SystemClock.elapsedRealtime()
                    val end = frames()
                    report("presented fps=${(end - count) * 1000 / (now - start)}")
                    count = end
                    start = now
                }
                check(!p.isAlive) { "Chromium benchmark timed out" }
                val output = result.get(2, java.util.concurrent.TimeUnit.SECONDS)
                output.lineSequence().forEach { report(it.take(400)) }
                check(p.exitCode == 0 && "LYRA_BENCH_COMPLETE" in output) { session.logText().takeLast(2000) }
            }
            check(frames() > initial)
            check("failed to dispatch CLEAR" !in session.logText())
        } finally {
            inst.runOnMainSync { activity?.finish() }
            sessions.stop(session)
        }
    }
}
