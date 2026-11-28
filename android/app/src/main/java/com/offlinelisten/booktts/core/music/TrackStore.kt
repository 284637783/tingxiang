package com.offlinelisten.booktts.core.music

import android.content.Context
import android.content.SharedPreferences

/**
 * 「用户添加到曲库的曲目」的编解码。
 *
 * 纯函数，不碰 Android 框架，可以直接写单元测试。
 *
 * 存成一个纯文本字符串：一行一首，字段用制表符分隔，顺序固定。
 * 字段内部不允许出现制表符和换行（写入前统一替换成空格），
 * 所以解析时按制表符切分就是安全的。
 */
object TrackCodec {

    /** 一首曲目的字段个数 */
    private const val FIELDS = 12

    fun encode(items: List<AudioItem>): String =
        items.joinToString("\n") { encodeItem(it) }

    fun encodeItem(item: AudioItem): String = listOf(
        item.id.toString(),
        clean(item.title),
        clean(item.artist),
        clean(item.album),
        item.albumId.toString(),
        item.durationMs.toString(),
        item.track.toString(),
        item.sizeBytes.toString(),
        item.dateAddedSec.toString(),
        clean(item.folder),
        clean(item.mimeType),
        clean(item.uriString)
    ).joinToString("\t")

    /** 解析；遇到字段不全的脏数据直接跳过，不让一行坏数据毁掉整个曲库 */
    fun decode(text: String): List<AudioItem> {
        if (text.isBlank()) return emptyList()
        val out = ArrayList<AudioItem>()
        for (line in text.split('\n')) {
            if (line.isBlank()) continue
            val p = line.split('\t')
            if (p.size < FIELDS) continue
            val item = AudioItem(
                id = p[0].toLongOrNull() ?: continue,
                title = p[1],
                artist = p[2],
                album = p[3],
                albumId = p[4].toLongOrNull() ?: 0L,
                durationMs = p[5].toLongOrNull() ?: 0L,
                track = p[6].toIntOrNull() ?: 0,
                sizeBytes = p[7].toLongOrNull() ?: 0L,
                dateAddedSec = p[8].toLongOrNull() ?: 0L,
                folder = p[9],
                mimeType = p[10],
                uriString = p[11]
            )
            if (item.uriString.isBlank()) continue
            out.add(item)
        }
        return out
    }

    /** 字段里的制表符 / 换行会破坏格式，统一换成空格 */
    private fun clean(s: String): String = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')
}

/**
 * 曲库（用户已添加的曲目）的持久化。
 *
 * 和 [PlaylistStore] 一样用 SharedPreferences 存纯文本，不引入额外依赖。
 */
class TrackStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("offlinelisten_tracks", Context.MODE_PRIVATE)

    fun load(): List<AudioItem> = TrackCodec.decode(prefs.getString(KEY, "") ?: "")

    fun save(items: List<AudioItem>) {
        prefs.edit().putString(KEY, TrackCodec.encode(items)).apply()
    }

    companion object {
        private const val KEY = "tracks"
    }
}
