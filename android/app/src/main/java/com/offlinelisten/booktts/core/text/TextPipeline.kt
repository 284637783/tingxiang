package com.offlinelisten.booktts.core.text

/**
 * 文本管线总入口：原始章节文本 → 可朗读语句序列。
 *
 * 顺序很重要：
 *   归一化 → 数字中文化 → 多音字标注 → 断句
 * 数字提前中文化，是为了让断句器看不到小数点，避免把 "3.14" 切成两半。
 *
 * 逐行对应 ArkTS：entry/src/main/ets/core/text/TextPipeline.ets
 */

/**
 * 文本管线总入口。
 */
object TextPipeline {

    /**
     * 只做文本层面的处理（归一化 + 数字 + 多音字）
     *
     * @param contextBefore 紧挨在这段之前的原文（多音字跨段判定用）
     * @param contextAfter 紧挨在这段之后的原文（多音字跨段判定用）
     */
    fun prepareText(
        raw: String,
        settings: TextSettings,
        contextBefore: String = "",
        contextAfter: String = ""
    ): String {
        var text: String = Normalizer.normalizeText(raw, settings)
        if (settings.expandNumbers) {
            text = NumberReader.expandNumbers(text)
        }
        if (settings.correctPolyphone) {
            text = Polyphone.annotatePolyphones(text, contextBefore, contextAfter)
        }
        return text
    }

    /** 处理整章正文 */
    fun prepare(
        raw: String,
        settings: TextSettings,
        contextBefore: String = "",
        contextAfter: String = ""
    ): List<Utterance> {
        val prepared: String = prepareText(raw, settings, contextBefore, contextAfter)
        return Segmenter.segmentText(prepared, settings)
    }

    /** 处理章节（标题 + 正文），标题单独作为一条语句 */
    fun prepareChapter(title: String, content: String, settings: TextSettings): List<Utterance> {
        val list: MutableList<Utterance> = prepare(content, settings).toMutableList()
        val titleText: String = prepareText(title, settings)
        if (titleText.isNotEmpty()) {
            list.add(0, Segmenter.makeTitleUtterance(titleText))
        }
        return list
    }
}
