package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.store.Book
import com.offlinelisten.booktts.core.store.BookProgress
import com.offlinelisten.booktts.core.store.readPercent
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 已读百分比的单元测试。
 *
 * 重点盯住几件事：
 *  - 有章节偏移时，按**字数**算，而不是按章节数粗估；
 *  - 老书没有偏移数据时不能崩，退化成按本章字数估算；
 *  - 各种脏数据（越界下标、负字数、总字数为零）都要给出 sane 的结果，
 *    界面上不能出现「已读 -5%」或者除以零。
 */
class BookProgressTest {

    private fun book(
        totalChars: Int = 10_000,
        lastReadChapter: Int = 0,
        lastReadChar: Int = 0,
        finished: Boolean = false,
        offsets: List<Int> = emptyList()
    ) = Book(
        id = "b1",
        title = "测试书",
        author = "测试作者",
        fileName = "test.txt",
        format = "txt",
        filePath = "/tmp/test.txt",
        coverPath = null,
        chapterCount = offsets.size,
        totalChars = totalChars,
        addedAt = 0L,
        lastReadChapter = lastReadChapter,
        lastReadChar = lastReadChar,
        finished = finished,
        chapterCharOffsets = offsets
    )

    // ------------------------------------------------------------ 特殊状态

    @Test
    fun `读完了就是百分之百`() {
        // 最后一章通常读不满，跟字数较劲反而会显示 99%
        assertEquals(100, BookProgress.percent(emptyList(), 10_000, 0, 0, finished = true))
    }

    @Test
    fun `总字数为零时返回零`() {
        assertEquals(0, BookProgress.percent(emptyList(), 0, 0, 100, finished = false))
    }

    @Test
    fun `总字数为负时返回零`() {
        assertEquals(0, BookProgress.percent(emptyList(), -100, 0, 100, finished = false))
    }

    @Test
    fun `百分比不会超过一百`() {
        // 偏移数据是脏的（比全书还长）也不能显示出 300%
        assertEquals(100, BookProgress.percent(listOf(0, 99_999), 10_000, 1, 500, finished = false))
    }

    @Test
    fun `百分比不会小于零`() {
        assertEquals(0, BookProgress.percent(listOf(0, -500), 10_000, 1, -100, finished = false))
    }

    // ------------------------------------------------------------ 没有偏移数据的老书

    @Test
    fun `没有偏移数据时只按本章字数估算`() {
        assertEquals(25, BookProgress.percent(emptyList(), 1_000, 0, 250, finished = false))
    }

    @Test
    fun `没有偏移数据时已读字数就是本章字数`() {
        assertEquals(250, BookProgress.readChars(emptyList(), 0, 250))
    }

    @Test
    fun `没有偏移数据时读到了后面的章节也算不准但不能崩`() {
        // 老书拿不到前面几章的字数，只能拿本章的字数去估
        assertEquals(40, BookProgress.percent(emptyList(), 1_000, 5, 400, finished = false))
    }

    // ------------------------------------------------------------ 有偏移数据的书

    @Test
    fun `有偏移数据时加上前面几章的字数`() {
        // 第 3 章（0 基）从 3000 字开始，本章又读了 500 字
        val offsets = listOf(0, 1_000, 3_000)
        assertEquals(3_500, BookProgress.readChars(offsets, 2, 500))
        assertEquals(70, BookProgress.percent(offsets, 5_000, 2, 500, finished = false))
    }

    @Test
    fun `第一章的偏移是零`() {
        assertEquals(300, BookProgress.readChars(listOf(0, 1_000), 0, 300))
    }

    @Test
    fun `章节下标越界时按零算`() {
        // 偏移比章节数短（老数据被截断过）时不能抛异常
        assertEquals(200, BookProgress.readChars(listOf(0, 100), 5, 200))
    }

    @Test
    fun `章节下标是负数时按零算`() {
        assertEquals(200, BookProgress.readChars(listOf(0, 100), -1, 200))
    }

    @Test
    fun `已读字数不会被算成负数`() {
        assertEquals(0, BookProgress.readChars(listOf(0, -100), 1, -50))
    }

    // ------------------------------------------------------------ 四舍五入

    @Test
    fun `百分比四舍五入到整数`() {
        // 25 / 200 = 12.5%，四舍五入成 13%
        assertEquals(13, BookProgress.percent(emptyList(), 200, 0, 25, finished = false))
    }

    @Test
    fun `小数部分不足一半时向下取`() {
        // 1 / 3 = 33.33%
        assertEquals(33, BookProgress.percent(emptyList(), 3, 0, 1, finished = false))
    }

    // ------------------------------------------------------------ 扩展函数

    @Test
    fun `扩展函数按书上的进度算百分比`() {
        val b = book(
            totalChars = 3_000,
            lastReadChapter = 1,
            lastReadChar = 500,
            offsets = listOf(0, 1_000)
        )
        assertEquals(50, b.readPercent())
    }

    @Test
    fun `扩展函数对读完的书返回一百`() {
        assertEquals(100, book(finished = true).readPercent())
    }

    @Test
    fun `扩展函数对没读过的书返回零`() {
        assertEquals(0, book(totalChars = 5_000).readPercent())
    }

    // ------------------------------------------------------------ 已读完标记

    @Test
    fun `推进进度不会抹掉已读完标记`() {
        // 正常往下读的时候，「读完」只加不减 —— 抹掉的话书架状态会来回跳
        assertEquals(true, BookProgress.mergeFinished(current = true, reachedEnd = false))
    }

    @Test
    fun `读到头了会打上已读完标记`() {
        assertEquals(true, BookProgress.mergeFinished(current = false, reachedEnd = true))
    }

    @Test
    fun `没读完也不会打上标记`() {
        assertEquals(false, BookProgress.mergeFinished(current = false, reachedEnd = false))
    }

    @Test
    fun `读完重读后进度归零且清掉已读完标记`() {
        // 用户已经点播放了，书架上那个「已读完」必须消失，
        // 不然进度条还是满的，看着像没生效
        val s = BookProgress.restartedProgress()
        assertEquals(0, s.chapterIndex)
        assertEquals(0, s.charProgress)
        assertEquals(false, s.finished)
    }
}
