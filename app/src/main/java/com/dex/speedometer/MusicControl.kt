package com.dex.speedometer

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.MediaMetadata
import android.media.Rating
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.lang.ref.WeakReference

internal const val NETEASE = "com.netease.cloudmusic"

internal data class MusicState(
    val access: Boolean = false,
    val title: String? = null,
    val artist: String? = null,
    val playing: Boolean = false,
    val netease: Boolean = false,
    val liked: Boolean? = null,
    val mediaId: String? = null,
    val canToggleHeart: Boolean = false,
) {
    fun sameTrack(other: MusicState) =
        mediaId == other.mediaId && title == other.title && artist == other.artist
}

internal enum class MusicCommand { PREVIOUS, TOGGLE, NEXT, HEART }

// 仅匹配语义明确的红心操作，避免误触歌单收藏、下载或“不感兴趣”。
internal fun heartState(label: String): Boolean? = when (label.trim().lowercase()) {
    "喜欢", "我喜欢", "喜欢这首歌", "喜欢歌曲", "标记为喜欢", "红心", "加红心", "添加红心", "未喜欢", "未红心", "喜爱",
    "like", "love", "add to liked songs" -> false
    "取消喜欢", "取消我喜欢", "取消喜欢这首歌", "取消红心", "已喜欢", "已红心", "移除红心", "取消喜爱",
    "unlike", "unlove", "remove from liked songs" -> true
    else -> null
}

internal class HeartAction(val liked: Boolean, val send: () -> Unit)

// 同一会话会连续播放多首歌。切歌时元数据可能先到，上一首的自定义按钮仍留在播放状态里。
internal class CustomHeartSync {
    private data class Update(val time: Long, val queueId: Long, val liked: Boolean?)
    private var last: Update? = null
    private var stale = false

    fun reset() {
        last = null
        stale = false
    }

    fun isCurrent(trackChanged: Boolean, time: Long, queueId: Long, liked: Boolean?): Boolean {
        val update = Update(time, queueId, liked)
        stale = update == last && (trackChanged || stale)
        last = update
        return !stale
    }
}

// 通知使用权由用户在系统设置中单独开启。只在仪表可见时查询网易云当前曲目的按钮。
class MusicNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        service = WeakReference(this)
        changed?.invoke()
    }

    override fun onListenerDisconnected() {
        if (service?.get() === this) {
            service = null
            changed?.invoke()
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == NETEASE) changed?.invoke()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName == NETEASE) changed?.invoke()
    }

    internal companion object {
        private var service: WeakReference<MusicNotificationListener>? = null
        var changed: (() -> Unit)? = null

        fun heart(token: MediaSession.Token, title: String?): HeartAction? {
            val listener = service?.get() ?: return null
            val posted = runCatching { listener.activeNotifications }.getOrNull() ?: return null
            for (sbn in posted) {
                if (sbn.packageName != NETEASE) continue
                val notification = sbn.notification
                val extras = notification.extras
                @Suppress("DEPRECATION")
                val session = extras.getParcelable<MediaSession.Token>(Notification.EXTRA_MEDIA_SESSION)
                val song = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
                if (session != null && session != token) continue
                if (title.isNullOrBlank() || song != title) continue
                for (button in notification.actions.orEmpty()) {
                    val liked = heartState(button.title.toString()) ?: continue
                    val action = button.actionIntent ?: continue
                    if (action.creatorPackage == NETEASE) return HeartAction(liked) { action.send() }
                }
            }
            return null
        }
    }
}

private fun MediaMetadata?.heartRating(): Boolean? =
    this?.getRating(MediaMetadata.METADATA_KEY_USER_RATING)
        ?.takeIf { it.ratingStyle == Rating.RATING_HEART && it.isRated }
        ?.hasHeart()

internal fun MediaController.heartAction(
    rated: Boolean? = metadata.heartRating(),
    title: String? = metadata?.description?.title?.toString(),
    sync: CustomHeartSync = CustomHeartSync(),
    trackChanged: Boolean = false,
): HeartAction? {
    if (packageName != NETEASE) return null
    val state = playbackState
    val actions = state?.customActions.orEmpty().mapNotNull { action ->
        val liked = heartState(action.name.toString()) ?: return@mapNotNull null
        HeartAction(liked) { transportControls.sendCustomAction(action, action.extras) }
    }
    val current = sync.isCurrent(
        trackChanged, state?.lastPositionUpdateTime ?: 0L,
        state?.activeQueueItemId ?: MediaSession.QueueItem.UNKNOWN_ID.toLong(), actions.singleOrNull()?.liked,
    )
    if (rated != null && ratingType == Rating.RATING_HEART &&
        (state?.actions ?: 0L) and PlaybackState.ACTION_SET_RATING != 0L) {
        return HeartAction(rated) { transportControls.setRating(Rating.newHeartRating(!rated)) }
    }
    val custom = if (rated == null) actions.singleOrNull() else actions.firstOrNull { it.liked == rated }
    if (current && custom != null) return custom
    return MusicNotificationListener.heart(sessionToken, title)?.takeIf { rated == null || it.liked == rated }
}

private fun MediaController.isPlaying() = when (playbackState?.state) {
    PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING,
    PlaybackState.STATE_FAST_FORWARDING, PlaybackState.STATE_REWINDING -> true
    else -> false
}

internal class MusicControl(context: Context) {
    private val app = context.applicationContext
    private val sessions = app.getSystemService(MediaSessionManager::class.java)
    private val audio = app.getSystemService(AudioManager::class.java)
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val component = ComponentName(app, MusicNotificationListener::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val customHeart = CustomHeartSync()
    private var controller: MediaController? = null
    private var active = false
    private var registered = false
    var state by mutableStateOf(MusicState())
        private set

    private val playback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            if (active && controller == null) state = state.copy(playing = audio.isMusicActive)
        }
    }
    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { refresh() }
    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) { refresh() }
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            customHeart.reset()
            refresh()
        }
        override fun onSessionDestroyed() { refresh() }
    }

    fun start() {
        active = true
        audio.registerAudioPlaybackCallback(playback, handler)
        MusicNotificationListener.changed = { refresh() }
        refresh()
    }

    fun stop() {
        active = false
        audio.unregisterAudioPlaybackCallback(playback)
        MusicNotificationListener.changed = null
        handler.removeCallbacksAndMessages(null)
        observe(null)
        if (registered) runCatching { sessions.removeOnActiveSessionsChangedListener(sessionsChanged) }
        registered = false
    }

    private fun observe(next: MediaController?) {
        if (controller?.sessionToken == next?.sessionToken) return
        customHeart.reset()
        controller?.unregisterCallback(callback)
        controller = next
        next?.registerCallback(callback, handler)
    }

    private fun refresh(): HeartAction? {
        if (!active) return null
        try {
            if (Build.VERSION.SDK_INT >= 27 && !notifications.isNotificationListenerAccessGranted(component)) {
                observe(null)
                state = MusicState(playing = audio.isMusicActive)
                return null
            }
            val players = sessions.getActiveSessions(component)
            if (!registered) {
                sessions.addOnActiveSessionsChangedListener(sessionsChanged, component, handler)
                registered = true
            }
            observe(players.firstOrNull { it.isPlaying() } ?: players.firstOrNull())
            val player = controller
            val metadata = player?.metadata
            val song = metadata?.description
            val next = MusicState(
                access = true,
                title = song?.title?.toString(),
                mediaId = song?.mediaId,
                artist = song?.subtitle?.toString(),
                playing = player?.isPlaying() ?: audio.isMusicActive,
                netease = player?.packageName == NETEASE,
            )
            // 用户评分可只读，不能因播放器未开放修改权限而丢掉已确认的红心。
            val rated = if (next.netease) metadata.heartRating() else null
            val action = player?.heartAction(rated, next.title, customHeart, !next.sameTrack(state))
            state = next.copy(liked = rated ?: action?.liked, canToggleHeart = action != null)
            return action
        } catch (_: RuntimeException) {
            // 授权撤销、播放器退出或媒体数据异常时，仍可使用系统媒体键。
            observe(null)
            state = MusicState(playing = audio.isMusicActive)
            return null
        }
    }

    fun send(command: MusicCommand) {
        val shown = state
        val previous = controller?.sessionToken
        try {
            val action = refresh()
            val player = controller
            if (command == MusicCommand.HEART) {
                if (player == null || previous != player.sessionToken || shown != state) {
                    message("曲目或红心状态已变化，请确认后再试")
                    return
                }
                if (action == null || action.liked != state.liked) {
                    message("当前网易云播放器未提供可识别的红心操作")
                    return
                }
                action.send()
                // 由播放器确认状态，发送请求不等于收藏成功。
                handler.postDelayed({
                    refresh()
                    if (shown == state) message("网易云尚未更新红心状态，请在播放器中确认")
                }, 2000)
                return
            }
            val key = when (command) {
                MusicCommand.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                MusicCommand.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
                else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            }
            val requested = when (command) {
                MusicCommand.PREVIOUS -> PlaybackState.ACTION_SKIP_TO_PREVIOUS
                MusicCommand.NEXT -> PlaybackState.ACTION_SKIP_TO_NEXT
                else -> if (player?.isPlaying() == true) PlaybackState.ACTION_PAUSE else PlaybackState.ACTION_PLAY
            }
            if (player == null || (player.playbackState?.actions ?: 0L) and requested == 0L) {
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
                handler.postDelayed({ refresh() }, 450)
                return
            }
            val remote = player.transportControls
            when (command) {
                MusicCommand.PREVIOUS -> remote.skipToPrevious()
                MusicCommand.NEXT -> remote.skipToNext()
                else -> if (player.isPlaying()) remote.pause() else remote.play()
            }
        } catch (_: PendingIntent.CanceledException) {
            message("播放器通知已失效，请重新播放歌曲")
        } catch (_: RuntimeException) {
            message("音乐控制暂不可用，请在播放器中重试")
        }
    }

    private fun message(text: String) = Toast.makeText(app, text, Toast.LENGTH_SHORT).show()
}
