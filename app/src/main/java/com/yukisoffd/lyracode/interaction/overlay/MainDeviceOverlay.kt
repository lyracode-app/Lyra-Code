package com.yukisoffd.lyracode.interaction.overlay

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import android.app.AlertDialog
import android.graphics.*
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.yukisoffd.lyracode.R
import com.yukisoffd.lyracode.interaction.service.ManualControlCommandBridge
import com.yukisoffd.lyracode.interaction.session.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

/** Keep UI independent of the accessibility service's window token and connection lifetime. */
internal class MainDeviceOverlay(private val app: Context, private val owner: String) {
    private val windowType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    private val context by lazy {
        val display = app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        app.createWindowContext(requireNotNull(display), windowType, null)
    }
    private val manager by lazy { context.getSystemService(WindowManager::class.java) }
    private val edges = mutableListOf<View>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var dialog: AlertDialog? = null

    fun show() {
        // The absence of optional overlay permission must not end the approved task.
        if (OverlayPermission.isGranted(app)) {
            try {
                for (side in listOf(Gravity.LEFT, Gravity.RIGHT, Gravity.TOP, Gravity.BOTTOM)) {
                    val vertical = side == Gravity.LEFT || side == Gravity.RIGHT
                    val thickness = (12 * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
                    val params = WindowManager.LayoutParams(
                        if (vertical) thickness else -1, if (vertical) -1 else thickness, windowType,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                        PixelFormat.TRANSLUCENT
                    ).apply {
                        title = "LyraDeviceEdge"
                        gravity = side
                        // Even at the corners two strips together obscure at most 0.75.
                        alpha = .5f
                        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                        setFitInsetsTypes(0)
                    }
                    val edge = EdgeLight(context, side)
                    manager.addView(edge, params)
                    edges.add(edge)
                }
            } catch (e: RuntimeException) {
                removeEdges()
                android.util.Log.w("LyraDevice", "Edge unavailable: " + e.javaClass.simpleName)
            }
        }
        scope.launch {
            var shown: String? = null
            ManualControlController.state.collectLatest { state ->
                if (state.mainDeviceOwner != owner || !state.chat.running) {
                    close()
                    return@collectLatest
                }
                val approval = state.approval
                val selection = state.selection?.takeIf { !it.automatic && state.status == ManualControlStatus.TARGET_SELECTED }
                val id = approval?.id ?: selection?.confirmationToken
                if (id == shown) return@collectLatest
                shown = id
                runCatching { dialog?.dismiss() }
                dialog = null
                if (id == null) return@collectLatest
                val node = state.latestSnapshot?.nodes?.find { it.handle == selection?.elementHandle }
                val description = approval?.detail ?: listOfNotNull(selection?.expectedPackage,
                    selection?.action?.name, node?.text, node?.contentDescription).joinToString("\n")
                val stage = approval?.stage ?: selection?.confirmationStage ?: 1
                fun respond(accepted: Boolean) {
                    if (ManualControlController.state.value.mainDeviceOwner != owner) return
                    if (approval != null) DeviceApprovalBroker.respond(id, accepted)
                    else if (selection != null) {
                        if (accepted) ManualControlCommandBridge.requestConfirm(selection.snapshotId, selection.elementHandle, id)
                        else ManualControlController.rejectSelection(selection.snapshotId, selection.elementHandle, id)
                    }
                }
                try {
                    check(OverlayPermission.isGranted(app))
                    dialog = AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle((approval?.title ?: app.getString(R.string.main_device_title)) + if (stage == 2) " (2/2)" else "")
                        .setMessage(description)
                        .setPositiveButton(R.string.action_approve) { _, _ -> respond(true) }
                        .setNegativeButton(R.string.action_reject) { _, _ -> respond(false) }
                        .setOnCancelListener { respond(false) }
                        .create().apply {
                            window?.setType(windowType)
                            window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_SECURE)
                            show()
                        }
                } catch (_: Exception) { respond(false) }
            }
        }
    }

    fun close() {
        scope.cancel()
        runCatching { dialog?.dismiss() }
        dialog = null
        removeEdges()
    }

    private fun removeEdges() {
        edges.forEach { edge -> runCatching { manager.removeViewImmediate(edge) } }
        edges.clear()
    }

    private class EdgeLight(context: Context, private val side: Int) : View(context) {
        private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            val x = w.toFloat()
            val y = h.toFloat()
            val vertical = side == Gravity.LEFT || side == Gravity.RIGHT
            val colors = intArrayOf(0xff53e5ff.toInt(), 0xff0864ff.toInt(), 0xff373cff.toInt(), 0xff32ceff.toInt())
            val tint = LinearGradient(0f, 0f, if (vertical) 0f else x, if (vertical) y else 0f,
                colors, null, Shader.TileMode.CLAMP)
            val falloff = LinearGradient(
                if (side == Gravity.RIGHT) x else 0f, if (side == Gravity.BOTTOM) y else 0f,
                if (side == Gravity.LEFT) x else 0f, if (side == Gravity.TOP) y else 0f,
                intArrayOf(Color.WHITE, Color.WHITE, 0x55ffffff, Color.TRANSPARENT),
                floatArrayOf(0f, .18f, .42f, 1f), Shader.TileMode.CLAMP
            )
            brush.shader = ComposeShader(tint, falloff, PorterDuff.Mode.DST_IN)
        }

        override fun onDraw(canvas: Canvas) {
            brush.alpha = (225 + 30 * kotlin.math.sin(android.os.SystemClock.uptimeMillis() / 420.0)).toInt()
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), brush)
            postInvalidateDelayed(50)
        }
    }
}
