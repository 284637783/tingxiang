package com.offlinelisten.booktts.core.music

import android.content.Context
import android.content.SharedPreferences

/**
 * 曲库整理逻辑：分组、排序、搜索。
 *
 * 全部是纯函数（不碰 Android 框架），可以直接写单元测试。
 */
object MusicLibrary {

    /** 按专辑分组；同一专辑内按音轨号排序 */
    fun groupAlbums(items: List<AudioItem>): List<AlbumGroup> {
        val map = LinkedHashMap<String, MutableList<AudioItem>>()
        for (item in items) {
            val key = if (item.albumId > 0) "id:${item.albumId}" else "name:${item.album}|${item.artist}"
            map.getOrPut(key) { ArrayList() }.add(item)
        }
        return map.values
            .map { list ->
                val sorted = sortByTrack(list)
                AlbumGroup(
                    name = sorted.first().displayAlbum,
                    artist = sorted.first().displayArtist,
                    albumId = sorted.first().albumId,
                    items = sorted
                )
            }
            .sortedBy { it.name.lowercase() }
    }

    /** 按艺术家分组 */
    fun groupArtists(items: List<AudioItem>): List<ArtistGroup> {
        val map = LinkedHashMap<String, MutableList<AudioItem>>()
        for (item in items) {
            map.getOrPut(item.displayArtist) { ArrayList() }.add(item)
        }
        return map.values
            .map { ArtistGroup(name = it.first().displayArtist, items = sortByAlbumThenTrack(it)) }
            .sortedBy { it.name.lowercase() }
    }

    /** 碟内音轨号优先；没有音轨号的按标题排 */
    fun sortByTrack(items: List<AudioItem>): List<AudioItem> =
        items.sortedWith(compareBy({ it.track.takeIf { t -> t > 0 } ?: Int.MAX_VALUE }, { it.displayTitle.lowercase() }))

    /** 先按专辑再按音轨 */
    fun sortByAlbumThenTrack(items: List<AudioItem>): List<AudioItem> =
        items.sortedWith(
            compareBy({ it.displayAlbum.lowercase() }, { it.track.takeIf { t -> t > 0 } ?: Int.MAX_VALUE })
        )

    fun sortByTitle(items: List<AudioItem>): List<AudioItem> =
        items.sortedBy { it.displayTitle.lowercase() }

    fun sortByDateAdded(items: List<AudioItem>): List<AudioItem> =
        items.sortedByDescending { it.dateAddedSec }

    /** 按标题 / 艺术家 / 专辑模糊搜索 */
    fun filter(items: List<AudioItem>, query: String): List<AudioItem> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return items
        return items.filter {
            it.displayTitle.lowercase().contains(q) ||
                it.displayArtist.lowercase().contains(q) ||
                it.displayAlbum.lowercase().contains(q)
        }
    }

    /** 搜索专辑 / 艺术家分组 */
    fun filterAlbums(albums: List<AlbumGroup>, query: String): List<AlbumGroup> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return albums
        return albums.filter {
            it.name.lowercase().contains(q) || it.artist.lowercase().contains(q)
        }
    }

    fun filterArtists(artists: List<ArtistGroup>, query: String): List<ArtistGroup> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return artists
        return artists.filter { it.name.lowercase().contains(q) }
    }

    /** 毫秒 → mm:ss / h:mm:ss */
    fun formatDuration(ms: Long): String {
        if (ms <= 0) return "0:00"
        val total = ms / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s)
        else String.format("%d:%02d", m, s)
    }

    /**
     * 合并新选的曲目进曲库。
     *
     * 按 uri 去重（同一个文件不重复入库），已存在的保持原有顺序，
     * 新加的按选择顺序追加。
     */
    fun mergeByUri(existing: List<AudioItem>, incoming: List<AudioItem>): List<AudioItem> {
        if (incoming.isEmpty()) return existing
        val seen = existing.map { it.uriString }.toMutableSet()
        val fresh = incoming.filter { it.uriString.isNotBlank() && seen.add(it.uriString) }
        return if (fresh.isEmpty()) existing else existing + fresh
    }

    /**
     * 把一首外部音频（分享进来的、文件选择器选中的）并进曲库。
     *
     * 曲库里已经有一首指向同一个 Uri，就**直接用曲库里那首**：
     * 保留它已经填好的标题、歌手、时长，不因为又分享了一次就改回去。
     * 没有就追加到末尾。
     *
     * @return 并进去之后的曲库，以及这首在曲库里的下标
     */
    fun mergeExternal(library: List<AudioItem>, item: AudioItem): MergeResult {
        val existing = library.indexOfFirst { it.uriString == item.uriString }
        if (existing >= 0) {
            return MergeResult(library, existing)
        }
        return MergeResult(library + item, library.size)
    }
}

/**
 * 曲库合并的结果：并进去之后的曲库，以及这一首在曲库里的下标。
 */
data class MergeResult(
    val library: List<AudioItem>,
    val index: Int
)

/**
 * 用户自建歌单的持久化。
 *
 * 存成一个纯文本字符串（每行一个歌单，用制表符分隔），
 * 不依赖 org.json，格式简单也不会因为转义出错。
 */
class PlaylistStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("offlinelisten_playlists", Context.MODE_PRIVATE)

    fun load(): List<Playlist> {
        val raw = prefs.getString(KEY, "") ?: ""
        if (raw.isBlank()) return emptyList()
        val out = ArrayList<Playlist>()
        for (line in raw.split('\n')) {
            if (line.isBlank()) continue
            val parts = line.split('\t')
            if (parts.size < 2) continue
            val id = parts[0]
            val name = parts[1]
            val ids = if (parts.size > 2 && parts[2].isNotBlank()) {
                parts[2].split(',').mapNotNull { it.trim().toLongOrNull() }
            } else {
                emptyList()
            }
            out.add(Playlist(id, name, ids))
        }
        return out
    }

    fun save(playlists: List<Playlist>) {
        val text = playlists.joinToString("\n") { p ->
            val safeName = p.name.replace('\t', ' ').replace('\n', ' ')
            p.id + "\t" + safeName + "\t" + p.trackIds.joinToString(",")
        }
        prefs.edit().putString(KEY, text).apply()
    }

    companion object {
        private const val KEY = "playlists"
    }
}
