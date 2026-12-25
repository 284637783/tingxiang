package com.offlinelisten.booktts.core.store

import android.content.Context
import android.content.SharedPreferences
import com.offlinelisten.booktts.core.text.TextSettings

/**
 * 用户设置（SharedPreferences 持久化）。
 */
class SettingsStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("offlinelisten_settings", Context.MODE_PRIVATE)

    /** 全局语速倍率 0.5 - 2.0 */
    var speed: Float
        get() = prefs.getFloat(KEY_SPEED, 1.0f)
        set(v) = prefs.edit().putFloat(KEY_SPEED, v.coerceIn(0.5f, 2.0f)).apply()

    /** 全局音调倍率 0.5 - 2.0 */
    var pitch: Float
        get() = prefs.getFloat(KEY_PITCH, 1.0f)
        set(v) = prefs.edit().putFloat(KEY_PITCH, v.coerceIn(0.5f, 2.0f)).apply()

    /** 音量 0.0 - 1.0 */
    var volume: Float
        get() = prefs.getFloat(KEY_VOLUME, 1.0f)
        set(v) = prefs.edit().putFloat(KEY_VOLUME, v.coerceIn(0.0f, 1.0f)).apply()

    /** 使用 SSML 标签（部分引擎支持，效果因引擎而异） */
    var useSsml: Boolean
        get() = prefs.getBoolean(KEY_USE_SSML, false)
        set(v) = prefs.edit().putBoolean(KEY_USE_SSML, v).apply()

    /**
     * 多音字纠偏（依赖引擎支持 <phoneme>）。
     *
     * 默认**开**：只要引擎认 <phoneme>，纠偏就会自动生效；
     * 引擎不认时这个开关不起作用（应用会按纯文本朗读）。
     */
    var usePhoneme: Boolean
        get() = prefs.getBoolean(KEY_USE_PHONEME, true)
        set(v) = prefs.edit().putBoolean(KEY_USE_PHONEME, v).apply()

    /**
     * 句尾优化：去掉送给引擎的文本末尾的句末标点。
     *
     * 引擎读到句末标点会给最后一个字套上句末语调，汉字的声调轮廓被改动，
     * 听着就是「每句话结尾那个字声调很怪」。
     * 去掉之后该有的换气由段落停顿补上。
     */
    var stripSentenceEnd: Boolean
        get() = prefs.getBoolean(KEY_STRIP_SENTENCE_END, true)
        set(v) = prefs.edit().putBoolean(KEY_STRIP_SENTENCE_END, v).apply()

    /** 阿拉伯数字转中文读法 */
    var expandNumbers: Boolean
        get() = prefs.getBoolean(KEY_EXPAND_NUMBERS, true)
        set(v) = prefs.edit().putBoolean(KEY_EXPAND_NUMBERS, v).apply()

    /** 多音字标注（仅在 usePhoneme 打开时才有实际效果） */
    var correctPolyphone: Boolean
        get() = prefs.getBoolean(KEY_POLYPHONE, true)
        set(v) = prefs.edit().putBoolean(KEY_POLYPHONE, v).apply()

    /** 跳过 EPUB 注释/脚注 */
    var skipAnnotations: Boolean
        get() = prefs.getBoolean(KEY_SKIP_ANNOT, true)
        set(v) = prefs.edit().putBoolean(KEY_SKIP_ANNOT, v).apply()

    /** 跳过括号补充说明 */
    var skipBrackets: Boolean
        get() = prefs.getBoolean(KEY_SKIP_BRACKETS, false)
        set(v) = prefs.edit().putBoolean(KEY_SKIP_BRACKETS, v).apply()

    /**
     * 跳过代码块。
     *
     * 代码念出来是纯噪音：「if (speak < 100)」「for (i = 0; i < n; i++)」这类内容
     * 一个字都听不出意思，`<` `>` 还会被念成「小于」「大于」。
     * 技术书听书时基本都要跳过；小说则完全没有影响（书里没有代码块）。
     *
     * 识别两种写法：``` 围起来的代码块，以及用四个以上空格 / 两个以上制表符缩进的行。
     */
    var skipCodeBlocks: Boolean
        get() = prefs.getBoolean(KEY_SKIP_CODE, true)
        set(v) = prefs.edit().putBoolean(KEY_SKIP_CODE, v).apply()

    var paragraphPauseMs: Int
        get() = prefs.getInt(KEY_PARAGRAPH_PAUSE, 300)
        set(v) = prefs.edit().putInt(KEY_PARAGRAPH_PAUSE, v.coerceIn(0, 3000)).apply()

    /**
     * 停顿倍率（0.5 ~ 2.0），统一缩放段落停顿。
     *
     * 早期版本还有「句末」「逗号」两个独立停顿，但它们已经被引擎接管了：
     * 整段文本交给引擎一次合成后，句间停顿由引擎依据标点自行决定，
     * 比在音频文件之间插固定静音自然得多。现在只保留段落级的换气停顿。
     */
    var pauseScale: Float
        get() = prefs.getFloat(KEY_PAUSE_SCALE, 1.0f)
        set(v) = prefs.edit().putFloat(KEY_PAUSE_SCALE, v.coerceIn(0.5f, 2.0f)).apply()

    /** 自动播下一章 */
    var autoNextChapter: Boolean
        get() = prefs.getBoolean(KEY_AUTO_NEXT, true)
        set(v) = prefs.edit().putBoolean(KEY_AUTO_NEXT, v).apply()

    /** 睡眠定时（分钟，0 = 关闭） */
    var sleepTimerMinutes: Int
        get() = prefs.getInt(KEY_SLEEP_TIMER, 0)
        set(v) = prefs.edit().putInt(KEY_SLEEP_TIMER, v.coerceIn(0, 600)).apply()

    /** 选用的音色 */
    var voiceId: String
        get() = prefs.getString(KEY_VOICE, "") ?: ""
        set(v) = prefs.edit().putString(KEY_VOICE, v).apply()

    /**
     * 选用的语音引擎包名；空表示用系统默认引擎。
     *
     * 手机里装了讯飞语记 / 讯飞有声等第三方引擎时，可以直接调用它们的音色，
     * 离线朗读的效果和京东读书是同一批声音。
     */
    var enginePackage: String
        get() = prefs.getString(KEY_ENGINE_PKG, "") ?: ""
        set(v) = prefs.edit().putString(KEY_ENGINE_PKG, v).apply()

    /**
     * 音色是否由用户手动固定。
     *
     * false = 自动（跟随播音风格挑选音色）；true = 用户在列表里亲自选过，就一直用它。
     * 这个标记必须单独存：早期版本把「自动挑中的音色」也写进了 voiceId，
     * 导致之后切换播音风格再也不换音色，男声预设于是始终用着第一次挑到的女声。
     */
    var voicePinned: Boolean
        get() = prefs.getBoolean(KEY_VOICE_PINNED, false)
        set(v) = prefs.edit().putBoolean(KEY_VOICE_PINNED, v).apply()

    /**
     * 是否用**平台播放层**做变调（`MediaPlayer.setPlaybackParams` 的 pitch）。
     *
     * 引擎侧的 `TextToSpeech.setPitch` 是引擎全局设置，很多 ROM 引擎压根不认
     * （表现出来就是「选了男播音员，声音一点没变，还是女声」）。
     * 放到播放层就与引擎无关，一定生效，改音调也不用重新合成。
     *
     * 万一某台机器播放层也不支持变调，可以关掉这个开关，退回引擎变调。
     */
    var playbackPitch: Boolean
        get() = prefs.getBoolean(KEY_PLAYBACK_PITCH, true)
        set(v) = prefs.edit().putBoolean(KEY_PLAYBACK_PITCH, v).apply()

    /**
     * 播放新歌时**自动联网**搜索歌词。
     *
     * 默认**开** —— 装了就能用，不用先点一下「搜歌词」。
     * 换到没有本地歌词的歌曲时，会在后台搜一次并把歌词存下来；
     * 本地已有的不重复搜，搜过没找到的这次运行内不再搜。
     *
     * 不想让应用联网的话，在播放器里把这个开关关掉即可，
     * 歌词改用「导入 .lrc」或「粘贴歌词」。
     */
    var autoLyrics: Boolean
        get() = prefs.getBoolean(KEY_AUTO_LYRICS, true)
        set(v) = prefs.edit().putBoolean(KEY_AUTO_LYRICS, v).apply()

    /**
     * 用户为当前音色标注的性别：auto（自动判断）/ male（男声）/ female（女声）。
     *
     * 有些引擎的音色名完全看不出性别（如「音色1」「中文语音」），这时可以让用户
     * 直接告诉应用这个音色是男是女，播音风格就能挑对音色了。
     */
    var voiceGender: String
        get() = prefs.getString(KEY_VOICE_GENDER, "auto") ?: "auto"
        set(v) = prefs.edit().putString(KEY_VOICE_GENDER, v).apply()

    /**
     * **按音色名**保存的性别标注。
     *
     * 早期版本只有一个「当前音色的性别」，而且每次切换音色都会被重置成 auto ——
     * 用户好不容易标好的「这个是男声」，换个音色就没了，于是永远找不到男声音色。
     *
     * 现在按音色名分别记住：标一次就一直有效，播音风格也能据此挑到正确的性别。
     * 存储格式：每行 `音色名<TAB>性别`。
     */
    fun voiceGenderFor(name: String): String? {
        val raw = prefs.getString(KEY_VOICE_GENDERS, "") ?: ""
        for (line in raw.split('\n')) {
            val idx = line.indexOf('\t')
            if (idx <= 0) continue
            if (line.substring(0, idx) == name) return line.substring(idx + 1)
        }
        return null
    }

    /** 全部性别标注：音色名 -> male/female */
    fun allVoiceGenders(): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        val raw = prefs.getString(KEY_VOICE_GENDERS, "") ?: ""
        for (line in raw.split('\n')) {
            val idx = line.indexOf('\t')
            if (idx <= 0) continue
            map[line.substring(0, idx)] = line.substring(idx + 1)
        }
        return map
    }

    /** 给某个音色标注性别；key 为 auto / male / female，auto 表示取消标注 */
    fun setVoiceGenderFor(name: String, key: String) {
        if (name.isEmpty()) return
        val map = LinkedHashMap<String, String>()
        val raw = prefs.getString(KEY_VOICE_GENDERS, "") ?: ""
        for (line in raw.split('\n')) {
            val idx = line.indexOf('\t')
            if (idx <= 0) continue
            map[line.substring(0, idx)] = line.substring(idx + 1)
        }
        if (key == "auto") {
            map.remove(name)
        } else {
            map[name] = key
        }
        val out = map.entries.joinToString("\n") { "${it.key}\t${it.value}" }
        prefs.edit().putString(KEY_VOICE_GENDERS, out).apply()
        // 当前音色的标注同步一份，兼容旧逻辑
        if (name == voiceId) {
            voiceGender = if (key == "auto") "auto" else key
        }
    }

    /** 选用的播音风格预设 id */
    var presetId: String
        get() = prefs.getString(KEY_PRESET, "neutral") ?: "neutral"
        set(v) = prefs.edit().putString(KEY_PRESET, v).apply()

    /**
     * 音量增强档位：0 = 关闭，1 = 标准，2 = 增强。
     *
     * TTS 引擎输出的是「讲话用的音量」（峰值一般只到 -10 ~ -20 dBFS），
     * 而音乐是按满刻度做的。同一个系统音量下听，
     * 听享就比别的音乐播放器小一大截（车机蓝牙上尤其明显）。
     *
     * 打开后，每一段合成音频都会被拉到人声播报的常规响度。
     *
     * 档位会进缓存键：改了档位必须重新合成，否则播的还是老电平的老音频。
     */
    var boostMode: Int
        get() {
            // v1.10.13 用的是开关（true/false），这里做一次迁移
            if (!prefs.getBoolean(KEY_BOOST_LEVEL, true)) return 0
            return prefs.getInt(KEY_BOOST_MODE, 1)
        }
        set(v) {
            val mode = v.coerceIn(0, 2)
            prefs.edit()
                .putInt(KEY_BOOST_MODE, mode)
                .putBoolean(KEY_BOOST_LEVEL, mode > 0)
                .apply()
        }

    // ------------------------------------------------------------ 阅读模式

    /** 正文字号（sp） */
    var readerFontSize: Int
        get() = prefs.getInt(KEY_READER_FONT, 18)
        set(v) = prefs.edit().putInt(KEY_READER_FONT, v.coerceIn(12, 30)).apply()

    /** 行距倍数（1.3 ~ 2.2） */
    var readerLineSpacing: Float
        get() = prefs.getFloat(KEY_READER_SPACING, 1.6f)
        set(v) = prefs.edit().putFloat(KEY_READER_SPACING, v.coerceIn(1.2f, 2.4f)).apply()

    /** 阅读主题：paper / green / gray / dark */
    var readerTheme: String
        get() = prefs.getString(KEY_READER_THEME, "paper") ?: "paper"
        set(v) = prefs.edit().putString(KEY_READER_THEME, v).apply()

    /** 生成用于朗读管线的文本设置 */
    fun textSettings(): TextSettings = TextSettings(
        skipBrackets = skipBrackets,
        skipCodeBlocks = skipCodeBlocks,
        skipAnnotations = skipAnnotations,
        expandNumbers = expandNumbers,
        correctPolyphone = correctPolyphone,
        paragraphPauseMs = paragraphPauseMs,
        pauseScale = pauseScale
    )

    companion object {
        private const val KEY_SPEED = "speed"
        private const val KEY_PITCH = "pitch"
        private const val KEY_VOLUME = "volume"
        private const val KEY_USE_SSML = "use_ssml"
        private const val KEY_USE_PHONEME = "use_phoneme"
        private const val KEY_STRIP_SENTENCE_END = "strip_sentence_end"
        private const val KEY_EXPAND_NUMBERS = "expand_numbers"
        private const val KEY_POLYPHONE = "correct_polyphone"
        private const val KEY_SKIP_ANNOT = "skip_annotations"
        private const val KEY_SKIP_BRACKETS = "skip_brackets"
        private const val KEY_SKIP_CODE = "skip_code_blocks"
        private const val KEY_PARAGRAPH_PAUSE = "paragraph_pause"
        private const val KEY_PAUSE_SCALE = "pause_scale"
        private const val KEY_AUTO_NEXT = "auto_next"
        private const val KEY_SLEEP_TIMER = "sleep_timer"
        private const val KEY_VOICE = "voice_id"
        private const val KEY_ENGINE_PKG = "engine_package"
        private const val KEY_VOICE_PINNED = "voice_pinned"
        private const val KEY_VOICE_GENDER = "voice_gender"
        private const val KEY_VOICE_GENDERS = "voice_genders"
        private const val KEY_PLAYBACK_PITCH = "playback_pitch"
        private const val KEY_AUTO_LYRICS = "auto_lyrics"
        private const val KEY_PRESET = "preset_id"
        private const val KEY_BOOST_LEVEL = "boost_level"
        private const val KEY_BOOST_MODE = "boost_mode"
        private const val KEY_READER_FONT = "reader_font"
        private const val KEY_READER_SPACING = "reader_spacing"
        private const val KEY_READER_THEME = "reader_theme"
    }
}
