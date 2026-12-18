package com.dex.speedometer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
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
import androidx.core.content.ContextCompat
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
    private var ready = false
    private var notifiedTrip: String? = null

    override fun onCreate() {
        super.onCreate()
        engine = (application as SpeedApp).engine

        createChannel()
        ready = refreshNotification()
        if (!ready) return
        engine.acquire(LEASE_OVERLAY)
        scope.launch {
            engine.state.collect { state ->
                root?.bind(state)
                if (state.recordingId != notifiedTrip) updateService()
            }
        }
    }

    // 浮窗和行程共用一个定位前台服务，关闭其中一项不会打断另一项。
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!ready) return START_NOT_STICKY
        when (intent?.action) {
            ACTION_RECORD -> Unit
            ACTION_FINISH -> {
                if (engine.state.value.recordingId == intent.getStringExtra(EXTRA_TRIP)) engine.resetTrip()
            }
            ACTION_HIDE -> hideOverlay()
            else -> if (root == null) {
                if (showOverlay()) engine.setOverlayActive(true)
                else Toast.makeText(this, "无法显示浮窗，请检查悬浮窗权限", Toast.LENGTH_LONG).show()
            }
        }
        updateService()
        return START_NOT_STICKY
    }

    private fun updateService() {
        if (root == null && engine.state.value.recordingId == null) stopSelf()
        else refreshNotification()
    }

    private fun refreshNotification(): Boolean {
        notifiedTrip = engine.state.value.recordingId
        return try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, buildNotification(),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
            )
            true
        } catch (_: RuntimeException) {
            Toast.makeText(this, "后台定位启动失败，请检查定位权限", Toast.LENGTH_LONG).show()
            stopSelf()
            false
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun hideOverlay() {
        root?.let { view ->
            runCatching { windowManager?.removeView(view) }
        }
        root = null
        engine.setOverlayActive(false)
    }

    override fun onDestroy() {
        scope.cancel()
        hideOverlay()
        if (ready) engine.release(LEASE_OVERLAY)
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
            "行程与浮窗测速",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "后台定位及行程记录通知"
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
        val trip = engine.state.value.recordingId
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_speed)
            .setContentTitle(if (trip != null) "正在记录行程" else "浮窗测速运行中")
            .setContentText(if (trip != null) "连续 5 分钟未移动或未定位将自动结束" else "点击返回时速表")
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
        if (trip != null) {
            val end = Intent(this, OverlayService::class.java)
                .setAction(ACTION_FINISH).putExtra(EXTRA_TRIP, trip)
            val action = PendingIntent.getService(
                this, trip.hashCode(), end, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            builder.addAction(R.drawable.ic_stat_speed, "结束行程", action)
        }
        return builder.build()
    }

    companion object {
        private const val CHANNEL_ID = "overlay_speed"
        private const val NOTIFICATION_ID = 1001
        private const val LEASE_OVERLAY = "overlay"
        private const val ACTION_RECORD = "record"
        private const val ACTION_FINISH = "finish"
        private const val ACTION_HIDE = "hide"
        private const val EXTRA_TRIP = "trip"

        fun startRecording(context: Context) {
            ContextCompat.startForegroundService(
                context, Intent(context, OverlayService::class.java).setAction(ACTION_RECORD),
            )
        }

        fun closeOverlay(context: Context) {
            context.startService(Intent(context, OverlayService::class.java).setAction(ACTION_HIDE))
        }
    }
}
