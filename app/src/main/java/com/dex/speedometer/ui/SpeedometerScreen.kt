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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dex.speedometer.OverlayService
import com.dex.speedometer.SpeedUiState
import com.dex.speedometer.SpeedUnit
import com.dex.speedometer.SpeedViewModel
import com.dex.speedometer.TrackingStatus
import com.dex.speedometer.ui.theme.AccentCyan
import com.dex.speedometer.ui.theme.AccentHot
import com.dex.speedometer.ui.theme.BgBottom
import com.dex.speedometer.ui.theme.BgTop
import com.dex.speedometer.ui.theme.CardBg
import com.dex.speedometer.ui.theme.CardBorder
import com.dex.speedometer.ui.theme.GoodGreen
import com.dex.speedometer.ui.theme.OnAccent
import com.dex.speedometer.ui.theme.TextDim
import com.dex.speedometer.ui.theme.TextFaint
import com.dex.speedometer.ui.theme.TextPrimary
import com.dex.speedometer.ui.theme.TrackColor
import com.dex.speedometer.ui.theme.WarnAmber
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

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

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        ContextCompat.startForegroundService(context, Intent(context, OverlayService::class.java))
    }

    val startOverlay: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            ContextCompat.startForegroundService(context, Intent(context, OverlayService::class.java))
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (pendingOverlayStart) {
            pendingOverlayStart = false
            if (Settings.canDrawOverlays(context)) {
                startOverlay()
                activity?.moveTaskToBack(true)
            }
        }
    }

    val toggleOverlay: () -> Unit = {
        when {
            state.overlayActive ->
                context.stopService(Intent(context, OverlayService::class.java))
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
                activity?.moveTaskToBack(true)
            }
        }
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
    )
}

@Composable
private fun SpeedometerScreen(
    state: SpeedUiState,
    permanentlyDenied: Boolean,
    onRequestPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenLocationSettings: () -> Unit,
    onSelectUnit: (SpeedUnit) -> Unit,
    onResetTrip: () -> Unit,
    onToggleOverlay: () -> Unit,
    onCalibrateLevel: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(BgTop, BgBottom)))
            .systemBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TopBar(state)

            if (state.status == TrackingStatus.NO_PERMISSION) {
                PermissionCard(
                    permanentlyDenied = permanentlyDenied,
                    onRequest = onRequestPermission,
                    onOpenSettings = onOpenAppSettings,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            } else {
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val bannerCount =
                        (if (!state.hasFinePermission) 1 else 0) +
                            (if (state.status == TrackingStatus.GPS_OFF) 1 else 0)
                    val gaugeSize = minOf(
                        maxWidth,
                        (maxHeight - (bannerCount * 68).dp).coerceAtLeast(200.dp),
                    )
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        SpeedGauge(
                            speedValue = state.speedKmh * state.unit.factor,
                            unit = state.unit,
                            status = state.status,
                            modifier = Modifier.size(gaugeSize),
                        )
                        if (!state.hasFinePermission) {
                            HintBanner(
                                text = "已授予“大致位置”，测速需要精确位置",
                                actionLabel = "去设置",
                                onAction = onOpenAppSettings,
                                modifier = Modifier.padding(top = 10.dp),
                            )
                        }
                        if (state.status == TrackingStatus.GPS_OFF) {
                            HintBanner(
                                text = "系统定位已关闭，开启后才能测速",
                                actionLabel = "开启定位",
                                onAction = onOpenLocationSettings,
                                modifier = Modifier.padding(top = 10.dp),
                            )
                        }
                    }
                }

                TiltCard(
                    state = state,
                    onCalibrate = onCalibrateLevel,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                )
                GCard(
                    state = state,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                )
                WindCard(
                    state = state,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                )
                StatsGrid(state)
                Spacer(Modifier.height(14.dp))
                ControlsRow(
                    unit = state.unit,
                    overlayActive = state.overlayActive,
                    onSelectUnit = onSelectUnit,
                    onReset = onResetTrip,
                    onToggleOverlay = onToggleOverlay,
                )
            }
        }
    }
}

@Composable
private fun TopBar(state: SpeedUiState) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(
                text = "时速表",
                color = TextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
            )
            Text(
                text = "GNSS 实时测速",
                color = TextFaint,
                fontSize = 11.sp,
                letterSpacing = 0.5.sp,
            )
        }
        StatusChip(state)
    }
}

@Composable
private fun StatusChip(state: SpeedUiState) {
    val (dotColor, text) = when (state.status) {
        TrackingStatus.NO_PERMISSION -> TextFaint to "未授权"
        TrackingStatus.GPS_OFF -> WarnAmber to "定位已关闭"
        TrackingStatus.SEARCHING -> WarnAmber to "搜星中"
        TrackingStatus.ACTIVE ->
            GoodGreen to (state.accuracyMeters?.let { "已定位 ±${it.roundToInt()}m" } ?: "已定位")
    }

    val dotAlpha = if (state.status == TrackingStatus.SEARCHING) {
        val transition = rememberInfiniteTransition(label = "searchPulse")
        val alpha by transition.animateFloat(
            initialValue = 0.25f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
            label = "dotAlpha",
        )
        alpha
    } else {
        1f
    }

    val shape = RoundedCornerShape(50)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(CardBg)
            .border(1.dp, CardBorder, shape)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(8.dp)
                .alpha(dotAlpha)
                .clip(CircleShape)
                .background(dotColor)
        )
        Spacer(Modifier.width(6.dp))
        Text(text = text, color = TextDim, fontSize = 12.sp)
        if (state.status != TrackingStatus.NO_PERMISSION && state.satellitesInView > 0) {
            Text(
                text = " · 卫星 ${state.satellitesUsed}/${state.satellitesInView}",
                color = TextFaint,
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun PermissionCard(
    permanentlyDenied: Boolean,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        val shape = RoundedCornerShape(24.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(CardBg)
                .border(1.dp, CardBorder, shape)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "需要定位权限",
                color = TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = "时速由手机 GNSS 卫星信号计算，需要“精确位置”权限。所有数据仅在本地计算，不会上传。",
                color = TextDim,
                fontSize = 13.sp,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(20.dp))
            PrimaryButton(
                text = if (permanentlyDenied) "去系统设置开启" else "授予定位权限",
                onClick = if (permanentlyDenied) onOpenSettings else onRequest,
            )
        }
    }
}

@Composable
private fun PrimaryButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(46.dp)
            .clip(RoundedCornerShape(23.dp))
            .background(AccentCyan)
            .clickable(onClick = onClick)
            .padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, color = OnAccent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun HintBanner(
    text: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CardBg)
            .border(1.dp, CardBorder, shape)
            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = WarnAmber,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = actionLabel,
            color = AccentCyan,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onAction)
                .padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun StatsGrid(state: SpeedUiState) {
    val unit = state.unit
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard(
                label = "最高时速",
                value = (state.maxSpeedKmh * unit.factor).roundToInt().toString(),
                unit = unit.label,
                modifier = Modifier.weight(1f),
            )
            StatCard(
                label = "平均时速",
                value = (state.avgSpeedKmh * unit.factor).roundToInt().toString(),
                unit = unit.label,
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard(
                label = "里程",
                value = String.format(Locale.US, "%.2f", state.distanceKm * unit.factor),
                unit = unit.distanceLabel,
                modifier = Modifier.weight(1f),
            )
            StatCard(
                label = "用时",
                value = formatElapsed(state.elapsedMs),
                unit = "",
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun StatCard(
    label: String,
    value: String,
    unit: String,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(CardBg)
            .border(1.dp, CardBorder, shape)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(
            text = label,
            color = TextDim,
            fontSize = 12.sp,
            letterSpacing = 1.sp,
        )
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = value,
                style = TextStyle(
                    color = TextPrimary,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum",
                ),
            )
            if (unit.isNotEmpty()) {
                Spacer(Modifier.width(4.dp))
                Text(
                    text = unit,
                    color = TextDim,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun ControlsRow(
    unit: SpeedUnit,
    overlayActive: Boolean,
    onSelectUnit: (SpeedUnit) -> Unit,
    onReset: () -> Unit,
    onToggleOverlay: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val trackShape = RoundedCornerShape(24.dp)
        Row(
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .clip(trackShape)
                .background(CardBg)
                .border(1.dp, CardBorder, trackShape)
                .padding(4.dp),
        ) {
            SpeedUnit.entries.forEach { item ->
                val selected = item == unit
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(20.dp))
                        .background(if (selected) AccentCyan else Color.Transparent)
                        .clickable { onSelectUnit(item) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = item.label,
                        color = if (selected) OnAccent else TextDim,
                        fontSize = 15.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
        }
        val overlayShape = RoundedCornerShape(24.dp)
        Box(
            modifier = Modifier
                .height(48.dp)
                .clip(overlayShape)
                .background(if (overlayActive) AccentCyan else CardBg)
                .border(1.dp, if (overlayActive) AccentCyan else CardBorder, overlayShape)
                .clickable(onClick = onToggleOverlay)
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (overlayActive) "关闭浮窗" else "浮窗",
                color = if (overlayActive) OnAccent else TextPrimary,
                fontSize = 15.sp,
                fontWeight = if (overlayActive) FontWeight.Bold else FontWeight.Medium,
            )
        }
        val resetShape = RoundedCornerShape(24.dp)
        Box(
            modifier = Modifier
                .height(48.dp)
                .clip(resetShape)
                .background(CardBg)
                .border(1.dp, CardBorder, resetShape)
                .clickable(onClick = onReset)
                .padding(horizontal = 22.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "重置",
                color = TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

private val WindDirNames = listOf("北风", "东北风", "东风", "东南风", "南风", "西南风", "西风", "西北风")
private fun windDirectionName(deg: Float): String {
    val normalized = ((deg % 360f) + 360f) % 360f
    return WindDirNames[(((normalized + 22.5f) / 45f).toInt()) % 8]
}

@Composable
private fun TiltCard(
    state: SpeedUiState,
    onCalibrate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lean = state.leanDeg
    val absLean = abs(lean)
    val available = state.tiltAvailable

    val label: String
    val labelColor: Color
    val detail: String
    when {
        !available -> {
            label = "倾角 —"
            labelColor = TextDim
            detail = "等待重力传感器数据"
        }
        absLean < 1f -> {
            label = "直立"
            labelColor = TextDim
            detail = "俯仰 ${pitchLabel(state.pitchDeg)}"
        }
        else -> {
            val degrees = absLean.roundToInt()
            label = (if (lean > 0f) "右倾 " else "左倾 ") + degrees + "°"
            labelColor = when {
                absLean >= 35f -> AccentHot
                absLean >= 20f -> WarnAmber
                else -> AccentCyan
            }
            detail = "俯仰 ${pitchLabel(state.pitchDeg)}"
        }
    }

    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(CardBg)
            .border(1.dp, CardBorder, shape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TiltIndicator(leanDeg = if (available) lean else null, tint = labelColor)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(text = label, color = labelColor, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(2.dp))
            Text(text = detail, color = TextDim, fontSize = 12.sp, maxLines = 1)
        }
        if (available) {
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "${state.maxLeanDeg.roundToInt()}°",
                    style = TextStyle(
                        color = TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum",
                    ),
                )
                Text(text = "最大倾角", color = TextDim, fontSize = 11.sp)
            }
            Spacer(Modifier.width(8.dp))
            val calShape = RoundedCornerShape(14.dp)
            Box(
                modifier = Modifier
                    .clip(calShape)
                    .background(TrackColor)
                    .border(1.dp, CardBorder, calShape)
                    .clickable(onClick = onCalibrate)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "水平校准",
                    color = AccentCyan,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

private fun pitchLabel(deg: Float): String {
    val rounded = deg.roundToInt()
    return if (rounded > 0) "+${rounded}°" else "${rounded}°"
}

@Composable
private fun TiltIndicator(leanDeg: Float?, tint: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(TrackColor),
        contentAlignment = Alignment.Center,
    ) {
        if (leanDeg == null) {
            Text(text = "—", color = TextFaint, fontSize = 14.sp)
        } else {
            Canvas(
                modifier = Modifier
                    .size(22.dp)
                    .graphicsLayer { rotationZ = leanDeg }
            ) {
                val w = size.width
                val h = size.height
                val stroke = 2.2.dp.toPx()
                drawLine(
                    color = tint,
                    start = Offset(w * 0.08f, h / 2f),
                    end = Offset(w * 0.92f, h / 2f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
                drawCircle(
                    color = tint,
                    radius = w * 0.13f,
                    center = Offset(w / 2f, h / 2f),
                )
            }
        }
    }
}

@Composable
private fun GCard(state: SpeedUiState, modifier: Modifier = Modifier) {
    val g = state.currentG
    val available = state.gAvailable

    val label: String
    val labelColor: Color
    when {
        !available -> {
            label = "G 值 —"
            labelColor = TextDim
        }
        abs(g) < 0.03f -> {
            label = "平稳"
            labelColor = TextDim
        }
        g > 0f -> {
            label = String.format(Locale.US, "加速 +%.2f g", g)
            labelColor = GoodGreen
        }
        else -> {
            label = String.format(Locale.US, "减速 %.2f g", g)
            labelColor = AccentHot
        }
    }

    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(CardBg)
            .border(1.dp, CardBorder, shape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(TrackColor),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "g",
                color = if (available) labelColor else TextFaint,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(text = label, color = labelColor, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (available) "纵向加速度" else "等待加速度传感器数据",
                color = TextDim,
                fontSize = 12.sp,
                maxLines = 1,
            )
        }
        if (available || state.maxAccelG > 0f || state.maxDecelG > 0f) {
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = String.format(Locale.US, "最大加速 %.2f g", state.maxAccelG),
                    style = TextStyle(
                        color = TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        fontFeatureSettings = "tnum",
                    ),
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = String.format(Locale.US, "最大减速 %.2f g", state.maxDecelG),
                    style = TextStyle(
                        color = TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        fontFeatureSettings = "tnum",
                    ),
                )
            }
        }
    }
}

@Composable
private fun WindCard(state: SpeedUiState, modifier: Modifier = Modifier) {
    val wind = state.wind
    val relative = wind?.relativeDeg
    val unit = state.unit

    val label: String
    val labelColor: Color
    val detail: String
    when {
        wind != null && relative != null -> {
            val absRel = abs(relative)
            when {
                absRel <= 45f -> {
                    label = "逆风"
                    labelColor = AccentHot
                }
                absRel >= 135f -> {
                    label = "顺风"
                    labelColor = GoodGreen
                }
                relative > 0f -> {
                    label = "右侧横风"
                    labelColor = AccentCyan
                }
                else -> {
                    label = "左侧横风"
                    labelColor = AccentCyan
                }
            }
            detail = "${windDirectionName(wind.fromDeg)} · 夹角 ${absRel.roundToInt()}°"
        }
        wind != null -> {
            label = "待行驶"
            labelColor = TextDim
            detail = "${windDirectionName(wind.fromDeg)} · 移动后判断顺逆风"
        }
        state.windLoading -> {
            label = "获取风况…"
            labelColor = TextDim
            detail = "正在请求当前位置风场"
        }
        else -> {
            label = "风况 —"
            labelColor = TextDim
            detail = "定位后自动获取风向风速"
        }
    }

    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(CardBg)
            .border(1.dp, CardBorder, shape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WindArrow(relativeDeg = relative, tint = labelColor)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(text = label, color = labelColor, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(2.dp))
            Text(text = detail, color = TextDim, fontSize = 12.sp, maxLines = 1)
        }
        if (wind != null) {
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = String.format(Locale.US, "%.0f", wind.speedKmh * unit.factor),
                    style = TextStyle(
                        color = TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum",
                    ),
                )
                Text(text = "风速 ${unit.label}", color = TextDim, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun WindArrow(relativeDeg: Float?, tint: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(TrackColor),
        contentAlignment = Alignment.Center,
    ) {
        if (relativeDeg == null) {
            Text(text = "—", color = TextFaint, fontSize = 14.sp)
        } else {
            Canvas(
                modifier = Modifier
                    .size(22.dp)
                    .graphicsLayer { rotationZ = relativeDeg + 180f }
            ) {
                val w = size.width
                val h = size.height
                val stroke = 2.2.dp.toPx()
                drawLine(
                    color = tint,
                    start = Offset(w / 2f, h - stroke / 2f),
                    end = Offset(w / 2f, h * 0.32f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
                val head = Path().apply {
                    moveTo(w / 2f, 0f)
                    lineTo(w / 2f - w * 0.3f, h * 0.42f)
                    lineTo(w / 2f + w * 0.3f, h * 0.42f)
                    close()
                }
                drawPath(path = head, color = tint)
            }
        }
    }
}

private fun formatElapsed(ms: Long): String {
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
