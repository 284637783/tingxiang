package com.offlinelisten.booktts.core.tts

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.io.File
import java.util.Locale

/**
 * 系统 TTS 引擎封装。
 *
 * 设计要点：
 *  - 只用 Android 框架自带的 TextToSpeech，不内置任何语音模型，完全离线
 *  - 优先选择「中文 + 不需要网络」的本地音色，保证飞行模式下可用
 *  - 语速 / 音调通过框架级 setSpeechRate / setPitch 下发，对各家引擎都生效
 *    （框架没有逐句参数接口，所以每次合成前先设置一次；因为上一句此刻已经
 *      是一个写完的 WAV 文件，改引擎参数不会影响它）
 */
class TtsEngine(private val context: Context) {

    private var tts: TextToSpeech? = null
    private val main = Handler(Looper.getMainLooper())
    private var initCallback: ((Boolean) -> Unit)? = null
    private var initRequested = false

    @Volatile
    var isReady: Boolean = false
        private set

    /** 失败原因（供 UI 展示） */
    @Volatile
    var failureReason: String = ""
        private set

    /** 当前 TTS 引擎标识，例如 com.google.android.tts */
    @Volatile
    var engineLabel: String = ""
        private set

    /** 当前音色标识 */
    @Volatile
    var voiceId: String = ""
        private set

    /** 可选音色列表，供设置页选择 */
    @Volatile
    var availableVoices: List<Voice> = emptyList()
        private set

    // ---------------------------------------------------------------- 内置神经语音

    /**
     * 内置的神经语音引擎（离线，AISHELL-3 VITS）。
     *
     * 为什么需要它：国产 ROM 的系统 TTS 引擎基本只带女声，而且
     * `setPitch` / `setSpeechRate` 这类设置要么被忽略、要么把声音压得发闷，
     * 听着仍然是女声 —— 用户反馈的「播放声音没有男声」就是这么来的。
     * 想给出**真正的男声**，只能自己带一个多说话人的神经模型。
     */
    private val neural = NeuralTts(context.applicationContext)

    /** 当前是否正在用内置神经语音合成 */
    @Volatile
    var usingNeural: Boolean = false
        private set

    /** 当前神经说话人编号（-1 表示没在用） */
    @Volatile
    var neuralSid: Int = -1
        private set

    /**
     * 当前引擎的合成是不是「天然就慢」。
     *
     * 系统引擎合成一句要 0.3~3 秒；内置神经语音要**真跑一次推理**，
     * 一段话可能要几十秒。
     *
     * 看门狗的「合成卡死」阈值必须按这个区分 —— 否则会把正常的慢合成当成卡死，
     * 一遍遍杀掉重来。表现出来就是**同一句话反复重播**，而且旧的那次推理
     * 还在后台跑，两个进程往同一个缓存文件里写，文件写坏了就走「直接朗读」兜底，
     * 于是同一句被念两遍。
     */
    val synthesisIsSlow: Boolean get() = usingNeural

    /** 内置神经语音是否已经就绪（模型解压并初始化完成） */
    val neuralAvailable: Boolean get() = neural.ready

    /** 内置神经语音的加载状态，供界面展示 */
    val neuralStatus: String get() = neural.status

    /**
     * 在后台准备内置神经语音（解压模型 + 初始化推理引擎）。
     *
     * 模型有几十兆，解压和初始化都要几秒，所以放在后台做，做完再回调。
     */
    fun prepareNeural(onReady: (Boolean) -> Unit) {
        neural.prepare { ok ->
            main.post { onReady(ok) }
        }
    }

    /**
     * 选中一个内置神经音色。
     *
     * @return 是否成功（模型没就绪时返回 false）
     */
    fun selectNeuralVoice(sid: Int): Boolean {
        if (!neural.ready) {
            voiceSwitchError = "内置神经语音还没准备好"
            return false
        }
        if (sid < 0 || sid >= NeuralSpeakers.TOTAL) {
            voiceSwitchError = "没有编号为 $sid 的说话人"
            return false
        }
        neuralSid = sid
        usingNeural = true
        // 内置神经语音只认纯文本，SSML 一律不发
        setSsmlSupport(SsmlSupport.NO)
        val name = NeuralSpeakers.voiceName(sid)
        voiceId = name
        actualVoiceName = name
        voiceSwitchError = ""
        return true
    }

    /** 内置神经音色的名字列表（精选的一批，男声 + 女声） */
    fun neuralVoiceNames(): List<String> =
        (NeuralSpeakers.CURATED_MALE + NeuralSpeakers.CURATED_FEMALE).map {
            NeuralSpeakers.voiceName(it)
        }

    /**
     * 合成到文件（内置神经语音）。
     *
     * 神经合成不是「排队」的接口，而是一次真实的推理，所以放到后台线程做，
     * 做完再回调 onUtteranceDone —— 对上层来说和系统引擎的行为完全一致。
     */
    private fun neuralSynthesizeToFile(
        text: String,
        file: File,
        utteranceId: String,
        speed: Float
    ): Boolean {
        val sid = neuralSid
        if (sid < 0 || !neural.ready) return false
        return neural.synthesizeToFile(
            text = text,
            sid = sid,
            speed = speed,
            file = file,
            onDone = { onUtteranceDone?.invoke(utteranceId) },
            onError = { onUtteranceError?.invoke(utteranceId) }
        )
    }

    /**
     * 直接朗读（内置神经语音）。
     *
     * 这条路是「合成到文件」失败时的兜底：神经语音这边其实可以合成，
     * 只是要临时落一个文件再播。
     */
    private fun neuralSpeak(text: String, utteranceId: String, speed: Float): Boolean {
        val sid = neuralSid
        if (sid < 0 || !neural.ready) return false
        return neural.speak(text, sid, speed) {
            onUtteranceDone?.invoke(utteranceId)
        }
    }

    /** 可用语音引擎列表，供设置页选择 */
    @Volatile
    var availableEngines: List<TtsEngineInfo> = emptyList()
        private set

    var onUtteranceDone: ((String) -> Unit)? = null
    var onUtteranceError: ((String) -> Unit)? = null

    // ---------------------------------------------------------------- SSML 支持探测

    /**
     * 当前引擎认不认 SSML 标签。
     *
     * 认的引擎会把 `<speak>` `<voice gender>` `<phoneme>` `<break>` 解析成语音指令；
     * 不认的引擎**把标签名当普通文字念出来** —— `<speak>` 就是「speak 小于」，
     * `</speak>` 就是「speak 大于」。
     *
     * 用户听到的「书里怎么老是冒出 speak 小于 / speak 大于」就是这么来的：
     * 那些标签是**应用自己加上去的**，跟书里的内容没关系。
     *
     * 所以这里主动探测一次，不认就绝不发标签。
     */
    @Volatile
    var ssmlSupport: SsmlSupport = SsmlSupport.UNKNOWN
        private set

    /** 探测结果出来时回调（主线程），上层用来刷新界面 */
    var onSsmlSupportChanged: ((SsmlSupport) -> Unit)? = null

    private var ssmlProbeId: String? = null
    private var ssmlProbeFile: File? = null

    /**
     * 探测当前引擎是否支持 SSML。
     *
     * 合成一段带标签的短音频，量一下时长：引擎要是把标签念出来了，
     * 时长会明显变长。结论会写进 [ssmlSupport]，并回调 [onSsmlSupportChanged]。
     */
    fun probeSsmlSupport() {
        if (usingNeural) {
            // 内置神经语音是自己跑推理的，只认纯文本
            setSsmlSupport(SsmlSupport.NO)
            return
        }
        val t = tts ?: return
        if (!isReady) return
        val f = File(context.cacheDir, "ssml-probe.wav")
        try {
            if (f.exists()) f.delete()
        } catch (e: Throwable) {
            // 忽略
        }
        val id = "probe_ssml_${System.currentTimeMillis()}"
        ssmlProbeId = id
        ssmlProbeFile = f
        try {
            val params = Bundle()
            params.putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, id)
            if (t.synthesizeToFile(SsmlProbe.PROBE_TEXT, params, f, id) != TextToSpeech.SUCCESS) {
                ssmlProbeId = null
                ssmlProbeFile = null
            }
        } catch (e: Throwable) {
            ssmlProbeId = null
            ssmlProbeFile = null
        }
    }

    private fun setSsmlSupport(value: SsmlSupport) {
        if (ssmlSupport == value) return
        ssmlSupport = value
        main.post { onSsmlSupportChanged?.invoke(value) }
    }

    /** 探测音频回来了：量时长、定结论。 */
    private fun finishSsmlProbe() {
        val f = ssmlProbeFile
        ssmlProbeId = null
        ssmlProbeFile = null
        val dur = try {
            f?.let { WavProbe.durationMs(it) }
        } catch (e: Throwable) {
            null
        }
        setSsmlSupport(SsmlProbe.verdict(dur))
        try {
            f?.delete()
        } catch (e: Throwable) {
            // 忽略
        }
    }

    fun init(onReady: (Boolean) -> Unit) {
        if (initRequested) {
            onReady(isReady)
            return
        }
        initRequested = true
        initCallback = onReady
        try {
            tts = TextToSpeech(context.applicationContext) { status ->
                // 回调可能在构造函数返回前触发，用 Handler 延后一拍再配置引擎
                main.post { configure(status) }
            }
        } catch (e: Throwable) {
            isReady = false
            failureReason = "TTS 初始化失败：${e.message ?: e.javaClass.simpleName}"
            initCallback?.invoke(false)
            initCallback = null
        }
    }

    private fun configure(status: Int) {
        val t = tts
        if (status != TextToSpeech.SUCCESS || t == null) {
            isReady = false
            failureReason = "系统没有可用的 TTS 引擎，请先在系统设置里安装/启用语音引擎"
            initCallback?.invoke(false)
            initCallback = null
            return
        }
        try {
            t.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            // 中文：优先简体
            var lang = t.setLanguage(Locale.SIMPLIFIED_CHINESE)
            if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) {
                lang = t.setLanguage(Locale.CHINA)
            }
            if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) {
                lang = t.setLanguage(Locale.CHINESE)
            }
            engineLabel = try { t.defaultEngine ?: "" } catch (e: Throwable) { "" }
            refreshEngines(t)
            refreshVoices(t)
            refreshActualVoice(t)
            t.setOnUtteranceProgressListener(progressListener)
            isReady = true
            // 引擎好了就探一次 SSML —— 认不认标签，决定了后面会不会听到
            // 「speak 小于」「speak 大于」这种莫名其妙的东西。
            probeSsmlSupport()
        } catch (e: Throwable) {
            isReady = false
            failureReason = "TTS 配置失败：${e.message ?: e.javaClass.simpleName}"
        }
        initCallback?.invoke(isReady)
        initCallback = null
    }

    /** 刷新可用引擎列表 */
    private fun refreshEngines(t: TextToSpeech) {
        val fromTts = TtsEngines.listFromTts(t)
        val fromPackages = TtsEngines.listFromPackages(context)
        availableEngines = TtsEngines.merge(fromTts, fromPackages)
    }

    private fun refreshVoices(t: TextToSpeech) {        val all: List<Voice> = try {
            t.voices?.toList() ?: emptyList()
        } catch (e: Throwable) {
            emptyList()
        }
        availableVoices = all
        val zh = all.filter { it.locale.language == "zh" || it.locale.language == "cmn" }
        val local = zh.filter { !it.isNetworkConnectionRequired }
        val chosen = local.firstOrNull() ?: zh.firstOrNull()
        if (chosen != null) {
            applyVoice(t, chosen)
        }
    }

    /** 引擎实际在用的音色名 —— 与「我们希望引擎用的」区分开 */
    @Volatile
    var actualVoiceName: String = ""
        private set

    /** 最近一次切换音色的失败原因（供界面提示） */
    @Volatile
    var voiceSwitchError: String = ""
        private set

    /** 最近一次实际下发给引擎的语速（供诊断展示） */
    @Volatile
    var lastAppliedRate: Float = 1.0f
        private set

    /** 引擎是否真的接受了 setSpeechRate —— 有些 ROM 引擎会直接忽略它 */
    @Volatile
    var rateSettingSucceeded: Boolean = true
        private set

    /** 读取引擎当前真正生效的音色 */
    private fun refreshActualVoice(t: TextToSpeech) {
        actualVoiceName = try {
            t.voice?.name ?: ""
        } catch (e: Throwable) {
            ""
        }
    }

    /**
     * 让引擎切到指定音色。
     *
     * 这里有两个坑，都必须处理：
     *
     *  1. `setVoice` 返回的是**状态码**，不是布尔。引擎不认这个音色时会返回 ERROR。
     *     早期版本把这个返回值丢了，还照样把「当前音色」改成新名字 ——
     *     结果缓存键变了、界面显示也变了，**引擎其实还在用旧音色**，
     *     重新合成出来的还是同一个人，听起来就是「切换音色毫无变化」。
     *  2. 不少引擎要求**先把语言切到该音色所在地区**，setVoice 才会被接受。
     *
     * @return 是否真的切成功
     */
    private fun applyVoice(t: TextToSpeech, v: Voice): Boolean {
        // 先对齐语言，部分引擎不这么做会拒绝 setVoice
        if (v.locale.language == "zh" || v.locale.language == "cmn") {
            try {
                t.setLanguage(v.locale)
            } catch (e: Throwable) {
                // 忽略
            }
        }
        val ok = try {
            t.setVoice(v) == TextToSpeech.SUCCESS
        } catch (e: Throwable) {
            false
        }
        refreshActualVoice(t)
        if (!ok) {
            voiceSwitchError = "引擎拒绝了音色「${v.name}」"
            return false
        }
        // 有些引擎 setVoice 返回成功却没真的换，用 getVoice 复核一遍
        if (actualVoiceName.isNotEmpty() && actualVoiceName != v.name) {
            voiceSwitchError = "引擎没有实际切换到「${v.name}」"
            return false
        }
        voiceSwitchError = ""
        voiceId = v.name
        return true
    }

    /**
     * 切换音色。
     *
     * 名字是内置神经音色（「神经男声 #69」）时切到内置引擎，
     * 其余按原来的逻辑在系统引擎里找。
     *
     * 切不成功时**不会**修改当前音色记录 —— 否则缓存键会和引擎实际用的音色对不上。
     */
    fun selectVoice(name: String): Boolean {
        val sid = NeuralSpeakers.sidOf(name)
        if (sid != null) {
            return selectNeuralVoice(sid)
        }
        val t = tts ?: return false
        val v = availableVoices.firstOrNull { it.name == name } ?: run {
            voiceSwitchError = "引擎里没有名为「$name」的音色"
            return false
        }
        val ok = applyVoice(t, v)
        if (ok) {
            // 切回系统引擎了，把神经引擎的状态复位
            usingNeural = false
            neuralSid = -1
            // 之前用的是内置神经语音（判成不支持 SSML），现在换回系统引擎要重新探一次
            if (ssmlSupport == SsmlSupport.NO) probeSsmlSupport()
        }
        return ok
    }

    /**
     * 切换到另一个已安装的语音引擎。
     *
     * 这样就能直接用上手机里装的讯飞语记 / 讯飞有声等第三方引擎的音色
     * （京东读书离线朗读走的正是这条路），或者换用 ROM 预装的高质量自研引擎。
     *
     * 实现方式是用**带引擎名的构造函数重建实例** —— 这是官方推荐的做法；
     * setEngineByPackageName 从 API 14 起就被标记废弃了。
     *
     * 重建是异步的，结果通过 [onResult] 回调返回（主线程）。
     *
     * Android 11 起，调用第三方引擎需要用户在系统设置里给本应用授权，
     * 没授权时这里会返回 false，需要引导用户去「文字转语音输出」设置页。
     */
    fun switchEngine(packageName: String, onResult: (Boolean) -> Unit) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) {
            onResult(false)
            return
        }
        main.post {
            try {
                tts?.shutdown()
            } catch (e: Throwable) {
                // 忽略
            }
            tts = null
            isReady = false
            availableVoices = emptyList()
            availableEngines = emptyList()
            voiceId = ""
            engineLabel = ""
            failureReason = ""
            // 换引擎等于换一整套音色，内置神经语音的状态也要复位
            usingNeural = false
            neuralSid = -1
            // 新引擎的 SSML 能力要重新探
            setSsmlSupport(SsmlSupport.UNKNOWN)
            try {
                val listener = TextToSpeech.OnInitListener { status ->
                    main.post enginePost@{
                        if (status != TextToSpeech.SUCCESS) {
                            isReady = false
                            failureReason = "语音引擎「$pkg」启动失败"
                            onResult(false)
                            return@enginePost
                        }
                        configure(status)
                        // 指定的引擎没装或被禁用时，系统会悄悄退回默认引擎 —— 这里要识别出来
                        val loaded = try {
                            tts?.defaultEngine ?: ""
                        } catch (e: Throwable) {
                            ""
                        }
                        val ok = isReady && loaded == pkg
                        if (!ok) {
                            failureReason = "系统没有启用「$pkg」，已退回默认引擎"
                        }
                        onResult(ok)
                    }
                }
                tts = TextToSpeech(context.applicationContext, listener, pkg)
            } catch (e: Throwable) {
                isReady = false
                failureReason = "切换语音引擎失败：${e.message ?: e.javaClass.simpleName}"
                onResult(false)
            }
        }
    }

    /**
     * 合成到文件。调用成功只代表「已排队」，文件写完后会回调 onUtteranceDone(id)。
     */
    fun synthesizeToFile(
        text: String,
        file: File,
        utteranceId: String,
        rate: Float,
        pitch: Float
    ): Boolean {
        // 内置神经语音走另一条路：它没有「排队合成」的接口，
        // 而是真的跑一次推理，所以内部是后台线程 + 完成后回调。
        if (usingNeural) {
            return neuralSynthesizeToFile(text, file, utteranceId, rate)
        }
        val t = tts ?: return false
        if (!isReady) return false
        return try {
            val r = rate.coerceIn(0.1f, 3.0f)
            lastAppliedRate = r
            // setSpeechRate 返回的是状态码。部分 ROM 引擎直接忽略它（返回成功但语速不变），
            // 这里至少把「引擎收不收」记下来，供诊断面板展示。
            rateSettingSucceeded = t.setSpeechRate(r) == TextToSpeech.SUCCESS
            t.setPitch(pitch.coerceIn(0.1f, 3.0f))
            if (file.exists()) file.delete()
            val params = Bundle()
            params.putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
            t.synthesizeToFile(text, params, file, utteranceId) == TextToSpeech.SUCCESS
        } catch (e: Throwable) {
            false
        }
    }

    /** 退化路径：直接朗读（没有文件缓存时使用） */
    fun speak(text: String, utteranceId: String, rate: Float, pitch: Float): Boolean {
        if (usingNeural) {
            return neuralSpeak(text, utteranceId, rate)
        }
        val t = tts ?: return false
        if (!isReady) return false
        return try {
            t.setSpeechRate(rate.coerceIn(0.1f, 3.0f))
            t.setPitch(pitch.coerceIn(0.1f, 3.0f))
            val params = Bundle()
            t.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId) == TextToSpeech.SUCCESS
        } catch (e: Throwable) {
            false
        }
    }

    /**
     * 试听一段样例文本。
     *
     * 用 QUEUE_FLUSH 直接打断当前朗读，纯粹是给用户对比音色用的。
     * 试听用的 utteranceId 以 preview_ 开头，播放层会当成无关回调忽略掉。
     */
    fun preview(text: String) {
        val t = tts ?: return
        try {
            val params = Bundle()
            val id = "preview_${System.currentTimeMillis()}"
            params.putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, id)
            t.speak(text, TextToSpeech.QUEUE_FLUSH, params, id)
        } catch (e: Throwable) {
            // 忽略
        }
    }

    /** 试听结束后要恢复的音色 */
    private var previewRestoreVoice: Voice? = null

    /**
     * 用**指定音色**试听一段样例文本，播完自动恢复原来的音色。
     *
     * 音色好不好听，光看名字是看不出来的，必须能直接听。
     * 试听时临时换音色，播完还原 —— 这样既不会误改用户的设置，
     * 也不会让引擎停留在被试听的音色上影响后续朗读。
     */
    fun previewWithVoice(name: String, text: String) {
        // 内置神经音色：直接合成一段播出来（不改动当前选中的音色）
        val sid = NeuralSpeakers.sidOf(name)
        if (sid != null) {
            if (!neural.ready) {
                voiceSwitchError = "内置神经语音还没准备好"
                return
            }
            neural.speak(text, sid, 1.0f) {}
            return
        }
        val t = tts ?: return
        val v = availableVoices.firstOrNull { it.name == name }
        if (v == null) {
            preview(text)
            return
        }
        val current = try {
            t.voice
        } catch (e: Throwable) {
            null
        }
        val ok = try {
            t.setVoice(v) == TextToSpeech.SUCCESS
        } catch (e: Throwable) {
            false
        }
        if (!ok) {
            // 这个引擎连试听都换不动，如实告诉上层
            voiceSwitchError = "引擎拒绝了音色「${v.name}」"
            preview(text)
            return
        }
        previewRestoreVoice = current
        preview(text)
    }

    /** 试听结束后把音色还原回去 */
    private fun restorePreviewVoice() {
        val v = previewRestoreVoice ?: return
        previewRestoreVoice = null
        try {
            tts?.setVoice(v)
        } catch (e: Throwable) {
            // 忽略
        }
        refreshActualVoice(tts ?: return)
    }

    fun stop() {
        // 停止时把试听的临时音色也还原
        previewRestoreVoice = null
        try {
            tts?.stop()
        } catch (e: Throwable) {
            // 忽略
        }
        // 内置神经语音的「直接朗读」用的是它自己的播放器，
        // 系统引擎的 stop() 管不到 —— 不单独停的话，暂停和切书都停不下声音。
        try {
            neural.stopSpeaking()
        } catch (e: Throwable) {
            // 忽略
        }
    }

    fun shutdown() {
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (e: Throwable) {
            // 忽略
        }
        tts = null
        isReady = false
    }

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            // 合成到文件时不会走这里，保留接口
        }

        override fun onDone(utteranceId: String?) {
            utteranceId?.let { id ->
                // 试听结束后把临时音色还原回去
                if (id.startsWith("preview_")) {
                    main.post { restorePreviewVoice() }
                }
                // SSML 探测任务：自己处理完就不要再往上抛了
                if (id == ssmlProbeId) {
                    finishSsmlProbe()
                    return@let
                }
                onUtteranceDone?.invoke(id)
            }
        }

        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun onError(utteranceId: String?) {
            utteranceId?.let { id ->
                if (id == ssmlProbeId) {
                    ssmlProbeId = null
                    ssmlProbeFile = null
                    // 测不出来 = 不知道 = 按不支持处理（安全第一）
                    setSsmlSupport(SsmlSupport.UNKNOWN)
                    return@let
                }
                onUtteranceError?.invoke(id)
            }
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            utteranceId?.let { id ->
                if (id == ssmlProbeId) {
                    ssmlProbeId = null
                    ssmlProbeFile = null
                    setSsmlSupport(SsmlSupport.UNKNOWN)
                    return@let
                }
                onUtteranceError?.invoke(id)
            }
        }
    }
}
