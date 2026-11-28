package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.music.AudioItem
import com.offlinelisten.booktts.core.music.MusicLibrary
import com.offlinelisten.booktts.core.music.TrackCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 曲库持久化（编解码）和「人工选歌入库」逻辑的单元测试。
 */
class TrackCodecTest {

    private fun item(
        id: Long,
        title: String,
        artist: String = "歌手甲",
        album: String = "专辑一",
        uri: String = "content://media/external/audio/media/$id",
        duration: Long = 200_000
    ) = AudioItem(
        id = id,
        title = title,
        artist = artist,
        album = album,
        albumId = 1,
        durationMs = duration,
        track = 3,
        sizeBytes = 4096,
        dateAddedSec = 1_700_000_000,
        folder = "Music/测试",
        mimeType = "audio/mpeg",
        uriString = uri
    )

    @Test
    fun `编码解码往返后字段不变`() {
        val original = listOf(
            item(1, "第一首"),
            item(2, "第二首", artist = "歌手乙", album = "专辑二", uri = "content://x/2", duration = 61_000)
        )
        val decoded = TrackCodec.decode(TrackCodec.encode(original))
        assertEquals(2, decoded.size)
        assertEquals(original, decoded)
    }

    @Test
    fun `标题里的制表符和换行不会破坏格式`() {
        val messy = item(1, "带\t制表符和\n换行的歌名")
        val decoded = TrackCodec.decode(TrackCodec.encode(listOf(messy)))
        assertEquals(1, decoded.size)
        assertEquals("带 制表符和 换行的歌名", decoded[0].title)
        assertEquals(messy.uriString, decoded[0].uriString)
    }

    @Test
    fun `空曲库编解码不报错`() {
        assertEquals(0, TrackCodec.decode("").size)
        assertEquals(0, TrackCodec.decode(TrackCodec.encode(emptyList())).size)
    }

    @Test
    fun `字段不全的脏数据会被跳过而不是毁掉整个曲库`() {
        val good = TrackCodec.encodeItem(item(1, "正常的一首"))
        val broken = "只有\t三\t个\t字段"
        val decoded = TrackCodec.decode("$good\n$broken")
        assertEquals(1, decoded.size)
        assertEquals("正常的一首", decoded[0].title)
    }

    @Test
    fun `外部文件的id是稳定的负数且互不相同`() {
        val a = AudioItem.externalId("content://com.android.providers.media.documents/document/audio%3A42")
        val b = AudioItem.externalId("content://com.android.providers.media.documents/document/audio%3A43")
        assertTrue("外部文件 id 应为负数，避免和 MediaStore 正数 id 冲突", a < 0)
        assertTrue(b < 0)
        assertEquals(a, AudioItem.externalId("content://com.android.providers.media.documents/document/audio%3A42"))
        assertNotEquals(a, b)
        assertTrue("MediaStore id 是正数，不该和外部 id 撞上", a != 42L)
    }

    @Test
    fun `合并曲目时按 uri 去重且保留原有顺序`() {
        val existing = listOf(item(1, "第一首"), item(2, "第二首"))
        val merged = MusicLibrary.mergeByUri(existing, listOf(item(3, "第三首"), item(1, "第一首重复")))
        assertEquals(3, merged.size)
        assertEquals(listOf("第一首", "第二首", "第三首"), merged.map { it.title })
    }

    @Test
    fun `合并相同曲目不会产生副本`() {
        val existing = listOf(item(1, "第一首"))
        val merged = MusicLibrary.mergeByUri(existing, listOf(item(1, "第一首")))
        assertEquals(1, merged.size)
    }

    @Test
    fun `合并空列表保持原样`() {
        val existing = listOf(item(1, "第一首"))
        assertEquals(existing, MusicLibrary.mergeByUri(existing, emptyList()))
    }
}
