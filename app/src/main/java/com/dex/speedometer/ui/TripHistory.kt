package com.dex.speedometer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dex.speedometer.*
import com.dex.speedometer.ui.theme.*
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun durationText(ms: Long): String {
    val seconds = ms / 1000
    return String.format(Locale.US, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
}

private fun Long.date(pattern: String): String = Instant.ofEpochMilli(this)
    .atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern(pattern, Locale.CHINA))

private fun decimals(value: Number, places: Int = 2) =
    String.format(Locale.US, "%.${places}f", value.toDouble())

@Composable
internal fun SaveWarning() {
    Text("行程保存失败，请检查本机存储空间。", color = Coral, fontSize = 14.sp,
        modifier = Modifier.padding(vertical = 8.dp))
}

@Composable
internal fun TripHistory(
    store: TripStore,
    unit: SpeedUnit,
    recordingId: String?,
    writeFailed: Boolean,
    onClose: () -> Unit,
) {
    val revision by store.updates.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var records by remember { mutableStateOf<List<TripSummary>?>(null) }
    var detail by remember(selected) { mutableStateOf<TripDetails?>(null) }
    var error by remember(selected) { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    val back = { if (selected == null) onClose() else selected = null }
    BackHandler(onBack = back)
    LaunchedEffect(selected, revision, retry) {
        error = false
        try {
            val id = selected
            if (id == null) records = store.history() else detail = store.details(id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = true
        }
    }

    Column(
        Modifier.fillMaxSize().background(Background).safeDrawingPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(start = 4.dp, end = 18.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = back, modifier = Modifier.semantics { contentDescription = "返回" }) {
                Chevron(back = true)
            }
            Text(if (selected == null) "历史行程" else "行程详情", fontSize = 21.sp,
                color = Primary, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(if (selected != null && recordingId == selected) "● 记录中" else "仅本机",
                fontSize = 13.sp, color = if (selected != null && recordingId == selected) Lime else Secondary)
        }
        if (writeFailed) SaveWarning()
        val rows = records
        val data = detail
        when {
            error -> TextButton(onClick = { retry++ }) { Text("读取失败，点击重试") }
            selected != null && data != null -> Details(data, unit)
            selected == null && rows != null -> HistoryList(rows, unit, recordingId, listState) { selected = it }
            else -> CircularProgressIndicator(Modifier.padding(36.dp))
        }
    }
}

@Composable
private fun Chevron(back: Boolean = false) {
    Canvas(Modifier.size(if (back) 20.dp else 15.dp)) {
        val x = if (back) .68f else .32f
        val tip = Offset(size.width * (1f - x), center.y)
        for (y in listOf(.12f, .88f)) {
            drawLine(if (back) Primary else Secondary, Offset(size.width * x, size.height * y),
                tip, 2.dp.toPx(), StrokeCap.Round)
        }
    }
}

@Composable
internal fun HistoryList(
    trips: List<TripSummary>, unit: SpeedUnit, recordingId: String?,
    listState: LazyListState, onOpen: (String) -> Unit,
) {
    if (trips.isEmpty()) {
        Column(Modifier.padding(horizontal = 24.dp, vertical = 70.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("还没有行程", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Primary)
            Spacer(Modifier.height(12.dp))
            Text("打开时速表，定位后开始移动即可自动记录。", color = Secondary, fontSize = 14.sp)
        }
        return
    }
    val months = remember(trips) { trips.groupBy { it.startMs.date("yyyy 年 M 月") } }
    LazyColumn(
        Modifier.widthIn(max = 560.dp).fillMaxSize(),
        state = listState, contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
    ) {
        item {
            DistanceHeader("累计里程", trips.sumOf { it.distanceKm }, unit,
                "共 ${trips.size} 段    ·    累计用时 ${durationText(trips.sumOf { it.elapsedMs })}")
        }
        months.forEach { (month, group) ->
            item(key = month) {
                Text(month, color = Secondary, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 26.dp, bottom = 10.dp))
                HorizontalDivider(color = Rule)
            }
            items(group, key = { it.id }) { trip ->
                Row(
                    Modifier.fillMaxWidth().clickable { onOpen(trip.id) }.padding(vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(trip.startMs.date("M 月 d 日  HH:mm"), color = Primary, fontSize = 16.sp,
                            fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(5.dp))
                        Text(durationText(trip.elapsedMs), color = Secondary, fontSize = 14.sp)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("${decimals(trip.distanceKm * unit.factor)} ${unit.distanceLabel}", color = Primary,
                            fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        val active = trip.id == recordingId
                        Text(if (active) "● 记录中" else "均速 ${decimals(trip.avgSpeedKmh * unit.factor, 1)} ${unit.label}",
                            color = if (active) Lime else Secondary, fontSize = 13.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Chevron()
                }
                HorizontalDivider(color = Rule)
            }
        }
    }
}

@Composable
private fun DistanceHeader(title: String, distance: Double, unit: SpeedUnit, subtitle: String) {
    Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(20.dp)).padding(20.dp)) {
        Text(title, color = Secondary, fontSize = 15.sp)
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(vertical = 4.dp)) {
            Text(decimals(distance * unit.factor), color = Lime, fontSize = 42.sp, fontWeight = FontWeight.Black)
            Text(unit.distanceLabel, color = Lime, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 8.dp, bottom = 6.dp))
        }
        Text(subtitle, color = Primary, fontSize = 14.sp)
    }
}

@Composable
internal fun Details(details: TripDetails, unit: SpeedUnit) {
    val trip = details.summary
    val sameDay = trip.startMs.date("yyyyMMdd") == trip.endMs.date("yyyyMMdd")
    val end = trip.endMs.date(if (sameDay) "HH:mm:ss" else "M 月 d 日 HH:mm:ss")
    Column(
        Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        DistanceHeader(trip.startMs.date("yyyy 年 M 月 d 日"), trip.distanceKm, unit,
            "${trip.startMs.date("HH:mm:ss")} – $end")
        Row {
            Stat("有效用时", durationText(trip.elapsedMs))
            Stat("平均时速 · ${unit.label}", decimals(trip.avgSpeedKmh * unit.factor, 1))
        }
        Row {
            Stat("最高时速 · ${unit.label}", decimals(trip.maxSpeedKmh * unit.factor, 1))
            Stat("最大倾角", trip.maxLean?.let { "${it.roundToInt()}°" } ?: "—")
        }
        HorizontalDivider(color = Rule)
        if (details.samples.isNotEmpty()) SampleChart(details, unit)
        HorizontalDivider(color = Rule)
        Row {
            Stat("最大加速", trip.maxAccel?.let { "${decimals(it)} g" } ?: "—")
            Stat("最大减速", trip.maxDecel?.let { "${decimals(it)} g" } ?: "—")
        }
        Row {
            Stat("最大俯仰角", trip.maxPitch?.let { "${it.roundToInt()}°" } ?: "—")
            val winds = remember(details) { details.samples.mapNotNull { it.windKmh } }
            Stat("平均风速 · ${unit.label}", if (winds.isEmpty()) "—" else decimals(winds.average() * unit.factor, 1))
        }
        Text("用时不含定位中断和末尾等待结束的时间。风速为采样点平均值，缺少数据时显示 —。", color = Secondary,
            fontSize = 13.sp, lineHeight = 20.sp, modifier = Modifier.padding(bottom = 18.dp))
    }
}

@Composable
private fun SampleChart(details: TripDetails, unit: SpeedUnit) {
    val samples = details.samples
    val trip = details.summary
    val span = samples.last().offsetMs.coerceAtLeast(1L)
    var selected by rememberSaveable(trip.id) { mutableStateOf<Int?>(null) }
    val index = (selected ?: samples.lastIndex).coerceIn(samples.indices)
    val point = samples[index]
    fun pick(fraction: Float) {
        val t = (span * fraction).toLong()
        val i = samples.binarySearchBy(t) { it.offsetMs }
        val next = if (i >= 0) i else (-i - 1).coerceAtMost(samples.lastIndex)
        selected = if (next > 0 && abs(samples[next - 1].offsetMs - t) < abs(samples[next].offsetMs - t)) next - 1 else next
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("时速变化", color = Primary, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Text("滑动查看采样点", color = Secondary, fontSize = 13.sp)
    }
    Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(18.dp)).padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("${decimals(point.speedKmh * unit.factor, 1)} ${unit.label}", color = Lime, fontSize = 22.sp,
                fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text((trip.startMs + point.offsetMs).date("HH:mm:ss"), color = Primary, fontSize = 15.sp)
        }
        Canvas(
            Modifier.fillMaxWidth().padding(vertical = 14.dp).height(102.dp)
                .pointerInput(samples) { detectTapGestures { pick(it.x / size.width) } }
                .pointerInput(samples) { detectHorizontalDragGestures { change, _ -> pick(change.position.x / size.width) } },
        ) {
            val height = size.height
            val width = size.width
            val peak = trip.maxSpeedKmh.coerceAtLeast(1f)
            fun pos(p: TripSample) = Offset(width * p.offsetMs / span, height * (1f - p.speedKmh / peak))
            for (i in 0..3) {
                val y = height * i / 3
                drawLine(Rule, Offset(0f, y), Offset(width, y), 1.dp.toPx())
            }
            samples.forEachIndexed { i, sample ->
                val here = pos(sample)
                if (i > 0 && sample.offsetMs - samples[i - 1].offsetMs <= 8000) {
                    drawLine(Lime, pos(samples[i - 1]), here, 2.dp.toPx(), StrokeCap.Round)
                } else drawCircle(Lime, 2.dp.toPx(), here)
            }
            val selectedPoint = pos(point)
            drawLine(Secondary, Offset(selectedPoint.x, 0f), Offset(selectedPoint.x, height), 1.dp.toPx())
            drawCircle(Primary, 5.dp.toPx(), selectedPoint)
            drawCircle(Background, 2.5.dp.toPx(), selectedPoint)
        }
        val wind = point.windKmh?.let { "${decimals(it * unit.factor, 1)} ${unit.label}" } ?: "—"
        val from = point.windFrom?.takeIf { point.windStatus != WindStatus.CALM }
            ?.let { windDirections[((it + 22.5f) / 45f).toInt() % 8] }.orEmpty()
        val lean = formatLean(point.lean)
        val pitch = point.pitch?.let { "${it.roundToInt()}°" } ?: "—"
        val g = point.acceleration?.let { "${decimals(it)} g" } ?: "—"
        val accuracy = point.accuracy?.let { "±${it.roundToInt()} m" } ?: "—"
        val heading = point.heading?.let { "${it.roundToInt()}°" } ?: "—"
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                LeanDial(point.lean, Modifier.size(44.dp, 28.dp))
                Text(lean, color = Primary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
            VerticalDivider(Modifier.height(48.dp), color = Rule)
            Column(Modifier.weight(1f)) {
                Text("${point.windStatus.label}  $from  $wind", color = point.windStatus.tint, fontSize = 15.sp)
                Text("俯仰 $pitch   ·   $g", color = Secondary, fontSize = 13.sp)
                Text("航向 $heading   ·   定位精度 $accuracy", color = Secondary, fontSize = 13.sp)
            }
        }
    }
}
