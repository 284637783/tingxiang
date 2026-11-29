package com.offlinelisten.booktts.core.music

/**
 * 一首音频的元数据。
 *
 * 这里刻意不引用任何 Android 类型（Uri / Bitmap 都不放进来），
 * 这样分组、排序、筛选这些纯逻辑可以直接写单元测试。
 */
data class AudioItem(
    /** MediaStore 里的 id */
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long,
    /** 时长（毫秒） */
    val durationMs: Long,
    /** 碟内音轨号 */
    val track: Int,
    val sizeBytes: Long,
    /** 入库时间（秒） */
    val dateAddedSec: Long,
    /** 所在目录，例如 Music/播客 */
    val folder: String,
    val mimeType: String,
    /** content:// URI 字符串 */
    val uriString: String
) {
    val displayTitle: String
        get() = title.ifBlank { uriString.substringAfterLast('/') }

    val displayArtist: String
        get() = if (artist.isBlank() || artist == UNKNOWN) "未知艺术家" else artist

    val displayAlbum: String
        get() = if (album.isBlank() || album == UNKNOWN) "未知专辑" else album

    companion object {
        const val UNKNOWN = "<unknown>"

        /**
         * 外部文件（系统文件选择器选中的）没有 MediaStore id，
         * 用 URI 哈希生成一个稳定的负数 id，和 MediaStore 的正数 id 区分开。
         */
        fun externalId(uriString: String): Long =
            -((uriString.hashCode().toLong() and 0x7FFFFFFFL) + 1L)
    }
}

/** 播放队列里的循环模式 */
enum class RepeatMode {
    /** 顺序播放一遍就停 */
    OFF,

    /** 单曲循环 */
    ONE,

    /** 列表循环 */
    ALL;

    fun next(): RepeatMode = when (this) {
        OFF -> ONE
        ONE -> ALL
        ALL -> OFF
    }

    val label: String
        get() = when (this) {
            OFF -> "顺序"
            ONE -> "单曲"
            ALL -> "列表"
        }
}

/**
 * 播放模式：**随机 / 单曲循环 / 列表循环**，三者合并成**一个按钮**。
 *
 * 之前是两个按钮 —— 一个「随机」图标 + 一个「循环」图标。
 * 那两个图标长得几乎一样，而且「循环」这一个图标要在「顺序 / 单曲 / 列表」
 * 三种状态之间轮换，用户根本猜不到当前是哪一种。
 *
 * 现在只有一个按钮，按钮上直接写着当前模式（随机 / 单曲 / 列表），
 * 点一下切一种，一眼就明白。
 */
enum class PlayMode {
    /** 随机播放（当前这首仍留在第一位，切歌不会突然换歌） */
    SHUFFLE,

    /** 单曲循环 */
    ONE,

    /** 列表循环（放完最后一首自动回到第一首） */
    ALL;

    fun next(): PlayMode = when (this) {
        SHUFFLE -> ONE
        ONE -> ALL
        ALL -> SHUFFLE
    }

    val label: String
        get() = when (this) {
            SHUFFLE -> "随机"
            ONE -> "单曲"
            ALL -> "列表"
        }

    /**
     * 这个模式对应的循环方式。
     *
     * 放在 [PlayMode] 上而不是只放在 [MusicState] 里，是为了让它成为
     * **唯一**的来源 —— 播放规则（见 [PlaybackRules]）直接用它判断，
     * 不用再从状态里绕一圈推导，避免两处各推一份、互相打架。
     */
    val repeat: RepeatMode
        get() = when (this) {
            SHUFFLE -> RepeatMode.OFF
            ONE -> RepeatMode.ONE
            ALL -> RepeatMode.ALL
        }
}

/** 音乐播放器状态 */
data class MusicState(
    /** 实际播放顺序的队列 */
    val queue: List<AudioItem> = emptyList(),
    /** 当前曲目在队列里的下标，-1 表示还没播过 */
    val index: Int = -1,
    val playing: Boolean = false,
    /** 正在缓冲（准备音频） */
    val loading: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    /**
     * 播放模式：随机 / 单曲 / 列表。
     *
     * 这是**唯一**的状态来源 —— 随机与循环不再各存一份，
     * 否则两者会打架（比如「随机 + 列表循环」到底算哪种模式，界面上说不清）。
     */
    val playMode: PlayMode = PlayMode.ALL,
    /** 队列来源说明，例如「专辑：某某」 */
    val queueLabel: String = "",
    /** 当前歌曲的歌词（没有就是空的） */
    val lyrics: Lyrics = Lyrics.EMPTY,
    /** 当前应该高亮的歌词行号（-1 表示暂时不高亮） */
    val lyricIndex: Int = -1,
    /** 歌词相关的提示（例如「已自动获取歌词」） */
    val lyricsHint: String = "",
    val error: String = ""
) {
    val current: AudioItem?
        get() = queue.getOrNull(index)

    val hasTrack: Boolean
        get() = current != null

    /** 是否随机播放（由播放模式推导） */
    val shuffle: Boolean get() = playMode == PlayMode.SHUFFLE

    /** 循环模式（由播放模式推导；随机播放时不循环） */
    val repeat: RepeatMode
        get() = playMode.repeat
}

/** 专辑分组 */
data class AlbumGroup(
    val name: String,
    val artist: String,
    val albumId: Long,
    val items: List<AudioItem>
) {
    val songCount: Int get() = items.size
    val totalDurationMs: Long get() = items.sumOf { it.durationMs }
}

/** 艺术家分组 */
data class ArtistGroup(
    val name: String,
    val items: List<AudioItem>
) {
    val songCount: Int get() = items.size
    val totalDurationMs: Long get() = items.sumOf { it.durationMs }
}

/** 用户自建歌单 */
data class Playlist(
    val id: String,
    val name: String,
    /** MediaStore 音频 id */
    val trackIds: List<Long>
)
