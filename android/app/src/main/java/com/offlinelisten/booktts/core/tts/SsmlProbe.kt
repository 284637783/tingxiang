package com.offlinelisten.booktts.core.tts

/**
 * 引擎对 SSML 标签的支持程度。
 *
 * 认标签的引擎：`<speak>` `<voice gender>` `<phoneme>` `<break>` 会被解析成语音指令。
 * 不认的引擎：**把标签当普通文字念出来** ——
 * `<speak>` 念成「speak 小于」，`</speak>` 念成「speak 大于」。
 *
 * 这就是「书里明明没有代码，却老是听到 speak 小于 / speak 大于」的来源：
 * 那些标签是**应用自己加上去的**，不是书里的内容。
 */
enum class SsmlSupport {
    /** 还没探测 —— 按「不支持」处理，宁可少一个功能也不让引擎念标签 */
    UNKNOWN,

    /** 支持，标签会被正确解析 */
    YES,

    /** 不支持，标签会被当文字念出来 */
    NO;

    /** 能不能放心把 SSML 标签发给引擎 */
    val usable: Boolean get() = this == YES

    /** 给界面看的一句话说明 */
    fun label(): String = when (this) {
        UNKNOWN -> "尚未检测"
        YES -> "支持"
        NO -> "不支持（标签会被念出来，已自动关闭）"
    }
}

/**
 * 探测引擎认不认 SSML。
 *
 * 做法：合成一段**我们真的会发出去的**标签文本，看音频有多长。
 *
 * - 引擎认标签 → 只念出中间那个「一」，大约 0.3 秒；
 * - 引擎不认 → 它会把「speak 小于」「voice gender equals male」
 *   「phoneme alphabet equals ipa」「break time equals 10 milliseconds」
 *   一股脑念出来，少说四五秒。
 *
 * 两者的差距足够大，用一个固定阈值就能稳稳分开。
 */
object SsmlProbe {

    /**
     * 探测用的文本。
     *
     * 故意把我们**真正会用到**的四种标签都放进去：
     * 只要有一种不被认，这次探测就会判成「不支持」，
     * 应用就干脆一个标签都不发 —— 宁可少用几个功能，也不能让引擎念标签。
     */
    const val PROBE_TEXT: String =
        "<speak><voice gender=\"male\">" +
            "<phoneme alphabet=\"ipa\" ph=\"yi\">一</phoneme>" +
            "<break time=\"10ms\"/>" +
            "</voice></speak>"

    /**
     * 音频超过这个时长（毫秒）就说明引擎把标签念出来了。
     *
     * 认标签时这段音频大约 0.3~0.6 秒；不认时至少四五秒。
     * 1.5 秒卡在中间，两边都留了足够的余量。
     */
    const val MAX_SUPPORTED_MS: Long = 1500L

    /**
     * 根据探测音频的时长给出结论。
     *
     * @param durationMs 探测音频的时长；null 表示测不出来
     */
    fun verdict(durationMs: Long?): SsmlSupport = when {
        durationMs == null -> SsmlSupport.UNKNOWN
        durationMs <= MAX_SUPPORTED_MS -> SsmlSupport.YES
        else -> SsmlSupport.NO
    }
}
