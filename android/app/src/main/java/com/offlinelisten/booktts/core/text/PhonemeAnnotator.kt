package com.offlinelisten.booktts.core.text

/**
 * 多音字标记 → 语音引擎标记（Android 专用）。
 *
 * Polyphone.annotatePolyphones 输出的 [=pinyin] 是管线内部标记，
 * Android 语音引擎不认识它，必须在这里改写或删除，否则会被当成字面文本念出来。
 *
 * 标记本身位于被标注字符之前，因此 [=pinyin]字 要整体处理：
 *   - toPhonemeMarkup: → <phoneme alphabet="ipa" ph="...">字</phoneme>
 *   - stripMarkers:    → 字
 */

/** [=pinyin] 标记 */
private val MARKER = Regex("\\[=([a-zA-Zāáǎàēéěèīíǐìōóǒòūúǔùǖǘǚǜüv]+)\\]")

/**
 * 多音字标记处理。
 */
object PhonemeAnnotator {

    /** 把文本中的 [=pinyin]标记改写为 <phoneme alphabet="ipa" ph="...">字</phoneme> */
    fun toPhonemeMarkup(text: String): String {
        if (text.isEmpty()) {
            return text
        }
        val sb = StringBuilder()
        var last = 0
        for (m in MARKER.findAll(text)) {
            sb.append(text, last, m.range.first)
            last = m.range.last + 1
            if (last >= text.length) {
                // 标记后面没有字了，直接丢弃标记
                continue
            }
            val ch = text[last]
            val ipa = PinyinIpa.toIpa(m.groupValues[1])
            if (ipa.isEmpty()) {
                // 拼音无法识别 → 退化为只保留汉字
                sb.append(ch)
            } else {
                sb.append("<phoneme alphabet=\"ipa\" ph=\"").append(ipa).append("\">")
                sb.append(ch).append("</phoneme>")
            }
            last++
        }
        sb.append(text, last, text.length)
        return sb.toString()
    }

    /** 把文本中的 [=pinyin]标记彻底删除，只保留汉字 */
    fun stripMarkers(text: String): String {
        return MARKER.replace(text, "")
    }
}
