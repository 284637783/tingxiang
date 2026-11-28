package com.offlinelisten.booktts.core.parser

/**
 * HTML / XHTML → 纯文本。
 *
 * EPUB 正文是 XHTML，DOCX/FB2/MOBI 也有大量 HTML 片段，统一在这里处理。
 * 实现要点：先去掉 script/style/head/注释，再把块级标签换成换行，最后剥掉剩余标签并解码实体。
 */
object HtmlText {

    /** 块级边界的占位符：先标记，最后才还原成换行 */
    private const val BLOCK_MARK = "\u0001"

    private val SCRIPT_RE = Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE)
    private val STYLE_RE = Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE)
    private val HEAD_RE = Regex("<head[\\s\\S]*?</head>", RegexOption.IGNORE_CASE)
    private val COMMENT_RE = Regex("<!--[\\s\\S]*?-->")
    private val BR_RE = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
    private val BLOCK_END_RE =
        Regex("</(p|div|li|h[1-6]|blockquote|tr|section|article|td|dd|dt|figcaption|hr)>", RegexOption.IGNORE_CASE)
    private val BLOCK_START_RE =
        Regex("<(p|div|li|h[1-6]|blockquote|tr|section|article|td|dd|dt|figcaption|pre)[^>]*>", RegexOption.IGNORE_CASE)
    private val HR_RE = Regex("<hr\\s*/?>", RegexOption.IGNORE_CASE)
    private val TAG_RE = Regex("<[^>]+>")
    private val TRAILING_SPACE_RE = Regex("[ \\t]+\n")
    private val MULTI_SPACE_RE = Regex("[ \\t]{2,}")
    private val MULTI_NEWLINE_RE = Regex("\n{3,}")
    private val HEADING_RE = Regex("<h[1-3][^>]*>([\\s\\S]{0,200}?)</h[1-3]>", RegexOption.IGNORE_CASE)
    private val TITLE_TAG_RE = Regex("<title[^>]*>([\\s\\S]{0,200}?)</title>", RegexOption.IGNORE_CASE)
    private val IMG_ALT_RE = Regex("<img[^>]*alt=\"([^\"]{0,200})\"[^>]*>", RegexOption.IGNORE_CASE)
    private val ENTITY_RE = Regex("&(#x?[0-9a-fA-F]+|[a-zA-Z][a-zA-Z0-9]*);")

    /**
     * 把 HTML 转成适合朗读的纯文本：块级元素转换为换行，剥掉所有标签。
     */
    fun toPlainText(html: String): String {
        var t = html
        t = SCRIPT_RE.replace(t, "")
        t = STYLE_RE.replace(t, "")
        t = HEAD_RE.replace(t, "")
        t = COMMENT_RE.replace(t, "")
        t = BR_RE.replace(t, BLOCK_MARK)
        t = BLOCK_END_RE.replace(t, BLOCK_MARK)
        t = BLOCK_START_RE.replace(t, BLOCK_MARK)
        t = HR_RE.replace(t, BLOCK_MARK)
        t = TAG_RE.replace(t, "")
        t = decodeEntities(t)
        // 源文件里的排版折行不是段落边界：先换成空格。
        // 中文之间的空格随后由 Normalizer 的 CJK 规则去掉，英文单词则保持分隔。
        // 若保留这些换行，句中会插入 520ms 的生硬停顿，听起来像在读报表。
        t = t.replace("\r\n", " ").replace("\n", " ").replace("\r", " ")
        t = t.replace(BLOCK_MARK, "\n")
        t = TRAILING_SPACE_RE.replace(t, "\n")
        t = MULTI_SPACE_RE.replace(t, " ")
        t = MULTI_NEWLINE_RE.replace(t, "\n\n")
        return t.trim()
    }

    /**
     * 提取正文里的第一个标题（h1~h3），用于没有目录的电子书兜底命名章节。
     */
    fun firstHeading(html: String): String {
        val m = HEADING_RE.find(html)
        if (m != null) {
            val text = toPlainText(m.groupValues[1])
            if (text.isNotEmpty() && text.length <= 80) {
                return text
            }
        }
        val t = TITLE_TAG_RE.find(html)
        if (t != null) {
            val text = toPlainText(t.groupValues[1])
            if (text.isNotEmpty() && text.length <= 80) {
                return text
            }
        }
        return ""
    }

    /**
     * 提取图片的 alt 文本（部分 TXT/EPUB 把正文存在 alt 里，属于极端兼容处理）。
     */
    fun imageAlts(html: String): String {
        val out = ArrayList<String>()
        val matches = IMG_ALT_RE.findAll(html)
        for (m in matches) {
            val alt = decodeEntities(m.groupValues[1]).trim()
            if (alt.isNotEmpty()) {
                out.add(alt)
            }
        }
        return out.joinToString("\n")
    }

    /**
     * 实体反转义：支持 &amp; &lt; &gt; &quot; &apos; &nbsp; 以及 &#NNN; / &#xHH; 数字实体。
     */
    fun decodeEntities(text: String): String {
        if (!text.contains('&')) {
            return text
        }
        return ENTITY_RE.replace(text) { m ->
            decodeEntity(m.groupValues[1]) ?: m.value
        }
    }

    private fun decodeEntity(entity: String): String? {
        when (entity) {
            "amp" -> return "&"
            "lt" -> return "<"
            "gt" -> return ">"
            "quot" -> return "\""
            "apos" -> return "'"
            "nbsp", "ensp", "emsp", "thinsp" -> return " "
            "hellip" -> return "…"
            "mdash" -> return "—"
            "ndash" -> return "–"
            "ldquo" -> return "“"
            "rdquo" -> return "”"
            "lsquo" -> return "‘"
            "rsquo" -> return "’"
            "middot" -> return "·"
            "bull" -> return "•"
            "copy" -> return "©"
            "reg" -> return "®"
            "trade" -> return "™"
            "laquo" -> return "«"
            "raquo" -> return "»"
            "times" -> return "×"
            "divide" -> return "÷"
            "deg" -> return "°"
            "euro" -> return "€"
            "pound" -> return "£"
            "yen" -> return "¥"
            "sect" -> return "§"
            "para" -> return "¶"
        }
        if (entity.startsWith("#")) {
            val isHex = entity.length > 1 && (entity[1] == 'x' || entity[1] == 'X')
            val digits = if (isHex) entity.substring(2) else entity.substring(1)
            val code = try {
                if (isHex) digits.toInt(16) else digits.toInt(10)
            } catch (e: NumberFormatException) {
                return null
            }
            if (code > 0 && code <= 0x10FFFF && code !in 0xD800..0xDFFF) {
                return String(Character.toChars(code))
            }
        }
        return null
    }
}
