package com.offlinelisten.booktts.core.player

import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Handler
import android.os.Looper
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
    val voiceName: String = ""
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

        /** 试听用的样例文本：短、带标点，能听出音色和断句 */
        private const val PREVIEW_TEXT =
            "夜色温柔，窗外的雨声淅淅沥沥。她合上书，轻轻叹了口气，嘴角浮起一丝笑意。"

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
    private val cache = WavCache(File(appContext.cacheDir, "wav"))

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
     */
    private val prefetchCount = 2

    init {
        tts.onUtteranceDone = { id -> onEngineDone(id) }
        tts.onUtteranceError = { id -> onEngineError(id) }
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
                    if (savedEngine.isNotEmpty() && savedEngine != tts.engineLabel) {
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
                loadChapter(snap.chapterIndex, snap.charDone)
                _state.value = _state.value.copy(chapterCount = parsed.chapters.size)
            }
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
                chapterCount = st.chapterCount
            )
        )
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
        book = null
        chapters = emptyList()
        paragraphs = emptyList()
        utterances = emptyList()
        utteranceIndex = 0
        charDone = 0
        charTotal = 0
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
                loadChapter(chapterIndex, startChar)
                _state.value = _state.value.copy(loading = false, chapterCount = parsed.chapters.size)
                // 书刚打开就先存一份会话，下次打开应用能直接还原
                persistSession()
                // 用户在解析完成前就点了播放：这时自动接着播
                if (autoPlayAfterLoad) {
                    autoPlayAfterLoad = false
                    play()
                }
            }
        }
    }

    /** 用户在书还没解析完时就点了播放，解析完成后自动开播 */
    private var autoPlayAfterLoad = false

    fun selectChapter(index: Int) {
        if (index < 0 || index >= chapters.size) return
        stopSpeaking()
        loadChapter(index)
        if (_state.value.playing) pump()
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
        // 避免和音乐同时出声
        com.offlinelisten.booktts.core.music.MusicController.peek()?.pause()
        _state.value = _state.value.copy(playing = true, error = "")
        startService()
        pump()
    }

    fun pause() {
        _state.value = _state.value.copy(playing = false)
        stopSpeaking()
    }

    fun toggle() {
        if (_state.value.playing) pause() else play()
    }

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
            startService()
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
        return VoiceMatcher.withDeclaredGenders(
            tts.availableVoices.map { VoiceMatcher.describe(it) },
            declared
        )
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
        return VoiceMatcher.hintFor(preset, pick) to pitch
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
            unknownVoices = infos.count { it.gender == VoiceGender.NEUTRAL }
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
        sb.appendLine("当前风格：${VoicePresets.byId(settings.presetId).name}")
        sb.appendLine("当前音调：${_state.value.pitch}")
        sb.appendLine("变速方式：${if (diag.playbackSpeed) "播放层" else "引擎"}")
        sb.appendLine("变调方式：${if (diag.playbackPitch) "播放层" else "引擎"}")
        sb.appendLine("已开启 SSML：${settings.useSsml}")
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

    fun setUseSsml(value: Boolean) {
        settings.useSsml = value
        _state.value = _state.value.copy(useSsml = value)
    }

    fun setUsePhoneme(value: Boolean) {
        settings.usePhoneme = value
        _state.value = _state.value.copy(usePhoneme = value)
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
     * @param index 第几章
     * @param startChar 本章已读字数（> 0 时从章内断点接着读，0 表示从头读）
     */
    private fun loadChapter(index: Int, startChar: Int = 0) {
        val ch = chapters.getOrNull(index) ?: return
        // 换章了，上一章的合成任务作废
        synthJobs.clear()
        synthIdByIndex.clear()
        // 按「原文章落」逐段准备，这样阅读模式的段落与朗读单元能一一对应
        val rawParagraphs: List<String> = splitParagraphs(ch.content)
        val body = mutableListOf<Utterance>()
        for ((p, para) in rawParagraphs.withIndex()) {
            for (u in TextPipeline.prepare(para, settings.textSettings())) {
                body.add(u.copy(paragraphIndex = p))
            }
        }
        val titleText: String = TextPipeline.prepareText(ch.title, settings.textSettings())
        val list: List<Utterance> = if (titleText.isNotEmpty()) {
            listOf(Segmenter.makeTitleUtterance(titleText)) + body
        } else {
            body
        }
        paragraphs = rawParagraphs
        utterances = list
        charTotal = list.sumOf { it.text.length }
        // 有断点就接着断点读；没有就从章首开始
        val point = if (startChar > 0) {
            ResumePoint.locate(list, startChar)
        } else {
            ResumePoint.Point(0, 0, -1)
        }
        utteranceIndex = point.utteranceIndex
        charDone = point.charDone
        _state.value = _state.value.copy(
            chapterIndex = index,
            chapterTitle = ch.title,
            utteranceIndex = point.utteranceIndex,
            utteranceCount = list.size,
            charDone = point.charDone,
            charTotal = charTotal,
            currentParagraph = point.paragraphIndex
        )
        persistSession()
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
        return VoiceProfile(
            speed = s.speed,
            volume = s.volume,
            pitch = s.pitch,
            useBreaks = s.useSsml,
            titleRate = titleRate,
            dialoguePitch = 0.03f,
            usePhoneme = s.usePhoneme,
            useSsml = s.useSsml,
            // 向引擎请求对应性别的音色（只在开启 SSML 时生效）。
            // 认 <voice gender> 的引擎能直接给出真正的男声。
            voiceGender = if (s.useSsml) {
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

    /** 标题的减速比例（标题比正文稍慢） */
    private val titleRate = 0.94f

    /** 按当前参数算出这一条该怎么合成 */
    private fun planFor(u: Utterance, prof: VoiceProfile): SpeechPlan {
        val text = SsmlBuilder.build(u, prof)
        val adjust = SsmlBuilder.adjust(u, prof)
        // 播放期变速/变调可用时，合成固定按 1.0 倍率、1.0 音调生成 ——
        // 语速与音调都交给播放层。这样缓存与语速、音调都无关，
        // 改任何一个都不用重新合成，立刻就能听到。
        val engineRate = if (playbackSpeedSupported) 1.0f else adjust.speed
        val enginePitch = if (playbackPitchSupported) 1.0f else adjust.pitch
        val key = cache.keyOf(text, tts.voiceId, engineRate, enginePitch, prof.usePhoneme, prof.useSsml)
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
        if (speaking) return
        if (utteranceIndex >= utterances.size) {
            onChapterEnd()
            return
        }
        val u = utterances[utteranceIndex]
        speaking = true
        _state.value = s.copy(preparing = true, currentParagraph = u.paragraphIndex)

        val prof = profile()
        val plan = planFor(u, prof)

        if (cache.has(plan.key)) {
            startPlayback(plan.file, u)
            prefetchAhead()
            return
        }
        if (synthIdByIndex.containsKey(utteranceIndex)) {
            // 已经在合成队列里（多半是预合成提前做完了），等回调
            prefetchAhead()
            return
        }
        if (!ensureSynth(utteranceIndex, plan)) {
            speaking = false
            _state.value = _state.value.copy(preparing = false)
            fallbackSpeak(plan.text, plan.speed, plan.pitch)
            return
        }
        prefetchAhead()
    }

    private fun fallbackSpeak(text: String, rate: Float, pitch: Float) {
        // speak() 用的是 QUEUE_FLUSH，会把引擎队列里预合成的任务一起冲掉。
        // 这些任务不会再回调，所以记录必须清掉，否则下次会以为「还在合成」而干等。
        synthJobs.clear()
        synthIdByIndex.clear()
        val id = "spk_${System.currentTimeMillis()}_$utteranceIndex"
        val ok = tts.speak(text, id, rate, pitch)
        if (!ok) {
            _state.value = _state.value.copy(error = "语音合成失败，尝试了文件合成与直接朗读两条路径")
            skipCurrent()
            return
        }
        pendingSpeakId = id
    }

    private var pendingSpeakId: String? = null

    private fun startPlayback(file: File, u: Utterance?) {
        try {
            val mp = mediaPlayer ?: MediaPlayer().also { mediaPlayer = it }
            mp.reset()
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
                it.start()
            }
            mp.setOnCompletionListener { onPlaybackFinished(u) }
            mp.setOnErrorListener { _, _, _ -> true }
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
     */
    private fun applyPlaybackParams(mp: MediaPlayer, u: Utterance?) {
        val params = PlaybackParams()
        val wantSpeed = playbackSpeedFor(u)
        val wantPitch = playbackPitchFor(u)
        if (playbackSpeedSupported) {
            try {
                params.setSpeed(wantSpeed)
            } catch (e: Throwable) {
                playbackSpeedSupported = false
            }
        }
        if (playbackPitchSupported) {
            try {
                params.setPitch(wantPitch)
            } catch (e: Throwable) {
                playbackPitchSupported = false
            }
        }
        try {
            mp.playbackParams = params
        } catch (e: Throwable) {
            playbackSpeedSupported = false
            playbackPitchSupported = false
            return
        }
        if (playbackSpeedSupported) {
            val got: Float = try {
                mp.playbackParams.speed
            } catch (e: Throwable) {
                wantSpeed
            }
            if (got <= 0f || kotlin.math.abs(got - wantSpeed) > 0.01f) {
                playbackSpeedSupported = false
            }
        }
        if (playbackPitchSupported) {
            val got: Float = try {
                mp.playbackParams.pitch
            } catch (e: Throwable) {
                wantPitch
            }
            if (got <= 0f || kotlin.math.abs(got - wantPitch) > 0.01f) {
                playbackPitchSupported = false
            }
        }
    }

    /** 当前这条应该用多少倍速播放（标题稍慢一点） */
    private fun playbackSpeedFor(u: Utterance?): Float {
        val base = _state.value.speed.coerceIn(0.25f, 4.0f)
        return if (u != null && u.kind == UtteranceKind.TITLE) base * titleRate else base
    }

    /**
     * 当前这条应该用多少倍音调播放。
     *
     * 标题略低、对话略亮 —— 与 [SsmlBuilder.adjust] 的规则保持一致，
     * 只是把这份计算从「合成时」搬到了「播放时」。
     */
    private fun playbackPitchFor(u: Utterance?): Float {
        val base = _state.value.pitch.coerceIn(0.5f, 2.0f)
        val factor = when {
            u == null -> 1.0f
            u.kind == UtteranceKind.TITLE -> 0.98f
            u.kind == UtteranceKind.DIALOGUE -> 1.03f
            else -> 1.0f
        }
        return (base * factor).coerceIn(0.5f, 2.0f)
    }

    /** 当前正在朗读的那一条 */
    private fun currentUtterance(): Utterance? = utterances.getOrNull(utteranceIndex)

    private fun onPlaybackFinished(u: Utterance?) {
        speaking = false
        utteranceIndex += 1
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
        val pause = (u?.pauseAfterMs ?: 0).toLong()
        main.postDelayed({ pump() }, pause)
    }

    private fun onEngineDone(id: String) {
        main.post {
            if (id.startsWith("syn_")) {
                val job = synthJobs.remove(id) ?: return@post
                synthIdByIndex.remove(job.index)
                val u = utterances.getOrNull(job.index)
                if (job.index != utteranceIndex) {
                    // 只是预合成完成，文件已经落盘，等播到它时按 key 校验即可
                    prefetchAhead()
                    return@post
                }
                val plan = planFor(u ?: Utterance(), profile())
                if (plan.key != job.key) {
                    // 合成期间用户改了语速/音调：这份是旧参数的成品，按新参数重合成
                    if (ensureSynth(job.index, plan)) {
                        prefetchAhead()
                    } else {
                        speaking = false
                        _state.value = _state.value.copy(preparing = false)
                        fallbackSpeak(plan.text, plan.speed, plan.pitch)
                    }
                    return@post
                }
                if (cache.has(plan.key)) {
                    startPlayback(plan.file, u)
                } else {
                    speaking = false
                    _state.value = _state.value.copy(preparing = false)
                    fallbackSpeak(plan.text, plan.speed, plan.pitch)
                }
                prefetchAhead()
            } else if (id.startsWith("spk_")) {
                if (id != pendingSpeakId) return@post
                pendingSpeakId = null
                speaking = false
                onPlaybackFinished(utterances.getOrNull(utteranceIndex - 1))
            }
        }
    }

    private fun onEngineError(id: String) {
        main.post {
            if (id.startsWith("syn_")) {
                val job = synthJobs.remove(id) ?: return@post
                synthIdByIndex.remove(job.index)
                if (job.index != utteranceIndex) {
                    prefetchAhead()
                    return@post
                }
                speaking = false
                _state.value = _state.value.copy(preparing = false)
                val u = utterances.getOrNull(job.index)
                if (u != null) {
                    val plan = planFor(u, profile())
                    fallbackSpeak(plan.text, plan.speed, plan.pitch)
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

    private fun skipCurrent() {
        utteranceIndex += 1
        if (utteranceIndex >= utterances.size) {
            onChapterEnd()
        } else {
            main.postDelayed({ pump() }, 60L)
        }
    }

    private fun onChapterEnd() {
        speaking = false
        val next = _state.value.chapterIndex + 1
        if (next < chapters.size && settings.autoNextChapter) {
            loadChapter(next)
            main.postDelayed({ pump() }, 200L)
        } else {
            _state.value = _state.value.copy(playing = false, preparing = false)
            saveProgress(true)
            stopService()
        }
    }

    private fun stopSpeaking() {
        speaking = false
        // tts.stop() 会掐掉引擎队列里正在合成的任务，这些任务不会再回调，
        // 必须把记录清掉，否则下次播放会以为「还在合成」而干等。
        // 已经落盘但回调还没到的文件会由 WavCache 的完整性校验把关，半截文件不会被播放。
        synthJobs.clear()
        synthIdByIndex.clear()
        pendingSpeakId = null
        try {
            tts.stop()
        } catch (e: Throwable) {
            // 忽略
        }
        try {
            mediaPlayer?.pause()
        } catch (e: Throwable) {
            // 忽略
        }
        _state.value = _state.value.copy(preparing = false)
    }

    private fun saveProgress(finished: Boolean) {
        val b = book ?: return
        progressSaveCounter += 1
        if (!finished && progressSaveCounter % 5 != 0) return
        library.updateProgress(b.id, _state.value.chapterIndex, charDone, finished)
        persistSession()
    }

    private fun startService() {
        if (serviceStarted) return
        serviceStarted = true
        try {
            val intent = Intent(appContext, PlaybackService::class.java)
            ContextCompat.startForegroundService(appContext, intent)
        } catch (e: Throwable) {
            serviceStarted = false
        }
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
        stopSpeaking()
        try {
            mediaPlayer?.release()
        } catch (e: Throwable) {
            // 忽略
        }
        mediaPlayer = null
        worker.shutdownNow()
    }
}
