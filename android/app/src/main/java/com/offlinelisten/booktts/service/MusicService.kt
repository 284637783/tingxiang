package com.offlinelisten.booktts.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.IBinder
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.LruCache
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat.MediaStyle
import androidx.media.session.MediaButtonReceiver
import com.offlinelisten.booktts.MainActivity
import com.offlinelisten.booktts.R
import com.offlinelisten.booktts.core.music.AudioScanner
import com.offlinelisten.booktts.core.music.MusicController
import com.offlinelisten.booktts.core.music.MusicState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 音乐前台播放服务。
 *
 * 负责通知栏与锁屏上的播放控制（MediaSession），以及耳机 / 蓝牙按键。
 * 真正的播放逻辑在 [MusicController]，这里只是「外壳」。
 */
class MusicService : Service() {

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var mediaSession: MediaSessionCompat? = null
    private var controller: MusicController? = null
    private var lastAlbumId = -1L

    private val artCache = object : LruCache<Long, Bitmap>(8) {}

    override fun onCreate() {
        super.onCreate()
        createChannel()
        val c = MusicController.get(this)
        controller = c
        mediaSession = MediaSessionCompat(this, "OfflineListenMusicSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    c.play()
                }

                override fun onPause() {
                    c.pause()
                }

                override fun onStop() {
                    c.pause()
                }

                override fun onSkipToNext() {
                    c.next()
                }

                override fun onSkipToPrevious() {
                    c.prev()
                }

                override fun onSeekTo(pos: Long) {
                    c.seekTo(pos)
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
        if (action != null && action.startsWith(ACTION_PREFIX)) {
            val c = controller
            when (action) {
                ACTION_TOGGLE -> c?.toggle()
                ACTION_NEXT -> c?.next()
                ACTION_PREV -> c?.prev()
                ACTION_STOP -> {
                    c?.pause()
                    stopForegroundCompat()
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
        }
        startForeground(NOTIFICATION_ID, buildNotification(controller?.state?.value ?: MusicState()))
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        mediaSession?.setActive(false)
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }

    private fun updateNotification(state: MusicState) {
        val item = state.current
        if (item == null) {
            // 没有当前曲目了才收起通知并停掉前台服务。
            // 以前「暂停（playing=false 且 loading=false）」也会走到这里，
            // 服务刚起来就被自己停掉，通知和锁屏控制时有时无。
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
            loadArt(item.albumId)
            session.setPlaybackState(
                PlaybackStateCompat.Builder()
                    .setActions(
                        PlaybackStateCompat.ACTION_PLAY or
                            PlaybackStateCompat.ACTION_PAUSE or
                            PlaybackStateCompat.ACTION_PLAY_PAUSE or
                            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                            PlaybackStateCompat.ACTION_SEEK_TO or
                            PlaybackStateCompat.ACTION_STOP
                    )
                    .setState(
                        if (state.playing) PlaybackStateCompat.STATE_PLAYING
                        else if (state.loading) PlaybackStateCompat.STATE_BUFFERING
                        else PlaybackStateCompat.STATE_PAUSED,
                        state.positionMs,
                        if (state.durationMs > 0) 1.0f else 0f
                    )
                    .build()
            )
            val builder = MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, item.displayTitle)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, item.displayArtist)
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, item.displayAlbum)
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, state.durationMs)
            artCache.get(item.albumId)?.let {
                builder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, it)
            }
            session.setMetadata(builder.build())
        }
    }

    private fun buildNotification(state: MusicState): Notification {
        val item = state.current
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_OPEN_MUSIC, true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val toggleIcon =
            if (state.playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val toggleAction = if (state.playing) "暂停" else "继续播放"

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_music)
            .setContentTitle(item?.displayTitle ?: "音乐")
            .setContentText(
                listOfNotNull(
                    item?.displayArtist?.takeIf { it.isNotBlank() },
                    item?.displayAlbum?.takeIf { it.isNotBlank() }
                ).joinToString(" · ")
            )
            .setSubText(state.queueLabel)
            .setContentIntent(open)
            .setOngoing(state.playing)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setShowWhen(false)
            .addAction(
                NotificationCompat.Action(
                    android.R.drawable.ic_media_previous,
                    "上一首",
                    servicePendingIntent(ACTION_PREV, 1)
                )
            )
            .addAction(
                NotificationCompat.Action(toggleIcon, toggleAction, servicePendingIntent(ACTION_TOGGLE, 2))
            )
            .addAction(
                NotificationCompat.Action(
                    android.R.drawable.ic_media_next,
                    "下一首",
                    servicePendingIntent(ACTION_NEXT, 3)
                )
            )

        artCache.get(item?.albumId ?: -1L)?.let { builder.setLargeIcon(it) }

        if (state.durationMs > 0) {
            builder.setProgress(
                state.durationMs.toInt(),
                state.positionMs.coerceIn(0, state.durationMs).toInt(),
                false
            )
        }

        builder.setStyle(
            MediaStyle()
                .setMediaSession(mediaSession?.sessionToken)
                .setShowActionsInCompactView(0, 1, 2)
        )
        return builder.build()
    }

    /** 专辑封面：异步加载并缓存 */
    private fun loadArt(albumId: Long) {
        if (albumId <= 0 || albumId == lastAlbumId) return
        lastAlbumId = albumId
        scope.launch {
            val bmp = withContext(Dispatchers.IO) {
                AudioScanner.loadAlbumArt(this@MusicService, albumId)
            }
            if (bmp != null) {
                artCache.put(albumId, bmp)
                val st = controller?.state?.value
                if (st != null) updateNotification(st)
            }
        }
    }

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, MusicService::class.java).setAction(action)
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
            getString(R.string.notif_channel_music),
            NotificationManager.IMPORTANCE_LOW
        )
        channel.description = getString(R.string.notif_channel_music_desc)
        channel.setShowBadge(false)
        nm.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "music"
        private const val NOTIFICATION_ID = 2002
        private const val ACTION_PREFIX = "com.offlinelisten.booktts.MUSIC_"

        const val ACTION_TOGGLE = ACTION_PREFIX + "TOGGLE"
        const val ACTION_NEXT = ACTION_PREFIX + "NEXT"
        const val ACTION_PREV = ACTION_PREFIX + "PREV"
        const val ACTION_STOP = ACTION_PREFIX + "STOP"

        /** 开始播放时调用，确保前台服务及时起来 */
        fun start(context: android.content.Context) {
            try {
                androidx.core.content.ContextCompat.startForegroundService(
                    context,
                    Intent(context, MusicService::class.java)
                )
            } catch (e: Throwable) {
                // 忽略
            }
        }

        fun stop(context: android.content.Context) {
            try {
                context.stopService(Intent(context, MusicService::class.java))
            } catch (e: Throwable) {
                // 忽略
            }
        }
    }
}
