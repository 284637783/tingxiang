package com.offlinelisten.booktts.core.parser

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentInformation
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper

/**
 * PDF 解析器（基于 PdfBox-Android）。
 *
 * 与 ArkTS 版的差异：
 *  - ArkTS 版自己解 FlateDecode + 自己解 ToUnicode CMap；这里交给 PdfBox 处理
 *    （中文 PDF 的 CMap 解析是 PdfBox 的强项，自研实现容易漏字）。
 *  - 章节切分沿用 ArkTS 版的思路：先按"第X章"标题切；切不出结构就按页分组。
 *  - 封面：ArkTS 版不提取 PDF 封面，这里同样不提取（cover 保持为 null），
 *    需要封面时由上层用 PdfBox 的渲染接口单独生成。
 */
object PdfParser {

    private val MULTI_SPACE_RE = Regex("[ \\t]{2,}")
    private val MULTI_NEWLINE_RE = Regex("\n{3,}")

    fun parse(data: ByteArray, fileName: String): ParsedBook {
        val fallbackTitle = PathUtil.baseNameOf(fileName)

        if (!PdfBoxInit.isInitialized()) {
            return ParsedBook(
                title = fallbackTitle,
                fileName = fileName,
                format = "pdf",
                notes = listOf("PDF 解析器未初始化：请先调用 PdfBoxInit.ensure(context)")
            )
        }

        // 内存模式加载：PDDocument.load(byte[]) 走 MemoryUsageSetting.setupMainMemoryOnly()
        val document: PDDocument = try {
            PDDocument.load(data)
        } catch (e: InvalidPasswordException) {
            return ParsedBook(
                title = fallbackTitle,
                fileName = fileName,
                format = "pdf",
                notes = listOf("PDF 已加密，无法解析")
            )
        } catch (e: LinkageError) {
            return ParsedBook(
                title = fallbackTitle,
                fileName = fileName,
                format = "pdf",
                notes = listOf("PDF 运行库加载失败：" + (e.message ?: e.javaClass.simpleName))
            )
        } catch (e: Throwable) {
            return ParsedBook(
                title = fallbackTitle,
                fileName = fileName,
                format = "pdf",
                notes = listOf("PDF 解析失败：" + (e.message ?: e.javaClass.simpleName))
            )
        }

        try {
            val pageCount = document.numberOfPages
            val stripper = PDFTextStripper()
            val pageTexts = ArrayList<String>()
            for (i in 1..pageCount) {
                stripper.setStartPage(i)
                stripper.setEndPage(i)
                val pageText = try {
                    stripper.getText(document)
                } catch (e: Throwable) {
                    ""
                }
                pageTexts.add(pageText)
            }

            val all = pageTexts.joinToString("\n\n")
            val cleaned = MULTI_NEWLINE_RE.replace(MULTI_SPACE_RE.replace(all, " "), "\n\n").trim()

            if (cleaned.length < 30) {
                return ParsedBook(
                    title = fallbackTitle,
                    fileName = fileName,
                    format = "pdf",
                    notes = listOf("该 PDF 没有可提取的文字层（可能是扫描件/图片型 PDF），离线环境无法做 OCR")
                )
            }
            if (!looksLikeText(cleaned)) {
                return ParsedBook(
                    title = fallbackTitle,
                    fileName = fileName,
                    format = "pdf",
                    notes = listOf("该 PDF 的文字编码无法识别（多为扫描件或特殊字体子集），建议先转成 TXT/EPUB 再导入")
                )
            }

            // 元数据
            var title = ""
            var author = ""
            val info: PDDocumentInformation? = document.documentInformation
            if (info != null) {
                val t = info.title?.trim()
                val a = info.author?.trim()
                if (!t.isNullOrEmpty()) title = t
                if (!a.isNullOrEmpty()) author = a
            }

            // 章节切分：优先按"第X章"标题，切不出结构则按页分组（沿用 ArkTS 版思路）
            val byTitle = ChapterSplitter.split(cleaned)
            val chapters: List<ParsedChapter> =
                if (byTitle.size >= 2) byTitle else groupPages(pageTexts)

            return ParsedBook(
                title = if (title.isNotEmpty()) title else fallbackTitle,
                author = author,
                chapters = chapters,
                cover = null,
                coverExt = "jpeg",
                fileName = fileName,
                format = "pdf",
                totalChars = chapters.sumOf { it.charCount }
            )
        } catch (e: Throwable) {
            return ParsedBook(
                title = fallbackTitle,
                fileName = fileName,
                format = "pdf",
                notes = listOf("PDF 解析失败：" + (e.message ?: e.javaClass.simpleName))
            )
        } finally {
            try {
                document.close()
            } catch (e: Throwable) {
                // 关闭失败不影响结果
            }
        }
    }

    /** 每 4 页合成一章（对应 ArkTS 版的 groupPages） */
    private fun groupPages(pageTexts: List<String>): List<ParsedChapter> {
        val chapters = ArrayList<ParsedChapter>()
        val perChapter = 4
        var i = 0
        var offset = 0
        while (i < pageTexts.size) {
            val end = minOf(pageTexts.size, i + perChapter)
            val sb = StringBuilder()
            for (k in i until end) {
                sb.append(pageTexts[k]).append("\n\n")
            }
            val body = sb.toString().trim()
            chapters.add(
                ParsedChapter(
                    index = chapters.size,
                    title = "第 ${i + 1}-${end} 页",
                    content = body,
                    charCount = body.length,
                    startOffset = offset
                )
            )
            offset += body.length
            i = end
        }
        if (chapters.isEmpty()) {
            chapters.add(
                ParsedChapter(
                    index = 0,
                    title = "正文",
                    content = "",
                    charCount = 0,
                    startOffset = 0
                )
            )
        }
        return chapters
    }

    /** 简单判断抽出来的文本是不是像人话 */
    private fun looksLikeText(text: String): Boolean {
        val sample = text.substring(0, minOf(text.length, 2000))
        var printable = 0
        for (ch in sample) {
            val c = ch.code
            if (c == 9 || c == 10 || c == 13 || (c in 32..126) || (c in 0x4E00..0x9FFF)) {
                printable++
            }
        }
        return printable.toDouble() / maxOf(1, sample.length) > 0.85
    }
}
