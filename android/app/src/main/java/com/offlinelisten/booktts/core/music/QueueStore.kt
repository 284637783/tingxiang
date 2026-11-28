package com.offlinelisten.booktts.core.music

import android.content.Context
import android.content.SharedPreferences

/**
 * 上次退出时的**音乐播放状态**快照。
 *
 * 存在的意义：以前应用一重启，底部的迷你播放条就是空的，
 * 上次听到哪首、听到哪儿、用的什么播放模式全都丢了。
 * 这个快照把那些状态存下来，下次打开应用直接还原。
 */
data class MusicQueueSnapshot(
    /** 实际播放顺序的队列 */
    val items: List<AudioItem> = emptyList(),
    /** 当前曲目在队列里的下标 */
    val index: Int = 0,
    /** 上次退出时的播放位置（毫秒） */
    val positionMs: Long = 0L,
    /** 上次的播放模式：随机 / 单曲 / 列表 */
    val playMode: PlayMode = PlayMode.ALL,
    /** 队列来源说明，例如「专辑：某某」 */
    val queueLabel: String = ""
)

/**
 * 播放状态快照的编解码。
 *
 * 纯函数，不碰 Android 框架，可以直接写单元测试。
 *
 * 存成一个纯文本字符串：
 *   第 1 行是抬头（`@Q1` + 制表符分隔的元信息）；
 *   第 2 行起每行一首曲目，复用 [TrackCodec] 的格式。
 *
 * 曲目本身**不重复存**：MediaStore 的 id 足够定位，
 * 但为了在文件被删掉时也能正确显示，这里仍然把元信息一起存下来。
 */
object QueueCodec {

    /** 抬头标记；换格式时改这里，老数据会被当成不认识而丢弃 */
    private const val HEADER = "@Q1"

    /** 抬头里的字段个数：标记 + 下标 + 位置 + 模式 + 队列说明 */
    private const val HEADER_FIELDS = 5

    fun encode(snap: MusicQueueSnapshot): String {
        val sb = StringBuilder()
        sb.append(HEADER).append('\t')
            .append(snap.index).append('\t')
            .append(snap.positionMs.coerceAtLeast(0)).append('\t')
            .append(snap.playMode.name).append('\t')
            .append(clean(snap.queueLabel))
            .append('\n')
        sb.append(TrackCodec.encode(snap.items))
        return sb.toString()
    }

    /** 解析；数据不认识或坏了就返回 null（调用方按「没有历史」处理） */
    fun decode(text: String): MusicQueueSnapshot? {
        if (text.isBlank()) return null
        val lines = text.split('\n')
        val head = lines[0].split('\t')
        if (head.size < HEADER_FIELDS) return null
        if (head[0] != HEADER) return null
        val items = TrackCodec.decode(lines.drop(1).joinToString("\n"))
        if (items.isEmpty()) return null
        val mode = runCatching { PlayMode.valueOf(head[3]) }.getOrDefault(PlayMode.ALL)
        val index = head[1].toIntOrNull() ?: 0
        return MusicQueueSnapshot(
            items = items,
            index = index.coerceIn(0, items.size - 1),
            positionMs = head[2].toLongOrNull()?.coerceAtLeast(0) ?: 0L,
            playMode = mode,
            queueLabel = head[4]
        )
    }

    /** 字段里的制表符 / 换行会破坏格式，统一换成空格 */
    private fun clean(s: String): String =
        s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')
}

/**
 * 播放状态快照的持久化。
 *
 * 和 [TrackStore] 一样用 SharedPreferences 存纯文本，不引入额外依赖。
 */
class QueueStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("offlinelisten_queue", Context.MODE_PRIVATE)

    fun load(): MusicQueueSnapshot? = QueueCodec.decode(prefs.getString(KEY, "") ?: "")

    fun save(snapshot: MusicQueueSnapshot) {
        prefs.edit().putString(KEY, QueueCodec.encode(snapshot)).apply()
    }

    /** 清掉历史（队列空了、或用户主动清除时用） */
    fun clear() {
        prefs.edit().remove(KEY).apply()
    }

    companion object {
        private const val KEY = "queue_snapshot"
    }
}
