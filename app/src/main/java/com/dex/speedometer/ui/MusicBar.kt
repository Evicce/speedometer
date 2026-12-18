package com.dex.speedometer.ui

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dex.speedometer.MusicCommand
import com.dex.speedometer.MusicState
import com.dex.speedometer.ui.theme.*
import kotlin.math.abs

@Composable
internal fun MusicBar(music: MusicState, send: (MusicCommand) -> Unit) {
    val context = LocalContext.current
    var explain by rememberSaveable { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val currentSend by rememberUpdatedState(send)
    var target by remember { mutableStateOf<MusicCommand?>(null) }
    Column(
        Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(20.dp))
            .pointerInput(haptics) {
                detectTrackSwipes(onTarget = { target = it }) { command ->
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    currentSend(command)
                }
            }
            .padding(horizontal = 10.dp).padding(top = 4.dp, bottom = 10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f).heightIn(min = 56.dp)
                    .clickable(enabled = !music.access) { explain = true }.padding(horizontal = 8.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(music.title?.takeIf { it.isNotBlank() } ?: if (music.netease) "网易云音乐" else "系统音乐",
                    color = Primary, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        !music.access -> "授权显示歌名  ›"
                        !music.artist.isNullOrBlank() -> music.artist
                        music.netease -> "网易云音乐"
                        music.title == null -> "请先播放音乐"
                        music.playing -> "播放中"
                        else -> "已暂停"
                    },
                    color = if (music.access) Secondary else Lime, fontSize = 13.sp, lineHeight = 18.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (music.netease) {
                IconButton(
                    onClick = { send(MusicCommand.HEART) },
                    enabled = music.canToggleHeart,
                    modifier = Modifier.size(56.dp),
                ) {
                    Icon(
                        if (music.liked == true) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = when (music.liked) {
                            true -> if (music.canToggleHeart) "取消红心" else "已红心"
                            false -> if (music.canToggleHeart) "添加红心" else "未红心"
                            null -> "红心状态未知"
                        },
                        modifier = Modifier.size(30.dp),
                        tint = when (music.liked) {
                            true -> Color(0xFFFF5267)
                            false -> Primary
                            null -> Secondary.copy(alpha = .5f)
                        },
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PlaybackButton("上一首", target == MusicCommand.PREVIOUS, { send(MusicCommand.PREVIOUS) }) {
                SkipIcon(previous = true, color = it)
            }
            PlaybackButton(if (music.playing) "暂停" else "播放", true, { send(MusicCommand.TOGGLE) }) { color ->
                if (music.playing) {
                    Canvas(Modifier.size(26.dp)) {
                        drawRect(color, Offset(size.width * .1f, 0f), Size(size.width * .29f, size.height))
                        drawRect(color, Offset(size.width * .61f, 0f), Size(size.width * .29f, size.height))
                    }
                } else Icon(Icons.Filled.PlayArrow, null, Modifier.size(42.dp), tint = color)
            }
            PlaybackButton("下一首", target == MusicCommand.NEXT, { send(MusicCommand.NEXT) }) {
                SkipIcon(previous = false, color = it)
            }
        }
    }

    if (explain) {
        AlertDialog(
            onDismissRequest = { explain = false },
            title = { Text("连接系统播放器") },
            text = {
                Text("请在通知使用权中开启「时速表音乐控制」。此权限允许读取通知。时速表只用它获取媒体会话和识别网易云当前歌曲的红心按钮，不保存或上传通知。\n\n不开启也能使用系统媒体键切歌和播放暂停。")
            },
            confirmButton = {
                TextButton(onClick = {
                    explain = false
                    runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                        .onFailure { Toast.makeText(context, "请在系统设置中搜索“通知使用权”", Toast.LENGTH_LONG).show() }
                }) { Text("打开设置") }
            },
            dismissButton = { TextButton(onClick = { explain = false }) { Text("暂不开启") } },
        )
    }
}

private suspend fun PointerInputScope.detectTrackSwipes(
    onTarget: (MusicCommand?) -> Unit,
    onSwipe: (MusicCommand) -> Unit,
) {
    val threshold = 56.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var dragging = false
        try {
            while (true) {
                val change = awaitPointerEvent().changes.singleOrNull() ?: break
                if (change.id != down.id || change.isConsumed) break
                val delta = change.position - down.position
                // 只接管横向拖动，让页面继续处理纵向滚动，轻触仍交给按钮。
                if (!dragging) {
                    if (!change.pressed) break
                    if (delta.getDistance() <= viewConfiguration.touchSlop) continue
                    if (abs(delta.x) <= abs(delta.y)) break
                    dragging = true
                }
                change.consume()
                val target = swipeCommand(delta.x, delta.y, threshold)
                onTarget(target)
                if (!change.pressed) {
                    target?.let(onSwipe)
                    break
                }
            }
        } finally {
            onTarget(null)
        }
    }
}

internal fun swipeCommand(dx: Float, dy: Float, threshold: Float): MusicCommand? = when {
    abs(dx) < threshold || abs(dx) < abs(dy) * 1.5f -> null
    dx < 0 -> MusicCommand.NEXT
    else -> MusicCommand.PREVIOUS
}

@Composable
private fun RowScope.PlaybackButton(
    label: String, highlighted: Boolean, click: () -> Unit, icon: @Composable (Color) -> Unit,
) {
    Box(
        Modifier.weight(1f).height(68.dp).clip(RoundedCornerShape(15.dp))
            .background(if (highlighted) Lime else Rule)
            .clickable(role = Role.Button, onClick = click)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { icon(if (highlighted) Background else Primary) }
}

@Composable
private fun SkipIcon(previous: Boolean, color: Color) {
    Canvas(Modifier.size(32.dp)) {
        rotate(if (previous) 180f else 0f) {
            val w = size.width
            drawPath(Path().apply {
                moveTo(w * .1f, w * .1f)
                lineTo(w * .69f, w * .5f)
                lineTo(w * .1f, w * .9f)
                close()
            }, color)
            drawRect(color, Offset(w * .73f, w * .1f), Size(w * .14f, w * .8f))
        }
    }
}
