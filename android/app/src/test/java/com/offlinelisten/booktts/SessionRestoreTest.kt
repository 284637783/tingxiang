package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.music.AudioItem
import com.offlinelisten.booktts.core.music.MusicQueueSnapshot
import com.offlinelisten.booktts.core.music.PlayMode
import com.offlinelisten.booktts.core.music.QueueCodec
import com.offlinelisten.booktts.core.player.ResumePoint
import com.offlinelisten.booktts.core.store.BookSessionCodec
import com.offlinelisten.booktts.core.store.BookSessionSnapshot
import com.offlinelisten.booktts.core.text.Utterance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「打开应用时恢复上次播放状态」的单元测试。
 *
 * 覆盖三块纯逻辑：
 *  - 音乐播放队列快照的编解码（[QueueCodec]）
 *  - 听书会话快照的编解码（[BookSessionCodec]）
 *  - 章内断点的定位（[ResumePoint]）
 */
class SessionRestoreTest {

    private fun item(id: Long, title: String) = AudioItem(
        id = id,
        title = title,
        artist = "歌手",
        album = "专辑",
        albumId = 3,
        durationMs = 180_000,
        track = 1,
        sizeBytes = 1024,
        dateAddedSec = 1_700_000_000,
        folder = "Music",
        mimeType = "audio/mpeg",
        uriString = "content://media/external/audio/media/$id"
    )

    // ------------------------------------------------------------ 音乐队列快照

    @Test
    fun `音乐队列快照编解码往返后字段不变`() {
        val original = MusicQueueSnapshot(
            items = listOf(item(1, "第一首"), item(2, "第二首"), item(3, "第三首")),
            index = 1,
            positionMs = 42_000,
            playMode = PlayMode.SHUFFLE,
            queueLabel = "专辑：测试专辑"
        )
        val decoded = QueueCodec.decode(QueueCodec.encode(original))
        assertEquals(original.items, decoded?.items)
        assertEquals(1, decoded?.index)
        assertEquals(42_000L, decoded?.positionMs)
        assertEquals(PlayMode.SHUFFLE, decoded?.playMode)
        assertEquals("专辑：测试专辑", decoded?.queueLabel)
    }

    @Test
    fun `音乐队列快照能记住单曲循环模式`() {
        val snap = MusicQueueSnapshot(items = listOf(item(7, "一首")), index = 0, playMode = PlayMode.ONE)
        assertEquals(PlayMode.ONE, QueueCodec.decode(QueueCodec.encode(snap))?.playMode)
    }

    @Test
    fun `队列说明里的制表符和换行不会破坏格式`() {
        val snap = MusicQueueSnapshot(
            items = listOf(item(1, "歌")),
            index = 0,
            queueLabel = "专辑\t带制表符\n和换行"
        )
        val decoded = QueueCodec.decode(QueueCodec.encode(snap))
        assertEquals(1, decoded?.items?.size)
        assertEquals("专辑 带制表符 和换行", decoded?.queueLabel)
    }

    @Test
    fun `曲目标题里的制表符不会把抬头解析坏`() {
        val snap = MusicQueueSnapshot(items = listOf(item(1, "带\t制表符的歌名")), index = 0)
        val decoded = QueueCodec.decode(QueueCodec.encode(snap))
        assertEquals("带 制表符的歌名", decoded?.items?.get(0)?.title)
        assertEquals(0, decoded?.index)
    }

    @Test
    fun `空数据和不认识的格式都返回空而不是崩溃`() {
        assertNull(QueueCodec.decode(""))
        assertNull(QueueCodec.decode("   "))
        // 抬头版本不认识
        assertNull(QueueCodec.decode("@Q9\t0\t0\tALL\t\n"))
        // 抬头字段不全
        assertNull(QueueCodec.decode("@Q1\t0\n"))
        // 没有抬头
        assertNull(QueueCodec.decode("乱码\t0\t0\tALL\t"))
    }

    @Test
    fun `下标越界会被夹回合法范围`() {
        val snap = MusicQueueSnapshot(items = listOf(item(1, "一首")), index = 99)
        assertEquals(0, QueueCodec.decode(QueueCodec.encode(snap))?.index)
    }

    @Test
    fun `负的播放位置按零处理`() {
        val snap = MusicQueueSnapshot(items = listOf(item(1, "一首")), index = 0, positionMs = -5)
        assertEquals(0L, QueueCodec.decode(QueueCodec.encode(snap))?.positionMs)
    }

    // ------------------------------------------------------------ 听书会话快照

    @Test
    fun `听书会话快照编解码往返后字段不变`() {
        val original = BookSessionSnapshot(
            bookId = "book-1",
            bookTitle = "三体",
            author = "刘慈欣",
            chapterIndex = 7,
            chapterTitle = "第 8 章",
            charDone = 1234,
            charTotal = 5678,
            utteranceCount = 42,
            chapterCount = 30
        )
        val decoded = BookSessionCodec.decode(BookSessionCodec.encode(original))
        assertEquals(original, decoded)
    }

    @Test
    fun `书名里的制表符不会破坏听书会话格式`() {
        val snap = BookSessionSnapshot(
            bookId = "b1",
            bookTitle = "书\t名\n换行",
            author = "作\t者",
            chapterTitle = "第\t一\t章"
        )
        val decoded = BookSessionCodec.decode(BookSessionCodec.encode(snap))
        assertEquals("b1", decoded?.bookId)
        assertEquals("书 名 换行", decoded?.bookTitle)
        assertEquals("作 者", decoded?.author)
        assertEquals("第 一 章", decoded?.chapterTitle)
    }

    @Test
    fun `空数据和不完整的听书会话都返回空`() {
        assertNull(BookSessionCodec.decode(""))
        assertNull(BookSessionCodec.decode("只有\t两个\t字段"))
        // 书 id 为空也没有意义
        assertNull(BookSessionCodec.decode("\t书名\t作者\t0\t章节\t0\t0\t0\t0"))
    }

    @Test
    fun `听书会话能记住退出时是不是正在朗读`() {
        val snap = BookSessionSnapshot(bookId = "b1", wasPlaying = true)
        val decoded = BookSessionCodec.decode(BookSessionCodec.encode(snap))
        assertEquals(true, decoded?.wasPlaying)

        val paused = BookSessionSnapshot(bookId = "b1", wasPlaying = false)
        assertEquals(false, BookSessionCodec.decode(BookSessionCodec.encode(paused))?.wasPlaying)
    }

    @Test
    fun `老版本写的九字段数据照样能读出来`() {
        // 升级前写的数据只有 9 个字段。少一个字段不该让整段阅读进度作废 ——
        // 第 10 个字段读不到就当成「没在播」。
        val decoded = BookSessionCodec.decode("b1\t三体\t刘慈欣\t3\t第 4 章\t120\t900\t40\t30")
        assertEquals("b1", decoded?.bookId)
        assertEquals("三体", decoded?.bookTitle)
        assertEquals(3, decoded?.chapterIndex)
        assertEquals(120, decoded?.charDone)
        assertEquals(false, decoded?.wasPlaying)
    }

    // ------------------------------------------------------------ 章内断点

    private fun utterances(vararg texts: String): List<Utterance> =
        texts.mapIndexed { i, t -> Utterance(text = t, paragraphIndex = i) }

    @Test
    fun `没读到东西就从第一条开始`() {
        val list = utterances("第一句", "第二句")
        val p = ResumePoint.locate(list, 0)
        assertEquals(0, p.utteranceIndex)
        assertEquals(0, p.charDone)
    }

    @Test
    fun `读完第一句就接着第二句读`() {
        val list = utterances("第一句", "第二句", "第三句")
        val p = ResumePoint.locate(list, 3)
        assertEquals(1, p.utteranceIndex)
        assertEquals(3, p.charDone)
        assertEquals(1, p.paragraphIndex)
    }

    @Test
    fun `断点落在句中时从这一句的开头重读`() {
        // "第一句" 三个字，读了 1 个字 —— 这一句还没读完，从它开头接着读
        val list = utterances("第一句", "第二句")
        val p = ResumePoint.locate(list, 1)
        assertEquals(0, p.utteranceIndex)
        assertEquals(0, p.charDone)
    }

    @Test
    fun `本章读完时指向末尾`() {
        val list = utterances("第一句", "第二句")
        val p = ResumePoint.locate(list, 6)
        assertEquals(2, p.utteranceIndex)
        assertEquals(6, p.charDone)
    }

    @Test
    fun `超出本章字数时也不会越界`() {
        val list = utterances("第一句")
        val p = ResumePoint.locate(list, 9999)
        assertEquals(1, p.utteranceIndex)
        assertEquals(3, p.charDone)
    }

    @Test
    fun `本章没有朗读单元时不会崩`() {
        val p = ResumePoint.locate(emptyList(), 100)
        assertEquals(0, p.utteranceIndex)
        assertEquals(0, p.charDone)
    }

    @Test
    fun `断点字数和播放时的累加口径一致`() {
        // 播放时每读完一条就把该条字数加进 charDone，
        // 所以定位时从头累加必须落在同一条上
        val list = utterances("一二三四五", "六七八九十", "十一二三四五")
        var done = 0
        var idx = 0
        for (i in list.indices) {
            val p = ResumePoint.locate(list, done)
            assertEquals(i, p.utteranceIndex)
            done += list[i].text.length
            idx = i
        }
        assertEquals(2, idx)
        assertTrue(done > 0)
    }

    // ------------------------------------------------------------ 续播的播放位置

    @Test
    fun `暂停在同一条上时续播从暂停处继续`() {
        // 之前暂停后按播放会把整段音频从头重播，
        // 一段两百多字的正文听起来就是「读到最后一句却又从第一句开始读」
        assertEquals(5_000, ResumePoint.resumeOffsetMs(5_000, 3, 3))
    }

    @Test
    fun `换了朗读单元就不 seek 回去`() {
        assertEquals(0, ResumePoint.resumeOffsetMs(5_000, 3, 4))
    }

    @Test
    fun `没有记过位置时从头播`() {
        assertEquals(0, ResumePoint.resumeOffsetMs(0, 3, 3))
    }

    @Test
    fun `负的位置按从头处理`() {
        assertEquals(0, ResumePoint.resumeOffsetMs(-1, 3, 3))
    }

    @Test
    fun `没有所属单元时也不 seek`() {
        // savedIndex 是 -1（没记过），当前是第 0 条 —— 对不上，从头播
        assertEquals(0, ResumePoint.resumeOffsetMs(5_000, -1, 0))
    }
}
