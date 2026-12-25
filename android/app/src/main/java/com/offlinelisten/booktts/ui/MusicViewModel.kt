package com.offlinelisten.booktts.ui

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.offlinelisten.booktts.core.music.AlbumGroup
import com.offlinelisten.booktts.core.music.ArtistGroup
import com.offlinelisten.booktts.core.music.AudioItem
import com.offlinelisten.booktts.core.music.AudioScanner
import com.offlinelisten.booktts.core.music.ExternalAudio
import com.offlinelisten.booktts.core.music.LyricCandidate
import com.offlinelisten.booktts.core.music.LrcParser
import com.offlinelisten.booktts.core.music.LyricsFetcher
import com.offlinelisten.booktts.core.music.MusicController
import com.offlinelisten.booktts.core.music.MusicLibrary
import com.offlinelisten.booktts.core.music.MusicState
import com.offlinelisten.booktts.core.music.Playlist
import com.offlinelisten.booktts.core.music.PlaylistStore
import com.offlinelisten.booktts.core.music.SearchHistory
import com.offlinelisten.booktts.core.music.SearchHistoryStore
import com.offlinelisten.booktts.core.music.TrackStore
import com.offlinelisten.booktts.service.MusicService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.Charset

/** 音乐库的分区 */
enum class MusicTab { SONGS, ALBUMS, ARTISTS, PLAYLISTS }

/** 当前正在浏览的二级页面 */
sealed class MusicDetail {
    data class Album(val group: AlbumGroup) : MusicDetail()
    data class Artist(val group: ArtistGroup) : MusicDetail()
}

/**
 * 音乐界面的状态中枢。
 *
 * 播放本身交给 [MusicController]，这里只管曲库扫描、整理与歌单。
 *
 * 曲库里只放**用户自己挑过**的曲目：
 *  - [candidates] 是扫描到的本机音频，只作为候选，用户勾选后才会入库；
 *  - [library] 是已经加入曲库的曲目，会持久化保存。
 */
class MusicViewModel(app: Application) : AndroidViewModel(app) {

    private val controller = MusicController.get(app)
    private val playlistStore = PlaylistStore(app)
    private val trackStore = TrackStore(app)
    private val searchHistoryStore = SearchHistoryStore(app)

    val musicState: StateFlow<MusicState> = controller.state

    /** 用户已添加到曲库的曲目（持久化，重启后还在） */
    var library by mutableStateOf<List<AudioItem>>(emptyList())
        private set

    /** 扫描到的本机音频：只是候选，不会自动进曲库 */
    var candidates by mutableStateOf<List<AudioItem>>(emptyList())
        private set

    var scanning by mutableStateOf(false)
        private set

    /** 扫描结果说明（为空表示没问题） */
    var scanMessage by mutableStateOf("")
        private set

    /** 提示信息（添加/移除结果等） */
    var notice by mutableStateOf("")
        private set

    /** 关掉提示条 */
    fun clearNotice() {
        notice = ""
    }

    var tab by mutableStateOf(MusicTab.SONGS)

    var query by mutableStateOf("")
    var searching by mutableStateOf(false)

    /** 最近的搜索词：新的在前，最多 [SearchHistory.MAX] 条，跨重启留着 */
    var searchHistory by mutableStateOf<List<String>>(emptyList())
        private set

    /**
     * 记一条搜索词。
     *
     * 只在**这次搜索真的用上了**的时候调用（点了搜索结果、或者按了键盘的搜索键），
     * 免得打了一半的词也塞进历史里。
     */
    fun rememberSearch(raw: String) {
        val next = SearchHistory.add(searchHistory, raw)
        if (next == searchHistory) return
        searchHistory = next
        searchHistoryStore.save(next)
    }

    /** 点了一条历史记录：填进搜索框直接筛 */
    fun applySearchHistory(item: String) {
        query = item
        searching = true
        rememberSearch(item)
    }

    /** 删掉一条历史记录 */
    fun removeSearchHistory(item: String) {
        val next = SearchHistory.remove(searchHistory, item)
        if (next == searchHistory) return
        searchHistory = next
        searchHistoryStore.save(next)
    }

    /** 清空历史记录 */
    fun clearSearchHistory() {
        if (searchHistory.isEmpty()) return
        searchHistory = emptyList()
        searchHistoryStore.clear()
    }

    var detail by mutableStateOf<MusicDetail?>(null)

    var playlists by mutableStateOf<List<Playlist>>(emptyList())
        private set

    /** 是否已经扫描过（避免每次打开添加面板都重扫） */
    var scanned by mutableStateOf(false)
        private set

    init {
        playlists = playlistStore.load()
        library = trackStore.load()
        searchHistory = searchHistoryStore.load()
    }

    val albums: List<AlbumGroup> get() = MusicLibrary.groupAlbums(library)
    val artists: List<ArtistGroup> get() = MusicLibrary.groupArtists(library)

    val filteredSongs: List<AudioItem>
        get() = MusicLibrary.filter(MusicLibrary.sortByTitle(library), query)

    val filteredAlbums: List<AlbumGroup>
        get() = MusicLibrary.filterAlbums(albums, query)

    val filteredArtists: List<ArtistGroup>
        get() = MusicLibrary.filterArtists(artists, query)

    /** 扫描本机音频（异步）。结果只进候选列表，不自动入库。 */
    fun scan(force: Boolean = false) {
        if (scanning) return
        if (scanned && !force) return
        scanning = true
        scanMessage = ""
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                AudioScanner.scan(getApplication())
            }
            candidates = result
            scanned = true
            scanning = false
            scanMessage = when {
                result.isEmpty() -> "没有找到可播放的音频文件。支持 MP3 / M4A / AAC / WAV / FLAC / OGG / OPUS / AMR 等格式。"
                else -> ""
            }
        }
    }

    // ------------------------------------------------------------------ 曲库增删

    /** 把选中的曲目加入曲库 */
    fun addTracks(items: List<AudioItem>) {
        if (items.isEmpty()) {
            notice = "没有选中任何曲目"
            return
        }
        val merged = MusicLibrary.mergeByUri(library, items)
        val added = merged.size - library.size
        if (added <= 0) {
            notice = "所选曲目已经在曲库里了"
            return
        }
        library = merged
        trackStore.save(library)
        notice = "已添加 $added 首到曲库"
    }

    /** 从曲库移除一首（同时从所有歌单里摘掉） */
    fun removeTrack(item: AudioItem) {
        val before = library.size
        library = library.filterNot { it.uriString == item.uriString }
        if (library.size == before) return
        trackStore.save(library)
        playlists = playlists.map { p -> p.copy(trackIds = p.trackIds - item.id) }
        playlistStore.save(playlists)
        // 自己复制进来的副本顺手删掉，别在应用目录里留垃圾
        deleteManagedCopy(item.uriString)
        notice = "已从曲库移除「${item.displayTitle}」"
    }

    /** 删掉我们复制进应用目录的那份文件；不是我们的副本就不动 */
    private fun deleteManagedCopy(uriString: String) {
        val ctx = getApplication<Application>()
        if (!ExternalAudio.isManagedCopy(uriString, ctx.filesDir)) return
        try {
            File(uriString.removePrefix("file://")).delete()
        } catch (e: Throwable) {
            // 删不掉就算了，只是留个文件而已
        }
    }

    /** 这个 Uri 是否已经在曲库里 */
    fun isInLibrary(uriString: String): Boolean = library.any { it.uriString == uriString }

    /**
     * 导入系统文件选择器里选中的音频。
     *
     * 这些文件不在媒体库里，所以单独构造曲目信息，并申请持久化读权限，
     * 保证重启应用后还能播放。
     */
    fun importFromUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) {
                uris.mapNotNull { resolveExternalUri(it) }
            }
            if (items.isEmpty()) {
                notice = "没能读取所选文件"
            } else {
                addTracks(items)
            }
        }
    }

    /**
     * 把外部 Uri 读成一条曲目信息。
     *
     * 授权分两种情况：
     *  - **能拿到持久的读权限**（系统文件选择器选的文件就是这种）：
     *    直接用原来的 Uri，重启后照样能播，也不占应用空间；
     *  - **拿不到**（微信、网盘分享过来的通常是一次性授权）：
     *    把文件**复制到应用自己的目录**。不复制的话，
     *    曲库里会留下一首「授权一过期就打不开」的歌，比不记还糟。
     */
    private fun resolveExternalUri(uri: Uri): AudioItem? {
        val ctx = getApplication<Application>()
        val displayName = queryDisplayName(uri)

        // 持久化读权限：只在本次会话可读的话，重启后就播不了了
        val persistable = try {
            ctx.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            true
        } catch (e: Throwable) {
            // 有些提供方不支持持久化（一次性授权就是这种）
            false
        }
        val finalUri: Uri = if (persistable) uri else (copyToLibrary(uri, displayName) ?: uri)

        var title = ""
        var artist = ""
        var album = ""
        var duration = 0L
        try {
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(ctx, finalUri)
            title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty()
            artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty()
            album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty()
            duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            retriever.release()
        } catch (e: Throwable) {
            // 元数据读不到就用文件名顶上
        }

        val finalTitle = title.ifBlank { nameWithoutExt(displayName) }
        return AudioItem(
            id = AudioItem.externalId(finalUri.toString()),
            title = finalTitle,
            artist = artist,
            album = album,
            albumId = 0L,
            durationMs = duration,
            track = 0,
            sizeBytes = 0L,
            dateAddedSec = System.currentTimeMillis() / 1000,
            folder = "",
            mimeType = ctx.contentResolver.getType(finalUri) ?: "",
            uriString = finalUri.toString()
        )
    }

    /**
     * 把外部文件复制到应用自己的目录，返回本地文件的 Uri。
     *
     * 复制失败就返回 null —— 调用方会退回用原来的 Uri（这次能播，只是重启后可能不行）。
     */
    private fun copyToLibrary(uri: Uri, displayName: String): Uri? {
        val ctx = getApplication<Application>()
        return try {
            val dir = ExternalAudio.dirOf(ctx.filesDir)
            if (!dir.exists() && !dir.mkdirs()) return null
            val target = File(dir, ExternalAudio.localFileName(displayName, uri.toString()))
            if (!target.exists()) {
                // 先写临时文件再改名：中途失败不会留下一个半个的 mp3
                val tmp = File(dir, target.name + ".part")
                val input = ctx.contentResolver.openInputStream(uri) ?: return null
                input.use { i ->
                    tmp.outputStream().use { o -> i.copyTo(o) }
                }
                if (!tmp.renameTo(target)) {
                    tmp.delete()
                    return null
                }
            }
            Uri.fromFile(target)
        } catch (e: Throwable) {
            null
        }
    }

    /** 播放一组曲目 */
    fun play(items: List<AudioItem>, index: Int, label: String) {
        if (items.isEmpty()) return
        controller.playQueue(items, index, label)
        MusicService.start(getApplication())
    }

    /**
     * 播放外部应用分享进来的音频 Uri（比如从微信、网盘分享过来的 mp3）。
     *
     * **先入曲库再播**：以前这里只是临时播一下 —— 播完就没了，
     * 曲库里也找不到，用户想再听一次都找不到。
     * 现在分享过来的文件会自动留在曲库里（复制到应用目录，授权过期也能播），
     * 然后**像在曲库里点它一下那样**播：队列就是曲库，这首在它自己的位置上。
     */
    fun playExternalUri(uri: Uri) {
        viewModelScope.launch {
            val item = withContext(Dispatchers.IO) { resolveExternalUri(uri) }
            if (item == null) {
                notice = "没能读取这个音频文件"
                return@launch
            }
            val merged = MusicLibrary.mergeExternal(library, item)
            val isNew = merged.library.size > library.size
            library = merged.library
            trackStore.save(library)
            notice = if (isNew) {
                "已添加到曲库：${item.displayTitle}"
            } else {
                "已在曲库里：${item.displayTitle}"
            }
            // 队列跟曲库一致 —— 和在曲库里点它一下是一回事
            val queue = MusicLibrary.sortByTitle(library)
            val index = queue.indexOfFirst { it.uriString == item.uriString }.coerceAtLeast(0)
            controller.playQueue(queue, index, "全部歌曲")
            MusicService.start(getApplication())
        }
    }

    private fun queryDisplayName(uri: Uri): String {
        return try {
            getApplication<Application>().contentResolver
                .query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c ->
                    val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
                }
                ?: uri.lastPathSegment
                ?: "未知曲目"
        } catch (e: Throwable) {
            uri.lastPathSegment ?: "未知曲目"
        }
    }

    /** 文件名去掉扩展名 */
    private fun nameWithoutExt(name: String): String = name.substringBeforeLast('.', name)

    fun toggle() {
        if (controller.state.value.playing) {
            controller.pause()
        } else {
            if (controller.state.value.current == null) {
                play(filteredSongs, 0, "全部歌曲")
            } else {
                controller.play()
                MusicService.start(getApplication())
            }
        }
    }

    fun next() = controller.next()
    fun prev() = controller.prev()
    fun seekTo(ms: Long) = controller.seekTo(ms)
    fun cyclePlayMode() = controller.cyclePlayMode()
    fun addToQueue(items: List<AudioItem>) = controller.addToQueue(items)
    fun playNext(items: List<AudioItem>) = controller.playNext(items)
    fun removeFromQueue(position: Int) = controller.removeFromQueue(position)
    fun skipToQueueIndex(index: Int) = controller.skipToQueueIndex(index)

    // ------------------------------------------------------------------ 歌单

    fun createPlaylist(name: String): Playlist {
        val p = Playlist(
            id = "pl_" + System.currentTimeMillis(),
            name = name.ifBlank { "新建歌单" },
            trackIds = emptyList()
        )
        playlists = playlists + p
        playlistStore.save(playlists)
        return p
    }

    fun addToPlaylist(playlistId: String, item: AudioItem) {
        playlists = playlists.map { p ->
            if (p.id != playlistId || p.trackIds.contains(item.id)) p
            else p.copy(trackIds = p.trackIds + item.id)
        }
        playlistStore.save(playlists)
    }

    fun removeFromPlaylist(playlistId: String, trackId: Long) {
        playlists = playlists.map { p ->
            if (p.id != playlistId) p else p.copy(trackIds = p.trackIds - trackId)
        }
        playlistStore.save(playlists)
    }

    fun deletePlaylist(playlistId: String) {
        playlists = playlists.filterNot { it.id == playlistId }
        playlistStore.save(playlists)
    }

    /** 歌单里的曲目（按曲库还原） */
    fun playlistItems(playlist: Playlist): List<AudioItem> {
        val byId = library.associateBy { it.id }
        return playlist.trackIds.mapNotNull { byId[it] }
    }

    // ------------------------------------------------------------------ 歌词

    /** 搜索歌词的弹窗是否打开 */
    var lyricSearchOpen by mutableStateOf(false)
        private set

    /** 正在搜索 / 下载歌词 */
    var lyricSearching by mutableStateOf(false)
        private set

    /** 搜到的候选歌词 */
    var lyricCandidates by mutableStateOf<List<LyricCandidate>>(emptyList())
        private set

    /** 歌词相关提示（成功或失败原因） */
    var lyricMessage by mutableStateOf("")
        private set

    /** 搜索框里的关键词 */
    var lyricKeyword by mutableStateOf("")
        private set

    /** 打开搜索弹窗，关键词默认用「歌名 歌手」 */
    fun openLyricSearch() {
        val item = controller.state.value.current
        lyricSearchOpen = true
        lyricCandidates = emptyList()
        lyricMessage = ""
        lyricKeyword = if (item == null) "" else {
            listOf(item.displayTitle, item.displayArtist)
                .filter { it.isNotBlank() && it != AudioItem.UNKNOWN }
                .joinToString(" ")
        }
    }

    fun closeLyricSearch() {
        lyricSearchOpen = false
        lyricSearching = false
    }

    /** 联网搜索歌词（整个应用唯一的联网入口） */
    fun searchLyrics(keyword: String) {
        if (lyricSearching) return
        lyricSearching = true
        lyricMessage = ""
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { LyricsFetcher.search(keyword) }
            lyricSearching = false
            if (r.ok) {
                lyricCandidates = r.candidates
                lyricMessage = "找到 ${r.candidates.size} 条（网易云 + QQ音乐），点一条下载"
            } else {
                lyricCandidates = emptyList()
                lyricMessage = r.message
            }
        }
    }

    /** 下载并保存某个候选的歌词 */
    fun pickLyricCandidate(c: LyricCandidate) {
        if (lyricSearching) return
        lyricSearching = true
        lyricMessage = "正在下载「${c.title}」的歌词…"
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { LyricsFetcher.fetch(c) }
            lyricSearching = false
            val item = controller.state.value.current
            if (r.ok && item != null) {
                val ok = controller.setLyricsText(item.id, LrcParser.toLrc(r.lyrics))
                if (ok) {
                    lyricMessage = "已保存到本地"
                    notice = "歌词已保存到本地，之后播放不再联网"
                    lyricSearchOpen = false
                } else {
                    lyricMessage = "歌词保存失败"
                }
            } else {
                lyricMessage = r.message.ifBlank { "下载失败" }
            }
        }
    }

    /** 导入或粘贴歌词 */
    fun saveLyricsText(text: String): Boolean {
        val item = controller.state.value.current ?: return false
        val ok = controller.setLyricsText(item.id, text)
        notice = if (ok) "歌词已保存" else "歌词格式无法解析"
        return ok
    }

    /** 清除当前这首歌的歌词 */
    fun clearCurrentLyrics() {
        val item = controller.state.value.current ?: return
        controller.clearLyrics(item.id)
        notice = "已清除歌词"
    }

    /** 微调歌词同步（毫秒） */
    fun adjustLyricOffset(deltaMs: Long) = controller.adjustLyricOffset(deltaMs)

    /** 播放新歌时自动联网搜歌词 */
    var autoLyrics by mutableStateOf(controller.autoLyricsEnabled())
        private set

    fun setAutoLyricsEnabled(enabled: Boolean) {
        controller.setAutoLyrics(enabled)
        autoLyrics = enabled
    }

    /** 从系统文件选择器返回的 Uri 导入歌词（.lrc 或纯文本） */
    fun importLyrics(uri: Uri) {
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) { readLyricsText(getApplication(), uri) }
            if (text.isBlank()) {
                notice = "读取歌词文件失败"
            } else {
                saveLyricsText(text)
            }
        }
    }

    companion object {
        /** 需要的存储权限：Android 13+ 用 READ_MEDIA_AUDIO，之前用 READ_EXTERNAL_STORAGE */
        fun requiredPermission(): String =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.READ_MEDIA_AUDIO
            } else {
                Manifest.permission.READ_EXTERNAL_STORAGE
            }
    }
}

/**
 * 读歌词文件。
 *
 * 中文歌词文件常见编码是 **GBK** —— 用 UTF-8 解会得到一堆乱码。
 * 所以先按 UTF-8 解一遍，发现有替换字符（�）就退回 GBK 再试一次。
 */
private fun readLyricsText(context: Context, uri: Uri): String {
    val bytes = try {
        context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return ""
    } catch (e: Throwable) {
        return ""
    }
    if (bytes.isEmpty()) return ""
    val utf8 = String(bytes, Charsets.UTF_8)
    if (!utf8.contains('\uFFFD')) return utf8
    return try {
        String(bytes, Charset.forName("GBK"))
    } catch (e: Throwable) {
        utf8
    }
}
