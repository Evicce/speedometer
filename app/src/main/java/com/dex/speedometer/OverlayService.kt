package com.dex.speedometer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.abs

class OverlayService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var engine: SpeedEngine
    private var windowManager: WindowManager? = null
    private var root: OverlayReadings? = null

    override fun onCreate() {
        super.onCreate()
        engine = (application as SpeedApp).engine

        createChannel()
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
            )
        } catch (_: RuntimeException) {
            Toast.makeText(this, "无法启动浮窗，请检查定位权限", Toast.LENGTH_LONG).show()
            stopSelf()
            return
        }

        engine.acquire(LEASE_OVERLAY)

        if (!showOverlay()) {
            Toast.makeText(this, "无法显示浮窗，请检查悬浮窗权限", Toast.LENGTH_LONG).show()
            stopSelf()
            return
        }
        engine.setOverlayActive(true)
        scope.launch {
            engine.state.collect { state -> root?.bind(state) }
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

        val pill = OverlayReadings(this).apply {
            bind(engine.state.value)
            setOnClickListener { openApp() }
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
                            v.performClick()
                        }
                    }
                }
                return true
            }
        })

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
