package com.offlinelisten.booktts.core.text

import java.util.Locale

/**
 * SSML / 韵律构造器（Android 适配版）。
 *
 * 与鸿蒙版的差异（有意为之）：
 *  - 鸿蒙版用 [=pinyin] 原生标注、多音字不需要额外处理；Android 引擎不认这个标记，
 *    所以这里要么改写成 <phoneme alphabet="ipa" ph="...">，要么彻底删掉。
 *  - Android 侧要输出完整 <speak>…</speak>，停顿才能交给引擎；
 *    useSsml=false 时必须返回纯文本（停顿由播放层按 pauseAfterMs 自行控制）。
 *
 * 逐行对应 ArkTS：entry/src/main/ets/core/text/SsmlBuilder.ets
 */

/** 全局语音参数（用户在设置页调节） */
data class VoiceProfile(
    /** 语速倍率 0.5 - 2.0 */
    val speed: Float = 1.0f,
    /** 音量 0.0 - 1.0 */
    val volume: Float = 1.0f,
    /** 音调倍率 0.5 - 2.0 */
    val pitch: Float = 1.0f,
    /** 是否插入显式停顿标签 */
    val useBreaks: Boolean = true,
    /** 标题朗读时的减速比例 */
    val titleRate: Float = 0.94f,
    /** 对话的音调微调（正数=更亮） */
    val dialoguePitch: Float = 0.03f,
    /** 是否把多音字标记改写成 <phoneme> 标签 */
    val usePhoneme: Boolean = false,
    /** 是否输出 SSML（<speak>/<break>/<prosody>） */
    val useSsml: Boolean = false,
    /**
     * 是否去掉送给引擎的文本末尾的句末标点。
     *
     * 引擎读到句末标点会给最后一个字套上句末语调，汉字的声调轮廓被改动，
     * 听着就是「每句话结尾那个字声调很怪」。
     * 去掉之后由播放层的段落停顿补上该有的换气。
     */
    val stripSentenceEnd: Boolean = true,
    /**
     * 请求引擎使用指定性别的音色："male" / "female" / null。
     *
     * 只在开启 SSML 时生效 —— 走 `<voice gender="male">` 这个标准标签。
     * 认这个标签的引擎会直接换一条**真正的男声**；
     * 不认的引擎会忽略它，表现和现在一样（靠变调模拟）。
     * 所以它只是一次尝试，不会带来负面影响。
     */
    val voiceGender: String? = null,
)

/** 逐句的语音参数 */
data class SpeechAdjust(
    val speed: Float = 1.0f,
    val volume: Float = 1.0f,
    val pitch: Float = 1.0f,
)

private val ELLIPSIS = Regex("(?:……|…|‥)+")
private val DASH = Regex("——|—+")
private val MULTI_SPACE = Regex("[ \\t]{2,}")

/**
 * 完整的 XML / HTML 标签。
 *
 * 尖括号单独换成空格是不够的 —— 标签**名字**会留下来被念出来。
 * 典型场景：书里举 SSML 的例子，`<speak>` 被念成「speak」；
 * `<voice gender="male">` 被念成「voice gender equals male」。
 *
 * 要求标签名以字母 / 斜杠 / 叹号开头，这样
 * 「a < b」这种数学里的不等号不会被误伤（它后面跟的是空格）。
 */
private val XML_TAG = Regex("<[A-Za-z/!?][^>]{0,300}>")

/**
 * SSML / 韵律构造器。
 */
object SsmlBuilder {

    /**
     * 生成送入 TTS 引擎的文本（含韵律标注）。
     */
    fun build(utterance: Utterance, profile: VoiceProfile): String {
        var text: String = sanitize(utterance.text)

        // 只要发了标签就必须包在 <speak> 里：
        // 认标签的引擎要靠它才知道后面是 SSML 而不是普通文本。
        // （<phoneme> 单独发出去有些引擎不认，会被当文字念出来。）
        val wrap: Boolean = profile.useSsml || profile.usePhoneme

        // 先把省略号/破折号换成停顿标签，**再**去掉末尾的句末标点。
        // 顺序反过来的话，末尾的「……」会先被当标点去掉，停顿就没了。
        if (wrap && profile.useBreaks) {
            text = ELLIPSIS.replace(text, "<break time=\"420ms\"/>")
            text = DASH.replace(text, "<break time=\"260ms\"/>")
        }

        // 去掉末尾的句末标点：引擎读到句末标点会给最后一个字套上句末语调，
        // 汉字的声调轮廓被改动，听着就是「每句话结尾那个字声调很怪」。
        // 必须在包 <speak> 之前做 —— 标点被包进去之后同样会触发句末语调。
        if (profile.stripSentenceEnd) {
            text = SentenceEnd.strip(text)
        }

        // 多音字标记：要么改写成 <phoneme>，要么彻底删掉，绝不能把 [=chóng] 念出来
        text = if (profile.usePhoneme) {
            PhonemeAnnotator.toPhonemeMarkup(text)
        } else {
            PhonemeAnnotator.stripMarkers(text)
        }

        if (wrap) {
            // 注意：这里**不**再输出 <prosody rate>。
            // 语速由播放层的 MediaPlayer.setPlaybackParams 承担（带音高保持、与引擎无关），
            // 再叠加 prosody 会变成双倍语速。
            //
            // <voice gender="..."> 是 SSML 的标准标签：请求引擎换一条**对应性别**的音色。
            // 认它的引擎能直接给出真正的男声；不认的引擎会忽略，
            // 表现和现在一样（靠变调模拟）—— 只是多一次尝试，没有副作用。
            val g = profile.voiceGender
            text = if (g == "male" || g == "female") {
                "<speak><voice gender=\"$g\">" + text + "</voice></speak>"
            } else {
                "<speak>" + text + "</speak>"
            }
        }
        return text
    }

    /**
     * 这一句的语速/音调/音量。
     *
     * **完全按用户设的来**，不再做逐句微调。
     *
     * 以前标题句会慢 6%（`titleRate`）、对话句的音调会亮 3%（`dialoguePitch`）。
     * 那个微调看着不起眼，但有两个坏处：
     *
     *  1. 用户把语速调成 1.5 之后它就跟着回来了 —— 同一本书里「标题比正文慢一点」，
     *     听着就是「**速度不稳定**」（用户实测反馈）；
     *  2. 微调会让播放参数偏离 1.0，播放器被迫走时间拉伸通道，电平掉一截
     *     （车机蓝牙上尤其明显，v1.10.13 修过一轮）。
     *
     * 「播音风格」预设的风格仍然保留 —— 切换预设时它会把倍率写进设置
     * （见 `PlayerController.setPreset`）。
     */
    fun adjust(utterance: Utterance, profile: VoiceProfile): SpeechAdjust {
        var speed: Float = profile.speed
        var volume: Float = profile.volume
        var pitch: Float = profile.pitch
        speed = clamp(speed, 0.5f, 2.0f)
        volume = clamp(volume, 0.0f, 1.0f)
        pitch = clamp(pitch, 0.5f, 2.0f)
        return SpeechAdjust(speed, volume, pitch)
    }

    /**
     * 清洗文本中会被 XML 解析器误判的字符。
     * 不做 &amp; 这类转义 —— 部分引擎会把转义序列当字面量读出来，
     * 所以这里直接把这类符号换成口语说法。
     */
    fun sanitize(text: String): String {
        var out: String = text
        // 先把完整的标签整块去掉，再处理剩下的散落尖括号。
        // 只换尖括号的话，标签名会留下来被念出来（<speak> → 「speak」）。
        out = XML_TAG.replace(out, " ")
        out = out.replace("<", " ")
        out = out.replace(">", " ")
        out = out.replace("&", "和")
        out = MULTI_SPACE.replace(out, " ")
        return out.trim()
    }

    /** 保留两位小数（与 ArkTS toFixed(2) 一致，且不受系统区域设置影响） */
    private fun formatRate(rate: Float): String {
        return String.format(Locale.US, "%.2f", rate)
    }

    private fun clamp(value: Float, min: Float, max: Float): Float {
        if (value < min) {
            return min
        }
        if (value > max) {
            return max
        }
        return value
    }
}
