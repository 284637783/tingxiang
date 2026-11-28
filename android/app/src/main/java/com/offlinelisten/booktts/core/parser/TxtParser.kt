package com.offlinelisten.booktts.core.parser

/**
 * TXT 解析器。
 *
 * 两大难点：
 *  1. 编码：中文 TXT 大量使用 GBK/GB18030，靠 Charset 探测
 *  2. 分章：交给 ChapterSplitter 按"第X章"切分；切不出就按长度硬切，
 *     保证播放器始终能给出可用的章节结构（而不是一整本当成一章）
 */
object TxtParser {

    fun parse(data: ByteArray, fileName: String): ParsedBook {
        return try {
            val book = ParsedBook(
                title = PathUtil.baseNameOf(fileName),
                fileName = fileName,
                format = "txt"
            )
            val text: String = Charset.detectAndDecode(data)
            val chapters: List<ParsedChapter> = ChapterSplitter.split(text)

            val notes = ArrayList<String>()
            if (chapters.size == 1 && chapters[0].title.contains("部分")) {
                notes.add("未识别到章节标题，已按长度自动分段")
            }

            ParsedBook(
                title = if (book.title.isNotEmpty()) book.title else "未命名电子书",
                chapters = chapters,
                fileName = fileName,
                format = "txt",
                totalChars = chapters.sumOf { it.charCount },
                notes = notes
            )
        } catch (e: Throwable) {
            ParsedBook(
                title = PathUtil.baseNameOf(fileName),
                fileName = fileName,
                format = "txt",
                notes = listOf("TXT 解析失败：" + (e.message ?: e.javaClass.simpleName))
            )
        }
    }
}
