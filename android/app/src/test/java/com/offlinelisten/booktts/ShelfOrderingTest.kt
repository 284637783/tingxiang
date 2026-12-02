package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.store.Book
import com.offlinelisten.booktts.core.store.orderShelf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 书架排序规则的单元测试。
 *
 * 要盯住两件事：
 *  - 当前正在听的那本书必须排第一（用户回到书架第一眼就要看到它）；
 *  - 除了它以外，其余书的相对顺序**一点都不能变** ——
 *    用户已经习惯了「新的在上面」，不能因为插队把整个书架搅乱。
 */
class ShelfOrderingTest {

    private fun book(id: String) = Book(
        id = id,
        title = "书$id",
        author = "作者",
        fileName = "$id.txt",
        format = "txt",
        filePath = "/tmp/$id.txt",
        coverPath = null,
        chapterCount = 1,
        totalChars = 100,
        addedAt = 0L
    )

    @Test
    fun `当前正在听的书排到最前面`() {
        val books = listOf(book("a"), book("b"), book("c"))
        assertEquals(listOf("b"), orderShelf(books, "b").map { it.id }.take(1))
    }

    @Test
    fun `其余的书保持原来的顺序`() {
        val books = listOf(book("a"), book("b"), book("c"))
        assertEquals(listOf("b", "a", "c"), orderShelf(books, "b").map { it.id })
    }

    @Test
    fun `当前书本来就在第一位时顺序不变`() {
        val books = listOf(book("a"), book("b"), book("c"))
        assertEquals(listOf("a", "b", "c"), orderShelf(books, "a").map { it.id })
    }

    @Test
    fun `空书架排序后还是空的`() {
        assertTrue(orderShelf(emptyList(), "a").isEmpty())
    }

    @Test
    fun `只有一本书时排序后还是它`() {
        val books = listOf(book("a"))
        assertEquals(listOf("a"), orderShelf(books, "a").map { it.id })
    }

    @Test
    fun `没有当前书时顺序不变`() {
        val books = listOf(book("a"), book("b"))
        assertEquals(listOf("a", "b"), orderShelf(books, "").map { it.id })
    }

    @Test
    fun `当前书已经从书架删掉时顺序不变`() {
        // 播放状态里还留着这本书，但书架上已经没有了 —— 不要乱排
        val books = listOf(book("a"), book("b"))
        assertEquals(listOf("a", "b"), orderShelf(books, "gone").map { it.id })
    }
}
