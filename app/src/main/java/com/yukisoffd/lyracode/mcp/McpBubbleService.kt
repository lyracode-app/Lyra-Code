package com.yukisoffd.lyracode.mcp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.toArgb
import com.yukisoffd.lyracode.ChatRuntime
import com.yukisoffd.lyracode.MainActivity
import com.yukisoffd.lyracode.R
import com.yukisoffd.lyracode.interaction.overlay.OverlayPermission
import com.yukisoffd.lyracode.uiText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.roundToInt

/** The bubble and server can be switched independently. Only the bubble owns this service. */
internal class McpBubbleService : Service() {
    private val scope = MainScope()
    private val windows by lazy { getSystemService(WindowManager::class.java) }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val runtime by lazy { ChatRuntime.get(this) }
    private var bubble: TextView? = null
    private lateinit var params: WindowManager.LayoutParams

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == DISMISS) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (bubble != null) return START_NOT_STICKY
        val colors = intent?.getIntArrayExtra(PALETTE)
        runCatching {
            require(colors?.size == 4 && OverlayPermission.isGranted(this))
            notifications.createNotificationChannel(
                NotificationChannel(CHANNEL, uiText(R.string.mcp_bubble), NotificationManager.IMPORTANCE_LOW),
            )
            val manager = runtime.localMcpServerManager
            startForeground(ID, notification(manager.state.value.status.running))
            val view = createBubble(manager)
            windows.addView(view, params)
            bubble = view
            visible.value = true
            scope.launch {
                manager.state.collect { state ->
                    val running = state.status.running
                    view.text = if (running) "MCP\nON" else "MCP\nOFF"
                    view.contentDescription = uiText(R.string.mcp_bubble) + ", " + statusText(running)
                    view.setTextColor(colors[if (running) 1 else 3])
                    view.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(colors[if (running) 0 else 2])
                        setStroke(dp(1), colors[if (running) 1 else 3])
                    }
                    notifications.notify(ID, notification(running))
                }
            }
        }.onFailure {
            Toast.makeText(this, uiText(R.string.mcp_bubble_failed), Toast.LENGTH_LONG).show()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun statusText(running: Boolean) =
        uiText(if (running) R.string.label_server_running else R.string.notice_server_stopped)

    private fun notification(running: Boolean): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE)
        val dismiss = PendingIntent.getService(this, 1, Intent(this, javaClass).setAction(DISMISS), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_floating_workspace)
            .setContentTitle(uiText(R.string.mcp_bubble))
            .setContentText(statusText(running))
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, uiText(R.string.mcp_hide_bubble), dismiss).build())
            .build()
    }

    private fun createBubble(manager: LocalMcpServerManager): TextView {
        params = WindowManager.LayoutParams(
            dp(54), dp(54), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = resources.displayMetrics.widthPixels - width - dp(12)
            y = resources.displayMetrics.heightPixels / 3
        }
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        return TextView(this).apply {
            gravity = Gravity.CENTER
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 12f)
            elevation = dp(4).toFloat()
            setOnClickListener {
                if (!isEnabled) return@setOnClickListener
                isEnabled = false
                scope.launch {
                    val result = withContext(Dispatchers.IO) { manager.toggle() }
                    isEnabled = true
                    if (!result.running && manager.state.value.error != null) {
                        Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                    }
                }
            }
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX
                        downY = event.rawY
                        startX = params.x
                        startY = params.y
                        dragging = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - downX
                        val dy = event.rawY - downY
                        if (hypot(dx, dy) > slop) dragging = true
                        if (dragging) move(startX + dx.roundToInt(), startY + dy.roundToInt())
                    }
                    MotionEvent.ACTION_UP -> if (!dragging) view.performClick()
                }
                true
            }
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private fun move(x: Int, y: Int) {
        val view = bubble ?: return
        val metrics = resources.displayMetrics
        params.x = x.coerceIn(0, (metrics.widthPixels - params.width).coerceAtLeast(0))
        params.y = y.coerceIn(0, (metrics.heightPixels - params.height).coerceAtLeast(0))
        runCatching { windows.updateViewLayout(view, params) }.onFailure { stopSelf() }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (bubble != null) move(params.x, params.y)
    }

    override fun onDestroy() {
        scope.cancel()
        visible.value = false
        bubble?.let {
            runCatching { windows.removeViewImmediate(it) }
            if (runtime.attachedActivity() == null) runtime.localMcpServerManager.stop(saveDisabled = false)
        }
        bubble = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val ID = 8791
        private const val CHANNEL = "local_mcp_bubble"
        private const val DISMISS = "dismiss"
        private const val PALETTE = "palette"
        private val visible = MutableStateFlow(false)
        val active = visible.asStateFlow()

        fun show(context: Context, colors: ColorScheme) {
            val palette = intArrayOf(colors.primary.toArgb(), colors.onPrimary.toArgb(),
                colors.surfaceContainerHigh.toArgb(), colors.onSurfaceVariant.toArgb())
            runCatching {
                context.startForegroundService(Intent(context, McpBubbleService::class.java).putExtra(PALETTE, palette))
            }.onFailure {
                Toast.makeText(context, uiText(R.string.mcp_bubble_failed), Toast.LENGTH_LONG).show()
            }
        }

        fun hide(context: Context) {
            context.stopService(Intent(context, McpBubbleService::class.java))
        }
    }
}
