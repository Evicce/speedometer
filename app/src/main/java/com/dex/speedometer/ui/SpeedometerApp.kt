package com.dex.speedometer.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dex.speedometer.MusicControl
import com.dex.speedometer.OverlayService
import com.dex.speedometer.SpeedViewModel
import com.dex.speedometer.TrackingStatus
import kotlinx.coroutines.delay

@Composable
fun SpeedometerApp(vm: SpeedViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var permissionRequested by rememberSaveable { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissionRequested = true
    }

    val requestPermission = {
        permissionRequested = true
        permissionLauncher.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            )
        )
    }
    val openAppSettings = {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
    val openLocationSettings = {
        context.startActivity(
            Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    val activity = context.findActivity()
    val permanentlyDenied = permissionRequested &&
        state.status == TrackingStatus.NO_PERMISSION &&
        activity != null &&
        !ActivityCompat.shouldShowRequestPermissionRationale(
            activity,
            Manifest.permission.ACCESS_FINE_LOCATION,
        )

    var pendingOverlayStart by rememberSaveable { mutableStateOf(false) }
    var waitingForOverlay by rememberSaveable { mutableStateOf(false) }
    val launchService: () -> Unit = {
        try {
            ContextCompat.startForegroundService(context, Intent(context, OverlayService::class.java))
            waitingForOverlay = true
        } catch (_: RuntimeException) {
            Toast.makeText(context, "浮窗启动失败，请检查定位和浮窗权限", Toast.LENGTH_LONG).show()
        }
    }

    // 等待通知权限回调和窗口添加成功，避免在后台启动定位前台服务。
    LaunchedEffect(waitingForOverlay, state.overlayActive) {
        if (waitingForOverlay) {
            if (state.overlayActive) activity?.moveTaskToBack(true)
            else delay(5000)
            waitingForOverlay = false
        }
    }

    var notificationAsked by rememberSaveable { mutableStateOf(false) }
    var openAfterPermission by rememberSaveable { mutableStateOf(false) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        if (openAfterPermission) launchService()
        openAfterPermission = false
    }

    fun needsNotificationRequest() = !notificationAsked &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED

    fun requestNotification(forOverlay: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        notificationAsked = true
        openAfterPermission = forOverlay
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    LaunchedEffect(state.recordingId) {
        if (state.recordingId != null && needsNotificationRequest()) requestNotification(false)
    }
    val startOverlay: () -> Unit = {
        if (needsNotificationRequest()) requestNotification(true) else launchService()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (pendingOverlayStart) {
            pendingOverlayStart = false
            if (Settings.canDrawOverlays(context)) {
                startOverlay()
            }
        }
    }

    val toggleOverlay: () -> Unit = {
        when {
            state.overlayActive ->
                OverlayService.closeOverlay(context)
            !Settings.canDrawOverlays(context) -> {
                pendingOverlayStart = true
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            else -> {
                startOverlay()
            }
        }
    }

    var history by rememberSaveable { mutableStateOf(false) }
    val failed by vm.trips.writeFailed.collectAsStateWithLifecycle()
    if (history) {
        TripHistory(vm.trips, state.unit, state.recordingId, failed) { history = false }
        return
    }

    val music = remember(context) { MusicControl(context) }
    LifecycleResumeEffect(music) {
        music.start()
        onPauseOrDispose { music.stop() }
    }

    SpeedometerScreen(
        state = state,
        permanentlyDenied = permanentlyDenied,
        onRequestPermission = requestPermission,
        onOpenAppSettings = openAppSettings,
        onOpenLocationSettings = openLocationSettings,
        onSelectUnit = vm::setUnit,
        onResetTrip = vm::resetTrip,
        onToggleOverlay = toggleOverlay,
        onCalibrateLevel = vm::calibrateLevel,
        onHistory = { history = true },
        writeFailed = failed,
        music = music.state,
        onMusicCommand = music::send,
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
