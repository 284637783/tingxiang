package com.offlinelisten.booktts.core.text

/**
 * 文本归一化：把各种来源的电子书文本整理成"适合朗读"的形态。
 *
 * 处理要点：
 *  1. 清掉零宽字符、软连字符等不可见垃圾字符
 *  2. 全角转半角（数字/字母），保留中文标点
 *  3. 去掉 EPUB 换行造成的汉字之间空格
 *  4. 统一引号/破折号/省略号等符号
 *  5. 按需剔除括号补充说明、代码块、脚注
 *
 * 逐行对应 ArkTS：entry/src/main/ets/core/text/Normalizer.ets
 */

private const val CJK = "\\u4e00-\\u9fff\\u3400-\\u4dbf"

private val ZERO_WIDTH = Regex("[\\u200B-\\u200D\\uFEFF\\u2060\\u00AD]")
private val FULLWIDTH = Regex("[\\uFF01-\\uFF5E]")
// 用前瞻而不是把右侧汉字一起吃掉，这样连续多个空格也能全部合并：
// "你 好 吗" → "你好吗"（老写法只能得到 "你好 吗"，会留下一个多余空格）
private val CJK_SPACE = Regex("([$CJK])[ \\t]+(?=[$CJK])")
// 「第二章 分岔口」这类标题里的空格是有意义的，不能被合并汉字的规则吃掉
private val KEEP_SPACE = Regex("([章节回卷部篇集话幕折])([ \\t]+)(?=[$CJK])")
private val MULTI_SPACE = Regex("[ \\t]{2,}")
private val TRAILING_SPACE = Regex("[ \\t]+$", RegexOption.MULTILINE)
private val BOLD_MARK = Regex("\\*\\*([^*\\n]{1,200})\\*\\*")
private val ITALIC_MARK = Regex("(?<![*\\w])\\*([^*\\n]{1,200})\\*(?![*\\w])")
private val UNDERLINE_MARK = Regex("__([^_\\n]{1,200})__")
private val STRIKE_MARK = Regex("~~([^~\\n]{1,200})~~")
private val LINK_MARK = Regex("\\[([^\\]\\n]{1,200})\\]\\([^\\)\\n]{0,300}\\)")
private val CODE_FENCE = Regex("^[ \\t]*```[\\s\\S]*?^[ \\t]*```[ \\t]*$", RegexOption.MULTILINE)
private val INDENT_CODE = Regex("^(?: {4,}|\\t{2,})[^\\n]*\\n?", RegexOption.MULTILINE)
private val ANNOTATION = Regex("<aside[\\s\\S]*?</aside>", RegexOption.IGNORE_CASE)
private val EPUB_NOTE = Regex(
    "<(?:epub:)?(?:note|footnote|endnote)[\\s\\S]*?</(?:epub:)?(?:note|footnote|endnote)>",
    RegexOption.IGNORE_CASE
)
private val CN_BRACKET = Regex("[（(【\\[［]([^）)】\\]］]{0,200})[）)】\\]］]")
private val MULTI_NEWLINE = Regex("\n{3,}")
private val ASCII_QUOTE = Regex("\"")
private val TERMINAL_PUNCT = Regex("[。！？!?；;，,、…\\s]+$")
private val NOISE_DOTS = Regex("[.．·]{5,}")
private val NOISE_UNDERLINE = Regex("_{5,}")
private val NOISE_DASH = Regex("-{5,}")
private val PAGE_NUMBER = Regex("^\\d{1,4}$")

/** 归一化主入口 */
object Normalizer {

    fun normalizeText(raw: String, settings: TextSettings): String {
        if (raw.isEmpty()) {
            return ""
        }
        var text: String = raw
        text = text.replace("\r\n", "\n").replace("\r", "\n")
        text = ZERO_WIDTH.replace(text, "")
        if (settings.skipAnnotations) {
            text = ANNOTATION.replace(text, "")
            text = EPUB_NOTE.replace(text, "")
        }
        if (settings.skipCodeBlocks) {
            text = CODE_FENCE.replace(text, "")
            text = INDENT_CODE.replace(text, "")
        }
        text = FULLWIDTH.replace(text) { m ->
            ((m.value[0].code - 0xFEE0).toChar()).toString()
        }
        text = text.replace("　", " ")
        text = BOLD_MARK.replace(text, "$1")
        text = ITALIC_MARK.replace(text, "$1")
        text = UNDERLINE_MARK.replace(text, "$1")
        text = STRIKE_MARK.replace(text, "$1")
        text = LINK_MARK.replace(text, "$1")
        text = text.replace("&nbsp;", " ")
        text = text.replace("&amp;", "&")
        text = text.replace("&lt;", "<")
        text = text.replace("&gt;", ">")
        text = text.replace("&quot;", "\"")
        text = text.replace("&apos;", "'")
        text = normalizeQuotes(text)
        if (settings.skipBrackets) {
            text = CN_BRACKET.replace(text, "")
        }
        text = KEEP_SPACE.replace(text, "$1\u0000")
        text = CJK_SPACE.replace(text, "$1")
        text = text.replace("\u0000", " ")
        text = MULTI_SPACE.replace(text, " ")
        text = TRAILING_SPACE.replace(text, "")
        text = MULTI_NEWLINE.replace(text, "\n\n")
        return text.trim()
    }

    /** 统一引号：直角引号/英文引号 → 中文引号；保留内容 */
    fun normalizeQuotes(text: String): String {
        var out: String = text
        out = out.replace("「", "“").replace("」", "”")
        out = out.replace("『", "‘").replace("』", "’")
        // 成对的英文双引号 → 中文双引号
        var quoteOpen: Boolean = true
        out = ASCII_QUOTE.replace(out) {
            val ch: String = if (quoteOpen) "“" else "”"
            quoteOpen = !quoteOpen
            ch
        }
        return out
    }

    /** 去掉包裹在引号内的标记（用于判定对话句） */
    fun isWrappedByQuote(text: String): Boolean {
        val t: String = text.trim()
        if (t.length < 2) {
            return false
        }
        val head: String = t[0].toString()
        val tail: String = t[t.length - 1].toString()
        return (head == "“" && tail == "”") || (head == "‘" && tail == "’")
    }

    /** 去掉首尾引号，保留正文 */
    fun stripQuotes(text: String): String {
        var t: String = text.trim()
        if (t.length >= 2) {
            val head: String = t[0].toString()
            val tail: String = t[t.length - 1].toString()
            if ((head == "“" && tail == "”") || (head == "‘" && tail == "’")) {
                t = t.substring(1, t.length - 1)
            }
        }
        return t
    }

    /** 去掉句末标点（用于计算停顿） */
    fun stripTerminalPunctuation(text: String): String {
        return TERMINAL_PUNCT.replace(text, "")
    }

    /** 判断是否是"目录/索引"类噪声行 */
    fun isNoiseLine(text: String): Boolean {
        val t: String = text.trim()
        if (t.isEmpty()) {
            return true
        }
        if (t.length > 120) {
            return false
        }
        // 大量连续的点或横线（页眉页脚、目录引导点）
        if (NOISE_DOTS.containsMatchIn(t) ||
            NOISE_UNDERLINE.containsMatchIn(t) ||
            NOISE_DASH.containsMatchIn(t)
        ) {
            return true
        }
        // 纯数字页码
        if (PAGE_NUMBER.matches(t)) {
            return true
        }
        return false
    }
}
