package com.offlinelisten.booktts.core.tts

import com.offlinelisten.booktts.core.text.PinyinIpa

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
 * ## 做法：对比式探测
 *
 * 先合成一段**纯文本**量出这个引擎的基准速度，再合成一段**内容完全相同、
 * 只是多了标签**的文本，比较两者的时长比。
 *
 *  - 引擎认标签 → 两段几乎一样长，比值接近 1；
 *  - 引擎不认 → 它会把「phoneme alphabet equals ipa」这类标签内容念出来，
 *    比值一下子变成好几倍。
 *
 * ## 为什么不能只看绝对时长
 *
 * 早期版本用的是固定阈值（1.5 秒）。但**引擎冷启动第一次合成本来就慢**，
 * 慢引擎很可能超过这个阈值，于是被误判成「不支持」。
 * 误判的后果很实际：多音字纠偏从此再也不会生效（那需要 `<phoneme>` 标签），
 * 用户听到的永远是引擎自己猜的读音 —— 「重」「行」「长」这类字就会读错。
 *
 * 改成对比式之后，引擎慢多少，带标签的那段也跟着慢多少，**比值不变**，
 * 判定就准了。
 */
object SsmlProbe {

    /**
     * 基准文本：只念一个「重」。
     *
     * 用「重」是因为它是多音字 —— 应用算出来要读 **chóng**，
     * 正好能用同一个字去试 `<phoneme>` 到底管不管用。
     * 音素串就用应用真正会下发的那个（`PinyinIpa.toIpa("chóng")`），
     * **测的就是将来真发出去的东西**。
     */
    const val PLAIN_TEXT: String = "重"

    /**
     * 核心标签：`<speak>` + `<phoneme>`。
     *
     * 这两个是**多音字纠偏**的命脉：只有 `<phoneme>` 能指定读音，
     * 而 `<phoneme>` 又必须放在 `<speak>` 里才稳妥。
     *
     * 音素串故意用**真正的 IPA**（而不是 "yi" 这种简单串）：
     * 万一引擎把 `ph` 当普通文字念出来，
     * 「t͡ʂʰʊŋ˧˥」念出来明显比一个「重」长得多，
     * 这样才能被时长比判定为「不支持」。
     * 用简单串就可能量不出来（念成 "why" 也就半秒）。
     */
    val CORE_TEXT: String = buildString {
        // 兜底：万一拼音转 IPA 出不来（不该发生），至少别发一个空的 ph
        val ipa: String = PinyinIpa.toIpa("chóng").ifEmpty { "t͡ʂʰʊŋ" }
        append("<speak><phoneme alphabet=\"ipa\" ph=\"")
        append(ipa)
        append("\">")
        append(PLAIN_TEXT)
        append("</phoneme></speak>")
    }

    /**
     * 附加标签：`<voice gender>` + `<break>`。
     *
     * 这两个是锦上添花（换男声 / 插入停顿）。
     * 有的引擎认 `<phoneme>` 却不认 `<voice gender>`（Google 的 TTS 就是这种），
     * 所以**分开探测**：不能因为 `<voice gender>` 不被认，就把 `<phoneme>` 一起关掉。
     */
    val EXTRA_TEXT: String =
        "<speak><voice gender=\"male\">" + PLAIN_TEXT + "<break time=\"10ms\"/></voice></speak>"

    /**
     * 判定阈值：带标签的音频不超过纯文本的多少倍，就算「标签被解析了」。
     *
     * 认标签时两段几乎一样长（比值 ≈ 1）；
     * 不认时标签内容被念出来，至少多出好几秒（比值 ≥ 5）。
     * 2.0 卡在中间，两边都留了足够余量。
     */
    const val MAX_RATIO: Double = 2.0

    /**
     * 绝对容差（毫秒）：多出来不到这么多，也算标签被解析了。
     *
     * 引擎把标签念出来至少要多三四秒（光是「phoneme alphabet equals ipa」
     * 就有一秒多），几百毫秒的差别只是合成抖动。
     */
    const val TOLERANCE_MS: Long = 600L

    /**
     * 根据两次合成的时长给出结论。
     *
     * @param taggedMs 带标签那次的时长；null 表示测不出来
     * @param plainMs 纯文本那次的时长；null 表示测不出来
     */
    fun verdict(taggedMs: Long?, plainMs: Long?): SsmlSupport {
        if (taggedMs == null || plainMs == null) {
            return SsmlSupport.UNKNOWN
        }
        if (plainMs <= 0L) {
            return SsmlSupport.UNKNOWN
        }
        // 只多了一点 → 标签被解析了
        if (taggedMs - plainMs <= TOLERANCE_MS) {
            return SsmlSupport.YES
        }
        // 比值在阈值以内 → 标签被解析了（慢引擎靠这条才不会被误判）
        if (taggedMs.toDouble() <= plainMs * MAX_RATIO) {
            return SsmlSupport.YES
        }
        return SsmlSupport.NO
    }
}
