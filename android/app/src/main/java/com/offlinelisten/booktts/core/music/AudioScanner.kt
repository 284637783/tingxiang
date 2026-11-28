package com.offlinelisten.booktts.core.music

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.InputStream

/**
 * 从系统媒体库扫描本地音频。
 *
 * 只读本机媒体库，不联网。扫描到的曲目直接用 MediaPlayer 播放，
 * 所以格式必须在 Android 原生 MediaPlayer 的能力范围内（见 [SUPPORTED_EXTENSIONS]）。
 */
object AudioScanner {

    /**
     * Android 原生 MediaPlayer 能稳定播放的音频扩展名。
     * WMA / AIFF / MKA 不在其中（系统解码器不支持），不放进来免得用户点了播不出来。
     */
    val SUPPORTED_EXTENSIONS: Set<String> = setOf(
        "mp3", "mp2", "mpga", "m4a", "m4b", "m4r", "m4p", "mp4", "aac",
        "wav", "wave", "flac", "ogg", "oga", "opus", "amr", "awb",
        "3gp", "3gpp", "mid", "midi", "ts", "caf"
    )

    /** 少于这个长度的多半是提示音 / 铃声，直接过滤掉 */
    private const val MIN_DURATION_MS = 3_000L

    /**
     * 扫描设备上的音频文件。
     * 扫描失败（没有权限、媒体库不可用）时返回空列表，不抛异常。
     */
    fun scan(context: Context): List<AudioItem> {
        val items = ArrayList<AudioItem>()
        val resolver = context.contentResolver

        // API 29+ 用 VOLUME_EXTERNAL 才能把 SD 卡里的音乐也扫进来
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }

        val projection = ArrayList<String>().apply {
            add(MediaStore.Audio.Media._ID)
            add(MediaStore.Audio.Media.TITLE)
            add(MediaStore.Audio.Media.ARTIST)
            add(MediaStore.Audio.Media.ALBUM)
            add(MediaStore.Audio.Media.ALBUM_ID)
            add(MediaStore.Audio.Media.DURATION)
            add(MediaStore.Audio.Media.TRACK)
            add(MediaStore.Audio.Media.SIZE)
            add(MediaStore.Audio.Media.DATE_ADDED)
            add(MediaStore.Audio.Media.DISPLAY_NAME)
            add(MediaStore.Audio.Media.MIME_TYPE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Audio.Media.RELATIVE_PATH)
            }
        }.toTypedArray()

        try {
            resolver.query(
                collection,
                projection,
                null,
                null,
                "${MediaStore.Audio.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val trackCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
                val folderCol =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
                    } else {
                        -1
                    }

                while (cursor.moveToNext()) {
                    val displayName = cursor.getString(nameCol) ?: ""
                    val ext = displayName.substringAfterLast('.', "").lowercase()
                    if (!SUPPORTED_EXTENSIONS.contains(ext)) continue

                    val duration = cursor.getLong(durationCol)
                    if (duration < MIN_DURATION_MS) continue

                    val id = cursor.getLong(idCol)
                    val rawTitle = cursor.getString(titleCol).orEmpty()
                    val rawArtist = cursor.getString(artistCol).orEmpty()
                    val rawAlbum = cursor.getString(albumCol).orEmpty()
                    val title = rawTitle.ifBlank { displayName.substringBeforeLast('.') }

                    items.add(
                        AudioItem(
                            id = id,
                            title = title,
                            artist = rawArtist,
                            album = rawAlbum,
                            albumId = cursor.getLong(albumIdCol),
                            durationMs = duration,
                            track = cursor.getInt(trackCol),
                            sizeBytes = cursor.getLong(sizeCol),
                            dateAddedSec = cursor.getLong(dateCol),
                            folder = if (folderCol >= 0) cursor.getString(folderCol).orEmpty() else "",
                            mimeType = cursor.getString(mimeCol).orEmpty(),
                            uriString = ContentUris.withAppendedId(
                                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id
                            ).toString()
                        )
                    )
                }
            }
        } catch (e: Throwable) {
            // 没有权限或媒体库异常：返回空列表，界面会提示授权
            return items
        }
        return items
    }

    /** 专辑封面的 content URI */
    fun albumArtUri(albumId: Long): String =
        ContentUris.withAppendedId(
            Uri.parse("content://media/external/audio/albumart"), albumId
        ).toString()

    /**
     * 读取专辑封面。读不到返回 null（界面用默认图标占位）。
     */
    fun loadAlbumArt(context: Context, albumId: Long): Bitmap? {
        if (albumId <= 0) return null
        return try {
            context.contentResolver.openInputStream(Uri.parse(albumArtUri(albumId)))
                ?.use { input: InputStream -> BitmapFactory.decodeStream(input) }
        } catch (e: Throwable) {
            null
        }
    }
}
