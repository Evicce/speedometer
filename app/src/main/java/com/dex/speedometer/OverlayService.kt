package com.dex.speedometer

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

class OverlayService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var engine: SpeedEngine
    private var windowManager: WindowManager? = null
    private var root: View? = null
    private var speedText: TextView? = null
    private var unitText: TextView? = null

    override fun onCreate() {
        super.onCreate()
        engine = (application as SpeedApp).engine

        createChannel()
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            )
        } catch (_: SecurityException) {
            stopSelf()
            return
        }

        engine.acquire(LEASE_OVERLAY)
        engine.setOverlayActive(true)

        if (!showOverlay()) {
            engine.setOverlayActive(false)
            engine.release(LEASE_OVERLAY)
            stopSelf()
            return
        }

        scope.launch {
            engine.state.collect { state ->
                speedText?.text = (state.speedKmh * state.unit.factor).roundToInt().toString()
                unitText?.text = state.unit.label
                val alpha = if (state.status == TrackingStatus.ACTIVE) 1f else 0.5f
                speedText?.alpha = alpha
                unitText?.alpha = alpha
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        root?.let { view ->
            runCatching { windowManager?.removeView(view) }
        }
        root = null
        engine.setOverlayActive(false)
        engine.release(LEASE_OVERLAY)
        scope.cancel()
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun showOverlay(): Boolean {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val speed = TextView(this).apply {
            setTextColor(Color.parseColor("#F2F7FC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            typeface = Typeface.DEFAULT_BOLD
            text = "0"
        }
        val unit = TextView(this).apply {
            setTextColor(Color.parseColor("#8FA3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            text = "km/h"
            setPadding(dp(4), dp(2), 0, 0)
        }

        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(7), dp(14), dp(7))
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(Color.parseColor("#D90B1219"))
                setStroke(dp(1), Color.parseColor("#4D1CE3FF"))
            }
            elevation = dp(8).toFloat()
            addView(speed)
            addView(unit)
        }

        val layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(180)
        }

        pill.setOnTouchListener(object : View.OnTouchListener {
            private var startX = 0
            private var startY = 0
            private var downRawX = 0f
            private var downRawY = 0f
            private var downTime = 0L
            private var dragging = false
            private val slop = dp(6)

            @SuppressLint("ClickableViewAccessibility")
            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = layoutParams.x
                        startY = layoutParams.y
                        downRawX = event.rawX
                        downRawY = event.rawY
                        downTime = SystemClock.uptimeMillis()
                        dragging = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - downRawX
                        val dy = event.rawY - downRawY
                        if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                        if (dragging) {
                            val metrics = resources.displayMetrics
                            layoutParams.x = (startX + dx.toInt())
                                .coerceIn(0, (metrics.widthPixels - v.width).coerceAtLeast(0))
                            layoutParams.y = (startY + dy.toInt())
                                .coerceIn(0, (metrics.heightPixels - v.height).coerceAtLeast(0))
                            windowManager?.updateViewLayout(root, layoutParams)
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!dragging && SystemClock.uptimeMillis() - downTime < 350L) {
                            openApp()
                        }
                    }
                }
                return true
            }
        })

        speedText = speed
        unitText = unit
        root = pill

        return try {
            wm.addView(pill, layoutParams)
            true
        } catch (_: Exception) {
            root = null
            false
        }
    }

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            )
        }
        startActivity(intent)
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "浮窗测速",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "浮窗模式运行通知"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_speed)
            .setContentTitle("浮窗测速运行中")
            .setContentText("点击返回时速表")
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "overlay_speed"
        private const val NOTIFICATION_ID = 1001
        const val LEASE_OVERLAY = "overlay"
    }
}
