package com.offlinelisten.booktts.core.store

import android.content.Context
import android.content.SharedPreferences

/**
 * 上次退出时的**听书会话**快照。
 *
 * 和音乐的播放队列一样，目的只有一个：
 * 应用重启后，底部的迷你播放条还能显示「上次在读哪本书、哪一章、读到哪儿」。
 */
data class BookSessionSnapshot(
    /** 书 id（书架里的唯一标识） */
    val bookId: String = "",
    val bookTitle: String = "",
    val author: String = "",
    /** 上次在读第几章（从 0 开始） */
    val chapterIndex: Int = 0,
    val chapterTitle: String = "",
    /** 本章已读字数 */
    val charDone: Int = 0,
    /** 本章总字数 */
    val charTotal: Int = 0,
    /** 本章朗读单元总数 */
    val utteranceCount: Int = 0,
    /** 全书章节数 */
    val chapterCount: Int = 0,
    /**
     * 上次退出时是不是**正在朗读**。
     *
     * 进程被系统回收后，前台服务会被重新拉起来（START_STICKY），
     * 但控制器是进程内的单例 —— 进程一死，「读到哪儿」这些内存状态全没了。
     * 靠这个标记才能在重建之后接着往下读，而不是让用户手动再点一次播放。
     */
    val wasPlaying: Boolean = false
)

/**
 * 听书会话快照的编解码。
 *
 * 纯函数，不碰 Android 框架，可以直接写单元测试。
 *
 * 存成一行，字段用制表符分隔；写入前把制表符和换行换成空格，
 * 所以解析时按制表符切分是安全的。
 */
object BookSessionCodec {

    /**
     * 字段个数。
     *
     * 保持 9 而不是 10：老版本写的数据只有 9 个字段，
     * 少一个字段不该让整段阅读进度作废 —— 第 10 个字段（wasPlaying）
     * 是可选的，读不到就当成「没在播」。
     */
    private const val FIELDS = 9

    fun encode(snap: BookSessionSnapshot): String = listOf(
        clean(snap.bookId),
        clean(snap.bookTitle),
        clean(snap.author),
        snap.chapterIndex.toString(),
        clean(snap.chapterTitle),
        snap.charDone.toString(),
        snap.charTotal.toString(),
        snap.utteranceCount.toString(),
        snap.chapterCount.toString(),
        if (snap.wasPlaying) "1" else "0"
    ).joinToString("\t")

    /** 解析；数据不认识或坏了就返回 null（调用方按「没有历史」处理） */
    fun decode(text: String): BookSessionSnapshot? {
        if (text.isBlank()) return null
        val p = text.split('\t')
        if (p.size < FIELDS) return null
        val id = p[0]
        if (id.isBlank()) return null
        return BookSessionSnapshot(
            bookId = id,
            bookTitle = p[1],
            author = p[2],
            chapterIndex = p[3].toIntOrNull()?.coerceAtLeast(0) ?: 0,
            chapterTitle = p[4],
            charDone = p[5].toIntOrNull()?.coerceAtLeast(0) ?: 0,
            charTotal = p[6].toIntOrNull()?.coerceAtLeast(0) ?: 0,
            utteranceCount = p[7].toIntOrNull()?.coerceAtLeast(0) ?: 0,
            chapterCount = p[8].toIntOrNull()?.coerceAtLeast(0) ?: 0,
            wasPlaying = p.getOrNull(9) == "1"
        )
    }

    /** 字段里的制表符 / 换行会破坏格式，统一换成空格 */
    private fun clean(s: String): String =
        s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')
}

/**
 * 跨页面的会话状态（SharedPreferences 持久化）。
 *
 * 这里存的是「上次关掉应用时我在干什么」：
 *  - 听书会话快照（哪本书、哪一章、读到哪儿）；
 *  - 最后活跃的是音乐还是听书（决定底部播放条恢复时显示谁）。
 */
class SessionStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("offlinelisten_session", Context.MODE_PRIVATE)

    // ------------------------------------------------------------------ 听书会话

    fun loadBook(): BookSessionSnapshot? =
        BookSessionCodec.decode(prefs.getString(KEY_BOOK, "") ?: "")

    fun saveBook(snapshot: BookSessionSnapshot) {
        prefs.edit().putString(KEY_BOOK, BookSessionCodec.encode(snapshot)).apply()
    }

    fun clearBook() {
        prefs.edit().remove(KEY_BOOK).apply()
    }

    // ------------------------------------------------------------------ 播放来源

    /**
     * 上次活跃的播放来源：true = 听书，false = 音乐。
     *
     * 音乐和听书会互相暂停，两边都停着的时候，
     * 底部播放条要显示「最后动起来的那一个」—— 这个信息以前只存在内存里，
     * 应用一关就没了，重开后底部条只能靠猜。
     *
     * 写入用的是 **commit** 而不是 apply：apply 是异步落盘的，
     * 进程被系统直接回收时那次写入可能还没落下去，
     * 于是「上次听的是音乐」就丢了，重开又变回听书。
     * 这条值很少改（只在播放来源真的切换时），同步写一次不心疼。
     */
    var lastSourceIsBook: Boolean
        get() = prefs.getBoolean(KEY_SOURCE_BOOK, false)
        set(v) {
            prefs.edit().putBoolean(KEY_SOURCE_BOOK, v).commit()
        }

    companion object {
        private const val KEY_BOOK = "book_session"
        private const val KEY_SOURCE_BOOK = "last_source_is_book"
    }
}
