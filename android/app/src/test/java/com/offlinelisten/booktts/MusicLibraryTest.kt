package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.music.AudioItem
import com.offlinelisten.booktts.core.music.AudioScanner
import com.offlinelisten.booktts.core.music.MusicLibrary
import com.offlinelisten.booktts.core.music.MusicState
import com.offlinelisten.booktts.core.music.PlayMode
import com.offlinelisten.booktts.core.music.RepeatMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 音乐曲库整理逻辑的单元测试 */
class MusicLibraryTest {

    private fun item(
        id: Long,
        title: String,
        artist: String = "歌手甲",
        album: String = "专辑一",
        albumId: Long = 1,
        duration: Long = 200_000,
        track: Int = 0,
        dateAdded: Long = 0
    ) = AudioItem(
        id = id,
        title = title,
        artist = artist,
        album = album,
        albumId = albumId,
        durationMs = duration,
        track = track,
        sizeBytes = 1024,
        dateAddedSec = dateAdded,
        folder = "Music",
        mimeType = "audio/mpeg",
        uriString = "content://media/external/audio/media/$id"
    )

    private val sample = listOf(
        item(1, "第一首", track = 2),
        item(2, "第二首", track = 1),
        item(3, "第三首", artist = "歌手乙", album = "专辑二", albumId = 2, track = 1),
        item(4, "第四首", artist = "歌手乙", album = "专辑二", albumId = 2, track = 2)
    )

    @Test
    fun `按专辑分组且组内按音轨号排序`() {
        val albums = MusicLibrary.groupAlbums(sample)
        assertEquals(2, albums.size)
        val first = albums.first { it.name == "专辑一" }
        assertEquals(listOf("第二首", "第一首"), first.items.map { it.title })
        assertEquals("歌手甲", first.artist)
        assertEquals(2, first.songCount)
    }

    @Test
    fun `按艺术家分组`() {
        val artists = MusicLibrary.groupArtists(sample)
        assertEquals(2, artists.size)
        assertEquals("歌手乙", artists.first { it.name == "歌手乙" }.name)
        assertEquals(2, artists.first { it.name == "歌手乙" }.songCount)
    }

    @Test
    fun `搜索能命中标题艺术家与专辑`() {
        assertEquals(1, MusicLibrary.filter(sample, "第三首").size)
        assertEquals(2, MusicLibrary.filter(sample, "歌手乙").size)
        assertEquals(2, MusicLibrary.filter(sample, "专辑二").size)
        assertEquals(4, MusicLibrary.filter(sample, "").size)
    }

    @Test
    fun `搜索专辑与艺术家分组`() {
        val albums = MusicLibrary.groupAlbums(sample)
        assertEquals(1, MusicLibrary.filterAlbums(albums, "专辑二").size)
        val artists = MusicLibrary.groupArtists(sample)
        assertEquals(1, MusicLibrary.filterArtists(artists, "歌手甲").size)
        assertEquals(2, MusicLibrary.filterArtists(artists, "").size)
    }

    @Test
    fun `时长格式化`() {
        assertEquals("0:00", MusicLibrary.formatDuration(0))
        assertEquals("1:05", MusicLibrary.formatDuration(65_000))
        assertEquals("3:20", MusicLibrary.formatDuration(200_000))
        assertEquals("1:01:01", MusicLibrary.formatDuration(3_661_000))
    }

    @Test
    fun `循环模式依次切换`() {
        assertEquals(RepeatMode.ONE, RepeatMode.OFF.next())
        assertEquals(RepeatMode.ALL, RepeatMode.ONE.next())
        assertEquals(RepeatMode.OFF, RepeatMode.ALL.next())
        assertEquals("顺序", RepeatMode.OFF.label)
        assertEquals("单曲", RepeatMode.ONE.label)
        assertEquals("列表", RepeatMode.ALL.label)
    }

    @Test
    fun `随机单曲列表合并成一个播放模式按钮`() {
        // 三种模式合并成一个按钮，点一下切一种
        assertEquals(PlayMode.ONE, PlayMode.SHUFFLE.next())
        assertEquals(PlayMode.ALL, PlayMode.ONE.next())
        assertEquals(PlayMode.SHUFFLE, PlayMode.ALL.next())
        assertEquals("随机", PlayMode.SHUFFLE.label)
        assertEquals("单曲", PlayMode.ONE.label)
        assertEquals("列表", PlayMode.ALL.label)
    }

    @Test
    fun `播放模式推导出随机开关与循环方式`() {
        val shuffle = MusicState(playMode = PlayMode.SHUFFLE)
        assertTrue("随机模式应打开随机", shuffle.shuffle)
        assertEquals(RepeatMode.OFF, shuffle.repeat)

        val one = MusicState(playMode = PlayMode.ONE)
        assertTrue("单曲模式不应随机", !one.shuffle)
        assertEquals(RepeatMode.ONE, one.repeat)

        val all = MusicState(playMode = PlayMode.ALL)
        assertTrue("列表模式不应随机", !all.shuffle)
        assertEquals(RepeatMode.ALL, all.repeat)
    }

    @Test
    fun `支持的音频格式包含主流格式且不含无法解码的格式`() {
        val ext = AudioScanner.SUPPORTED_EXTENSIONS
        listOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "amr").forEach {
            assertTrue("应支持 $it", ext.contains(it))
        }
        // MediaPlayer 解不了 WMA / AIFF / MKA，别放进可选项里误导用户
        listOf("wma", "aiff", "mka").forEach {
            assertTrue("不应支持 $it", !ext.contains(it))
        }
    }

    @Test
    fun `空曲库不会崩`() {
        assertEquals(0, MusicLibrary.groupAlbums(emptyList()).size)
        assertEquals(0, MusicLibrary.groupArtists(emptyList()).size)
        assertEquals(0, MusicLibrary.filter(emptyList(), "x").size)
    }
}
