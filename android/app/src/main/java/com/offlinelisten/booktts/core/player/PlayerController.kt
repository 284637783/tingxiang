package com.offlinelisten.booktts.core.player

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.offlinelisten.booktts.core.parser.ParsedBook
import com.offlinelisten.booktts.core.parser.ParserRegistry
import com.offlinelisten.booktts.core.store.Book
import com.offlinelisten.booktts.core.store.BookSessionSnapshot
import com.offlinelisten.booktts.core.store.LibraryStore
import com.offlinelisten.booktts.core.store.SessionStore
import com.offlinelisten.booktts.core.store.SettingsStore
import com.offlinelisten.booktts.core.text.Normalizer
import com.offlinelisten.booktts.core.text.Segmenter
import com.offlinelisten.booktts.core.text.SsmlBuilder
import com.offlinelisten.booktts.core.text.TextPipeline
import com.offlinelisten.booktts.core.text.Utterance
import com.offlinelisten.booktts.core.text.UtteranceKind
import com.offlinelisten.booktts.core.text.VoiceProfile
import com.offlinelisten.booktts.core.tts.NeuralSpeakers
import com.offlinelisten.booktts.core.tts.SsmlSupport
import com.offlinelisten.booktts.core.tts.TtsEngine
import com.offlinelisten.booktts.core.tts.TtsEngineInfo
import com.offlinelisten.booktts.core.tts.TtsEngines
import com.offlinelisten.booktts.core.tts.VoiceGender
import com.offlinelisten.booktts.core.tts.VoiceInfo
import com.offlinelisten.booktts.core.tts.VoiceMatcher
import com.offlinelisten.booktts.core.tts.VoicePreset
import com.offlinelisten.booktts.core.tts.VoicePresets
import com.offlinelisten.booktts.core.tts.VoiceQuality
import com.offlinelisten.booktts.core.tts.WavCache
import com.offlinelisten.booktts.core.tts.WavLevel
import com.offlinelisten.booktts.service.PlaybackService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.concurrent.Executors

    /** 引擎诊断信息，供设置页展示 */
data class EngineDiagnostics(
    val enginePackage: String,
    val engineName: String,
    val totalVoices: Int,
    val chineseVoices: Int,
    val localChineseVoices: Int,
    /** 引擎当前真正在用的音色 */
    val actualVoice: String,
    /** 应用记录为「当前」的音色 */
    val selectedVoice: String,
    /** 最近一次实际下发给引擎的语速 */
    val lastRate: Float,
    /** 引擎是否接受了语速设置 */
    val rateAccepted: Boolean,
    /** 变速是否由播放层承担（true = 与引擎无关、即时生效） */
    val playbackSpeed: Boolean,
    /** 变调是否由播放层承担（true = 与引擎无关、即时生效） */
    val playbackPitch: Boolean,
    /** 当前生效的音调倍率 */
    val lastPitch: Float,
    /** 中文音色里被认成男声的数量 */
    val maleVoices: Int,
    /** 中文音色里被认成女声的数量 */
    val femaleVoices: Int,
    /** 中文音色里性别认不出来的数量 */
    val unknownVoices: Int,
    /** 内置神经语音（离线）的状态 */
    val neuralStatus: String = "",
    /** 内置神经语音里的男声数量 */
    val neuralMaleVoices: Int = 0,
)

/** 播放器对外状态 */
data class PlayerState(
    val bookId: String = "",
    val bookTitle: String = "",
    val author: String = "",
    val chapterIndex: Int = 0,
    val chapterTitle: String = "",
    val chapterCount: Int = 0,
    val utteranceIndex: Int = 0,
    val utteranceCount: Int = 0,
    val playing: Boolean = false,
    val preparing: Boolean = false,
    val loading: Boolean = false,
    val charDone: Int = 0,
    val charTotal: Int = 0,
    val speed: Float = 1.0f,
    val pitch: Float = 1.0f,
    val volume: Float = 1.0f,
    val useSsml: Boolean = false,
    val usePhoneme: Boolean = false,
    /** 是否去掉送给引擎的文本末尾的句末标点（修「句尾字声调怪」） */
    val stripSentenceEnd: Boolean = true,
    val error: String = "",
    val sleepTimerMinutes: Int = 0,
    val ttsReady: Boolean = false,
    val ttsMessage: String = "",
    /** 正在朗读的原文段落序号（-1 表示还没开始） */
    val currentParagraph: Int = -1,
    /** 当前选中的播音风格 id */
    val presetId: String = "neutral",
    /** 音色相关的提示（例如引擎里没识别出男声音色） */
    val voiceHint: String = "",
    /** 引擎**实际**在用的音色名（界面如实显示，方便核对是不是真的换了） */
    val voiceName: String = "",
    /**
     * 当前引擎认不认 SSML 标签。
     *
     * 不认的话，标签会被当普通文字念出来（`<speak>` → 「speak 小于」），
     * 所以这个值为「不支持」时，应用会自动关掉 SSML 相关功能。
     */
    val ssmlSupport: SsmlSupport = SsmlSupport.UNKNOWN,
    /**
     * 是不是被**系统**暂停的（车机倒车、系统媒体面板、耳机按键）。
     *
     * 这种暂停和用户自己按暂停不一样：前台服务与媒体会话会**继续留着**，
     * 好让车机退出倒车档之后还能把播放指令发回给听享。
     * （以前一暂停就把服务和会话都拆了，车机那边就找不到听享这个媒体应用，
     * 「恢复上次播放」时自然选了别的播放器。）
     */
    val systemPaused: Boolean = false
)

/**
 * 播放控制器：全书唯一的播放状态机。
 *
 * 播放链路：
 *   章节正文 → TextPipeline 切成朗读单元 → 逐条合成 WAV（带缓存）→ MediaPlayer 播放
 *
 * 停顿不依赖引擎的 <break> 标签，而是由本类在两条朗读单元之间自己计时，
 * 这样在任何 TTS 引擎上节奏都一致。
 */
class PlayerController(private val context: Context) {

    companion object {
        @Volatile
        private var instance: PlayerController? = null

        /**
         * 内置神经语音在「语音引擎」列表里的标识。
         *
         * 它不是真实的包名，所以用一个不会和任何系统包名撞上的特殊值。
         */
        const val NEURAL_ENGINE = "__neural__"

        /** 试听用的样例文本：短、带标点，能听出音色和断句 */
        private const val PREVIEW_TEXT =
            "夜色温柔，窗外的雨声淅淅沥沥。她合上书，轻轻叹了口气，嘴角浮起一丝笑意。"

        /**
         * 被系统暂停后，播放服务与媒体会话**保留多久**（毫秒）。
         *
         * 车机倒车时系统会发暂停指令，退出倒车档后再发播放指令。
         * 这段时间里服务必须活着，否则车机找不到听享这个媒体应用，
         * 音频就会自动切到别的播放器。
         *
         * 倒车通常不超过一两分钟，留 3 分钟足够富余。
         */
        const val SYSTEM_PAUSE_KEEP_ALIVE_MS = 3 * 60 * 1000L

        fun get(ctx: Context): PlayerController {
            return instance ?: synchronized(this) {
                instance ?: PlayerController(ctx.applicationContext).also { instance = it }
            }
        }

        /**
         * 只取已存在的实例，不创建。
         * 音乐播放时用它来暂停听书，避免两个音频流同时出声。
         */
        fun peek(): PlayerController? = instance
    }

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "book-parse").apply { isDaemon = true }
    }

    private val tts = TtsEngine(appContext)
    private val settings = SettingsStore(appContext)
    private val library = LibraryStore(appContext)
    private val session = SessionStore(appContext)
    /**
     * 合成音频的缓存。
     *
     * 目录名带**电平处理版本**：版本一改，旧目录里的音频整体作废
     * （不然升级后还在播老电平的老音频，用户只会觉得「改了也没用」）。
     */
    private val cache = WavCache(File(appContext.cacheDir, "wav-v${WavCache.LEVEL_VERSION}"))

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state

    private var mediaPlayer: MediaPlayer? = null
    private var parsedCache: MutableMap<String, ParsedBook> = HashMap()

    private var book: Book? = null
    private var chapters: List<com.offlinelisten.booktts.core.parser.ParsedChapter> = emptyList()
    private var paragraphs: List<String> = emptyList()
    private var utterances: List<Utterance> = emptyList()
    private var utteranceIndex = 0
    private var charDone = 0
    private var charTotal = 0

    private var speaking = false
    private var serviceStarted = false
    private var sleepRunnable: Runnable? = null
    private var progressSaveCounter = 0

    // ---------------------------------------------------------------- 看门狗

    /**
     * 上一次有实质进展的时刻（合成完成 / 起播 / 播完一条）。
     *
     * 看门狗靠它判断「卡了多久」。用墙上时钟而不是 uptime 是因为
     * 这里只需要相对间隔，手机改时区也不影响判断。
     */
    private var lastProgressAt = 0L

    /** 刚换章的时刻，用于给引擎一点缓冲 */
    private var chapterLoadedAt = 0L

    /** 同一句连续卡死的次数；超过上限就跳过它，别在一句上死磕 */
    private var stallCount = 0

    /** 同一句最多允许连续卡死几次 */
    private val maxStallRetry = 3

    /**
     * 当前这一条朗读单元对应的合成任务 id。
     *
     * 为什么单独记一份：`loadChapter()` / `stopSpeaking()` 会把合成任务表整个清空，
     * 等引擎把旧任务回调回来时就查不到「它原本属于哪一条」了。
     * 查不到就不知道该不该复位状态位 —— 于是 `speaking` 一直是 true，
     * `pump()` 每次都在第一行直接返回，听书就永久卡住。
     * 这里留一份「当前这条的在途任务」，回调对不上时就能认出来。
     */
    private var currentSynthId: String? = null

    /**
     * 上一次检查时播放器是不是在播。
     *
     * 用来发现「正播着突然停了」：音频焦点被抢走时 MediaPlayer 会被悄悄暂停，
     * 完成回调不会再触发，状态机会一直停在「正在朗读」。
     */
    private var lastObservedPlaying = false

    /** 看门狗定时器是否已经在跑（避免重复启动） */
    private var watchdogStarted = false

    /**
     * 看门狗定时器。
     *
     * 播放链路里有好几条「停了但没人恢复」的路（引擎吞任务、播放器报错被吞掉……），
     * 逐条修之外还得有一双眼睛兜底 —— 万一还有没发现的路，也得能自己爬出来。
     * 判定逻辑见 [PlaybackWatchdog]。
     */
    private val watchdogRunnable = object : Runnable {
        override fun run() {
            if (!watchdogStarted) return
            main.postDelayed(this, PlaybackWatchdog.CHECK_INTERVAL_MS)
            checkWatchdog()
        }
    }

    // ---------------------------------------------------------------- 音频焦点

    /**
     * 系统音频管理器。
     *
     * 听书这条链路以前**从不申请音频焦点**（音乐那条链路却申请了）。
     * 后果就是：车机蓝牙一连上、导航一播报、系统一来电，
     * 系统会把音频焦点收走，MediaPlayer 被悄悄暂停 ——
     * 而完成回调不会再触发，状态机就永远停在「正在朗读」。
     *
     * 看门狗里那句「正播着突然停了，最常见的成因是系统把音频焦点收走了」
     * 说明这个成因早就被想到了，只是听书这条链路一直没补上焦点处理。
     * 现在跟音乐那条链路对齐：持有焦点，被抢时记住意图，焦点回来自己续上。
     */
    private val audioManager: AudioManager? =
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    /** Android 8 以上的焦点请求对象 */
    private var focusRequest: AudioFocusRequest? = null

    /**
     * 焦点被临时收走时，是否应该在焦点回来后自动续播。
     *
     * 只有「本来就在播」才需要续 —— 用户自己按了暂停的，不能被偷偷恢复。
     */
    private var resumeOnFocusGain = false

    /**
     * 当前是不是「因为音频焦点被临时收走而暂停中」。
     *
     * 这段时间里看门狗要**完全闭嘴**：否则它会把这段刻意的安静
     * 误判成「调度卡死」，反过来把声音又推起来 —— 打电话的时候外放就很难堪。
     */
    private var focusSuspended = false

    /** 焦点被收走时，播放器停在了第几毫秒（回来时从这儿接着放） */
    @Volatile
    private var focusSuspendedPosMs = 0

    /** 焦点被收走时，播放器是不是正在播（决定能不能直接续播） */
    @Volatile
    private var focusSuspendedWasPlaying = false

    /**
     * 失去音频焦点的时刻（毫秒）。
     *
     * 用来判断「是不是该彻底让位了」 —— 焦点一直拿不回来的时候，
     * 与其跟别的应用互相掐来掐去，不如老老实实让出去。
     */
    private var focusLostAt = 0L

    /** 已经尝试重新申请焦点几次了 */
    private var focusReacquireAttempts = 0

    /** 重新申请焦点的定时任务 */
    private var focusReacquireRunnable: Runnable? = null

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        // 焦点回调不一定在主线程，统一回主线程再动状态
        main.post { handleAudioFocusChange(change) }
    }

    // ---------------------------------------------------------------- 唤醒锁

    /**
     * 播放期间持有的 PARTIAL_WAKE_LOCK。
     *
     * 息屏之后 CPU 会进入休眠，合成线程和看门狗会**跟着一起停摆** ——
     * 结果就是「开着开着没声了」，而且看门狗自己也没电了，救不回来。
     * 这在开车听书这种全程息屏的场景里几乎必然发生。
     *
     * 持锁期间 CPU 不睡，合成和自愈都能照常进行。
     */
    private var wakeLock: PowerManager.WakeLock? = null

    /**
     * 同一句连续几次「播放器起播失败」。
     *
     * 播放器报错最常见的成因不是文件坏了，而是**音频路由变了**
     * （车机蓝牙连上/断开、USB 转接线拔插、系统换输出设备）。
     * 这种情况下文件是好的，原地重新 prepare 一下就能接着响，
     * 不该一上来就删缓存、改走 TTS 直读。
     */
    private var playbackRetryCount = 0

    /**
     * 上一次尝试重新拉起前台服务的时刻。
     *
     * 看门狗每两秒查一次，要是服务拉不起来（后台启动被限制），
     * 不节流的话日志会被同一条刷爆，真正有用的记录全被冲掉。
     */
    private var lastServiceRestartAt = 0L

    /**
     * 「进程被回收后要自动接着播」的待办标记。
     *
     * 服务被系统重建时，控制器是全新的单例 —— 书还在后台解析，
     * 得等解析完才能接着播，所以先记下来，解析完成时再兑现。
     */
    private var pendingAutoResume = false

    // ---------------------------------------------------------------- 合成队列

    /**
     * 一个待完成的合成任务。
     *
     * key 记录的是**发起合成时**的参数指纹：如果用户在合成期间改了语速/音调，
     * 回调时就能发现 key 对不上，重新按新参数合成一次，而不是播一段参数过期的音频。
     */
    private data class SynthJob(val index: Int, val key: String, val file: File)

    /** utteranceId -> 任务 */
    private val synthJobs = LinkedHashMap<String, SynthJob>()

    /** 朗读单元下标 -> utteranceId */
    private val synthIdByIndex = HashMap<Int, String>()

    /**
     * 提前合成多少条。
     *
     * 合成一段文字要几百毫秒到几秒，如果等播完上一段才开始合成下一段，
     * 段落之间就会出现一段明显的空白 —— 这正是「断句一顿一顿」的另一半原因。
     * 提前把后面几条排进引擎队列，这段等待就被当前段落的朗读时间盖住了。
     *
     * 内置神经语音比系统引擎慢（要真跑一次推理），所以多预合成一条，
     * 免得段落之间露出等待。
     */
    private val prefetchCount: Int get() = if (tts.usingNeural) 3 else 2

    init {
        PlaybackEventLog.init(appContext)
        cleanOldCacheDirs()
        tts.boostMode = boostMode()
        tts.onUtteranceDone = { id -> onEngineDone(id) }
        tts.onUtteranceError = { id -> onEngineError(id) }
        // 引擎的 SSML 能力探测出结果了，刷新状态，界面上如实显示
        tts.onSsmlSupportChanged = { support ->
            // 三种能力是分开探的，回调可能被触发好几次；
            // 只有结论真的变了才记日志，免得日志里全是同一句话。
            val changed: Boolean = _state.value.ssmlSupport != support
            _state.value = _state.value.copy(ssmlSupport = support)
            if (changed && !support.usable && settings.useSsml) {
                PlaybackEventLog.log(
                    "引擎",
                    "当前引擎不支持 SSML，已自动关闭（否则会把 <speak> 念成「speak 小于」）"
                )
            }
        }
        _state.value = _state.value.copy(
            speed = settings.speed,
            pitch = settings.pitch,
            volume = settings.volume,
            presetId = settings.presetId
        )
        tts.init { ok ->
            main.post {
                _state.value = _state.value.copy(
                    ttsReady = ok,
                    ttsMessage = if (ok) tts.engineLabel else tts.failureReason
                )
                if (ok) {
                    // 恢复上次用的音色。用户手动固定的优先，否则按当前播音风格自动挑一个。
                    // 注意：这里不覆盖用户用滑块调过的语速/音调，只处理音色与提示。
                    val preset = VoicePresets.byId(settings.presetId)
                    val declared = VoiceGender.fromKey(settings.voiceGender)
                    val infos = voiceInfos()
                    val current = infos.firstOrNull { it.name == settings.voiceId }
                    val pick = if (settings.voicePinned && current != null) {
                        val g = declared ?: current.gender
                        VoiceMatcher.VoicePick(current, g == preset.gender, g)
                    } else {
                        VoiceMatcher.pickVoice(infos, preset, current, declared)
                    }
                    pick.voice?.let { v ->
                        if (v.name != tts.voiceId) tts.selectVoice(v.name)
                        if (v.name != settings.voiceId) {
                            settings.voiceId = v.name
                            if (!settings.voicePinned) settings.voiceGender = "auto"
                        }
                    }
                    _state.value = _state.value.copy(
                        voiceHint = VoiceMatcher.hintFor(preset, pick),
                        voiceName = tts.actualVoiceName.ifBlank { tts.voiceId }
                    )
                    // 上次选了别的语音引擎（讯飞语记之类），这里恢复回来
                    val savedEngine = settings.enginePackage
                    if (savedEngine == NEURAL_ENGINE) {
                        // 上次用的是内置神经语音
                        switchToNeuralEngine { }
                    } else if (savedEngine.isNotEmpty() && savedEngine != tts.engineLabel) {
                        tts.switchEngine(savedEngine) { ok ->
                            if (ok) {
                                settings.voicePinned = false
                                settings.voiceId = ""
                                settings.voiceGender = "auto"
                                applyPresetVoice(preset)
                                _state.value = _state.value.copy(
                                    ttsMessage = tts.engineLabel,
                                    voiceHint = ""
                                )
                            }
                        }
                    }
                }
            }
        }
        restoreSession()
        // 内置神经语音在后台准备（解压模型 + 初始化推理引擎）。
        // 系统引擎里没有男声时，这是「男播音员」能给出真正男声的唯一途径。
        prepareNeural()
    }

    // ---------------------------------------------------------------- 会话恢复

    /**
     * 还原上次退出时的听书状态。
     *
     * 以前应用一重启，底部的迷你播放条是空的 —— 上次在读哪本书、哪一章全丢了。
     * 现在先把上次的状态填进去（**不用等解析完**，底部条立刻就有内容），
     * 再在后台把书重新解析一遍，把章内位置对齐。
     *
     * 注意这里**不设 loading = true**：那会让界面以为「正在加载」，
     * 从而把底部播放条抢成听书 —— 而用户上次听的可能其实是音乐。
     */
    private fun restoreSession() {
        val snap = session.loadBook() ?: return
        if (snap.bookId.isBlank()) return
        val target = library.find(snap.bookId) ?: return
        book = target
        _state.value = _state.value.copy(
            bookId = target.id,
            bookTitle = target.title,
            author = target.author,
            chapterCount = target.chapterCount,
            chapterIndex = snap.chapterIndex,
            chapterTitle = snap.chapterTitle,
            utteranceCount = snap.utteranceCount,
            charDone = snap.charDone,
            charTotal = snap.charTotal,
            currentParagraph = -1
        )
        // 后台重新解析，把断点对齐到具体哪一条
        worker.execute {
            val parsed = parsedCache[target.id] ?: runCatching {
                ParserRegistry.parse(library.readBytes(target), target.fileName)
            }.getOrNull()
            main.post {
                if (parsed == null) return@post
                // 解析期间用户已经切到别的书了，就别把章节覆盖回去
                if (book?.id != target.id) return@post
                parsedCache[target.id] = parsed
                chapters = parsed.chapters
                ensureChapterOffsets(target, parsed)
                loadChapter(snap.chapterIndex, snap.charDone)
                _state.value = _state.value.copy(chapterCount = parsed.chapters.size)
                // 进程被回收过、服务被系统重建：书解析好了，接着往下读
                if (pendingAutoResume) {
                    pendingAutoResume = false
                    PlaybackEventLog.log("服务", "书已重新解析，自动接着朗读")
                    play()
                }
            }
        }
    }

    /**
     * 进程被系统回收之后，前台服务被重新拉起来时的补救。
     *
     * 场景：开车听书时系统把进程回收了。服务是 START_STICKY，系统会重建它，
     * 但控制器是进程内的单例 —— 进程一死，读到哪儿、正在放哪一句全都没了。
     *
     * 靠持久化的会话快照里「上次退出时正在播」这个标记，
     * 重新解析完书之后接着往下读 —— 用户不用管，耳朵里又是连续的朗读。
     */
    fun resumeAfterProcessRestart() {
        val snap = session.loadBook() ?: return
        if (!snap.wasPlaying) return
        if (snap.bookId.isBlank()) return
        PlaybackEventLog.log("服务", "进程被回收后服务被重建，按上次的位置自动接着播")
        pendingAutoResume = true
        // 书可能已经解析好了（同一进程里服务被重建的情况），那就直接播
        if (chapters.isNotEmpty() && book?.id == snap.bookId) {
            pendingAutoResume = false
            play()
        }
    }

    /** 把当前听书状态写进存储（下次打开应用时用它还原） */
    private fun persistSession() {
        val st = _state.value
        if (st.bookId.isBlank()) return
        session.saveBook(
            BookSessionSnapshot(
                bookId = st.bookId,
                bookTitle = st.bookTitle,
                author = st.author,
                chapterIndex = st.chapterIndex,
                chapterTitle = st.chapterTitle,
                charDone = st.charDone,
                charTotal = st.charTotal,
                utteranceCount = st.utteranceCount,
                chapterCount = st.chapterCount,
                wasPlaying = st.playing
            )
        )
    }

    /**
     * 把解析出来的章节字数偏移补写回书架。
     *
     * 导入的时候就会算好这份数据，但**升级前就已经在书架上的老书**没有它，
     * 只能按章节数粗估已读百分比。第一次打开时用解析结果补上，
     * 之后书架上的「已读 N%」才是准的。
     */
    private fun ensureChapterOffsets(target: Book, parsed: ParsedBook) {
        try {
            if (parsed.chapters.isEmpty()) return
            if (target.chapterCharOffsets.size == parsed.chapters.size) return
            val offsets = ArrayList<Int>(parsed.chapters.size)
            var acc = 0
            for (ch in parsed.chapters) {
                offsets.add(acc)
                acc += ch.charCount
            }
            library.updateChapterOffsets(target.id, offsets)
        } catch (e: Throwable) {
            // 补不上也不影响阅读
        }
    }

    // ---------------------------------------------------------------- 对外 API

    fun library(): LibraryStore = library

    fun settings(): SettingsStore = settings

    fun tts(): TtsEngine = tts

    fun cache(): WavCache = cache

    /** 当前打开这本书的章节标题列表 */
    fun chapterTitles(): List<String> = chapters.map { it.title }

    /**
     * 关掉当前这本书（比如书被从书架删了）。
     *
     * 不关的话，底部播放条会一直显示着一本已经删掉的书，
     * 恢复会话时也会去读一个不存在的文件。
     */
    fun closeBook() {
        stopSpeaking()
        stopWatchdog()
        book = null
        chapters = emptyList()
        paragraphs = emptyList()
        utterances = emptyList()
        utteranceIndex = 0
        charDone = 0
        charTotal = 0
        // 作废还在后台算的章节结果：否则它算完会把已经关掉的书又填回来
        chapterLoadToken++
        chapterReady = true
        session.clearBook()
        _state.value = _state.value.copy(
            bookId = "",
            bookTitle = "",
            author = "",
            chapterIndex = 0,
            chapterTitle = "",
            chapterCount = 0,
            utteranceIndex = 0,
            utteranceCount = 0,
            playing = false,
            preparing = false,
            loading = false,
            charDone = 0,
            charTotal = 0,
            currentParagraph = -1,
            error = ""
        )
    }

    /**
     * 打开一本书。
     *
     * @param chapterIndex 打开第几章，默认接着上次读到的那一章
     * @param startChar 本章已读字数，用来定位到章内的断点（默认接着上次读到的位置）
     */
    fun openBook(
        target: Book,
        chapterIndex: Int = target.lastReadChapter,
        startChar: Int = target.lastReadChar
    ) {
        if (_state.value.bookId == target.id && chapters.isNotEmpty()) {
            if (chapterIndex != _state.value.chapterIndex) selectChapter(chapterIndex)
            return
        }
        book = target
        _state.value = _state.value.copy(
            bookId = target.id,
            bookTitle = target.title,
            author = target.author,
            chapterCount = target.chapterCount,
            loading = true,
            error = "",
            speed = settings.speed,
            pitch = settings.pitch,
            volume = settings.volume,
            useSsml = settings.useSsml,
            usePhoneme = settings.usePhoneme,
            stripSentenceEnd = settings.stripSentenceEnd,
            sleepTimerMinutes = settings.sleepTimerMinutes
        )
        worker.execute {
            val parsed = parsedCache[target.id] ?: runCatching {
                ParserRegistry.parse(library.readBytes(target), target.fileName)
            }.getOrNull()
            main.post {
                if (parsed == null) {
                    _state.value = _state.value.copy(loading = false, error = "解析失败，无法打开这本书")
                    return@post
                }
                // 解析期间用户已经切到别的书了，就别把章节覆盖回去
                if (book?.id != target.id) {
                    _state.value = _state.value.copy(loading = false)
                    return@post
                }
                parsedCache[target.id] = parsed
                chapters = parsed.chapters
                ensureChapterOffsets(target, parsed)
                loadChapter(chapterIndex, startChar)
                _state.value = _state.value.copy(loading = false, chapterCount = parsed.chapters.size)
                // 书刚打开就先存一份会话，下次打开应用能直接还原
                persistSession()
                // 「用户在解析完成前就点了播放」这件事由 applyChapter 兑现 ——
                // 章节正文是在后台线程算的，现在还没算完，播了也是错的。
            }
        }
    }

    /** 用户在书还没解析完时就点了播放，解析完成后自动开播 */
    private var autoPlayAfterLoad = false

    /**
     * 全书读完后再按播放：从第 1 章重新开始。
     *
     * 顺带把书架上的「已读完」标记清掉 —— 不然进度条还是满的，
     * 看起来像没生效。
     */
    private fun restartFromFirstChapter() {
        clearResumePosition()
        utteranceIndex = 0
        charDone = 0
        book?.let { b ->
            // 书架上的「已读完」标记要一起清掉 —— 不然进度条还是满的，看着像没生效
            runCatching { library.clearFinished(b.id) }
        }
        _state.value = _state.value.copy(playing = true, preparing = false, error = "")
        if (chapters.isEmpty()) return
        // 走正常切章流程：后台算正文 → applyChapter → 自动接着播
        selectChapter(0)
    }

    fun selectChapter(index: Int) {
        if (index < 0 || index >= chapters.size) return
        clearResumePosition()
        stopSpeaking()
        // 章节正文在后台线程算，算完 applyChapter 会自己接着播
        loadChapter(index)
    }

    fun play() {
        if (_state.value.bookId.isEmpty()) return
        if (chapters.isEmpty()) {
            // 刚打开应用时书还在后台解析中：先把书打开，解析完自动接着播
            val b = book
            if (b != null) {
                autoPlayAfterLoad = true
                openBook(b)
            } else {
                _state.value = _state.value.copy(error = "这本书还没有解析出内容")
            }
            return
        }
        // 这本书已经读完了还按播放：按「想再听一遍」处理，从第 1 章重新开始。
        // 以前这里是直接往状态机里推，结果既没有内容可播，行为还不可预期
        // （用户看到的就是「点播放闪退」）。
        val restart: Boolean = chapterReady &&
            PlaybackEnd.atBookEnd(
                _state.value.chapterIndex,
                chapters.size,
                utteranceIndex,
                utterances.size
            )
        if (restart) {
            PlaybackEventLog.log("播放", "这本书已经读完，从第 1 章重新开始朗读")
        }
        preparePlaybackSession()
        if (restart) {
            // 章节正文要重新在后台算，算完 applyChapter 会接着播
            restartFromFirstChapter()
            return
        }
        PlaybackEventLog.log(
            "播放",
            "开始播放《${_state.value.bookTitle}》第 ${_state.value.chapterIndex + 1} 章"
        )
        // 记下「正在播」：万一进程被系统回收，服务重建后要靠它接着播
        persistSession()
        pump()
    }

    /**
     * 起播前的公共准备：音频焦点、唤醒锁、前台服务、看门狗。
     *
     * 单独拆出来是因为「读完重读」那条路也要走同一套准备 ——
     * 少了音频焦点的话，声音会在别的应用出声时被系统悄悄掐掉，
     * 而状态机还以为自己在播。
     */
    private fun preparePlaybackSession() {
        // 避免和音乐同时出声
        com.offlinelisten.booktts.core.music.MusicController.peek()?.pause()
        _state.value = _state.value.copy(playing = true, error = "", systemPaused = false)
        systemPauseReleaseRunnable?.let { main.removeCallbacks(it) }
        systemPauseReleaseRunnable = null
        // 先拿到音频焦点再出声：没有焦点，别人一来电、一播导航，
        // 系统就会把声音悄悄掐掉，而我们的状态机还以为自己在播。
        requestAudioFocus()
        // 息屏后 CPU 会休眠，合成线程和看门狗会跟着停摆 —— 持个唤醒锁防住这个。
        acquireWakeLock()
        startService()
        // 每次开播都重新拉起前台服务（哪怕它已经在跑），
        // 同时把看门狗点上 —— 息屏、切后台被系统回收后能有条路自己爬回来。
        startWatchdog()
    }

    fun pause() {
        // 先记下播到哪儿，续播时从这儿接着来（不然整段要从头重读）
        captureResumePosition()
        _state.value = _state.value.copy(playing = false)
        stopWatchdog()
        stopSpeaking()
        resumeOnFocusGain = false
        focusSuspended = false
        // 取消「重新申请焦点」的定时任务：
        // 用户都主动暂停了，再去抢焦点就是没完没了。
        cancelFocusReacquire()
        focusLostAt = 0L
        focusReacquireAttempts = 0
        releaseWakeLock()
        abandonAudioFocus()
        PlaybackEventLog.log("播放", "暂停")
        persistSession()
    }

    fun toggle() {
        if (_state.value.playing) pause() else play()
    }

    /**
     * 被**系统**暂停（车机倒车、系统媒体面板、耳机按键）。
     *
     * 和用户主动暂停的区别：**前台服务与媒体会话先留着**。
     *
     * 车机倒车时会给所有播放器发暂停指令，退出倒车档之后再发一次播放指令。
     * 以前这里直接走普通暂停 —— 服务一停，MediaSession 就被释放了，
     * 车机那边就再也找不到听享这个媒体应用，
     * 「恢复上次播放」的时候自然就选中了别的播放器
     * （用户看到的现象：退出倒车档，音频自动切到别的音乐播放器）。
     *
     * 所以这里只把声音停掉，服务和会话继续留着，等系统把播放指令发回来。
     * 留太久也没意义 —— 超过 [SYSTEM_PAUSE_KEEP_ALIVE_MS] 就正常收摊。
     */
    fun pauseForSystem() {
        if (!_state.value.playing) return
        _state.value = _state.value.copy(systemPaused = true)
        PlaybackEventLog.log("播放", "被系统暂停（车机 / 媒体面板），保留播放服务与会话")
        pause()
        scheduleSystemPauseRelease()
    }

    private fun scheduleSystemPauseRelease() {
        systemPauseReleaseRunnable?.let { main.removeCallbacks(it) }
        val r = Runnable {
            systemPauseReleaseRunnable = null
            if (_state.value.systemPaused) {
                _state.value = _state.value.copy(systemPaused = false)
                PlaybackEventLog.log("播放", "系统暂停保留超时，正常收起播放服务")
            }
        }
        systemPauseReleaseRunnable = r
        main.postDelayed(r, SYSTEM_PAUSE_KEEP_ALIVE_MS)
    }

    private var systemPauseReleaseRunnable: Runnable? = null

    fun nextChapter() {
        val next = _state.value.chapterIndex + 1
        if (next >= chapters.size) {
            pause()
            return
        }
        selectChapter(next)
    }

    fun prevChapter() {
        val prev = _state.value.chapterIndex - 1
        if (prev < 0) return
        selectChapter(prev)
    }

    /**
     * 阅读模式：跳到指定段落并（可选）从那里开始朗读。
     * 段落与朗读单元是一一对应的，所以定位是精确的。
     */
    fun seekToParagraph(paragraphIndex: Int, andPlay: Boolean) {
        if (paragraphIndex < 0) return
        val target = utterances.indexOfFirst { it.paragraphIndex == paragraphIndex }
        if (target < 0) return
        clearResumePosition()
        stopSpeaking()
        utteranceIndex = target
        charDone = utterances.take(target).sumOf { it.text.length }
        _state.value = _state.value.copy(
            utteranceIndex = target,
            charDone = charDone,
            currentParagraph = paragraphIndex
        )
        persistSession()
        if (andPlay) {
            _state.value = _state.value.copy(playing = true, error = "")
            requestAudioFocus()
            acquireWakeLock()
            startService()
            startWatchdog()
            pump()
        }
    }

    /**
     * 引擎音色的可比较描述（已应用用户标注过的性别）。
     *
     * 用户标注优先于按名字猜测 —— 很多引擎的音色名根本看不出性别。
     */
    private fun voiceInfos(): List<VoiceInfo> {
        val declared = LinkedHashMap<String, VoiceGender>()
        for ((name, key) in settings.allVoiceGenders()) {
            val g = VoiceGender.fromKey(key) ?: continue
            declared[name] = g
        }
        val system = VoiceMatcher.withDeclaredGenders(
            tts.availableVoices.map { VoiceMatcher.describe(it) },
            declared
        )
        return system + neuralVoiceInfos()
    }

    /**
     * 内置神经语音的音色描述。
     *
     * 只列**精选**的一批（12 个男声 + 12 个女声）：模型里一共 174 个说话人，
     * 全列出来会把设置页的音色列表淹没，挑选用到的也是这一批。
     *
     * 音质标成 [VoiceQuality.NORMAL]：内置模型是 8kHz，电话音质，
     * 不该在排序里压过手机自带的引擎音色 —— 只有在系统引擎**没有**对应性别时
     * 才会被挑中（比如用户要的男声）。
     */
    private fun neuralVoiceInfos(): List<VoiceInfo> {
        if (!tts.neuralAvailable) return emptyList()
        return tts.neuralVoiceNames().map { name ->
            val sid = NeuralSpeakers.sidOf(name) ?: 0
            VoiceInfo(
                name = name,
                language = "zh",
                quality = VoiceQuality.NORMAL,
                requiresNetwork = false,
                gender = NeuralSpeakers.gender(sid)
            )
        }
    }

    /**
     * 在后台准备内置神经语音。
     *
     * 模型有几十兆，解压和初始化都要几秒，所以后台做，做完再回来重挑音色 ——
     * 系统引擎里没有男声时，这一步之后「男播音员」就能挑到真正的男声了。
     */
    private fun prepareNeural() {
        tts.prepareNeural { ok ->
            if (!ok) return@prepareNeural
            val preset = VoicePresets.byId(settings.presetId)
            val (hint, pitch) = applyPresetVoice(preset)
            if (hint.isNotBlank()) {
                _state.value = _state.value.copy(voiceHint = hint)
            }
            _state.value = _state.value.copy(
                voiceName = tts.actualVoiceName.ifBlank { tts.voiceId },
                pitch = pitch
            )
        }
    }

    /**
     * 根据当前播音风格确定用哪个引擎音色，并算出最终音调。
     *
     * 规则：
     *  - 用户手动固定的音色优先（不会被预设擅自换掉）；
     *  - 否则在引擎音色里按性别挑，挑不到就退回中性音色；
     *  - 性别实在对不上（引擎只有异性音色）时，把音调进一步压低/抬高去模拟。
     *
     * @return 提示文案 与 最终音调倍率
     */
    private fun applyPresetVoice(preset: VoicePreset): Pair<String, Float> {
        val declared = VoiceGender.fromKey(settings.voiceGender)
        val infos = voiceInfos()
        val current = infos.firstOrNull { it.name == settings.voiceId }

        val pick = if (settings.voicePinned && current != null) {
            // 用户亲自挑过音色：尊重用户选择
            val g = declared ?: current.gender
            if (preset.gender == VoiceGender.NEUTRAL || g == preset.gender) {
                VoiceMatcher.VoicePick(current, g == preset.gender, g)
            } else {
                // **性别冲突**：手动固定的是女声，却选了「男播音员」。
                //
                // 早期版本在这里无条件保留手动音色，结果就是
                // 「切到男播音员，声音还是女的」—— 用户看到的是风格变了，
                // 声音一点没变。这条路必须让风格重新挑音色。
                VoiceMatcher.pickVoice(infos, preset, null, declared)
            }
        } else {
            VoiceMatcher.pickVoice(infos, preset, current, declared)
        }

        pick.voice?.let { v ->
            if (v.name != tts.voiceId) {
                // 切换失败要如实反映，不能让界面显示成「换了」而引擎还在用旧的
                if (!tts.selectVoice(v.name)) {
                    _state.value = _state.value.copy(
                        error = tts.voiceSwitchError.ifBlank { "切换音色失败" }
                    )
                    return VoiceMatcher.hintFor(preset, pick) to preset.pitch
                }
            }
            if (v.name != settings.voiceId) {
                settings.voiceId = v.name
                if (!settings.voicePinned) settings.voiceGender = "auto"
            }
        }

        val pitch = VoiceMatcher.compensatePitch(preset.pitch, preset.gender, pick.actualGender)
        _state.value = _state.value.copy(
            voiceName = tts.actualVoiceName.ifBlank { tts.voiceId }
        )
        // 挑到内置神经音色时说明一下：用户能知道声音为什么变了、还是不是离线
        val hint = if (pick.voice != null && NeuralSpeakers.isNeuralVoice(pick.voice.name)) {
            "已改用内置神经语音「${pick.voice.name}」，完全离线运行。"
        } else {
            VoiceMatcher.hintFor(preset, pick)
        }
        return hint to pitch
    }

    /** 切换播音风格预设：音调 / 语速 / 音量 + 自动挑选匹配的引擎音色 */
    fun setPreset(presetId: String) {
        val preset = VoicePresets.byId(presetId)
        settings.presetId = preset.id
        settings.speed = preset.rate
        settings.volume = preset.volume
        val voiceBefore = tts.voiceId
        val (hint, pitch) = applyPresetVoice(preset)
        settings.pitch = pitch
        _state.value = _state.value.copy(
            presetId = preset.id,
            speed = preset.rate,
            pitch = pitch,
            volume = preset.volume,
            voiceHint = hint
        )
        try {
            mediaPlayer?.setVolume(preset.volume, preset.volume)
        } catch (e: Throwable) {
            // 忽略
        }
        if (tts.voiceId != voiceBefore) {
            // 音色换了：当前这一段还是用旧音色合成的，得重合成一遍，
            // 不然用户点了「男播音员」还要等下一段才听出是男声。
            restartCurrentForNewParams()
            return
        }
        // 新风格会同时带来新的语速与音调 —— 立刻套到正在播的这一段上，
        // 不然用户点了「男播音员」还要等下一段才听出变化。
        applyPlaybackParamsLive(pitchChanged = true, speedChanged = true)
    }

    /**
     * 切换语音引擎。
     *
     * 手机里装了讯飞语记 / 讯飞有声这类第三方引擎时，换过去就能用上它们的音色
     * —— 京东读书离线朗读走的就是同一条路。
     *
     * 引擎重建是异步的，结果通过 [onDone] 回调返回（主线程）。
     */
    fun switchEngine(packageName: String, onDone: (Boolean) -> Unit) {
        // 内置神经语音不是系统引擎，走自己的路
        if (packageName == NEURAL_ENGINE) {
            switchToNeuralEngine(onDone)
            return
        }
        // 换引擎要重新合成缓存里的音频，先把当前的停下来
        val wasPlaying = _state.value.playing
        stopSpeaking()
        val target = if (packageName.isEmpty()) {
            availableEngines().firstOrNull { it.isDefault }?.packageName ?: ""
        } else {
            packageName
        }
        if (target.isEmpty()) {
            onDone(false)
            return
        }
        tts.switchEngine(target) engineSwitch@{ ok ->
            if (!ok) {
                _state.value = _state.value.copy(
                    error = "切换语音引擎失败。若是第三方引擎，请到系统「文字转语音输出」里允许本应用使用它"
                )
                onDone(false)
                return@engineSwitch
            }
            settings.enginePackage = packageName
            // 换引擎等于换了一整套音色，之前固定的音色在新引擎里多半不存在，回到自动挑选
            settings.voicePinned = false
            settings.voiceId = ""
            settings.voiceGender = "auto"
            val preset = VoicePresets.byId(settings.presetId)
            val (hint, pitch) = applyPresetVoice(preset)
            settings.pitch = pitch
            _state.value = _state.value.copy(
                ttsMessage = tts.engineLabel,
                voiceHint = hint,
                pitch = pitch,
                error = ""
            )
            if (wasPlaying) pump()
            onDone(true)
        }
    }

    /** 系统里可用的语音引擎列表 */
    fun availableEngines(): List<TtsEngineInfo> = tts.availableEngines

    /**
     * 切到内置神经语音。
     *
     * 按当前播音风格挑一个对应性别的说话人：
     * 选「男播音员」就给真正的男声，选「女播音员」就给女声。
     */
    private fun switchToNeuralEngine(onDone: (Boolean) -> Unit) {
        val wasPlaying = _state.value.playing
        stopSpeaking()
        tts.prepareNeural { ok ->
            main.post {
                if (!ok) {
                    _state.value = _state.value.copy(error = tts.neuralStatus)
                    onDone(false)
                    return@post
                }
                val preset = VoicePresets.byId(settings.presetId)
                val sid = when (preset.gender) {
                    VoiceGender.MALE -> NeuralSpeakers.pickMale()
                    VoiceGender.FEMALE -> NeuralSpeakers.pickFemale()
                    VoiceGender.NEUTRAL -> NeuralSpeakers.pickFemale()
                }
                val name = NeuralSpeakers.voiceName(sid)
                if (!tts.selectVoice(name)) {
                    _state.value = _state.value.copy(error = tts.voiceSwitchError.ifBlank { "切换失败" })
                    onDone(false)
                    return@post
                }
                settings.enginePackage = NEURAL_ENGINE
                // 不固定音色：之后换播音风格时，性别对不上的话还得能自动换
                settings.voicePinned = false
                settings.voiceId = name
                settings.voiceGender = "auto"
                val (hint, pitch) = applyPresetVoice(preset)
                settings.pitch = pitch
                _state.value = _state.value.copy(
                    ttsMessage = "内置神经语音（离线）",
                    voiceHint = hint,
                    pitch = pitch,
                    error = ""
                )
                if (wasPlaying) pump()
                onDone(true)
            }
        }
    }

    /** 内置神经语音的状态文案 */
    fun neuralStatus(): String = tts.neuralStatus

    /** 内置神经语音是否已经就绪 */
    fun neuralReady(): Boolean = tts.neuralAvailable

    /** 引擎实际生效的音色名（和「我们选中的」可能不一致，界面要如实显示） */
    fun actualVoiceName(): String = tts.actualVoiceName

    /** 引擎提供的全部音色（含非中文），供诊断展示 */
    fun engineDiagnostics(): EngineDiagnostics {
        val all = tts.availableVoices
        val zh = all.filter { it.locale.language == "zh" || it.locale.language == "cmn" }
        val local = zh.filter { !it.isNetworkConnectionRequired }
        val infos = voiceInfos().filter { it.isChinese }
        return EngineDiagnostics(
            enginePackage = tts.engineLabel,
            engineName = tts.availableEngines.firstOrNull { it.packageName == tts.engineLabel }?.label
                ?: tts.engineLabel,
            totalVoices = all.size,
            chineseVoices = zh.size,
            localChineseVoices = local.size,
            actualVoice = tts.actualVoiceName,
            selectedVoice = tts.voiceId,
            lastRate = tts.lastAppliedRate,
            rateAccepted = tts.rateSettingSucceeded,
            playbackSpeed = playbackSpeedSupported,
            playbackPitch = playbackPitchSupported,
            lastPitch = _state.value.pitch,
            maleVoices = infos.count { it.gender == VoiceGender.MALE },
            femaleVoices = infos.count { it.gender == VoiceGender.FEMALE },
            unknownVoices = infos.count { it.gender == VoiceGender.NEUTRAL },
            neuralStatus = tts.neuralStatus,
            neuralMaleVoices = NeuralSpeakers.MALE_IDS.size
        )
    }

    /**
     * 引擎诊断报告（纯文本，方便复制发给开发者）。
     *
     * 「还是没有男声」这类问题，光看界面上的几个数字是判断不出来的 ——
     * 必须知道引擎**到底提供了哪些音色、名字叫什么、要不要联网**。
     * 这份报告一键复制，用户贴回来就能精确定位，不用来回猜。
     */
    fun engineReport(): String {
        val diag = engineDiagnostics()
        val sb = StringBuilder()
        sb.appendLine("===== 听享 引擎诊断报告 =====")
        sb.appendLine("引擎包名：${diag.enginePackage.ifBlank { "未知" }}")
        sb.appendLine("引擎名称：${diag.engineName.ifBlank { "未知" }}")
        sb.appendLine(
            "音色总数：${diag.totalVoices}（中文 ${diag.chineseVoices}，本地中文 ${diag.localChineseVoices}）"
        )
        sb.appendLine(
            "中文音色性别分布：男 ${diag.maleVoices} / 女 ${diag.femaleVoices} / 未识别 ${diag.unknownVoices}"
        )
        sb.appendLine("引擎实际在用：${diag.actualVoice.ifBlank { "未知" }}")
        sb.appendLine("应用记录：${diag.selectedVoice.ifBlank { "（自动挑选）" }}")
        sb.appendLine("内置神经语音：${diag.neuralStatus.ifBlank { "未加载" }}（男声 ${diag.neuralMaleVoices} 个）")
        sb.appendLine("当前风格：${VoicePresets.byId(settings.presetId).name}")
        sb.appendLine("当前音调：${_state.value.pitch}")
        sb.appendLine("变速方式：${if (diag.playbackSpeed) "播放层" else "引擎"}")
        sb.appendLine("变调方式：${if (diag.playbackPitch) "播放层" else "引擎"}")
        sb.appendLine("已开启 SSML：${settings.useSsml}")
        sb.appendLine("已开启多音字纠偏：${settings.usePhoneme}")
        sb.appendLine("已开启句尾优化：${settings.stripSentenceEnd}")
        sb.appendLine("引擎 SSML 支持（<speak>）：${tts.ssmlSupport.label()}")
        sb.appendLine("引擎音素支持（<phoneme>）：${tts.phonemeSupport.label()}")
        sb.appendLine("引擎附加标签（<voice gender>/<break>）：${tts.ssmlExtrasSupport.label()}")
        if (settings.useSsml && !tts.ssmlSupport.usable) {
            sb.appendLine("→ 引擎不认 SSML 标签，实际已按纯文本朗读（开着会被念出「speak 小于」）")
        }
        if (settings.usePhoneme && !tts.phonemeSupport.usable) {
            sb.appendLine("→ 引擎不认 <phoneme> 标签，多音字纠偏实际未生效（读音由引擎自己决定）")
        }
        sb.appendLine()
        sb.appendLine("----- 中文音色清单 -----")
        val infos = voiceInfos().filter { it.isChinese }
        if (infos.isEmpty()) {
            sb.appendLine("（这个引擎没有提供中文音色）")
        } else {
            for (v in infos) {
                val mark = settings.voiceGenderFor(v.name) ?: "auto"
                sb.appendLine(
                    "${v.name} | 语言=${v.language} | 音质=${VoiceQuality.label(v.quality)}" +
                        " | 需联网=${v.requiresNetwork} | 判定性别=${VoiceGender.label(v.gender)}" +
                        " | 手动标注=$mark"
                )
            }
        }
        sb.appendLine()
        sb.appendLine("----- 其它语言音色 -----")
        val others = voiceInfos().filter { !it.isChinese }
        if (others.isEmpty()) {
            sb.appendLine("（无）")
        } else {
            for (v in others) {
                sb.appendLine("${v.name} | 语言=${v.language} | 需联网=${v.requiresNetwork}")
            }
        }
        return sb.toString()
    }

    /** 引擎音色列表（含用户标注的性别），供设置页逐条展示 */
    fun voiceList(): List<VoiceInfo> = voiceInfos()

    /** 某个音色的性别标注：auto / male / female */
    fun voiceGenderMark(name: String): String = settings.voiceGenderFor(name) ?: "auto"

    /**
     * 试听当前选中的音色。
     *
     * 音色好不好听很难从名字里看出来，让用户先听一句再决定。
     * 试听会打断正在进行的朗读 —— 这是有意为之。
     */
    fun previewVoice() {
        if (_state.value.playing) {
            pause()
        }
        tts.preview(PREVIEW_TEXT)
    }

    /** 打开系统「文字转语音输出」设置页 */
    fun openTtsSettings(): Boolean = TtsEngines.openTtsSettings(appContext)

    /**
     * 用户手动切换音色。
     * 空名字表示回到「自动选择（按播音风格挑选）」。
     * 不会改动用户用滑块调过的语速与音量。
     */
    fun setManualVoice(name: String) {
        if (name.isEmpty()) {
            settings.voicePinned = false
            settings.voiceId = ""
            settings.voiceGender = "auto"
        } else {
            val ok = tts.selectVoice(name)
            if (!ok) {
                // 引擎没接受这个音色 —— 必须如实告诉用户，
                // 否则界面显示换了、声音却没变，用户只会以为应用有 bug
                _state.value = _state.value.copy(
                    error = tts.voiceSwitchError.ifBlank { "引擎不支持切换到「$name」" }
                )
                return
            }
            settings.voiceId = name
            settings.voicePinned = true
            // 性别标注按音色名分别保存，换音色**不会**把之前的标注弄丢
        }
        val preset = VoicePresets.byId(settings.presetId)
        val (hint, pitch) = applyPresetVoice(preset)
        settings.pitch = pitch
        _state.value = _state.value.copy(pitch = pitch, voiceHint = hint, error = "")
    }

    /**
     * 给**指定音色**标注性别（auto / male / female）。
     *
     * 引擎的音色名常常只有「语音1」这种，完全看不出是男是女。
     * 标一次就长期有效，播音风格也能据此挑到真正的男声/女声。
     */
    fun setVoiceGenderFor(name: String, key: String) {
        settings.setVoiceGenderFor(name, key)
        // 标注可能改变了自动挑选的结果，立刻重算一次
        val preset = VoicePresets.byId(settings.presetId)
        val (hint, pitch) = applyPresetVoice(preset)
        settings.pitch = pitch
        _state.value = _state.value.copy(pitch = pitch, voiceHint = hint)
    }

    /**
     * 试听某个音色。
     *
     * 试听时临时切到该音色，播完自动还原 —— 不会改动用户的选择。
     * 这是判断「引擎到底给不给换音色」最直接的办法。
     */
    fun previewVoice(name: String) {
        if (_state.value.playing) {
            pause()
        }
        tts.previewWithVoice(name, PREVIEW_TEXT)
    }

    /**
     * 用户为当前音色标注性别：auto / male / female。
     * 引擎的音色名看不出性别时，用这个告诉应用，播音风格才能挑对音色。
     */
    fun setVoiceGender(key: String) {
        settings.voiceGender = key
        val preset = VoicePresets.byId(settings.presetId)
        val (hint, pitch) = applyPresetVoice(preset)
        settings.pitch = pitch
        _state.value = _state.value.copy(pitch = pitch, voiceHint = hint)
    }

    /** 当前预设 */
    fun currentPreset(): VoicePreset = VoicePresets.byId(_state.value.presetId)

    fun setSpeed(value: Float) {
        if (kotlin.math.abs(_state.value.speed - value) < 0.001f) return
        settings.speed = value
        _state.value = _state.value.copy(speed = settings.speed)
        applyPlaybackParamsLive(speedChanged = true)
    }

    fun setPitch(value: Float) {
        if (kotlin.math.abs(_state.value.pitch - value) < 0.001f) return
        settings.pitch = value
        _state.value = _state.value.copy(pitch = settings.pitch)
        // 播放层变调：立刻生效，不用重新合成；
        // 引擎变调：得让引擎按新音调重合成当前段。
        applyPlaybackParamsLive(pitchChanged = true)
    }

    /**
     * 切换「播放层变调」。
     *
     * 播放层变调（`MediaPlayer.setPlaybackParams` 的 pitch）与引擎无关，一定生效；
     * 引擎变调（`TextToSpeech.setPitch`）是引擎全局设置，很多 ROM 引擎不认。
     * 正常情况下不需要动这个开关 —— 万一某台机器播放层也不支持变调，
     * 可以在设置里关掉它，退回引擎变调。
     */
    fun setPlaybackPitch(enabled: Boolean) {
        settings.playbackPitch = enabled
        playbackPitchSupported = enabled
        if (enabled) {
            // 立刻把新音调套到正在播的这一段上
            applyPlaybackParamsLive(pitchChanged = true)
        } else {
            // 退回引擎变调：当前段是按音调 1.0 合成的，得按引擎音调重新合成
            restartCurrentForNewParams()
        }
    }

    /**
     * 语速/音调立刻作用到**正在播放**的音频上。
     *
     * 关键点：这两项都不该由 TTS 引擎的全局设置（`setSpeechRate` / `setPitch`）决定。
     * 那个设置各家 ROM 实现差异很大，有相当一部分引擎压根不认它
     * （表现出来就是「点了变速，声音一点没变」「选了男播音员还是女声」）。
     *
     * 平台自己的播放期变速/变调（`MediaPlayer.setPlaybackParams`）是**音频框架层**的能力，
     * 与 TTS 引擎无关，而且带音高保持 —— 用它才能保证一定生效。
     *
     * 代价是合成时要按 1.0 倍率、1.0 音调生成（都交给播放层），
     * 好处是**缓存与语速、音调都无关**，改任何一个都不用重新合成，立刻就能听到。
     */
    private fun applyPlaybackParamsLive(
        pitchChanged: Boolean = false,
        speedChanged: Boolean = false
    ) {
        val mp = mediaPlayer
        if (mp == null) {
            restartCurrentForNewParams()
            return
        }
        // 由引擎承载的参数一旦变了，就必须重新合成当前段
        val engineCarries = (pitchChanged && !playbackPitchSupported) ||
            (speedChanged && !playbackSpeedSupported)
        // 暂停状态下设置播放参数会把播放器拉起来播，这里先跳过，
        // 等下一次起播时（onPrepared）自然会套用上。
        val playing = try {
            mp.isPlaying
        } catch (e: Throwable) {
            false
        }
        if (!playing) {
            if (engineCarries) restartCurrentForNewParams()
            return
        }
        val speedBefore = playbackSpeedSupported
        val pitchBefore = playbackPitchSupported
        // 用户主动改了参数 → 允许重新探一次播放层的能力
        // （之前探出来的结论可能只对旧倍率有效）。
        if (speedChanged) speedProbed = false
        if (pitchChanged) pitchProbed = false
        applyPlaybackParams(mp, currentUtterance())
        if ((speedBefore && !playbackSpeedSupported) || (pitchBefore && !playbackPitchSupported)) {
            // 播放层不支持：退回引擎参数，得重新合成当前段
            restartCurrentForNewParams()
            return
        }
        if (engineCarries) restartCurrentForNewParams()
    }

    /**
     * 语速/音调改了之后，让**当前这一段**立刻按新参数重合成并重播。
     *
     * 不这么做的话：正在播的这一段是按旧参数合成的，声音不会变，
     * 要等到下一段才听出差别 —— 绝大多数用户会直接判定为「调速无效」。
     *
     * 做了防抖，连续快速点档位时只重播一次。
     */
    private fun restartCurrentForNewParams() {
        if (!_state.value.playing) return
        if (utteranceIndex < 0 || utteranceIndex >= utterances.size) return
        restartRunnable?.let { main.removeCallbacks(it) }
        val r = Runnable {
            restartRunnable = null
            // 停掉当前播放与排队中的合成：它们都是旧参数的成品
            stopSpeaking()
            speaking = false
            _state.value = _state.value.copy(preparing = true)
            main.post { pump() }
        }
        restartRunnable = r
        main.postDelayed(r, 280L)
    }

    private var restartRunnable: Runnable? = null

    fun setVolume(value: Float) {
        settings.volume = value
        try {
            mediaPlayer?.setVolume(value, value)
        } catch (e: Throwable) {
            // 忽略
        }
        _state.value = _state.value.copy(volume = settings.volume)
    }

    /** 删掉旧版本留下的缓存目录（电平处理升级后，旧音频整体作废） */
    private fun cleanOldCacheDirs() {
        try {
            val current = "wav-v${WavCache.LEVEL_VERSION}"
            appContext.cacheDir.listFiles()?.forEach { f ->
                if (!f.isDirectory) return@forEach
                val name = f.name
                // "wav" 是更早版本的目录名，"wav-vN" 是带版本号的
                val isOld = name == "wav" || (name.startsWith("wav-v") && name != current)
                if (isOld) f.deleteRecursively()
            }
        } catch (e: Throwable) {
            // 删不掉就算了，最多占点空间
        }
    }

    /**
     * 开关「音量增强」（合成音频的电平归一化）。
     *
     * 打开时每一段新合成的音频都会被拉到人声播报的常规响度，
     * 和别的音乐播放器在同一系统音量下对得上。
     *
     * 档位会进缓存键，所以改了档位之后**新合成的段落**才带新电平；
     * 已经缓存好的旧音频不会重新处理（缓存键变了会自动重新合成）。
     */
    fun setBoostMode(mode: Int) {
        settings.boostMode = mode
        tts.boostMode = boostMode()
    }

    /** 设置里的电平档位 -> 引擎用的档位 */
    private fun boostMode(): WavLevel.Mode = when (settings.boostMode) {
        0 -> WavLevel.Mode.OFF
        2 -> WavLevel.Mode.STRONG
        else -> WavLevel.Mode.NORMAL
    }

    /**
     * 缓存键里的电平标记。
     *
     * 电平档位一变，合成出来的文件就不一样，缓存必须分开 ——
     * 否则改了设置还在播老电平的老音频，用户只会觉得「设置没用」。
     */
    private fun levelTag(): String {
        val mode = boostMode()
        return "L${WavCache.LEVEL_VERSION}-${mode.id}"
    }

    fun setUseSsml(value: Boolean) {
        if (value) {
            // 打开之前先探一下这个引擎到底认不认 SSML。
            // 不认的话应用会自己关掉（标签会被念成「speak 小于」）。
            tts.wantSsmlExtras = true
            tts.probeSsmlSupport(true)
        } else {
            tts.wantSsmlExtras = false
        }
        settings.useSsml = value
        _state.value = _state.value.copy(useSsml = value)
    }

    fun setUsePhoneme(value: Boolean) {
        if (value) {
            // 多音字纠偏靠 <phoneme> 标签，引擎认不认得先探一次。
            // 探测是异步的，结果出来后会刷新界面。
            tts.probeSsmlSupport()
        }
        settings.usePhoneme = value
        _state.value = _state.value.copy(usePhoneme = value)
    }

    /**
     * 开关「句尾优化」：去掉送给引擎的文本末尾的句末标点。
     *
     * 引擎读到句末标点会给最后一个字套上句末语调，汉字的声调轮廓被改动，
     * 听着就是「每句话结尾那个字声调很怪」。去掉之后由段落停顿补上换气。
     */
    fun setStripSentenceEnd(value: Boolean) {
        settings.stripSentenceEnd = value
        _state.value = _state.value.copy(stripSentenceEnd = value)
    }

    fun setSleepTimer(minutes: Int) {
        settings.sleepTimerMinutes = minutes
        _state.value = _state.value.copy(sleepTimerMinutes = minutes)
        scheduleSleepTimer(minutes)
    }

    fun clearCache() {
        cache.clear()
    }

    fun cacheSizeBytes(): Long = cache.sizeBytes()

    // ---------------------------------------------------------------- 内部

    /**
     * 载入一章。
     *
     * 文本管线（归一化 + 数字中文化 + 多音字标注 + 断句）要跑一整章，
     * 大章节可能要好几秒 —— **必须放到后台线程**。
     *
     * 以前这段是在主线程上做的，遇到「没有章节标记」的书（一整本就是一章），
     * 界面会被卡住好几秒到几十秒，表现出来就是**按暂停没反应、切书切不过去**。
     *
     * @param index 第几章
     * @param startChar 本章已读字数（> 0 时从章内断点接着读，0 表示从头读）
     */
    private fun loadChapter(index: Int, startChar: Int = 0) {
        val ch = chapters.getOrNull(index)
        if (ch == null) {
            // 断点指向的章不存在了（书重新导入过、章节数变了、断点数据过期…）。
            // 以前这里是直接 return：这一章永远算不出来，整本书就卡在「正在合成语音…」。
            if (chapters.isEmpty()) return
            val fallback = chapters.size - 1
            PlaybackEventLog.log("章节", "第 ${index + 1} 章不存在，改读第 ${fallback + 1} 章")
            loadChapter(fallback, 0)
            return
        }
        // 换章了，上一章的合成任务作废。
        //
        // 这里**必须连引擎队列一起清掉**：引擎的合成任务是排队执行的，
        // 旧章的任务还压着的话，新章的第一句得排在它们后面才轮得到 —— 听起来就是「切章之后停半天」。
        dropSynthJobs(stopEngine = true)
        speaking = false
        pendingSpeakId = null
        chapterLoadedAt = System.currentTimeMillis()
        lastProgressAt = chapterLoadedAt
        // 这一章还没算好之前不能起播，否则会拿上一章的内容接着播
        chapterReady = false
        // 让界面显示「正在合成语音…」，别让用户以为卡住了
        _state.value = _state.value.copy(preparing = true)
        val token = ++chapterLoadToken
        val textSettings = settings.textSettings()
        worker.execute {
            try {
                val rawParagraphs: List<String> = splitParagraphs(ch.content)
                val body = mutableListOf<Utterance>()
                for ((p, para) in rawParagraphs.withIndex()) {
                    // 多音字判定要能跨过段落边界：
                    // 中文电子书常常一句一段，「银」在上一段末尾、「行」在下一段开头，
                    // 两个字合起来才是「银行」。只看本段的话段尾那个字永远等不到后文。
                    val before: String = if (p > 0) rawParagraphs[p - 1] else ""
                    val after: String = if (p < rawParagraphs.size - 1) rawParagraphs[p + 1] else ""
                    for (u in TextPipeline.prepare(para, textSettings, before, after)) {
                        body.add(u.copy(paragraphIndex = p))
                    }
                }
                val titleText: String = TextPipeline.prepareText(ch.title, textSettings)
                val list: List<Utterance> = if (titleText.isNotEmpty()) {
                    listOf(Segmenter.makeTitleUtterance(titleText)) + body
                } else {
                    body
                }
                main.post { applyChapter(token, index, ch.title, rawParagraphs, list, startChar) }
            } catch (t: Throwable) {
                // 万一这一章处理不了，也要把状态放回去 ——
                // 否则 chapterReady 永远是 false，整本书都起不来播。
                PlaybackEventLog.log("章节", "第 ${index + 1} 章正文处理失败：${t.message}")
                main.post { applyChapter(token, index, ch.title, emptyList(), emptyList(), 0) }
            }
        }
    }

    /**
     * 把后台算好的章节结果落到状态里（主线程）。
     *
     * @param token 章节加载令牌：期间用户又切章/切书了，这份结果就作废
     */
    private fun applyChapter(
        token: Int,
        index: Int,
        title: String,
        rawParagraphs: List<String>,
        list: List<Utterance>,
        startChar: Int
    ) {
        if (token != chapterLoadToken) return
        clearResumePosition()
        paragraphs = rawParagraphs
        utterances = list
        if (list.isEmpty()) {
            // 这一章没有可朗读的正文（纯图片页、空章节、解析失败…）。
            // 记一笔，免得用户看到「点了没反应」却查不出原因。
            PlaybackEventLog.log("章节", "第 ${index + 1} 章没有可朗读的正文")
        }
        charTotal = list.sumOf { it.text.length }
        // 有断点就接着断点读；没有就从章首开始
        val point = if (startChar > 0) {
            ResumePoint.locate(list, startChar)
        } else {
            ResumePoint.Point(0, 0, -1)
        }
        utteranceIndex = point.utteranceIndex
        charDone = point.charDone
        chapterReady = true
        _state.value = _state.value.copy(
            chapterIndex = index,
            chapterTitle = title,
            utteranceIndex = point.utteranceIndex,
            utteranceCount = list.size,
            charDone = point.charDone,
            charTotal = charTotal,
            currentParagraph = point.paragraphIndex
        )
        persistSession()
        // 章准备好了，接着往下播
        if (autoPlayAfterLoad) {
            autoPlayAfterLoad = false
            play()
        } else if (_state.value.playing) {
            pump()
        }
    }

    /**
     * 当前这一章的正文是不是已经算好了。
     *
     * 文本管线在后台线程跑，在它跑完之前不能起播，
     * 否则会拿上一章的内容接着播 —— 听起来就是「切了章还在读上一页」。
     */
    @Volatile
    private var chapterReady = true

    /** 章节加载令牌：每次载入 +1，用来作废过期的计算结果 */
    private var chapterLoadToken = 0

    /**
     * 暂停时记下的播放位置（毫秒）。
     *
     * 以前暂停之后按播放，播放器会被 `reset()` 掉重新 prepare ——
     * 整段音频从第一个字重播。一段两百多字的正文听起来就是
     * 「明明读到最后一句了，按了播放却又从第一句开始读」。
     *
     * 现在把暂停时的位置记下来，续播时 seek 回去。
     */
    @Volatile
    private var resumePositionMs = 0

    /** 这个位置属于哪一条朗读单元（换了条就不能再 seek 回去） */
    @Volatile
    private var resumeUtteranceIndex = -1

    /** 记下当前播到哪儿 */
    private fun captureResumePosition() {
        // 这一条已经播完了（或者压根没在播）—— 没有位置可记
        if (!speaking) {
            clearResumePosition()
            return
        }
        val mp = mediaPlayer ?: return
        // 不用 MediaPlayer.getState()：那个方法是 API 26 才有的，
        // 而当前编译用的 android.jar 里没有它（精简过），写了编译不过。
        // currentPosition / duration 在状态不对时会自己抛 IllegalStateException，
        // 这里 catch 掉当作「没有位置」。
        val pos = try {
            val total = mp.duration
            val p = mp.currentPosition
            // 只认「确实在这条中间」的位置：开头和结尾都不算，
            // 免得续播时 seek 到文件末尾，把下一句吞掉
            if (total > 0 && p > 0 && p < total) p else 0
        } catch (e: Throwable) {
            0
        }
        resumePositionMs = pos
        resumeUtteranceIndex = utteranceIndex
    }

    /** 清掉暂停位置（换条、换章、跳段之后旧位置就没意义了） */
    private fun clearResumePosition() {
        resumePositionMs = 0
        resumeUtteranceIndex = -1
    }

    /** 章节正文按段落切开（与断句时看到的段落一致），供阅读模式展示 */
    private fun splitParagraphs(content: String): List<String> {
        if (content.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        for (line in content.split("\n")) {
            val raw = line.trim()
            if (raw.isEmpty()) continue
            if (Normalizer.isNoiseLine(raw)) continue
            out.add(raw)
        }
        return out
    }

    /** 当前章节的原文段落 */
    fun chapterParagraphs(): List<String> = paragraphs

    private fun profile(): VoiceProfile {
        val s = _state.value
        val preset = VoicePresets.byId(s.presetId)
        // 引擎不认 SSML 的话，标签会被当普通文字念出来 ——
        // `<speak>` 念成「speak 小于」，`</speak>` 念成「speak 大于」。
        // 所以这里**以引擎的实际能力为准**，而不是以用户的开关为准：
        // 用户开着 SSML 但引擎不支持，就当没开，宁可少个功能也不让引擎念标签。
        //
        // 三个能力是分开探的：
        //   ssmlSupport      → <speak>
        //   phonemeSupport   → <phoneme>（多音字纠偏靠它）
        //   ssmlExtrasSupport → <voice gender> / <break>（换男声、插停顿）
        // 有的引擎认 <phoneme> 却不认 <voice gender>，所以不能一锅端。
        val ssmlOk = tts.ssmlSupport.usable
        val phonemeOk = tts.phonemeSupport.usable
        val extrasOk = tts.ssmlExtrasSupport.usable
        val wantSsml = s.useSsml && ssmlOk
        val wantPhoneme = s.usePhoneme && phonemeOk
        return VoiceProfile(
            speed = s.speed,
            volume = s.volume,
            pitch = s.pitch,
            useBreaks = wantSsml && extrasOk,
            titleRate = titleRate,
            dialoguePitch = 0.03f,
            usePhoneme = wantPhoneme,
            useSsml = wantSsml,
            stripSentenceEnd = s.stripSentenceEnd,
            // 向引擎请求对应性别的音色（只在开启 SSML 且引擎认这个标签时生效）。
            // 认 <voice gender> 的引擎能直接给出真正的男声。
            voiceGender = if (wantSsml && extrasOk) {
                when (preset.gender) {
                    VoiceGender.MALE -> "male"
                    VoiceGender.FEMALE -> "female"
                    VoiceGender.NEUTRAL -> null
                }
            } else {
                null
            }
        )
    }

    /** 一条朗读单元的合成计划 */
    private class SpeechPlan(
        val text: String,
        val speed: Float,
        val pitch: Float,
        val key: String,
        val file: File,
    )

    /**
     * 平台的播放期变速（`MediaPlayer.setPlaybackParams`）是否可用。
     *
     * 这是**音频框架层**的能力，与 TTS 引擎无关，而且带音高保持 ——
     * 比让引擎用 `setSpeechRate` 改语速可靠得多（相当一部分 ROM 引擎压根不认那个设置）。
     *
     * 不可用时退回老路：让引擎按新语速重新合成。
     */
    @Volatile
    private var playbackSpeedSupported = true

    /**
     * 平台的播放期变调（`PlaybackParams.setPitch`）是否可用。
     *
     * 和变速是同一个道理：引擎侧的 `TextToSpeech.setPitch` 是全局设置，
     * 相当一部分 ROM 引擎不认（华为的引擎就会忽略它）——
     * 表现出来就是「选了男播音员，声音一点没变，还是女声」。
     *
     * 放到播放层就与引擎无关。不可用时退回老路：让引擎按新音调重新合成。
     */
    @Volatile
    private var playbackPitchSupported = settings.playbackPitch

    /**
     * 是不是已经给播放器设过**非 1.0** 的播放参数。
     *
     * MediaPlayer 一旦设过 playbackParams，就会启用平台的**时间拉伸**处理链
     * （变速/变调走的是 Sonic 那套）。这条链路上电平会掉一截，
     * 在车机蓝牙上尤其明显 —— 听享比别的播放器小很多。
     *
     * 所以默认参数（速度 1.0、音调 1.0）时**一个参数都不设**，
     * 让音频走平台原生的播放路径。
     *
     * 设过一次之后不能就这么不管了：用户把语速从 1.2 调回 1.0 时，
     * 得显式再设一次 1.0，否则播放器还停在 1.2 上。
     */
    @Volatile
    private var playbackParamsApplied = false

    /**
     * 播放层**变速**的能力已经探过一次。
     *
     * 以前是每段都重新判断，而判断依据（回读 `playbackParams`）在不同 ROM 上并不稳定 ——
     * 同一台机器有时回读 1.5、有时回读 1.25。
     * 中途翻转的代价很大：合成倍率变了 → 缓存键变了 → 已预合成的那批文件全部作废，
     * 每句都要重新合成；当前这一段还会被放弃重来一次。
     * 听感就是「速度忽快忽慢、句子之间有停顿」。
     *
     * 所以：**第一次判完就定下来**，整本书用同一个机制。
     * 只有用户主动改语速/音调时才会重新探一次。
     */
    @Volatile
    private var speedProbed = false

    /** 播放层**变调**的能力已经探过一次（同 [speedProbed]） */
    @Volatile
    private var pitchProbed = false

    /** 播放参数「等于 1.0」的判定容差 */
    private val neutralEpsilon = PlaybackRate.NEUTRAL_EPSILON

    /** 这个倍率是不是「基本等于 1.0」 */
    private fun isNeutralRate(v: Float): Boolean = PlaybackRate.isNeutral(v)

    /** 标题的减速比例（标题比正文稍慢） */
    private val titleRate = 0.94f

    /** 按当前参数算出这一条该怎么合成 */
    private fun planFor(u: Utterance, prof: VoiceProfile): SpeechPlan {
        val text = SsmlBuilder.build(u, prof)
        // 语速与音调只有一个真源：[PlaybackRate]。
        //
        // 播放期变速/变调可用时，合成固定按 1.0 倍率、1.0 音调生成 ——
        // 语速与音调都交给播放层。这样缓存与语速、音调都无关，
        // 改任何一个都不用重新合成，立刻就能听到。
        // 播放层不支持时，文件按目标倍率合成，播放层按 1.0 放。
        val engineRate = PlaybackRate.engineRate(
            playbackSpeedSupported,
            PlaybackRate.effectiveSpeed(prof.speed)
        )
        val enginePitch = PlaybackRate.enginePitch(
            playbackPitchSupported,
            PlaybackRate.effectivePitch(prof.pitch)
        )
        val key = cache.keyOf(
            text,
            tts.voiceId,
            engineRate,
            enginePitch,
            prof.usePhoneme,
            prof.useSsml,
            levelTag()
        )
        return SpeechPlan(text, engineRate, enginePitch, key, cache.fileFor(key))
    }

    /**
     * 把某一条排进合成队列。已经在队列里就不重复发起。
     *
     * @return 是否成功发起（false 表示引擎直接拒绝了，调用方要退化到直接朗读）
     */
    private fun ensureSynth(index: Int, plan: SpeechPlan): Boolean {
        if (synthIdByIndex.containsKey(index)) return true
        val id = "syn_${System.currentTimeMillis()}_$index"
        synthJobs[id] = SynthJob(index, plan.key, plan.file)
        synthIdByIndex[index] = id
        val ok = tts.synthesizeToFile(plan.text, plan.file, id, plan.speed, plan.pitch)
        if (!ok) {
            synthJobs.remove(id)
            synthIdByIndex.remove(index)
            return false
        }
        return true
    }

    /**
     * 提前把后面几条排进合成队列，让段落之间听不出等待。
     *
     * 窗口是固定的（当前条之后 prefetchCount 条），
     * 这样队列不会越积越长，当前条也永远排在最前面。
     */
    private fun prefetchAhead() {
        if (utterances.isEmpty()) return
        val prof = profile()
        val end = minOf(utterances.size, utteranceIndex + 1 + prefetchCount)
        var pending = 0
        for (i in (utteranceIndex + 1) until end) {
            val plan = planFor(utterances[i], prof)
            if (cache.has(plan.key)) continue
            if (synthIdByIndex.containsKey(i)) {
                pending++
                continue
            }
            if (ensureSynth(i, plan)) pending++
        }
    }

    private fun pump() {
        val s = _state.value
        if (!s.playing) return
        // 这一章的正文还在后台算 —— 等算完再起播，
        // 否则会拿上一章的内容接着播（听起来就是「切了章还在读上一页」）。
        if (!chapterReady) return
        if (speaking) return
        if (utteranceIndex >= utterances.size) {
            onChapterEnd()
            return
        }
        val u = utterances[utteranceIndex]
        speaking = true
        // 刚接下这一条，看门狗的计时从这里重新开始
        lastProgressAt = System.currentTimeMillis()
        _state.value = s.copy(preparing = true, currentParagraph = u.paragraphIndex)

        val prof = profile()
        val plan = planFor(u, prof)

        if (cache.has(plan.key)) {
            currentSynthId = null
            startPlayback(plan.file, u)
            prefetchAhead()
            return
        }
        if (synthIdByIndex.containsKey(utteranceIndex)) {
            // 已经在合成队列里（多半是预合成提前做完了），等回调
            currentSynthId = synthIdByIndex[utteranceIndex]
            prefetchAhead()
            return
        }
        if (!ensureSynth(utteranceIndex, plan)) {
            speaking = false
            currentSynthId = null
            _state.value = _state.value.copy(preparing = false)
            fallbackSpeak(plan.text)
            return
        }
        currentSynthId = synthIdByIndex[utteranceIndex]
        prefetchAhead()
    }

    private fun fallbackSpeak(text: String) {
        // 语速与音调用**用户设的那个倍率**。
        //
        // 以前这里传的是 `plan.speed` —— 那是「合成到文件」用的倍率，
        // 而播放层能变速时它恒等于 1.0（因为变速是播放层做的）。
        // 于是这条兜底路径永远按 1.0 念：
        // 文件播放那句 1.5×、引擎直读那句 1.0×，同一本书里速度忽快忽慢。
        //
        // 这条路没有播放器参与，语速只能由引擎给 ——
        // 引擎认不认 `setSpeechRate` 看它的实现，但至少现在**问对了**。
        val rate = PlaybackRate.directSpeakRate(PlaybackRate.effectiveSpeed(_state.value.speed))
        val pitch = PlaybackRate.directSpeakPitch(PlaybackRate.effectivePitch(_state.value.pitch))
        // 引擎直读这条路，音频是**引擎自己播**的：
        // 用什么音量通道、电平多高，都由引擎决定，应用改不了（只能靠引擎属性提示）。
        // 记一条日志，排障时能一眼看出「这段根本没走文件播放」，以及它实际按几倍速念的。
        PlaybackEventLog.log(
            "播放",
            "引擎直读（合成到文件失败）：这段的电平由引擎决定，应用无法调整；语速 ${rate}×"
        )
        // speak() 用的是 QUEUE_FLUSH，会把引擎队列里预合成的任务一起冲掉。
        // 这些任务不会再回调，所以记录必须清掉，否则下次会以为「还在合成」而干等。
        synthJobs.clear()
        synthIdByIndex.clear()
        currentSynthId = null
        lastProgressAt = System.currentTimeMillis()
        val id = "spk_${System.currentTimeMillis()}_$utteranceIndex"
        val ok = tts.speak(text, id, rate, pitch)
        if (!ok) {
            _state.value = _state.value.copy(error = "语音合成失败，尝试了文件合成与直接朗读两条路径")
            skipCurrent()
            return
        }
        pendingSpeakId = id
        // 直接朗读这条路播放器没有参与，但「这一条正在处理中」的状态必须保持住，
        // 否则看门狗会把它误判成「调度没推进」，白白重启一次。
        speaking = true
    }

    private var pendingSpeakId: String? = null

    /**
     * 起播一段音频。
     *
     * @param resumeFromMs 从第几毫秒开始放（自愈恢复时用；0 = 从头放）
     */
    private fun startPlayback(file: File, u: Utterance?, resumeFromMs: Int = 0) {
        try {
            val mp = mediaPlayer ?: MediaPlayer().also { mediaPlayer = it }
            mp.reset()
            // 音频属性：
            // - USAGE_MEDIA：走媒体通道，车机蓝牙能接管
            // - CONTENT_TYPE_MUSIC：**和别的音乐播放器完全一样**。
            //
            //   这里以前用的是 CONTENT_TYPE_SPEECH（理由是「这是说话不是音乐」，
            //   导航播报、来电时更倾向于压低而不是掐断）。但代价太大：
            //   语音类内容在车机上走的是另一套路由与增益，
            //   同一个系统音量下，听享的声音明显比别的播放器小一大截
            //   （用户反馈：车机蓝牙上听享「音量比别的音乐播放器小很多」）。
            //
            //   用户就是拿它当播放器用的，那就按播放器的规矩走 ——
            //   打断策略由下面的音频焦点逻辑接管，不靠 content type 兜着。
            try {
                mp.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
            } catch (e: Throwable) {
                // 设不上就用默认值
            }
            // 播放器自己也持一份唤醒锁：合成间隙 CPU 一休眠，声音同样会断
            try {
                mp.setWakeMode(appContext, PowerManager.PARTIAL_WAKE_LOCK)
            } catch (e: Throwable) {
                // 忽略
            }
            mp.setOnPreparedListener {
                // 语速与音调都在播放层生效，与 TTS 引擎无关
                val speedBefore = playbackSpeedSupported
                val pitchBefore = playbackPitchSupported
                applyPlaybackParams(it, u)
                if ((speedBefore && !playbackSpeedSupported) || (pitchBefore && !playbackPitchSupported)) {
                    // 这台机器不支持播放期变速/变调：这一段是按 1.0 倍率、1.0 音调合成的，
                    // 得按引擎参数重新合成才对
                    speaking = false
                    _state.value = _state.value.copy(preparing = true)
                    main.post { pump() }
                    return@setOnPreparedListener
                }
                // 暂停后按播放：从暂停的地方接着来，而不是把整段从头重读。
                // 自愈恢复时的续播位置（resumeFromMs）优先 —— 它更准。
                // （seekTo 要在 prepare 完成之后、start 之前做）
                val seekTo = maxOf(
                    ResumePoint.resumeOffsetMs(
                        resumePositionMs,
                        resumeUtteranceIndex,
                        utteranceIndex
                    ),
                    resumeFromMs
                )
                if (seekTo > 0) {
                    try {
                        it.seekTo(seekTo)
                    } catch (e: Throwable) {
                        // 忽略：seek 失败就从头播，也不至于卡住
                    }
                }
                it.start()
                // 真正开始出声了，重新给看门狗计时
                lastProgressAt = System.currentTimeMillis()
                lastObservedPlaying = true
            }
            mp.setOnCompletionListener { onPlaybackFinished(u) }
            // 播放器出错时**不能只是返回 true 把错误吞掉**。
            //
            // 以前这里写的是 `setOnErrorListener { _, _, _ -> true }`：
            // 错误被吃掉，既不恢复 `speaking` 标志，也不重新调度，
            // 于是 `pump()` 每次都在 `if (speaking) return` 处直接返回，
            // 再也没有新的一句被合成 —— 表现为「听书听一半突然就停了」。
            //
            // 正确做法：恢复标志位 + 走正常流程继续下一句。
            mp.setOnErrorListener { _, what, extra ->
                onPlaybackError(u, what, extra)
                true
            }
            mp.setDataSource(file.absolutePath)
            mp.setVolume(_state.value.volume, _state.value.volume)
            mp.prepareAsync()
            _state.value = _state.value.copy(preparing = false)
        } catch (e: Throwable) {
            speaking = false
            _state.value = _state.value.copy(preparing = false)
            skipCurrent()
        }
    }

    /**
     * 给播放器设置播放期的语速与音调。
     *
     * 平台实现有两种表现：要么抛异常，要么**静默忽略**。
     * 所以设置完要读回来核对，对不上就判定为不可用，退回引擎参数那条路。
     *
     * 音调和语速走同一套机制（`PlaybackParams`），因为它们在引擎侧
     * 是同一类问题：`TextToSpeech.setPitch` / `setSpeechRate` 都属于
     * 引擎的全局设置，相当一部分 ROM 引擎压根不认（华为的引擎就是如此）。
     * 放到播放层就与引擎无关，改一下立刻生效，缓存也不用跟着变。
     *
     * ## 关键：能力**只探一次**
     *
     * 以前是每段都重新判断，而判断的依据（回读 `playbackParams`）在不同 ROM 上
     * 并不稳定 —— 同一台机器有时回读 1.5、有时回读 1.25。
     * 一旦中途翻转：
     *
     *  - 合成倍率从 1.0 变成目标倍率 → **缓存键变了** → 已经预合成好的那批文件
     *    全部作废，每一句都要重新合成 → 听着就是「一段一段、有停顿」；
     *  - 当前这一段还会被放弃重来一次（见 `setOnPreparedListener`）→ 一次明显的中断。
     *
     * 所以现在**第一次判完就定下来**，整本书用同一个机制。
     * 只有用户主动改语速/音调时才会重新探一次。
     */
    private fun applyPlaybackParams(mp: MediaPlayer, u: Utterance?) {
        val wantSpeed = playbackSpeedFor()
        val wantPitch = playbackPitchFor()
        val speedNeeded = !PlaybackRate.isNeutral(wantSpeed)
        val pitchNeeded = !PlaybackRate.isNeutral(wantPitch)
        // 播放层这一项能不能用：
        // 播放层不支持的那一项由**引擎**承载（文件按目标倍率合成，播放层按 1.0 放），
        // 所以那种情况下播放层一个参数都不该设 —— 设了等于把倍率又改回 1.0。
        val speedOk = playbackSpeedSupported && speedNeeded
        val pitchOk = playbackPitchSupported && pitchNeeded
        if (!speedOk && !pitchOk && !playbackParamsApplied) {
            // 速度、音调都是 1.0（或播放层根本用不上），而且从来没有设过参数 ——
            // **什么都不设**，让音频走平台原生的播放路径。
            //
            // 以前这里是无论如何都要 `mp.playbackParams = params` 一把，
            // 结果每一句都被塞进时间拉伸（变速/变调）处理链，
            // 电平跟着掉一截 —— 表现就是「车机蓝牙上听享比别的播放器小很多」。
            return
        }
        val params = PlaybackParams()
        if (speedOk) {
            try {
                params.setSpeed(wantSpeed)
            } catch (e: Throwable) {
                playbackSpeedSupported = false
                speedProbed = true
            }
        }
        if (pitchOk) {
            try {
                params.setPitch(wantPitch)
            } catch (e: Throwable) {
                playbackPitchSupported = false
                pitchProbed = true
            }
        }
        try {
            mp.playbackParams = params
            playbackParamsApplied = speedOk || pitchOk
        } catch (e: Throwable) {
            playbackSpeedSupported = false
            playbackPitchSupported = false
            speedProbed = true
            pitchProbed = true
            playbackParamsApplied = false
            return
        }
        if (speedOk) {
            PlaybackEventLog.log("语速", "这一段按 ${wantSpeed}× 播放（播放层变速，音高保持）")
        }
        // 回读核对：**只判一次**，判完就定下来（见上面的说明）。
        if (!speedProbed && playbackSpeedSupported && speedNeeded) {
            val got: Float = try {
                mp.playbackParams.speed
            } catch (e: Throwable) {
                0f
            }
            if (got <= 0f || kotlin.math.abs(got - wantSpeed) > PlaybackRate.VERIFY_TOLERANCE) {
                playbackSpeedSupported = false
                PlaybackEventLog.log(
                    "语速",
                    "这台机器的播放层给不了 ${wantSpeed}×（回读 ${got}×），改用引擎语速"
                )
            }
            speedProbed = true
        }
        if (!pitchProbed && playbackPitchSupported && pitchNeeded) {
            val got: Float = try {
                mp.playbackParams.pitch
            } catch (e: Throwable) {
                0f
            }
            if (got <= 0f || kotlin.math.abs(got - wantPitch) > PlaybackRate.VERIFY_TOLERANCE) {
                playbackPitchSupported = false
                PlaybackEventLog.log(
                    "语速",
                    "这台机器的播放层给不了 ${wantPitch}× 音调（回读 ${got}×），改用引擎音调"
                )
            }
            pitchProbed = true
        }
    }

    /**
     * 当前这一句该用多少倍速播放。
     *
     * 只有一个真源：[PlaybackRate.effectiveSpeed] ——
     * 与「合成时的引擎语速」「引擎直读兜底那条路的语速」完全一致。
     *
     * 以前这里还会给标题句乘 0.94（标题略慢）、给对话句的音调乘 1.03。
     * 那个微调看着不起眼，但有两个坏处：
     *  1. 用户把语速调成 1.5 之后它就回来了 —— 同一本书里「标题比正文慢一点」，
     *     听着又变成「速度不稳定」（用户实测反馈）；
     *  2. 微调让播放参数偏离 1.0，播放器被迫走时间拉伸通道，电平掉一截
     *     （车机蓝牙上尤其明显，v1.10.13 修过一轮）。
     *
     * 所以现在**一个字都不多不少**：用户设几倍就是几倍。
     * 「播音风格」预设的风格仍然在 —— 切换预设时它会把倍率写进设置。
     */
    private fun playbackSpeedFor(): Float = PlaybackRate.effectiveSpeed(_state.value.speed)

    /** 当前这一句该用多少倍音调播放（同 [playbackSpeedFor]） */
    private fun playbackPitchFor(): Float = PlaybackRate.effectivePitch(_state.value.pitch)

    /** 当前正在朗读的那一条 */
    private fun currentUtterance(): Utterance? = utterances.getOrNull(utteranceIndex)

    private fun onPlaybackFinished(u: Utterance?) {
        speaking = false
        currentSynthId = null
        lastObservedPlaying = false
        stallCount = 0
        // 正常播完，说明这一句的文件没问题 —— 播放器重试计数归零
        playbackRetryCount = 0
        lastProgressAt = System.currentTimeMillis()
        utteranceIndex += 1
        // 已经换到下一条了，暂停位置作废
        clearResumePosition()
        charDone += u?.text?.length ?: 0
        val nextParagraph = utterances.getOrNull(utteranceIndex)?.paragraphIndex ?: -1
        _state.value = _state.value.copy(
            utteranceIndex = utteranceIndex,
            charDone = charDone,
            preparing = false,
            currentParagraph = nextParagraph
        )
        saveProgress(false)
        if (!_state.value.playing) return
        // 换气停顿是**墙钟时间**。语速加快后正文变短、停顿不变，
        // 相对节奏就断了 —— 听着「一顿一顿的」。
        // 按 1/倍率 缩放，节奏才和原来一样。
        val pause = PlaybackRate.scalePause(
            (u?.pauseAfterMs ?: 0).toLong(),
            PlaybackRate.effectiveSpeed(_state.value.speed)
        )
        main.postDelayed({ pump() }, pause)
    }

    /**
     * 播放器报错。
     *
     * 以前这里写的是 `setOnErrorListener { _, _, _ -> true }` —— 错误被整个吞掉：
     * 既不恢复 `speaking` 标志，也不重新调度。于是 `pump()` 每次都在第一行
     * `if (speaking) return` 处直接返回，再也不会有新的一句被合成 ——
     * 表现出来就是「听书听一半突然就停了」，而界面还显示「正在朗读」。
     *
     * 现在：恢复标志位，把这一句换一条路播（缓存文件可能不完整，删掉重新来）。
     */
    private fun onPlaybackError(u: Utterance?, what: Int, extra: Int) {
        speaking = false
        currentSynthId = null
        lastObservedPlaying = false
        _state.value = _state.value.copy(preparing = false)
        // 把这一句的合成记录丢掉，别让下一次误判成「还在合成」
        val idx = utteranceIndex
        synthIdByIndex.remove(idx)
        val it = synthJobs.entries.iterator()
        while (it.hasNext()) {
            if (it.next().value.index == idx) it.remove()
        }
        val uu = u ?: utterances.getOrNull(idx)
        if (uu == null) {
            skipCurrent()
            return
        }
        val prof = profile()
        val plan = planFor(uu, prof)
        // 播放器的错误**绝大多数不是文件坏了**，而是音频路由变了：
        // 车机蓝牙连上/断开、USB 转接线拔插、系统切换输出设备，
        // 都会让 MediaPlayer 报 MEDIA_ERROR_UNKNOWN，而文件本身好好的。
        //
        // 这种情况下原地重新 prepare 一下就能接着响。
        // 以前一上来就删缓存 + 改走 TTS 直读，等于每次路由抖动都把预合成队列冲掉、
        // 把播放层的变速变调也丢了 —— 听起来就是「听着听着卡一下」。
        if (playbackRetryCount < 2 && cache.has(plan.key)) {
            playbackRetryCount += 1
            PlaybackEventLog.log(
                "播放",
                "播放器报错 what=$what extra=$extra，文件完好，原地重试第 ${playbackRetryCount} 次"
            )
            lastProgressAt = System.currentTimeMillis()
            main.post { pump() }
            return
        }
        playbackRetryCount = 0
        PlaybackEventLog.log(
            "播放",
            "播放器报错 what=$what extra=$extra，重试用尽，删掉缓存重新合成"
        )
        // 缓存里这份文件很可能是不完整的，删掉它，下次重新合成
        try {
            cache.remove(plan.key)
        } catch (e: Throwable) {
            // 忽略
        }
        // 换一条路：直接让引擎朗读这一句
        fallbackSpeak(plan.text)
    }

    private fun onEngineDone(id: String) {
        main.post {
            if (id.startsWith("syn_")) {
                val job = synthJobs.remove(id)
                if (job == null) {
                    // 任务记录已经不在了（换章、暂停时清掉的）。
                    // 如果它正好是**当前这一条**的任务，说明这一条永远等不到结果了 ——
                    // 必须把状态复位并重新调度，否则整条链路就卡在这里不动了。
                    recoverLostSynth(id)
                    return@post
                }
                synthIdByIndex.remove(job.index)
                if (job.index == utteranceIndex) currentSynthId = null
                val u = utterances.getOrNull(job.index)
                if (job.index != utteranceIndex) {
                    // 只是预合成完成，文件已经落盘，等播到它时按 key 校验即可
                    prefetchAhead()
                    return@post
                }
                lastProgressAt = System.currentTimeMillis()
                val plan = planFor(u ?: Utterance(), profile())
                if (plan.key != job.key) {
                    // 合成期间用户改了语速/音调：这份是旧参数的成品，按新参数重合成
                    if (ensureSynth(job.index, plan)) {
                        currentSynthId = synthIdByIndex[job.index]
                        prefetchAhead()
                    } else {
                        speaking = false
                        _state.value = _state.value.copy(preparing = false)
                        fallbackSpeak(plan.text)
                    }
                    return@post
                }
                if (cache.has(plan.key)) {
                    startPlayback(plan.file, u)
                } else {
                    speaking = false
                    _state.value = _state.value.copy(preparing = false)
                    fallbackSpeak(plan.text)
                }
                prefetchAhead()
            } else if (id.startsWith("spk_")) {
                if (id != pendingSpeakId) return@post
                pendingSpeakId = null
                speaking = false
                // 刚才念的是**当前**这一条（utteranceIndex 还没往前走），
                // 早前这里写的是 `utteranceIndex - 1`，等于把上一条的字数算进了本条，
                // 于是「已读字数」会一直少一条 —— 章节百分比也就跟着偏低。
                onPlaybackFinished(utterances.getOrNull(utteranceIndex))
            }
        }
    }

    private fun onEngineError(id: String) {
        main.post {
            if (id.startsWith("syn_")) {
                val job = synthJobs.remove(id)
                if (job == null) {
                    recoverLostSynth(id)
                    return@post
                }
                synthIdByIndex.remove(job.index)
                if (job.index == utteranceIndex) currentSynthId = null
                if (job.index != utteranceIndex) {
                    prefetchAhead()
                    return@post
                }
                speaking = false
                _state.value = _state.value.copy(preparing = false)
                val u = utterances.getOrNull(job.index)
                if (u != null) {
                    val plan = planFor(u, profile())
                    fallbackSpeak(plan.text)
                } else {
                    skipCurrent()
                }
            } else if (id.startsWith("spk_")) {
                if (id != pendingSpeakId) return@post
                pendingSpeakId = null
                speaking = false
                skipCurrent()
            }
        }
    }

    /**
     * 合成任务的回调回来了，但任务记录已经被清掉（换章、暂停、切引擎）。
     *
     * 如果它正好是**当前这一条**的任务，说明这一条永远等不到结果了。
     * 早前这里是直接 `return`：状态位不复位，`pump()` 每次都在第一行
     * `if (speaking) return` 处返回 —— 听书就永久卡住，界面还显示「正在朗读」。
     *
     * 现在把状态复位并重新调度，让这一条重新合成一次。
     */
    private fun recoverLostSynth(id: String) {
        if (id != currentSynthId) return
        currentSynthId = null
        speaking = false
        _state.value = _state.value.copy(preparing = false)
        lastProgressAt = System.currentTimeMillis()
        if (_state.value.playing) {
            main.post { pump() }
        }
    }

    private fun skipCurrent() {
        currentSynthId = null
        lastProgressAt = System.currentTimeMillis()
        utteranceIndex += 1
        clearResumePosition()
        if (utteranceIndex >= utterances.size) {
            onChapterEnd()
        } else {
            main.postDelayed({ pump() }, 60L)
        }
    }

    private fun onChapterEnd() {
        speaking = false
        currentSynthId = null
        lastObservedPlaying = false
        val next = _state.value.chapterIndex + 1
        if (next < chapters.size && settings.autoNextChapter) {
            PlaybackEventLog.log("章节", "本章读完，自动切到第 ${next + 1} 章")
            // 章节正文在后台线程算，算完 applyChapter 会自己接着播
            loadChapter(next)
        } else {
            _state.value = _state.value.copy(playing = false, preparing = false)
            saveProgress(true)
            stopWatchdog()
            stopService()
            releaseWakeLock()
            abandonAudioFocus()
            PlaybackEventLog.log("章节", "全书读完，停止播放")
        }
    }

    private fun stopSpeaking() {
        speaking = false
        currentSynthId = null
        lastObservedPlaying = false
        // tts.stop() 会掐掉引擎队列里正在合成的任务，这些任务不会再回调，
        // 必须把记录清掉，否则下次播放会以为「还在合成」而干等。
        // 已经落盘但回调还没到的文件会由 WavCache 的完整性校验把关，半截文件不会被播放。
        dropSynthJobs(stopEngine = true)
        pendingSpeakId = null
        try {
            mediaPlayer?.pause()
        } catch (e: Throwable) {
            // 忽略
        }
        _state.value = _state.value.copy(preparing = false)
    }

    /**
     * 丢掉所有在途的合成任务。
     *
     * @param stopEngine 是否同时让引擎把队列清空。
     *
     * 引擎的合成任务是**排队**执行的：不把队列清掉的话，旧章的任务还压着，
     * 新章的第一句要排在它们后面才轮得到 —— 听起来就是「切章之后停半天」。
     */
    private fun dropSynthJobs(stopEngine: Boolean) {
        currentSynthId = null
        synthJobs.clear()
        synthIdByIndex.clear()
        if (!stopEngine) return
        try {
            tts.stop()
        } catch (e: Throwable) {
            // 忽略
        }
    }

    private fun saveProgress(finished: Boolean) {
        val b = book ?: return
        progressSaveCounter += 1
        if (!finished && progressSaveCounter % 5 != 0) return
        library.updateProgress(b.id, _state.value.chapterIndex, charDone, finished)
        persistSession()
    }

    // ---------------------------------------------------------------- 看门狗

    /** 启动看门狗定时器（幂等） */
    private fun startWatchdog() {
        if (watchdogStarted) return
        watchdogStarted = true
        lastProgressAt = System.currentTimeMillis()
        lastObservedPlaying = false
        main.removeCallbacks(watchdogRunnable)
        main.postDelayed(watchdogRunnable, PlaybackWatchdog.CHECK_INTERVAL_MS)
    }

    /** 停掉看门狗定时器（幂等） */
    private fun stopWatchdog() {
        if (!watchdogStarted) return
        watchdogStarted = false
        main.removeCallbacks(watchdogRunnable)
    }

    /**
     * 看门狗的检查。
     *
     * 每隔两秒问一次：「按理说现在应该有事情在发生吗？如果没有，就把它拉起来。」
     *
     * 逐条修完已知的死锁路径之后，这一层是**兜底**：
     * 播放链路里还有别的不为人知的坑，但只要状态机停在半路超过阈值，
     * 这里就能自己把它推回正轨，而不是让用户对着一个「正在朗读」却没声音的界面发呆。
     */
    private fun checkWatchdog() {
        if (!_state.value.playing) return
        // 因为音频焦点被收走而刻意安静着 —— 这不是卡死，看门狗别插手，
        // 否则来电的时候看门狗会反过来把声音推起来。
        if (focusSuspended) return
        val now = System.currentTimeMillis()
        val alive = try {
            mediaPlayer?.isPlaying == true
        } catch (e: Throwable) {
            false
        }
        // 播放器刚刚从「在播」变成「不在播」。这种情况最常见的成因是
        // 系统把音频焦点收走了 —— MediaPlayer 会被悄悄暂停，完成回调不再来，
        // 状态机就永远停在「正在朗读」。
        val justStopped = lastObservedPlaying && !alive
        lastObservedPlaying = alive

        // 直读（引擎自己念）这条路没有播放器参与，语速由引擎决定 ——
        // 同一句话，1.0× 念要 45 秒，1.5× 只要 30 秒。
        // 阈值不跟着语速走，慢放的时候正常的长句会被误判成卡死 → 一遍遍重来，
        // 听着就是「莫名其妙暂停」。
        val directStallBase = if (tts.synthesisIsSlow) {
            PlaybackWatchdog.DIRECT_SPEAK_STALL_MS_SLOW
        } else {
            PlaybackWatchdog.DIRECT_SPEAK_STALL_MS
        }
        val directStallMs = (directStallBase * PlaybackRate.directSpeakTimeoutScale(
            PlaybackRate.effectiveSpeed(_state.value.speed)
        )).toLong()

        val verdict = PlaybackWatchdog.judge(
            playing = true,
            speaking = speaking,
            synthPending = currentSynthId != null,
            playbackAlive = alive,
            stalledForMs = now - lastProgressAt,
            chapterJustStarted = (now - chapterLoadedAt) < PlaybackWatchdog.CHAPTER_GRACE_MS,
            justStoppedPlaying = justStopped,
            directSpeaking = pendingSpeakId != null,
            // 内置神经语音是真跑一次推理，天然比系统引擎慢得多 ——
            // 阈值不区分的话，正常的推理会被当成卡死杀掉重来，
            // 表现出来就是同一句话一遍一遍地重播。
            synthStallMs = if (tts.synthesisIsSlow) {
                PlaybackWatchdog.SYNTH_STALL_MS_SLOW
            } else {
                PlaybackWatchdog.SYNTH_STALL_MS
            },
            directSpeakStallMs = directStallMs
        )
        when (verdict.action) {
            PlaybackWatchdog.Action.NONE -> Unit
            PlaybackWatchdog.Action.RESUME_SYNTH -> {
                PlaybackEventLog.log("自愈", "合成卡死：${verdict.reason}")
                recoverSynthStall()
            }
            PlaybackWatchdog.Action.RESUME_PLAYBACK -> {
                PlaybackEventLog.log("自愈", "播放卡死：${verdict.reason}")
                recoverPlaybackStall()
            }
            PlaybackWatchdog.Action.RESTART_ALL -> {
                PlaybackEventLog.log("自愈", "调度卡死：${verdict.reason}")
                recoverScheduleStall()
            }
        }

        // 前台服务被系统杀掉的话，通知和锁屏控制会整个消失，播放也可能跟着断。
        // 「还在播但服务没了」—— 把服务拉回来。
        // 15 秒节流一次：拉不起来时别把日志刷爆。
        if (!serviceStarted && now - lastServiceRestartAt > 15_000L) {
            lastServiceRestartAt = now
            PlaybackEventLog.log("服务", "播放中但前台服务已丢失，重新拉起")
            startService()
        }
    }

    /**
     * 合成卡死：丢掉当前任务，重新合成这一句。
     *
     * 引擎收了任务却既不报错也不完成，是各家 ROM 引擎长期运行后的常见毛病。
     */
    private fun recoverSynthStall() {
        stallCount += 1
        if (stallCount > maxStallRetry) {
            // 这句反复卡住就别死磕了 —— 跳过它，继续往下读，
            // 免得整本书卡在这一句上不动。
            stallCount = 0
            dropSynthJobs(stopEngine = true)
            speaking = false
            pendingSpeakId = null
            _state.value = _state.value.copy(preparing = false)
            skipCurrent()
            return
        }
        dropSynthJobs(stopEngine = true)
        speaking = false
        pendingSpeakId = null
        _state.value = _state.value.copy(preparing = false)
        lastProgressAt = System.currentTimeMillis()
        main.post { pump() }
    }

    /**
     * 播放卡死：把当前这句重新起播。
     *
     * 这里先等一拍再动手：有一种情况是「刚刚正常播完，完成回调还在路上」，
     * 不等一下就会把最后一句原样再播一遍。
     */
    private fun recoverPlaybackStall() {
        main.removeCallbacks(playbackConfirmRunnable)
        main.postDelayed(playbackConfirmRunnable, 1200L)
    }

    private val playbackConfirmRunnable = Runnable {
        if (!_state.value.playing) return@Runnable
        // 完成回调已经到了，说明是正常结束，不用管
        if (!speaking) return@Runnable
        doRecoverPlaybackStall()
    }

    private fun doRecoverPlaybackStall() {
        stallCount += 1
        val u = currentUtterance()
        if (u == null) {
            speaking = false
            skipCurrent()
            return
        }
        if (stallCount > maxStallRetry) {
            // 这句怎么都起播不出来，跳过它，别让整本书卡住
            stallCount = 0
            speaking = false
            pendingSpeakId = null
            _state.value = _state.value.copy(preparing = false)
            skipCurrent()
            return
        }
        val prof = profile()
        val plan = planFor(u, prof)
        lastProgressAt = System.currentTimeMillis()
        // 播放器停在哪儿？—— 重新起播时**从那儿接着放**，
        // 而不是把这一句从句首重念一遍（听着就是「莫名其妙暂停 + 重头再来」）。
        val pos = try {
            mediaPlayer?.currentPosition ?: 0
        } catch (e: Throwable) {
            0
        }
        if (cache.has(plan.key)) {
            speaking = true
            currentSynthId = null
            pendingSpeakId = null
            startPlayback(plan.file, u, pos)
        } else {
            speaking = false
            fallbackSpeak(plan.text)
        }
    }

    /**
     * 整个调度都没在动：把调度重新拉起来。
     */
    private fun recoverScheduleStall() {
        if (pendingSpeakId != null) {
            // 直接朗读这条路超时了，不等确认，直接重来
            doRecoverScheduleStall()
            return
        }
        main.removeCallbacks(scheduleConfirmRunnable)
        main.postDelayed(scheduleConfirmRunnable, 1200L)
    }

    private val scheduleConfirmRunnable = Runnable {
        if (!_state.value.playing) return@Runnable
        // pump() 已经被叫起来了，不用管
        if (speaking) return@Runnable
        doRecoverScheduleStall()
    }

    private fun doRecoverScheduleStall() {
        stallCount += 1
        speaking = false
        currentSynthId = null
        pendingSpeakId = null
        _state.value = _state.value.copy(preparing = false)
        lastProgressAt = System.currentTimeMillis()
        if (stallCount > maxStallRetry) {
            stallCount = 0
            skipCurrent()
            return
        }
        main.post { pump() }
    }

    // ---------------------------------------------------------------- 音频焦点 / 唤醒锁

    /**
     * 申请音频焦点。
     *
     * 拿不到焦点也不能把播放搞挂 —— 焦点只是「别被别的应用打断」的前提，
     * 拿不到就照样播，只是更容易被抢。所以失败时按「当作拿到了」处理，只记一条日志。
     */
    private fun requestAudioFocus(): Boolean {
        val am = audioManager ?: return true
        return try {
            // 音频属性要和播放时用的完全一致（CONTENT_TYPE_MUSIC），
            // 不然焦点申请走的是另一套路由，车机上的音量对不上。
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            // 先把上一次的请求收掉，免得系统那边攒着两个请求
            abandonAudioFocus()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                // **接受延迟给焦点**：别的应用占着声音时，我们排队等着，
                // 对方一放手，系统就把焦点交给我们（自动回调 GAIN）。
                //
                // 这正是「退出倒车档后自动接着播」要靠的那一步 ——
                // 以前这里写的是 false，焦点被占住就直接申请失败，
                // 退出倒车档之后系统把焦点判给了别的播放器，听享再也回不来。
                .setAcceptsDelayedFocusGain(true)
                // 只要压低音量（duck）就继续播，不要整段停掉
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(focusListener, main)
                .build()
            focusRequest = req
            val r = am.requestAudioFocus(req)
            when (r) {
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> Unit
                AudioManager.AUDIOFOCUS_REQUEST_DELAYED ->
                    PlaybackEventLog.log("焦点", "音频焦点被占用，已排队等待（对方放手就自动接回来）")
                else ->
                    PlaybackEventLog.log("焦点", "申请音频焦点被拒（result=$r），仍然继续播放")
            }
            r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } catch (e: Throwable) {
            PlaybackEventLog.log("焦点", "申请音频焦点出错：${e.message}")
            true
        }
    }

    private fun abandonAudioFocus() {
        val am = audioManager ?: return
        try {
            focusRequest?.let { am.abandonAudioFocusRequest(it) }
        } catch (e: Throwable) {
            // 忽略
        }
        focusRequest = null
    }

    /**
     * 音频焦点变化。
     *
     * 策略全部写在 [AudioFocusPolicy] 里（纯逻辑，能写单元测试）。
     * 这里只负责把动作落到播放器上。
     *
     * 关键改动：**失去焦点不再等于「永久停止」**。
     *
     * 以前收到「永久失去焦点」就直接 `pause()` —— 那一把把「用户还想听」
     * 这个意图和焦点请求一起丢了。车机倒车时系统抢焦点，退出倒车档后
     * 系统把焦点判给了别的播放器，听享既没意图也没请求，就再也回不来了
     * （用户看到的现象：退出倒车档，音频自动切到别的音乐播放器）。
     *
     * 现在改成：失去焦点只挂起，保留意图；过一会儿主动再申请一次
     * （带延迟增益，别人放手就自动接回来）；实在拿不回来才彻底让位。
     */
    private fun handleAudioFocusChange(change: Int) {
        val action = AudioFocusPolicy.onFocusChange(
            change = focusChangeType(change),
            playing = _state.value.playing,
            engineSpeaking = pendingSpeakId != null
        )
        when (action) {
            AudioFocusPolicy.Action.IGNORE -> {
                PlaybackEventLog.log("焦点", "焦点变化（$change）不处理")
            }

            AudioFocusPolicy.Action.DUCK -> {
                PlaybackEventLog.log("焦点", "被要求压低音量（临时），继续播放")
            }

            AudioFocusPolicy.Action.SUSPEND -> {
                // 保留「用户想听」的意图：声音让出来，但焦点回来自己接着播
                resumeOnFocusGain = true
                focusLostAt = System.currentTimeMillis()
                focusReacquireAttempts = 0
                PlaybackEventLog.log("焦点", "失去音频焦点（$change），挂起等待焦点回来")
                suspendForFocus()
                scheduleFocusReacquire()
            }

            AudioFocusPolicy.Action.RESUME -> {
                cancelFocusReacquire()
                focusLostAt = 0L
                focusReacquireAttempts = 0
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false
                    PlaybackEventLog.log("焦点", "音频焦点回来，自动续播")
                    resumeAfterFocus()
                }
            }

            AudioFocusPolicy.Action.RELEASE -> {
                PlaybackEventLog.log("焦点", "按策略彻底让位给别的应用")
                pause()
            }
        }
    }

    /** 把平台的焦点常量映射成 [AudioFocusPolicy] 里的常量 */
    private fun focusChangeType(change: Int): Int = when (change) {
        AudioManager.AUDIOFOCUS_LOSS -> AudioFocusPolicy.LOSS
        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> AudioFocusPolicy.LOSS_TRANSIENT
        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> AudioFocusPolicy.LOSS_TRANSIENT_CAN_DUCK
        AudioManager.AUDIOFOCUS_GAIN -> AudioFocusPolicy.GAIN
        else -> change
    }

    /**
     * 失去焦点之后，安排一次「重新申请焦点」。
     *
     * 系统在焦点回来时**不一定**会给回调（尤其是永久失去焦点之后），
     * 所以自己再申请一次：申请时开了延迟增益，
     * 别的应用一放手，系统就会把焦点交给我们并回调 GAIN。
     */
    private fun scheduleFocusReacquire() {
        if (!_state.value.playing) return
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

    /**
     * 主动再申请一次音频焦点。
     *
     * 拿回来了就等系统的 GAIN 回调续播；拿不回来就再等一会儿试一次。
     * 试了几次还拿不回来（或者等太久了），就彻底让位 ——
     * 不跟别的应用打焦点战，否则两个播放器会互相掐，声音一顿一顿。
     */
    private fun reacquireFocus() {
        if (!_state.value.playing) return
        val elapsed = System.currentTimeMillis() - focusLostAt
        if (AudioFocusPolicy.shouldGiveUp(elapsed)) {
            PlaybackEventLog.log("焦点", "重新申请焦点超时（${elapsed}ms），彻底让位给别的应用")
            pause()
            return
        }
        focusReacquireAttempts += 1
        val granted = requestAudioFocus()
        PlaybackEventLog.log(
            "焦点",
            "第 ${focusReacquireAttempts} 次重新申请音频焦点（granted=$granted）"
        )
        if (granted) {
            // 系统通常也会回调 GAIN，那边会续播；
            // 万一回调没来（某些 ROM 会漏），这里自己兜一下。
            if (resumeOnFocusGain) {
                resumeOnFocusGain = false
                resumeAfterFocus()
            }
        } else {
            scheduleFocusReacquire()
        }
    }

    /**
     * 焦点被临时收走：把声音停掉，但**保持「正在播放」这个状态**。
     *
     * 这样界面不会跳成「已暂停」，焦点回来时直接接着往下走；
     * 看门狗也不会把这段空档误判成卡死。
     */
    private fun suspendForFocus() {
        focusSuspended = true
        // 记下暂停时播到哪儿了 —— 焦点回来时**从这儿接着放**，
        // 而不是把这一句从句首重念一遍（听着就是「莫名其妙暂停 + 重头再来」）。
        focusSuspendedPosMs = try {
            mediaPlayer?.currentPosition ?: 0
        } catch (e: Throwable) {
            0
        }
        focusSuspendedWasPlaying = focusSuspendedPosMs > 0
        speaking = false
        currentSynthId = null
        pendingSpeakId = null
        dropSynthJobs(stopEngine = true)
        try {
            mediaPlayer?.pause()
        } catch (e: Throwable) {
            // 忽略
        }
        _state.value = _state.value.copy(preparing = false)
        lastProgressAt = System.currentTimeMillis()
    }

    /** 焦点回来了：从当前这一句继续。 */
    private fun resumeAfterFocus() {
        focusSuspended = false
        if (!_state.value.playing) return
        lastProgressAt = System.currentTimeMillis()
        val pos = focusSuspendedPosMs
        val wasPlaying = focusSuspendedWasPlaying
        focusSuspendedPosMs = 0
        focusSuspendedWasPlaying = false
        // 播放器还停在这一段的中间 → 直接接着放。
        // 以前一律走 pump()，等于从句首重念 —— 每被抢一次焦点就重听一遍。
        if (wasPlaying && pos > 0) {
            try {
                mediaPlayer?.start()
                speaking = true
                lastObservedPlaying = true
                PlaybackEventLog.log("焦点", "音频焦点回来，从 ${pos}ms 处续播")
                return
            } catch (e: Throwable) {
                // 播放器不在可续播的状态 → 落回 pump()
            }
        }
        main.post { pump() }
    }

    /** 播放期间持有唤醒锁，防止息屏后 CPU 休眠把合成和看门狗一起停掉。 */
    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        try {
            val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tingxiang:playback")
            wl.setReferenceCounted(false)
            // 4 小时是兜底上限：万一异常路径忘了释放，也不会一直占着
            wl.acquire(4 * 60 * 60 * 1000L)
            wakeLock = wl
        } catch (e: Throwable) {
            // 拿不到锁不影响播放，只是自愈能力差一点
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (e: Throwable) {
            // 忽略
        }
        wakeLock = null
    }

    private fun startService() {
        serviceStarted = true
        try {
            val intent = Intent(appContext, PlaybackService::class.java)
            // **不做「已经启动过就跳过」的短路。**
            //
            // 前台服务在暂停时会自己 stopSelf() 销毁掉（收起通知），
            // 而那个时刻控制器这边的标志位未必来得及复位 —— 短路会让前台服务
            // 再也起不来。于是息屏或切到后台后，系统回收进程，朗读就「莫名其妙」停了，
            // 而且锁屏上的播放控制也会整个消失。
            //
            // startForegroundService 对已在运行的服务是幂等的，重发一次只是刷新通知。
            ContextCompat.startForegroundService(appContext, intent)
        } catch (e: Throwable) {
            serviceStarted = false
        }
    }

    /**
     * 前台服务自己停掉了（暂停后通知被收起）。
     *
     * 服务那边会把标志位复位，这样下次播放能正常把服务重新拉起来。
     */
    fun onServiceStopped() {
        serviceStarted = false
    }

    private fun stopService() {
        if (!serviceStarted) return
        serviceStarted = false
        try {
            appContext.stopService(Intent(appContext, PlaybackService::class.java))
        } catch (e: Throwable) {
            // 忽略
        }
    }

    private fun scheduleSleepTimer(minutes: Int) {
        sleepRunnable?.let { main.removeCallbacks(it) }
        sleepRunnable = null
        if (minutes <= 0) return
        val r = Runnable {
            pause()
            setSleepTimer(0)
        }
        sleepRunnable = r
        main.postDelayed(r, minutes * 60_000L)
    }

    fun release() {
        stopWatchdog()
        stopSpeaking()
        releaseWakeLock()
        abandonAudioFocus()
        try {
            mediaPlayer?.release()
        } catch (e: Throwable) {
            // 忽略
        }
        mediaPlayer = null
        worker.shutdownNow()
    }
}
