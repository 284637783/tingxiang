package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.player.PlaybackEventLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 播放事件日志的测试。
 *
 * 日志是定位「莫名暂停」的唯一线索 —— 代码读不出来的事，
 * 只能靠运行时留下的痕迹反推。所以它必须可靠：
 *  - 按顺序留下，不丢不乱
 *  - 详情里的换行和竖线不能把一条记录拆成两行（拆了就没法看）
 *  - 超过上限自动丢掉最老的
 */
class PlaybackEventLogTest {

    @Before
    fun setUp() {
        PlaybackEventLog.clear()
    }

    @Test
    fun `记录按先后顺序保留`() {
        PlaybackEventLog.log("播放", "开始播放")
        PlaybackEventLog.log("焦点", "临时失去音频焦点")
        PlaybackEventLog.log("自愈", "合成卡死")

        val list = PlaybackEventLog.recent()
        assertEquals(3, list.size)
        assertEquals("播放", list[0].kind)
        assertEquals("焦点", list[1].kind)
        assertEquals("自愈", list[2].kind)
    }

    @Test
    fun `详情里的换行和竖线不会把一条记录拆成两行`() {
        PlaybackEventLog.log("播放", "第一行\n第二行|还带竖线")

        val text = PlaybackEventLog.asText()
        assertEquals(1, text.lines().count { it.isNotBlank() })
        assertTrue(text.contains("第一行 第二行／还带竖线"))
    }

    @Test
    fun `清空之后不留任何记录`() {
        PlaybackEventLog.log("播放", "一条")
        PlaybackEventLog.clear()

        assertTrue(PlaybackEventLog.recent().isEmpty())
        assertTrue(PlaybackEventLog.asText().contains("没有记录"))
    }

    @Test
    fun `超过上限时丢掉最老的那些`() {
        repeat(PlaybackEventLog.MAX_ENTRIES + 100) {
            PlaybackEventLog.log("播放", "第 $it 条")
        }

        val list = PlaybackEventLog.recent(limit = 10_000)
        assertEquals(PlaybackEventLog.MAX_ENTRIES, list.size)
        // 最老的 100 条已经被丢掉
        assertEquals("第 100 条", list.first().detail)
    }

    @Test
    fun `只取最近若干条时新的在后`() {
        repeat(10) { PlaybackEventLog.log("播放", "第 $it 条") }

        val list = PlaybackEventLog.recent(limit = 3)
        assertEquals(3, list.size)
        assertEquals("第 7 条", list[0].detail)
        assertEquals("第 9 条", list[2].detail)
    }
}
