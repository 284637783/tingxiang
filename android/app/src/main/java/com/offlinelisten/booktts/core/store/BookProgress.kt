package com.offlinelisten.booktts.core.store

import kotlin.math.floor

/**
 * 阅读进度百分比计算（纯逻辑，便于单元测试）
 */
object BookProgress {
    /**
     * 整本书的已读百分比（0-100，四舍五入）。
     *
     * 之前书架上的进度条是按章节数粗估的（第几章 / 总章数），
     * 一本前面几章特别长的书会显示得很不准。这里改成按字数算。
     *
     * @param chapterCharOffsets 每章开始前的累计字数；为空表示还没有偏移数据
     * @param totalChars 全书总字数
     * @param chapterIndex 当前读到第几章（0 基）
     * @param charInChapter 本章内已读字数
     * @param finished 是否已读完
     */
    fun percent(
        chapterCharOffsets: List<Int>,
        totalChars: Int,
        chapterIndex: Int,
        charInChapter: Int,
        finished: Boolean
    ): Int {
        // 读完了就是 100%：最后一章往往读不满，跟字数较劲反而会显示成 99%
        if (finished) return 100
        // 没有总字数就算不出比例，返回 0 而不是除以零
        if (totalChars <= 0) return 0
        val read = readChars(chapterCharOffsets, chapterIndex, charInChapter)
        val raw = read.toDouble() / totalChars.toDouble() * 100.0
        // 四舍五入。
        //
        // 这里不用 kotlin.math.round —— 它的规则是「正好一半时取偶数」，
        // 12.5% 会被算成 12%。而用户看到的百分比，按四舍五入的直觉应该是 13%。
        // 所以自己走 floor(x + 0.5)。
        // 夹在 0..100：偏移数据来自磁盘，脏数据也不该让界面显示出怪数字
        return floor(raw + 0.5).toInt().coerceIn(0, 100)
    }

    /**
     * 整本书的已读总字数
     *
     * @param chapterCharOffsets 每章开始前的累计字数；为空表示还没有偏移数据
     * @param chapterIndex 当前读到第几章（0 基）
     * @param charInChapter 本章内已读字数
     */
    fun readChars(
        chapterCharOffsets: List<Int>,
        chapterIndex: Int,
        charInChapter: Int
    ): Int {
        // 老书还没有偏移数据，只能拿本章的字数估算
        val base = chapterCharOffsets.getOrNull(chapterIndex) ?: 0
        // 越界的下标 / 负的字数都当 0，别让进度变成负数
        return (base + charInChapter).coerceAtLeast(0)
    }

    /**
     * 推进进度之后的「已读完」标记。
     *
     * **只加不减**：正常往下读的时候不该把「读完」抹掉，
     * 否则书架上的状态会来回跳。
     */
    fun mergeFinished(current: Boolean, reachedEnd: Boolean): Boolean =
        current || reachedEnd

    /**
     * 「读完重读」之后，这本书应该回到什么状态。
     *
     * 进度归零、**已读完标记清掉** —— 书架上那个「已读完」必须消失，
     * 不然进度条还是满的，用户点了播放却看着像没生效。
     */
    fun restartedProgress(): ProgressState = ProgressState(
        chapterIndex = 0,
        charProgress = 0,
        finished = false
    )
}

/** 一本书的进度状态（章节 / 章内字数 / 是否读完） */
data class ProgressState(
    val chapterIndex: Int,
    val charProgress: Int,
    val finished: Boolean
)

/**
 * 这本书的已读百分比，界面直接用这个。
 *
 * 放在这里是因为「进度怎么算」是同一件事：
 * 界面不要再自己拼一遍公式，免得两边算出不一样的数。
 */
fun Book.readPercent(): Int = BookProgress.percent(
    chapterCharOffsets = chapterCharOffsets,
    totalChars = totalChars,
    chapterIndex = lastReadChapter,
    charInChapter = lastReadChar,
    finished = finished
)
