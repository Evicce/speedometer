package com.dex.speedometer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dex.speedometer.*
import com.dex.speedometer.ui.theme.*
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun SpeedometerScreen(
    state: SpeedUiState,
    permanentlyDenied: Boolean,
    onRequestPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenLocationSettings: () -> Unit,
    onSelectUnit: (SpeedUnit) -> Unit,
    onResetTrip: () -> Unit,
    onToggleOverlay: () -> Unit,
    onCalibrateLevel: () -> Unit,
    onHistory: () -> Unit = {},
    writeFailed: Boolean = false,
    music: MusicState = MusicState(),
    onMusicCommand: (MusicCommand) -> Unit = {},
) {
    val recording = state.recordingId != null
    var resetting by rememberSaveable(state.recordingId) { mutableStateOf(false) }
    var calibrating by rememberSaveable { mutableStateOf(false) }
    val needsPermission = state.status == TrackingStatus.NO_PERMISSION
    val needsGps = state.status == TrackingStatus.GPS_OFF
    val settings = permanentlyDenied || state.approximateOnly

    Box(
        Modifier.fillMaxSize().background(Background).safeDrawingPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier.widthIn(max = 520.dp).fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TopBar(state.unit, onSelectUnit, onHistory)
            if (writeFailed) SaveWarning()
            LocationStatus(state)
            Spacer(Modifier.height(14.dp))
            SpeedGauge(state.displaySpeed, state.unit)
            Spacer(Modifier.height(10.dp))
            LiveMetrics(state)
            Spacer(Modifier.height(10.dp))
            MusicBar(music, onMusicCommand)
            Spacer(Modifier.height(12.dp))

            if (needsPermission || needsGps) {
                Text(
                    when {
                        needsGps -> "请开启系统定位以恢复测速和风况判断。"
                        state.approximateOnly -> "当前仅允许大致位置，请在应用权限中开启精确位置。"
                        else -> "测速需要精确位置。查询风况时会将当前位置的经纬度发送给 Open‑Meteo。"
                    },
                    color = Secondary, fontSize = 14.sp, lineHeight = 21.sp,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                )
                Button(
                    onClick = when {
                        needsGps -> onOpenLocationSettings
                        settings -> onOpenAppSettings
                        else -> onRequestPermission
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) {
                    Text(when {
                        needsGps -> "开启系统定位"
                        settings -> "前往权限设置"
                        else -> "允许精确定位"
                    }, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(top = if (needsPermission || needsGps) 8.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilledTonalButton(
                    onClick = { calibrating = true },
                    enabled = state.canCalibrate,
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = Panel, contentColor = Primary),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(8.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                ) {
                    Text("倾角校准", fontSize = 16.sp, fontWeight = FontWeight.Medium)
                }
                if (!needsPermission || state.overlayActive) {
                    Button(
                        onClick = onToggleOverlay,
                        enabled = state.overlayActive || !needsGps,
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(8.dp),
                        modifier = Modifier.weight(1.25f).heightIn(min = 52.dp),
                    ) {
                        val color = LocalContentColor.current
                        Canvas(Modifier.size(21.dp)) {
                            drawRoundRect(color, cornerRadius = CornerRadius(3.dp.toPx()),
                                style = Stroke(1.7.dp.toPx()))
                            drawRect(color, Offset(size.width * .43f, size.height * .48f), Size(size.width * .42f, size.height * .36f))
                        }
                        Spacer(Modifier.width(9.dp))
                        Text(if (state.overlayActive) "关闭浮窗" else "开启浮窗",
                            fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            TripStats(state) { resetting = true }
        }
    }
    if (resetting || calibrating) {
        val close = { resetting = false; calibrating = false }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(when {
                calibrating -> "校准倾角"
                recording -> "结束并保存行程？"
                else -> "重置本次统计？"
            }) },
            text = {
                Text(when {
                    calibrating -> "停车后保持车身直立，固定好手机。确认后会将当前姿态设为 0°，并重置最大倾角。"
                    recording -> "本段将存入历史行程。继续移动时会自动开始新行程。"
                    else -> "仅清空当前统计，已保存的历史行程不受影响。"
                })
            },
            confirmButton = {
                TextButton(
                    enabled = resetting || state.canCalibrate,
                    onClick = {
                        if (resetting) onResetTrip() else onCalibrateLevel()
                        close()
                    },
                ) { Text(if (calibrating) "设为 0°" else if (recording) "结束并保存" else "重置") }
            },
            dismissButton = { TextButton(onClick = close) { Text("取消") } },
        )
    }
}

@Composable
private fun TopBar(unit: SpeedUnit, onSelect: (SpeedUnit) -> Unit, onHistory: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth.value / LocalDensity.current.fontScale < 314
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (!compact) {
                Canvas(Modifier.size(26.dp)) {
                    repeat(3) { i ->
                        val x = size.width * (.08f + .275f * i)
                        drawLine(Lime.copy(alpha = .4f + .3f * i),
                            Offset(x, size.height * .81f), Offset(x + size.width * .26f, size.height * .19f),
                            strokeWidth = size.width * .17f)
                    }
                }
                Spacer(Modifier.width(10.dp))
            }
            Text("时速表", fontSize = if (compact) 18.sp else 21.sp, fontWeight = FontWeight.Bold, color = Primary,
                modifier = Modifier.weight(1f))
            TextButton(onClick = onHistory, contentPadding = PaddingValues(horizontal = 7.dp)) {
                Text("历史行程", fontSize = 14.sp)
            }
            Spacer(Modifier.width(5.dp))
            Row(Modifier.background(Panel, RoundedCornerShape(14.dp)).padding(3.dp)) {
                SpeedUnit.entries.forEach { item ->
                    val active = item == unit
                    Box(
                        Modifier.clip(RoundedCornerShape(11.dp))
                            .background(if (active) Rule else Color.Transparent)
                            .selectable(active, role = Role.RadioButton) { onSelect(item) }
                            .padding(horizontal = 10.dp).heightIn(min = 40.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(item.label, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                            color = if (active) Lime else Secondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun LocationStatus(state: SpeedUiState) {
    val active = state.status == TrackingStatus.ACTIVE
    val label = when (state.status) {
        TrackingStatus.NO_PERMISSION -> if (state.approximateOnly) "需要精确位置" else "定位未授权"
        TrackingStatus.GPS_OFF -> "定位已关闭"
        TrackingStatus.SEARCHING -> "正在搜星"
        TrackingStatus.ACTIVE -> "已定位" + (state.accuracyMeters?.let { "  ±${it.roundToInt()} m" } ?: "")
    }
    Row(Modifier.padding(top = 15.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(16.dp)) {
            repeat(4) { i ->
                val x = size.width * (.11f + .26f * i)
                drawLine(if (active) Lime else Amber, Offset(x, size.height * .92f),
                    Offset(x, size.height * (.71f - .21f * i)), size.width * .15f)
            }
        }
        Spacer(Modifier.width(8.dp))
        val satellites = if (state.satellitesInView > 0) "  ·  卫星 ${state.satellitesUsed}/${state.satellitesInView}" else ""
        Text(label + satellites, color = if (active) Secondary else Amber, fontSize = 14.sp)
    }
}

internal val windDirections = listOf("北风", "东北风", "东风", "东南风", "南风", "西南风", "西风", "西北风")

@Composable
private fun LiveMetrics(state: SpeedUiState) {
    val wind = state.wind
    val status = state.windStatus
    val direction = wind?.let { windDirections[((it.fromDeg + 22.5f) / 45f).toInt() % 8] }
    val detail = when (status) {
        WindStatus.NO_FIX -> "等待定位"
        WindStatus.LOADING -> "查询当地风况"
        WindStatus.UNAVAILABLE -> "稍后自动重试"
        WindStatus.CALM -> "0 ${state.unit.label}"
        else -> {
            val speed = wind!!.speedKmh * state.unit.factor
            val number = if (speed < 1f) "<1" else speed.roundToInt().toString()
            "$direction  $number ${state.unit.label}"
        }
    }
    Row(
        Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(20.dp))
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("倾角", color = Secondary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val dialWidth = minOf(58.dp, maxWidth * .4f)
                val limit = with(LocalDensity.current) { (maxWidth * .24f).toSp() }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 5.dp)) {
                    LeanDial(state.displayLean, Modifier.size(dialWidth, dialWidth * .62f))
                    Spacer(Modifier.width(6.dp))
                    Text(state.leanText, color = state.leanColor, fontSize = minOf(32f, limit.value).sp,
                        fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
            Text(
                when {
                    state.tiltAvailable -> "最大 ${state.maxLeanDeg.roundToInt()}°"
                    state.canCalibrate -> "请校准倾角"
                    else -> "暂无数据"
                },
                color = Secondary, fontSize = 13.sp,
            )
        }
        VerticalDivider(Modifier.height(78.dp), color = Rule)
        Metric("风况", status.label, detail, status.tint, Modifier.weight(1f)) {
            val angle = state.relativeWind
            Canvas(Modifier.size(21.dp)) {
                val w = size.width
                val stroke = 2.dp.toPx()
                if (angle == null) {
                    for (i in 0..2) {
                        val y = w * (.24f + i * .26f)
                        drawLine(Secondary, Offset(w * .1f, y), Offset(w * (.92f - i * .16f), y), stroke, StrokeCap.Round)
                    }
                } else {
                    rotate(angle + 180f) {
                        val tip = Offset(center.x, w * .09f)
                        drawLine(status.tint, tip, Offset(center.x, w * .91f), stroke, StrokeCap.Round)
                        for (x in listOf(.16f, .84f)) {
                            drawLine(status.tint, tip, Offset(w * x, w * .43f), stroke, StrokeCap.Round)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Metric(
    title: String, value: String, detail: String, color: Color,
    modifier: Modifier, icon: @Composable () -> Unit,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            icon()
            Spacer(Modifier.width(6.dp))
            Text(title, color = Secondary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        }
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val limit = with(LocalDensity.current) { (maxWidth / 4.15f).toSp() }
            Text(value, color = color, fontWeight = FontWeight.Bold,
                fontSize = minOf(32f, limit.value).sp, maxLines = 1, modifier = Modifier.padding(vertical = 5.dp))
        }
        Text(detail, color = Secondary, fontSize = 13.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun TripStats(state: SpeedUiState, onReset: () -> Unit) {
    val unit = state.unit
    val recording = state.recordingId != null
    val time = durationText(state.elapsedMs)
    val distance = String.format(Locale.US, "%.2f", state.distanceKm * unit.factor)
    Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("本次行程", color = Primary, fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f))
            if (recording) Text("● 记录中", color = Lime, fontSize = 13.sp)
            TextButton(onClick = onReset) {
                Text(if (recording) "结束行程" else "重置统计", color = if (recording) Primary else Secondary)
            }
        }
        Text(
            if (recording) "锁屏后继续记录，连续 5 分钟未移动或未定位将自动结束。"
            else "移动后自动开始记录，行程仅保存在本机。",
            color = Secondary, fontSize = 13.sp, lineHeight = 19.sp,
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        )
        HorizontalDivider(color = Rule)
        Row(Modifier.padding(vertical = 12.dp)) {
            Stat("里程 · ${unit.distanceLabel}", distance)
            Stat("用时", time)
        }
        Row(Modifier.padding(bottom = 12.dp)) {
            Stat("平均时速 · ${unit.label}", (state.avgSpeedKmh * unit.factor).roundToInt().toString())
            Stat("最高时速 · ${unit.label}", (state.maxSpeedKmh * unit.factor).roundToInt().toString())
        }
        HorizontalDivider(color = Rule)
        Row(Modifier.padding(vertical = 12.dp)) {
            Stat("俯仰角", if (state.tiltAvailable) "${state.pitchDeg.roundToInt()}°" else "—")
            Stat("纵向加速度", if (state.gAvailable) String.format(Locale.US, "%+.2f g", state.currentG) else "—")
        }
        Row(Modifier.padding(bottom = 16.dp)) {
            Stat("最大加速", String.format(Locale.US, "%.2f g", state.maxAccelG))
            Stat("最大减速", String.format(Locale.US, "%.2f g", state.maxDecelG))
        }
        val angle = state.relativeWind?.let { "来风与航向夹角 ${abs(it).roundToInt()}°。" }.orEmpty()
        Text(
            "${angle}风况根据 Open‑Meteo 的 10 米高度风场和 GPS 航向估算。倾角以手机校准姿态为准。",
            color = Secondary, fontSize = 13.sp, lineHeight = 20.sp,
        )
    }
}

@Composable
internal fun RowScope.Stat(label: String, value: String) {
    Column(Modifier.weight(1f)) {
        Text(label, color = Secondary, fontSize = 13.sp)
        Text(value, color = Primary, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
    }
}
