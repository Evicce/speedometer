package com.dex.speedometer.ui

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dex.speedometer.MusicCommand
import com.dex.speedometer.MusicState
import com.dex.speedometer.ui.theme.*

@Composable
internal fun MusicBar(music: MusicState, send: (MusicCommand) -> Unit) {
    val context = LocalContext.current
    var explain by rememberSaveable { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(18.dp))
            .padding(start = 14.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.weight(1f).heightIn(min = 48.dp).clickable(enabled = !music.access) { explain = true },
            verticalArrangement = Arrangement.Center,
        ) {
            Text(music.title?.takeIf { it.isNotBlank() } ?: if (music.netease) "网易云音乐" else "系统音乐",
                color = Primary, fontSize = 16.sp, fontWeight = FontWeight.Bold,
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
                color = if (music.access) Secondary else Lime, fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (music.netease) {
            IconButton(onClick = { send(MusicCommand.HEART) }) {
                Icon(
                    if (music.liked == true) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    contentDescription = when (music.liked) {
                        true -> "取消红心"
                        false -> "添加红心"
                        null -> "红心操作不可用"
                    },
                    tint = when (music.liked) {
                        true -> Color(0xFFFF5267)
                        false -> Primary
                        null -> Secondary.copy(alpha = .5f)
                    },
                )
            }
        }
        SkipButton(true) { send(MusicCommand.PREVIOUS) }
        IconButton(onClick = { send(MusicCommand.TOGGLE) }) {
            Box(Modifier.size(42.dp).background(Lime, CircleShape), contentAlignment = Alignment.Center) {
                if (music.playing) {
                    Canvas(Modifier.size(18.dp).semantics { contentDescription = "暂停" }) {
                        drawRect(Background, Offset(size.width * .1f, 0f), Size(size.width * .29f, size.height))
                        drawRect(Background, Offset(size.width * .61f, 0f), Size(size.width * .29f, size.height))
                    }
                } else Icon(Icons.Filled.PlayArrow, "播放", Modifier.size(28.dp), tint = Background)
            }
        }
        SkipButton(false) { send(MusicCommand.NEXT) }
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

@Composable
private fun SkipButton(previous: Boolean, click: () -> Unit) {
    IconButton(onClick = click) {
        Canvas(Modifier.size(20.dp).semantics { contentDescription = if (previous) "上一首" else "下一首" }) {
            rotate(if (previous) 180f else 0f) {
                val w = size.width
                drawPath(Path().apply {
                    moveTo(w * .1f, w * .1f)
                    lineTo(w * .69f, w * .5f)
                    lineTo(w * .1f, w * .9f)
                    close()
                }, Primary)
                drawRect(Primary, Offset(w * .73f, w * .1f), Size(w * .14f, w * .8f))
            }
        }
    }
}
