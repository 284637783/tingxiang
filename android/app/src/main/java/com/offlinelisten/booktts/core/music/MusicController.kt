package com.offlinelisten.booktts.core.music

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.offlinelisten.booktts.core.player.AudioFocusPolicy
import com.offlinelisten.booktts.core.player.PlaybackEventLog
import com.offlinelisten.booktts.core.player.PlayerController
import com.offlinelisten.booktts.core.store.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Random
import java.util.concurrent.Executors

/**
 * 音乐播放引擎。
 *
 * 用系统自带的 [MediaPlayer] 播放本机文件，不联网、不下载任何东西。
 * 负责：
 *  - 播放队列、随机（shuffle）、循环（repeat）
 *  - 音频焦点（别的应用抢占时自动暂停，耳机拔出会暂停）
 *  - 进度上报、错误跳曲
 *
 * 真正的「外壳」（通知栏 / 锁屏控制）在 [com.offlinelisten.booktts.service.MusicService]。
 */
class MusicController(private val context: Context) {

    companion object {
        /** 连续多少首播失败就停下来 */
        private const val MAX_CONSECUTIVE_ERRORS = 5

        @Volatile
        private var instance: MusicController? = null

        fun get(ctx: Context): MusicController {
            return instance ?: synchronized(this) {
                instance ?: MusicController(ctx.applicationContext).also { instance = it }
            }
        }

        /** 只取已存在的实例，不创建（听书开始播放时用来暂停音乐） */
        fun peek(): MusicController? = instance
    }

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val random = Random()
    private val settings = SettingsStore(appContext)

    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private var player: MediaPlayer? = null
    private var prepared = false
    private var focusRequest: AudioFocusRequest? = null
    private var pendingSeekMs = 0L

    /** 是否已经拿到音频焦点 */
    private var focusGranted = false

    /**
     * 播放意图：用户想听。
     *
     * 和「焦点被抢走导致的暂停」区分开 —— 前者是我们主动放弃焦点，
     * 后者要保留焦点请求，等系统还回来时自动续播。
     */
    private var wantPlaying = false

    /** 失去音频焦点的时刻（用来判断是不是该彻底让位了） */
    private var focusLostAt = 0L

    /** 已经尝试重新申请焦点几次了 */
    private var focusReacquireAttempts = 0

    /** 重新申请焦点的定时任务 */
    private var focusReacquireRunnable: Runnable? = null

    /** 未打乱时的原始顺序，关掉随机后用它还原 */
    private var originalQueue: List<AudioItem> = emptyList()

    /** 连续播放失败的次数，防止整队列都是坏文件时无限重试 */
    private var consecutiveErrors = 0

    private val _state = MutableStateFlow(MusicState())
    val state: StateFlow<MusicState> = _state

    /** 歌词的本地存储（一首歌一个 .lrc 文件） */
    private val lyricStore = LyricStore(appContext)

    /** 上次退出时的播放状态（队列 / 位置 / 模式），用于重启后还原 */
    private val queueStore = QueueStore(appContext)

    /**
     * 上次退出时停在哪（毫秒）。
     *
     * 刚打开应用时并没有真正的播放器，要等用户点了播放才会准备音频。
     * 这时才知道该从哪儿 seek 过去，所以先把这个位置记在这儿。
     */
    private var resumePositionMs = 0L

    /** 自动搜歌词用的后台线程（不阻塞播放） */
    private val lyricFetchExecutor = Executors.newSingleThreadExecutor()

    /** 自动搜过但确认线上没歌词的歌，本次运行不再重复搜（免得每播一次就请求一次） */
    private val autoLyricTried = HashSet<Long>()

    /** 正在请求歌词的歌，避免同一首并发发好几个请求 */
    private val autoLyricRunning = HashSet<Long>()

    /** 是否在播放新歌时自动联网搜歌词 */
    fun autoLyricsEnabled(): Boolean = settings.autoLyrics

    fun setAutoLyrics(enabled: Boolean) {
        settings.autoLyrics = enabled
        if (!enabled) {
            autoLyricTried.clear()
            autoLyricRunning.clear()
        }
    }

    /** 耳机被拔掉 / 音频输出切换时自动暂停 */
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            pause()
        }
    }

    init {
        ContextCompat.registerReceiver(
            appContext,
            noisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        restoreQueue()
    }

    /**
     * 还原上次退出时的播放状态。
     *
     * 以前应用一重启，底部的迷你播放条就是空的 —— 上次听到哪首、听到哪儿全丢了。
     * 现在把队列、当前曲目、播放位置、播放模式都存下来，下次打开直接还原。
     *
     * **只还原状态，不自动播放**：冷启动就自己出声太打扰，用户点一下播放即可，
     * 而且会从上次的位置接着播。
     */
    private fun restoreQueue() {
        val snap = queueStore.load() ?: return
        if (snap.items.isEmpty()) return
        val idx = snap.index.coerceIn(0, snap.items.size - 1)
        originalQueue = snap.items
        resumePositionMs = snap.positionMs
        _state.value = MusicState(
            queue = snap.items,
            index = idx,
            playing = false,
            loading = false,
            positionMs = snap.positionMs,
            durationMs = snap.items[idx].durationMs,
            playMode = snap.playMode,
            queueLabel = snap.queueLabel,
            lyrics = lyricStore.load(snap.items[idx].id) ?: Lyrics.EMPTY
        )
        com.offlinelisten.booktts.core.player.PlaybackEventLog.log(
            "音乐",
            "还原上次的播放队列：《${snap.items[idx].title}》（不自动播放）"
        )
    }

    /**
     * 把当前播放状态写进存储。
     *
     * 队列空了就没必要留历史，直接清掉。
     */
    private fun persistQueue() {
        val st = _state.value
        if (st.queue.isEmpty() || st.index !in st.queue.indices) {
            queueStore.clear()
            return
        }
        queueStore.save(
            MusicQueueSnapshot(
                items = st.queue,
                index = st.index,
                positionMs = st.positionMs,
                playMode = st.playMode,
                queueLabel = st.queueLabel
            )
        )
    }

    // ------------------------------------------------------------------ 对外 API

    /** 用一组曲目替换播放队列并从头开始 */
    fun playQueue(items: List<AudioItem>, startIndex: Int, label: String) {
        if (items.isEmpty()) {
            stop()
            return
        }
        val shuffle = _state.value.shuffle
        originalQueue = items
        val order = if (shuffle) shuffledWithFirst(items, items.getOrNull(startIndex)?.id) else items
        val idx = if (shuffle) 0 else startIndex.coerceIn(0, items.size - 1)
        _state.value = _state.value.copy(
            queue = order,
            index = idx,
            queueLabel = label,
            error = "",
            durationMs = order[idx].durationMs,
            positionMs = 0
        )
        resumePositionMs = 0L
        persistQueue()
        // 先抢音频焦点：和 prepareAsync 并行，缩短「点了没声音」的空窗期
        wantPlaying = true
        ensureFocus()
        prepareCurrent()
    }

    fun play() {
        val st = _state.value
        if (st.current == null) return
        // 状态里写着 playing，**不代表播放器本体还在放**：
        // 一首播完（单曲循环该重播时）、或者刚出错时，播放器已经停了，
        // 但状态里的 playing 还停在 true。这时候再点播放必须能重新起播，
        // 不能被「已经在播了」挡掉 —— 那正是单曲循环播完就停的原因之一。
        if (st.playing && isPlayerPlaying()) return
        wantPlaying = true
        if (!ensureFocus()) return
        startPlayer()
        // 音乐以前**完全不写播放日志**，排查「上次听的到底是音乐还是听书」
        // 时只能靠听书那边被音乐打断时留下的「暂停」反推，太费劲。
        com.offlinelisten.booktts.core.player.PlaybackEventLog.log(
            "音乐",
            "开始播放《${st.current?.title ?: "未知曲目"}》"
        )
    }

    /** 播放器本体是不是真的在放 */
    private fun isPlayerPlaying(): Boolean {
        val mp = player ?: return false
        if (!prepared) return false
        return try {
            mp.isPlaying
        } catch (e: Throwable) {
            false
        }
    }

    /** 用户主动暂停：彻底放弃音频焦点 */
    fun pause() {
        wantPlaying = false
        pausePlayer()
        abandonAudioFocus()
        focusGranted = false
        // 用户都主动暂停了，再去抢焦点就是没完没了
        cancelFocusReacquire()
        focusLostAt = 0L
        focusReacquireAttempts = 0
        persistQueue()
        com.offlinelisten.booktts.core.player.PlaybackEventLog.log(
            "音乐",
            "暂停《${_state.value.current?.title ?: "未知曲目"}》"
        )
    }

    fun toggle() {
        if (_state.value.playing) pause() else play()
    }

    /**
     * 下一首。
     *
     * 单曲循环**也照常切歌** —— 单曲循环管的是「这一首播完怎么办」，
     * 不是「用户点了下一首要不要换歌」。
     *
     * 以前这里在单曲模式下被写死成「重播当前这首」，于是用户点多少次
     * 下一首都还是同一首歌；而且这首播完时走的也是这条路径，
     * 结果「播完就停」和「切不了歌」两个毛病是同一个原因。
     */
    fun next() {
        val st = _state.value
        if (st.queue.isEmpty()) return
        when (val action = PlaybackRules.nextAction(st.index, st.queue.size, st.playMode)) {
            is NextAction.Switch -> goToIndex(action.index)
            NextAction.Stop -> {
                // 队列播完：停在最后一首的结尾
                _state.value = st.copy(playing = false, positionMs = st.durationMs)
                onPlayingChanged(false)
                persistQueue()
            }
        }
    }

    /**
     * 上一首。
     *
     * 单曲循环**也照常切歌**。
     *
     * 「播超过 3 秒先回到本曲开头」是播放器的常见习惯，
     * 但单曲模式下用户按「上一首」就是想换歌，这时再拦一下就会被当成「没反应」，
     * 所以单曲模式不走这条规则。
     */
    fun prev() {
        val st = _state.value
        if (st.queue.isEmpty()) return
        when (val action = PlaybackRules.prevAction(st.index, st.queue.size, st.playMode, st.positionMs)) {
            is PrevAction.Switch -> goToIndex(action.index)
            PrevAction.Restart -> seekTo(0)
        }
    }

    fun seekTo(ms: Long) {
        val mp = player
        val target = ms.coerceIn(0, _state.value.durationMs.coerceAtLeast(0))
        if (mp != null && prepared) {
            try {
                mp.seekTo(target.toInt())
            } catch (e: Throwable) {
                // 忽略
            }
        } else {
            pendingSeekMs = target
        }
        _state.value = _state.value.copy(positionMs = target)
        persistQueue()
    }

    /**
     * 播放模式：**随机 → 单曲 → 列表 → 随机**（一个按钮统管）。
     */
    fun cyclePlayMode() {
        applyPlayMode(_state.value.playMode.next())
    }

    /**
     * 设置播放模式。
     *
     * 随机播放会重排队列，但**当前这首仍留在第一位** —— 切歌不会突然换歌。
     * 退出随机时恢复原始顺序，并把当前这首的位置对回去。
     */
    fun applyPlayMode(mode: PlayMode) {
        val st = _state.value
        if (st.playMode == mode) return
        val wantShuffle = mode == PlayMode.SHUFFLE
        val cur = st.current
        val newQueue = if (wantShuffle) shuffledWithFirst(originalQueue, cur?.id) else originalQueue
        val newIndex = if (wantShuffle) {
            0
        } else {
            originalQueue.indexOfFirst { it.id == cur?.id }.coerceAtLeast(0)
        }
        _state.value = st.copy(playMode = mode, queue = newQueue, index = newIndex)
        // 正在放的这首，单曲循环开关也要跟着变
        applyLooping()
        persistQueue()
    }

    /**
     * 让播放器和当前播放模式保持一致（单曲循环时开 isLooping）。
     *
     * 切换模式时不用重新准备音频 —— 直接改播放器的循环开关就行，
     * 正在放的歌不会断。
     */
    private fun applyLooping() {
        val mp = player ?: return
        val want = _state.value.playMode == PlayMode.ONE
        try {
            if (mp.isLooping != want) mp.isLooping = want
        } catch (e: Throwable) {
            // 忽略
        }
    }

    // ------------------------------------------------------------------ 歌词

    /** 读某首歌的歌词（没有返回 null） */
    fun lyricsOf(trackId: Long): Lyrics? = lyricStore.load(trackId)

    /**
     * 给某首歌设置歌词（一段原始文本，可以是 .lrc，也可以是纯文本）。
     *
     * 存下来之后**完全离线**：播放时不会再联网。
     */
    fun setLyricsText(trackId: Long, text: String): Boolean {
        val ok = lyricStore.saveText(trackId, text)
        if (ok) refreshLyrics(trackId)
        return ok
    }

    /** 删除某首歌的歌词 */
    fun clearLyrics(trackId: Long) {
        lyricStore.delete(trackId)
        refreshLyrics(trackId)
    }

    /**
     * 手动微调歌词的同步（毫秒）。
     *
     * 歌词时间戳对不准是很常见的事（不同版本的 LRC 差个几百毫秒），
     * 给一个「提前 / 延后」就够了。偏移会写回 .lrc 文件，长期有效。
     */
    fun adjustLyricOffset(deltaMs: Long) {
        val item = _state.value.current ?: return
        val cur = _state.value.lyrics
        if (cur.isEmpty) return
        val next = cur.copy(offsetMs = cur.offsetMs + deltaMs)
        lyricStore.save(item.id, next)
        _state.value = _state.value.copy(
            lyrics = next,
            lyricIndex = next.indexAt(_state.value.positionMs)
        )
    }

    /** 歌词文件变了，把当前这首歌的歌词重新读进状态 */
    private fun refreshLyrics(trackId: Long) {
        val st = _state.value
        if (st.current?.id != trackId) return
        val loaded = lyricStore.load(trackId) ?: Lyrics.EMPTY
        _state.value = st.copy(
            lyrics = loaded,
            lyricIndex = loaded.indexAt(st.positionMs)
        )
    }

    /**
     * 播放新歌时自动联网搜歌词。
     *
     * 只在用户打开了「自动搜歌词」时才做，而且：
     *  - 本地已经有歌词的，不重复搜；
     *  - 确认「线上确实没有歌词」的，这次运行内不再搜（免得每播一次请求一次）；
     *  - **网络类失败不记入黑名单** —— 下次换歌时还能再试；
     *  - 全程在后台线程，失败也不打扰用户。
     *
     * 失败提示用**真实原因**（网络不通 / 服务不可用 / 线上没歌词），
     * 不再一律说「没搜到」—— 否则用户没法判断到底是哪一环坏了。
     */
    private fun maybeAutoFetchLyrics(item: AudioItem) {
        if (!settings.autoLyrics) return
        if (lyricStore.hasLyrics(item.id)) return
        if (autoLyricTried.contains(item.id)) return
        if (!autoLyricRunning.add(item.id)) return
        val title = item.displayTitle
        val artist = item.displayArtist
        val keyword = listOf(title, artist)
            .filter { it.isNotBlank() && it != AudioItem.UNKNOWN }
            .joinToString(" ")
        if (keyword.isBlank()) {
            autoLyricRunning.remove(item.id)
            return
        }
        lyricFetchExecutor.execute {
            try {
                val r = LyricsFetcher.searchAndFetch(keyword, title, artist)
                if (r.ok) {
                    lyricStore.saveText(item.id, LrcParser.toLrc(r.lyrics))
                    main.post {
                        refreshLyrics(item.id)
                        // 告诉用户「歌词已经自动拿到了」
                        _state.value = _state.value.copy(lyricsHint = "已自动获取歌词，点封面查看")
                    }
                } else {
                    // 只有「确认线上没有歌词」才不再重试；网络问题下次还能试
                    if (!r.retryable) autoLyricTried.add(item.id)
                    main.post {
                        _state.value = _state.value.copy(
                            lyricsHint = r.message.ifBlank { "没搜到这首歌的歌词，可手动搜或导入" }
                        )
                    }
                }
            } catch (e: Throwable) {
                // 自动搜失败就当没这回事，不打扰用户
            } finally {
                autoLyricRunning.remove(item.id)
            }
        }
    }

    /** 追加到播放队列末尾 */
    fun addToQueue(items: List<AudioItem>) {
        if (items.isEmpty()) return
        val st = _state.value
        if (st.queue.isEmpty()) {
            playQueue(items, 0, "队列")
            return
        }
        originalQueue = originalQueue + items
        _state.value = st.copy(queue = st.queue + items)
    }

    /** 插到下一首播放 */
    fun playNext(items: List<AudioItem>) {
        if (items.isEmpty()) return
        val st = _state.value
        if (st.queue.isEmpty()) {
            playQueue(items, 0, "队列")
            return
        }
        val at = (st.index + 1).coerceAtMost(st.queue.size)
        val newQueue = st.queue.toMutableList().apply { addAll(at, items) }
        originalQueue = originalQueue + items
        _state.value = st.copy(queue = newQueue)
    }

    /** 从队列里移除一首 */
    fun removeFromQueue(position: Int) {
        val st = _state.value
        if (position !in st.queue.indices) return
        val removed = st.queue[position]
        val newQueue = st.queue.toMutableList().apply { removeAt(position) }
        originalQueue = originalQueue.filterNot { it.id == removed.id }
        if (newQueue.isEmpty()) {
            // 队列空了就把状态一起清掉。以前这里只停播、队列还留着，
            // 结果底部播放条还显示一首已经被删掉的歌。
            _state.value = st.copy(queue = emptyList(), index = -1, positionMs = 0)
            stop()
            return
        }
        val newIndex = when {
            position < st.index -> st.index - 1
            position == st.index -> st.index.coerceAtMost(newQueue.size - 1)
            else -> st.index
        }
        _state.value = st.copy(queue = newQueue, index = newIndex)
        persistQueue()
        if (position == st.index) prepareCurrent()
    }

    /** 跳到队列中的第几首 */
    fun skipToQueueIndex(index: Int) {
        if (index !in _state.value.queue.indices) return
        goToIndex(index)
    }

    fun stop() {
        wantPlaying = false
        releasePlayer()
        _state.value = _state.value.copy(
            playing = false,
            loading = false,
            positionMs = 0
        )
        onPlayingChanged(false)
        abandonAudioFocus()
        focusGranted = false
        persistQueue()
    }

    // ------------------------------------------------------------------ 内部实现

    private fun goToIndex(index: Int) {
        consecutiveErrors = 0
        _state.value = _state.value.copy(
            index = index,
            positionMs = 0,
            durationMs = _state.value.queue[index].durationMs,
            error = ""
        )
        resumePositionMs = 0L
        persistQueue()
        prepareCurrent()
    }

    /**
     * 准备当前这首。
     *
     * @param startPositionMs 准备完成后要 seek 到的位置。
     *        正常切歌传 0；从上次退出处续播时传上次停下的位置。
     */
    private fun prepareCurrent(startPositionMs: Long = 0L) {
        val item = _state.value.current ?: return
        releasePlayer()
        prepared = false
        pendingSeekMs = startPositionMs.coerceAtLeast(0)
        resumePositionMs = 0L
        _state.value = _state.value.copy(
            loading = true,
            error = "",
            durationMs = item.durationMs,
            // 换歌了，歌词也跟着换
            lyrics = lyricStore.load(item.id) ?: Lyrics.EMPTY,
            lyricIndex = -1,
            lyricsHint = ""
        )
        maybeAutoFetchLyrics(item)
        try {
            val mp = MediaPlayer()
            player = mp
            mp.setAudioAttributes(audioAttributes)
            mp.setDataSource(appContext, Uri.parse(item.uriString))
            // 单曲循环交给 MediaPlayer 自己转：播完自动回到开头。
            // 这样就不用在「播完 → 重新起播」之间抢时序，最稳。
            mp.isLooping = _state.value.playMode == PlayMode.ONE
            mp.setOnPreparedListener { onPrepared(it) }
            mp.setOnCompletionListener { onCompletion() }
            mp.setOnErrorListener { _, _, _ -> onError(); true }
            mp.prepareAsync()
        } catch (e: Throwable) {
            onError()
        }
    }

    private fun onPrepared(mp: MediaPlayer) {
        prepared = true
        val duration = try { mp.duration.toLong() } catch (e: Throwable) { 0L }
        _state.value = _state.value.copy(
            loading = false,
            durationMs = if (duration > 0) duration else _state.value.durationMs,
            error = ""
        )
        if (pendingSeekMs > 0) {
            try {
                mp.seekTo(pendingSeekMs.toInt())
            } catch (e: Throwable) {
                // 忽略
            }
            pendingSeekMs = 0
        }
        // 准备好了就播：焦点拿不到时会等系统回调，届时自动续播
        if (wantPlaying && ensureFocus()) startPlayer()
    }

    /**
     * 一首播完了。
     *
     * 单曲循环 → 重播这一首；其它模式 → 下一首。
     *
     * 以前这里直接调 `next()`，而 `next()` 在单曲模式下被写死成「重播当前这首」，
     * 于是「播完要不要继续」和「用户点下一首」挤在同一条路上互相打架。
     * 现在分开走：播完看 [PlaybackRules.endAction]，用户切歌看 [next] / [prev]。
     */
    private fun onCompletion() {
        when (PlaybackRules.endAction(_state.value.playMode)) {
            EndAction.REPEAT_CURRENT -> repeatCurrent()
            EndAction.ADVANCE -> next()
        }
    }

    /**
     * 单曲循环：把当前这首从头再放一遍。
     *
     * 正常情况下 MediaPlayer 的 `isLooping` 会自己转回去，
     * 这段是兜底 —— 有些机型 / 某些格式下 `isLooping` 不一定生效，
     * 播完就静默停住了，这里手动把它拉起来。
     */
    private fun repeatCurrent() {
        val mp = player
        if (mp != null && prepared) {
            try {
                mp.seekTo(0)
                mp.start()
            } catch (e: Throwable) {
                // 忽略：下面的状态照样更新
            }
            _state.value = _state.value.copy(positionMs = 0)
            onPlayingChanged(true)
        } else {
            // 播放器已经没了（刚出错、刚切走）：重新准备这一首
            wantPlaying = true
            prepareCurrent(0)
        }
    }

    private fun onError() {
        val item = _state.value.current
        consecutiveErrors++
        if (consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) {
            consecutiveErrors = 0
            setError("连续多首音频都无法播放，已停止。文件可能已损坏或格式不支持")
            releasePlayer()
            return
        }
        setError("无法播放「${item?.displayTitle ?: "该音频"}」，已跳过")
        // 跳过这首继续播下一首，避免整个队列卡住
        main.postDelayed({ next() }, 300)
    }

    private fun setError(msg: String) {
        _state.value = _state.value.copy(error = msg, loading = false, playing = false)
        onPlayingChanged(false)
    }

    private fun releasePlayer() {
        val mp = player
        player = null
        prepared = false
        if (mp != null) {
            try {
                mp.setOnPreparedListener(null)
                mp.setOnCompletionListener(null)
                mp.setOnErrorListener(null)
                mp.reset()
                mp.release()
            } catch (e: Throwable) {
                // 忽略
            }
        }
    }

    /**
     * 申请音频焦点，返回系统给出的结果码。
     *
     * 注意：别的应用正在出声时系统给的是 AUDIOFOCUS_REQUEST_DELAYED，
     * 不是「失败」。以前这里一律当成失败处理，于是第一次点击毫无反应，
     * 得再点两三次才播出来。
     */
    private fun requestAudioFocus(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // 先把上一次的请求收掉，免得系统那边攒着两个
            abandonAudioFocus()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(audioAttributes)
                // 别人占着声音时排队等着，对方一放手系统就把焦点交回来
                // （车机退出倒车档后自动续播靠的就是这一步）
                .setAcceptsDelayedFocusGain(true)
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(focusListener, main)
                .build()
            focusRequest = req
            audioManager.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                focusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }
    }

    /**
     * 确保手上有音频焦点。
     *
     * @return true 表示焦点已到手，可以直接播
     *
     * false 有两种情况：
     *  - 系统暂时给不了（DELAYED）：已经记下播放意图，等系统回调
     *    AUDIOFOCUS_GAIN 时自动续播，用户不需要再点一次；
     *  - 彻底失败：给出明确提示，不再「点了没反应」。
     */
    private fun ensureFocus(): Boolean {
        if (focusGranted) return true
        return when (requestAudioFocus()) {
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> {
                focusGranted = true
                true
            }

            AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> {
                // 系统暂时给不了焦点，但播放意图已经记下了，
                // 等 AUDIOFOCUS_GAIN 回调过来会自动续播
                setError("音频焦点被占用，稍候会自动播放")
                false
            }

            else -> {
                setError("无法获得音频焦点，请检查是否有其他应用正在播放")
                false
            }
        }
    }

    /** 真正启动播放；播放器还没准备好就先 prepare */
    private fun startPlayer() {
        val mp = player
        if (mp != null) {
            if (!prepared) {
                // 正在准备中，等 onPrepared 回调里再启动。
                // 以前这里会重新 prepare 一遍，把已经排好的 seek 位置冲掉。
                return
            }
            try {
                mp.start()
                _state.value = _state.value.copy(error = "")
                onPlayingChanged(true)
            } catch (e: Throwable) {
                setError("播放失败：${e.message ?: "未知错误"}")
            }
        } else {
            // 第一次准备：从上次退出的位置接着播
            prepareCurrent(resumePositionMs)
        }
    }

    /** 暂停播放器本体（不动焦点，由调用方决定是否放弃焦点） */
    private fun pausePlayer() {
        val mp = player
        if (mp != null && prepared) {
            try {
                if (mp.isPlaying) mp.pause()
            } catch (e: Throwable) {
                // 忽略
            }
        }
        onPlayingChanged(false)
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            focusRequest = null
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(focusListener)
        }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                // 彻底失去焦点。
                //
                // 以前这里是 `wantPlaying = false` 一把清空 —— 连「用户还想听」
                // 这个意图一起丢了。车机倒车时系统抢焦点，退出倒车档之后
                // 系统把焦点判给了别的播放器，音乐这边就再也回不来
                // （用户看到的现象：退出倒车档，音频自动切到别的音乐播放器）。
                //
                // 现在保留意图，过一会儿自己再申请一次焦点；
                // 实在拿不回来才彻底让位，不跟别的应用打焦点战。
                focusGranted = false
                if (_state.value.playing) wantPlaying = true
                focusLostAt = System.currentTimeMillis()
                focusReacquireAttempts = 0
                pausePlayer()
                scheduleFocusReacquire()
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                // 暂时被抢：保留焦点请求，系统还回来时自动续播
                focusGranted = false
                if (_state.value.playing) wantPlaying = true
                focusLostAt = System.currentTimeMillis()
                focusReacquireAttempts = 0
                pausePlayer()
                scheduleFocusReacquire()
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // 音乐不降音量，直接暂停更符合预期
                focusGranted = false
                if (_state.value.playing) wantPlaying = true
                pausePlayer()
            }

            AudioManager.AUDIOFOCUS_GAIN -> {
                focusGranted = true
                cancelFocusReacquire()
                focusLostAt = 0L
                focusReacquireAttempts = 0
                // 焦点到手，如果用户本来就想听，这里直接续播
                if (wantPlaying) startPlayer()
            }
        }
    }

    /**
     * 失去焦点之后安排一次「重新申请焦点」。
     *
     * 系统在焦点回来时不一定给回调（尤其是永久失去焦点之后），
     * 自己再申请一次最稳：申请时开着延迟增益，
     * 别的应用一放手，系统就把焦点交回来。
     */
    private fun scheduleFocusReacquire() {
        if (!wantPlaying) return
        if (!AudioFocusPolicy.canReacquire(focusReacquireAttempts)) return
        val delay = AudioFocusPolicy.reacquireDelayMs(focusReacquireAttempts)
        cancelFocusReacquire()
        val r = Runnable {
            focusReacquireRunnable = null
            reacquireFocus()
        }
        focusReacquireRunnable = r
        main.postDelayed(r, delay)
    }

    private fun cancelFocusReacquire() {
        focusReacquireRunnable?.let { main.removeCallbacks(it) }
        focusReacquireRunnable = null
    }

    /** 主动再申请一次音频焦点；拿不回来就等一会儿再试，实在不行就让位 */
    private fun reacquireFocus() {
        if (!wantPlaying) return
        val elapsed = System.currentTimeMillis() - focusLostAt
        if (AudioFocusPolicy.shouldGiveUp(elapsed)) {
            PlaybackEventLog.log("焦点", "重新申请焦点超时，彻底让位给别的应用")
            focusGranted = false
            wantPlaying = false
            pausePlayer()
            return
        }
        focusReacquireAttempts += 1
        val r = requestAudioFocus()
        PlaybackEventLog.log("焦点", "第 ${focusReacquireAttempts} 次重新申请音频焦点（result=$r）")
        // 拿到焦点后系统会回调 AUDIOFOCUS_GAIN，那边负责续播
        if (r != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            scheduleFocusReacquire()
        }
    }

    private fun onPlayingChanged(playing: Boolean) {
        _state.value = _state.value.copy(playing = playing)
        if (playing) {
            startTicker()
            // 避免和听书同时出声
            PlayerController.peek()?.pause()
        } else {
            stopTicker()
        }
    }

    private val ticker = object : Runnable {
        /** 每 10 次（约 5 秒）把进度写一次盘，避免频繁写存储 */
        private var tickCount = 0

        override fun run() {
            val mp = player
            if (mp != null && prepared) {
                val pos = try {
                    mp.currentPosition.toLong()
                } catch (e: Throwable) {
                    _state.value.positionMs
                }
                val st = _state.value
                val idx = st.lyrics.indexAt(pos)
                _state.value = if (idx != st.lyricIndex) {
                    st.copy(positionMs = pos, lyricIndex = idx)
                } else {
                    st.copy(positionMs = pos)
                }
                tickCount += 1
                if (tickCount % 10 == 0) persistQueue()
            }
            main.postDelayed(this, 500)
        }
    }

    private fun startTicker() {
        main.removeCallbacks(ticker)
        main.postDelayed(ticker, 500)
    }

    private fun stopTicker() {
        main.removeCallbacks(ticker)
    }

    /** 随机打乱，但把当前这首放到第一位（切到随机时不会突然换歌） */
    private fun shuffledWithFirst(items: List<AudioItem>, firstId: Long?): List<AudioItem> {
        if (items.size <= 1) return items
        val rest = items.filter { it.id != firstId }.toMutableList()
        java.util.Collections.shuffle(rest, random)
        val head = items.firstOrNull { it.id == firstId }
        return if (head != null) listOf(head) + rest else rest
    }
}
