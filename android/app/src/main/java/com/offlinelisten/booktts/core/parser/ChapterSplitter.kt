package com.offlinelisten.booktts.core.parser

/**
 * 章节切分：把一整本纯文本按"第X章"这类标题行切成章节。
 * TXT / MOBI / PDF 抽出来的正文都走这里，保证不同格式的章节体验一致。
 */
object ChapterSplitter {

    /** 单章最大字符数（没有章节结构时按此硬切） */
    const val HARD_SPLIT_SIZE: Int = 12000

    private val CHAPTER_HEAD = Regex(
        "^[ \\t　]*(?:" +
            "第[零一二三四五六七八九十百千万0-9]{1,12}[章节回卷部篇集话幕折]|" +
            "卷[零一二三四五六七八九十百千万0-9]{1,6}|" +
            "序[章言曲]?(?:\\s.*)?|" +
            "楔子(?:\\s.*)?|前言(?:\\s.*)?|引子(?:\\s.*)?|后记(?:\\s.*)?|尾声(?:\\s.*)?|番外(?:\\s.*)?|" +
            "chapter\\s+[0-9ivxlcdm]{1,8}[^\\n]{0,60}|" +
            "part\\s+[0-9ivxlcdm]{1,8}[^\\n]{0,60}" +
            ")[ \\t　]*$",
        RegexOption.IGNORE_CASE
    )

    private val ANY_CHAPTER = Regex(
        "^[ \\t　]*(第[零一二三四五六七八九十百千万0-9]{1,12}[章节回卷部篇集话幕折]|序[章言曲]?|楔子|前言|引子|后记|尾声|番外)[ \\t　]*"
    )

    private val ENDS_WITH_PUNCT = Regex("[。！？，,.!?]$")

    /**
     * 按标题行切分；切不出结构时按长度硬切，保证播放器永远有可用的章节。
     * 这是 TXT 解析器（以及 MOBI / PDF）的统一入口。
     */
    fun split(text: String): List<ParsedChapter> {
        if (text.isEmpty()) {
            return emptyList()
        }
        val lines = text.split('\n')
        val chapters = ArrayList<ParsedChapter>()
        var currentTitle = ""
        val buffer = ArrayList<String>()
        var index = 0

        fun flush() {
            val body = buffer.joinToString("\n").trim()
            buffer.clear()
            if (body.isEmpty() && currentTitle.isEmpty()) {
                currentTitle = ""
                return
            }
            val idx = index++
            val title = if (currentTitle.isNotEmpty()) currentTitle else "第 $idx 节"
            chapters.add(
                ParsedChapter(
                    index = idx,
                    title = title,
                    content = body,
                    charCount = body.length
                )
            )
            currentTitle = ""
        }

        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                buffer.add("")
                continue
            }
            if (CHAPTER_HEAD.containsMatchIn(trimmed)) {
                flush()
                currentTitle = trimmed
                continue
            }
            if (trimmed.length <= 40 && ANY_CHAPTER.containsMatchIn(trimmed) &&
                !ENDS_WITH_PUNCT.containsMatchIn(trimmed)
            ) {
                flush()
                currentTitle = trimmed
                continue
            }
            buffer.add(line)
        }
        flush()

        val cleaned = dropTocChapters(chapters)
        if (cleaned.size == 1 && cleaned[0].content.length > HARD_SPLIT_SIZE) {
            return hardSplit(cleaned[0])
        }
        // 重新编号并补上正文偏移（章节起始处在全文中的字符位置）
        var offset = 0
        return cleaned.mapIndexed { i, c ->
            val updated = c.copy(index = i, startOffset = offset)
            offset += c.charCount
            updated
        }
    }

    /** 去掉"目录页"：内容几乎全是标题行且正文极少 */
    private fun dropTocChapters(chapters: List<ParsedChapter>): List<ParsedChapter> {
        val out = ArrayList<ParsedChapter>()
        for (c in chapters) {
            if (c.content.length < 400 && c.title.isNotEmpty()) {
                val lines = c.content.split('\n')
                var titleLike = 0
                var bodyLike = 0
                for (raw in lines) {
                    val l = raw.trim()
                    if (l.isEmpty()) {
                        continue
                    }
                    if (ANY_CHAPTER.containsMatchIn(l)) {
                        titleLike++
                    } else if (l.length > 30) {
                        bodyLike++
                    }
                }
                if (titleLike >= 4 && bodyLike <= 1) {
                    continue
                }
            }
            out.add(c)
        }
        return out
    }

    private fun hardSplit(source: ParsedChapter): List<ParsedChapter> {
        val out = ArrayList<ParsedChapter>()
        val content = source.content
        val partCount = maxOf(1, Math.ceil(content.length.toDouble() / HARD_SPLIT_SIZE).toInt())
        for (i in 0 until partCount) {
            val start = i * HARD_SPLIT_SIZE
            val end = minOf(content.length, (i + 1) * HARD_SPLIT_SIZE)
            val part = if (end > start) content.substring(start, end) else ""
            out.add(
                ParsedChapter(
                    index = i,
                    title = if (partCount == 1) source.title else "第 ${i + 1} 部分",
                    content = part,
                    charCount = part.length,
                    startOffset = start
                )
            )
        }
        return out
    }
}
