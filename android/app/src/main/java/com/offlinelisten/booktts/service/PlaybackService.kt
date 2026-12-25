package com.offlinelisten.booktts.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat.MediaStyle
import androidx.media.session.MediaButtonReceiver
import com.offlinelisten.booktts.MainActivity
import com.offlinelisten.booktts.R
import com.offlinelisten.booktts.core.player.PlayerController
import com.offlinelisten.booktts.core.player.PlayerState
import com.offlinelisten.booktts.core.player.PlaybackEventLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * 前台播放服务。
 *
 * 负责：
 *  - 让播放持续在后台运行（息屏、切换应用都能继续听）
 *  - 系统通知栏与锁屏上的播放控制（MediaSession）
 *  - 耳机 / 蓝牙按键
 *
 * 真正的播放逻辑在 [PlayerController] 里，服务只做「外壳」。
 */
class PlaybackService : Service() {

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var mediaSession: MediaSessionCompat? = null
    private var controller: PlayerController? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        val c = PlayerController.get(this)
        controller = c
        mediaSession = MediaSessionCompat(this, "OfflineListenSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    c.play()
                }

                override fun onPause() {
                    // 车机倒车、系统媒体面板、耳机按键发来的暂停都走这里。
                    // 这不是用户主动按暂停 —— 服务和媒体会话要先留着，
                    // 否则系统退出倒车档之后找不到听享这个媒体应用，
                    // 音频会自动切到别的播放器。
                    c.pauseForSystem()
                }

                override fun onStop() {
                    c.pause()
                }

                override fun onSkipToNext() {
                    c.nextChapter()
                }

                override fun onSkipToPrevious() {
                    c.prevChapter()
                }
            })
            setActive(true)
        }
        scope.launch {
            c.state.collect { st ->
                updateNotification(st)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        // intent 为 null = 进程被杀之后系统重新拉起了服务（START_STICKY）。
        // 这时进程里的控制器是全新的，得靠持久化的会话快照接着往下播，
        // 否则用户会发现「开着开着就没声了，必须手动再点一次播放」。
        if (intent == null) {
            controller?.resumeAfterProcessRestart()
        }
        if (action == Intent.ACTION_MEDIA_BUTTON) {
            mediaSession?.let { session ->
                try {
                    MediaButtonReceiver.handleIntent(session, intent)
                } catch (e: Throwable) {
                    // 忽略
                }
            }
            return START_STICKY
        }
        if (action == ACTION_TOGGLE || action == ACTION_NEXT || action == ACTION_PREV || action == ACTION_STOP) {
            controller?.let { c ->
                when (action) {
                    ACTION_TOGGLE -> c.toggle()
                    ACTION_NEXT -> c.nextChapter()
                    ACTION_PREV -> c.prevChapter()
                    ACTION_STOP -> c.pause()
                }
            }
            if (action == ACTION_STOP) {
                stopSelf()
                return START_NOT_STICKY
            }
            startForeground(NOTIFICATION_ID, buildNotification(controller?.state?.value ?: PlayerState()))
            return START_STICKY
        }
        startForeground(NOTIFICATION_ID, buildNotification(controller?.state?.value ?: PlayerState()))
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * 用户把应用从最近任务里划掉了。
     *
     * 如果还在播，就得把服务拉回来 —— 否则系统会认为「用户不想听了」，
     * 连前台服务一起收走，播放就断在中间。
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val st = controller?.state?.value
        if (st != null && st.playing) {
            PlaybackEventLog.log("服务", "应用被从最近任务划掉，但仍在播放，重新拉起服务")
            try {
                val intent = Intent(this, PlaybackService::class.java)
                androidx.core.content.ContextCompat.startForegroundService(this, intent)
            } catch (e: Throwable) {
                // 忽略
            }
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        val st = controller?.state?.value
        PlaybackEventLog.log(
            "服务",
            "前台服务被销毁（当时 playing=${st?.playing}，章节=${st?.chapterTitle.orEmpty()}）"
        )
        scope.cancel()
        mediaSession?.setActive(false)
        mediaSession?.release()
        mediaSession = null
        // 服务没了，控制器那边的「服务已启动」标志要复位，
        // 否则下一次播放会因为标志还挂着而拉不起前台服务（息屏/切后台后必停的元凶）。
        controller?.onServiceStopped()
        super.onDestroy()
    }

    private fun updateNotification(state: PlayerState) {
        if (!state.playing && !state.preparing && !state.systemPaused) {
            stopForegroundCompat()
            stopSelf()
            return
        }
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIFICATION_ID, buildNotification(state))
        } catch (e: Throwable) {
            // 忽略
        }
        mediaSession?.let { session ->
            session.setPlaybackState(
                PlaybackStateCompat.Builder()
                    .setActions(
                        PlaybackStateCompat.ACTION_PLAY or
                            PlaybackStateCompat.ACTION_PAUSE or
                            PlaybackStateCompat.ACTION_PLAY_PAUSE or
                            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                            PlaybackStateCompat.ACTION_STOP
                    )
                    .setState(
                        if (state.playing) PlaybackStateCompat.STATE_PLAYING
                        else PlaybackStateCompat.STATE_PAUSED,
                        state.charDone.toLong(),
                        if (state.charTotal > 0) 1.0f else 0f
                    )
                    .build()
            )
            session.setMetadata(
                MediaMetadataCompat.Builder()
                    .putString(MediaMetadataCompat.METADATA_KEY_TITLE, state.chapterTitle)
                    .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, state.bookTitle)
                    .build()
            )
        }
    }

    private fun buildNotification(state: PlayerState): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val toggleIcon = if (state.playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val toggleAction = if (state.playing) "暂停" else "继续播放"

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_headset)
            .setContentTitle(state.bookTitle.ifBlank { "离线听书" })
            .setContentText(state.chapterTitle.ifBlank { state.error })
            .setSubText("${state.chapterIndex + 1}/${state.chapterCount}")
            .setContentIntent(open)
            .setOngoing(state.playing)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(
                NotificationCompat.Action(
                    android.R.drawable.ic_media_previous,
                    "上一章",
                    servicePendingIntent(ACTION_PREV, 1)
                )
            )
            .addAction(
                NotificationCompat.Action(toggleIcon, toggleAction, servicePendingIntent(ACTION_TOGGLE, 2))
            )
            .addAction(
                NotificationCompat.Action(
                    android.R.drawable.ic_media_next,
                    "下一章",
                    servicePendingIntent(ACTION_NEXT, 3)
                )
            )

        if (state.charTotal > 0) {
            builder.setProgress(state.charTotal, state.charDone.coerceIn(0, state.charTotal), false)
        }
        // 用 MediaStyle 把通知和媒体会话绑在一起。
        //
        // 这一步看着不起眼，但车机的「恢复上次播放」是**按媒体会话**找人的：
        // 通知不是 MediaStyle 的话，系统媒体面板里根本没有听享这一项，
        // 车机退出倒车档后自然就选了别的播放器。
        builder.setStyle(
            MediaStyle()
                .setMediaSession(mediaSession?.sessionToken)
                .setShowActionsInCompactView(0, 1, 2)
        )
        return builder.build()
    }

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, PlaybackService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (e: Throwable) {
            // 忽略
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_playback),
            NotificationManager.IMPORTANCE_LOW
        )
        channel.description = getString(R.string.notif_channel_playback_desc)
        channel.setShowBadge(false)
        nm.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "playback"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_TOGGLE = "com.offlinelisten.booktts.TOGGLE"
        const val ACTION_NEXT = "com.offlinelisten.booktts.NEXT"
        const val ACTION_PREV = "com.offlinelisten.booktts.PREV"
        const val ACTION_STOP = "com.offlinelisten.booktts.STOP"

        fun handleAction(context: android.content.Context, action: String) {
            val c = PlayerController.get(context)
            when (action) {
                ACTION_TOGGLE -> c.toggle()
                ACTION_NEXT -> c.nextChapter()
                ACTION_PREV -> c.prevChapter()
                ACTION_STOP -> c.pause()
            }
        }
    }
}
