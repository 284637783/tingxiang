package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.music.SearchHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 曲库「最近搜索」的规则。
 *
 * 守住这几条：
 *  - 没搜成功过的词不许进历史（空白词直接忽略）；
 *  - 搜过的词再搜一次，挪到最前，不留两条；
 *  - 只留最近 [SearchHistory.MAX] 条；
 *  - 存盘再读回来不能变样。
 */
class SearchHistoryTest {

    @Test
    fun `空白词不进历史`() {
        val current = listOf("周杰伦")
        assertEquals(current, SearchHistory.add(current, "   "))
        assertEquals(current, SearchHistory.add(current, ""))
    }

    @Test
    fun `首尾空白被去掉`() {
        assertEquals(listOf("周杰伦"), SearchHistory.add(emptyList(), "  周杰伦 "))
    }

    @Test
    fun `换行被压成空格`() {
        assertEquals(listOf("夜 的 第七章"), SearchHistory.add(emptyList(), "夜\n的\r第七章"))
    }

    @Test
    fun `新的排最前`() {
        val next = SearchHistory.add(listOf("周杰伦", "李志"), "朴树")
        assertEquals(listOf("朴树", "周杰伦", "李志"), next)
    }

    @Test
    fun `重复的词挪到最前且只留一条`() {
        val next = SearchHistory.add(listOf("李志", "周杰伦"), "周杰伦")
        assertEquals(listOf("周杰伦", "李志"), next)
    }

    @Test
    fun `忽略大小写去重`() {
        val next = SearchHistory.add(listOf("Jay"), "jay")
        assertEquals(listOf("jay"), next)
    }

    @Test
    fun `超出上限丢掉最旧的`() {
        var list = emptyList<String>()
        repeat(SearchHistory.MAX + 3) { list = SearchHistory.add(list, "词$it") }
        assertEquals(SearchHistory.MAX, list.size)
        // 最新的在前，最旧的被挤掉
        assertEquals("词${SearchHistory.MAX + 2}", list.first())
        assertTrue(list.none { it == "词0" })
    }

    @Test
    fun `删掉一条`() {
        assertEquals(listOf("周杰伦"), SearchHistory.remove(listOf("周杰伦", "李志"), "李志"))
    }

    @Test
    fun `删除忽略大小写`() {
        // 删 "JAY" 要能把 "Jay" 这条删掉
        assertEquals(listOf("李志"), SearchHistory.remove(listOf("Jay", "李志"), "JAY"))
    }

    @Test
    fun `删不存在的词时原样返回`() {
        val current = listOf("周杰伦")
        assertEquals(current, SearchHistory.remove(current, "朴树"))
    }

    @Test
    fun `存盘再读回来不变`() {
        val list = listOf("周杰伦", "李志", "夜 的 第七章")
        assertEquals(list, SearchHistory.decode(SearchHistory.encode(list)))
    }

    @Test
    fun `空存储读出来是空列表`() {
        assertEquals(emptyList<String>(), SearchHistory.decode(""))
    }

    @Test
    fun `解码时过滤空行并截断`() {
        val text = buildString {
            repeat(SearchHistory.MAX + 5) { append("词$it\n") }
            append("\n   \n")
        }
        val list = SearchHistory.decode(text)
        assertEquals(SearchHistory.MAX, list.size)
        assertEquals("词0", list.first())
    }
}
