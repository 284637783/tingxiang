package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.music.LyricCandidate
import com.offlinelisten.booktts.core.music.LrcParser
import com.offlinelisten.booktts.core.music.LyricsFetcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 歌词解析（LRC）与候选匹配的单元测试 */
class LyricsTest {

    @Test
    fun `解析带时间戳的LRC`() {
        val lrc = """
            [ti:夜色温柔]
            [ar:某某]
            [00:12.34]第一句
            [00:15.60]第二句
        """.trimIndent()
        val lyrics = LrcParser.parse(lrc)
        assertEquals(2, lyrics.lines.size)
        assertEquals(12340L, lyrics.lines[0].timeMs)
        assertEquals("第一句", lyrics.lines[0].text)
        assertEquals(15600L, lyrics.lines[1].timeMs)
        assertEquals("第二句", lyrics.lines[1].text)
        assertTrue(lyrics.hasTiming)
    }

    @Test
    fun `一行多个时间戳会拆成多行`() {
        val lrc = "[00:10.00][01:20.50]同一句唱两遍"
        val lyrics = LrcParser.parse(lrc)
        assertEquals(2, lyrics.lines.size)
        assertEquals(10000L, lyrics.lines[0].timeMs)
        assertEquals(80500L, lyrics.lines[1].timeMs)
        assertEquals("同一句唱两遍", lyrics.lines[0].text)
    }

    @Test
    fun `时间戳的小数位不同都能认`() {
        assertEquals(12000L, LrcParser.parse("[00:12]x").lines[0].timeMs)
        assertEquals(12340L, LrcParser.parse("[00:12.34]x").lines[0].timeMs)
        assertEquals(12345L, LrcParser.parse("[00:12.345]x").lines[0].timeMs)
        assertEquals(12300L, LrcParser.parse("[00:12.3]x").lines[0].timeMs)
        // 分钟可以超过 59
        assertEquals(3723000L, LrcParser.parse("[62:03.00]x").lines[0].timeMs)
    }

    @Test
    fun `元信息被跳过而offset被采纳`() {
        val lrc = """
            [ti:歌名]
            [ar:歌手]
            [al:专辑]
            [by:某某]
            [offset:-500]
            [00:10.00]一句
        """.trimIndent()
        val lyrics = LrcParser.parse(lrc)
        assertEquals(1, lyrics.lines.size)
        assertEquals(-500L, lyrics.offsetMs)
    }

    @Test
    fun `没有时间戳的纯文本也能显示`() {
        val lrc = """
            第一行
            第二行
            第三行
        """.trimIndent()
        val lyrics = LrcParser.parse(lrc)
        assertEquals(0, lyrics.lines.size)
        assertEquals(3, lyrics.plainLines.size)
        assertEquals("第二行", lyrics.plainLines[1])
        assertFalse(lyrics.hasTiming)
        // 没有时间戳时不高亮任何一行
        assertEquals(-1, lyrics.indexAt(1000L))
        // 但展示时仍然有内容
        assertEquals(3, lyrics.displayLines().size)
    }

    @Test
    fun `逐字时间戳被丢掉`() {
        val lrc = "[00:10.00]<00:10.00>你<00:10.50>好"
        val lyrics = LrcParser.parse(lrc)
        assertEquals(1, lyrics.lines.size)
        assertEquals("你好", lyrics.lines[0].text)
    }

    @Test
    fun `按播放位置找到该高亮的那一行`() {
        val lyrics = LrcParser.parse(
            """
            [00:10.00]第一
            [00:20.00]第二
            [00:30.00]第三
            """.trimIndent()
        )
        assertEquals(-1, lyrics.indexAt(5000L))
        assertEquals(0, lyrics.indexAt(10000L))
        assertEquals(0, lyrics.indexAt(19999L))
        assertEquals(1, lyrics.indexAt(20000L))
        assertEquals(2, lyrics.indexAt(35000L))
    }

    @Test
    fun `偏移量会让高亮提前或延后`() {
        val lyrics = LrcParser.parse("[00:20.00]一句").copy(offsetMs = 2000L)
        // 实际播放到 18 秒时，偏移 2 秒后就已经到了这句
        assertEquals(0, lyrics.indexAt(18000L))
        assertEquals(-1, lyrics.indexAt(17000L))
    }

    @Test
    fun `乱序的时间戳会按时间排好`() {
        val lrc = """
            [00:30.00]第三
            [00:10.00]第一
            [00:20.00]第二
        """.trimIndent()
        val lyrics = LrcParser.parse(lrc)
        assertEquals(listOf("第一", "第二", "第三"), lyrics.lines.map { it.text })
    }

    @Test
    fun `写回LRC再解析内容不变`() {
        val src = LrcParser.parse(
            """
            [00:12.34]第一句
            [00:15.60]第二句
            """.trimIndent()
        )
        val again = LrcParser.parse(LrcParser.toLrc(src))
        assertEquals(src.lines.map { it.text }, again.lines.map { it.text })
        assertEquals(src.lines.map { it.timeMs }, again.lines.map { it.timeMs })
    }

    @Test
    fun `空文本解析出空歌词`() {
        assertTrue(LrcParser.parse("").isEmpty)
        assertTrue(LrcParser.parse("   \n  ").isEmpty)
    }

    @Test
    fun `候选里挑出最像的一首`() {
        val candidates = listOf(
            LyricCandidate("1", "夜空中最亮的星", "逃跑计划", source = "netease"),
            LyricCandidate("2", "夜空中最亮的星", "张杰", source = "netease"),
            LyricCandidate("3", "别的小孩", "逃跑计划", source = "netease")
        )
        val best = LyricsFetcher.pickBest(candidates, "夜空中最亮的星", "逃跑计划")
        assertEquals("1", best?.id)
    }

    @Test
    fun `歌名带后缀括号时也能匹配上`() {
        val candidates = listOf(
            LyricCandidate("9", "海阔天空 (Live)", "Beyond", source = "netease"),
            LyricCandidate("8", "海阔天空", "信乐团", source = "netease")
        )
        val best = LyricsFetcher.pickBest(candidates, "海阔天空", "Beyond")
        assertEquals("9", best?.id)
    }

    @Test
    fun `歌名和歌手都对上的候选压过同名的翻唱`() {
        // 网易云上《听妈妈的话》只有翻唱，QQ 音乐才有原版。
        // 早期版本会让翻唱和原版打平，挑中没歌词的翻唱 —— 这里要保证原版赢。
        val candidates = listOf(
            LyricCandidate("n1", "听妈妈的话", "绵绵雨", source = "netease"),
            LyricCandidate("n2", "听妈妈的话 (原唱: 周杰伦)", "纪钧瀚 (Bryan Chi)", source = "netease"),
            LyricCandidate("q1", "听妈妈的话", "周杰伦", source = "qq")
        )
        val best = LyricsFetcher.pickBest(candidates, "听妈妈的话", "周杰伦")
        assertEquals("q1", best?.id)
    }

    @Test
    fun `歌名相同但歌手不同时得分更低`() {
        val cover = LyricCandidate("n1", "听妈妈的话", "绵绵雨", source = "netease")
        val original = LyricCandidate("q1", "听妈妈的话", "周杰伦", source = "qq")
        val sCover = LyricsFetcher.score(cover, "听妈妈的话", "周杰伦")
        val sOriginal = LyricsFetcher.score(original, "听妈妈的话", "周杰伦")
        assertTrue("歌名歌手都对上的应该分数更高", sOriginal > sCover)
    }

    @Test
    fun `候选里挑最像的一首时歌名歌手全对的加分最多`() {
        val both = LyricCandidate("x", "稻香", "周杰伦", source = "qq")
        val titleOnly = LyricCandidate("y", "稻香", "林俊杰", source = "netease")
        val neither = LyricCandidate("z", "东风破", "方文山", source = "netease")
        assertTrue(LyricsFetcher.score(both, "稻香", "周杰伦") > LyricsFetcher.score(titleOnly, "稻香", "周杰伦"))
        assertTrue(LyricsFetcher.score(titleOnly, "稻香", "周杰伦") > LyricsFetcher.score(neither, "稻香", "周杰伦"))
    }
    @Test
    fun `歌手写成复数形式也算匹配`() {
        // QQ 音乐常把多个歌手写成「周杰伦/潘玮柏」，包含关系应算命中
        val multi = LyricCandidate("q2", "听妈妈的话 (Live)", "周杰伦/潘玮柏/张学友", source = "qq")
        val single = LyricCandidate("q1", "听妈妈的话", "周杰伦", source = "qq")
        assertTrue(
            "包含关系也算命中，分数不该低于完全不匹配的",
            LyricsFetcher.score(multi, "听妈妈的话", "周杰伦") >
                LyricsFetcher.score(LyricCandidate("x", "稻香", "林俊杰", source = "netease"), "听妈妈的话", "周杰伦")
        )
        assertTrue(LyricsFetcher.score(single, "听妈妈的话", "周杰伦") > 0)
    }

    @Test
    fun `候选的数据源有中文名`() {
        assertEquals("网易云", LyricCandidate("1", "a", "b", source = "netease").sourceLabel)
        assertEquals("QQ音乐", LyricCandidate("2", "a", "b", source = "qq").sourceLabel)
    }
}
