package com.offlinelisten.booktts.core.parser

import java.io.ByteArrayInputStream
import java.io.StringReader
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.SAXParserFactory
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXParseException
import org.xml.sax.XMLReader
import org.xml.sax.helpers.DefaultHandler

/**
 * DOCX 解析器（OOXML）。
 * 读 word/document.xml，逐段提取 <w:t> 文本；书名/作者取 docProps/core.xml。
 */
object DocxParser {

    private val HEADING_NUM = Regex("^第[零一二三四五六七八九十百千万0-9]{1,12}[章节回卷部篇]")
    private val HEADING_WORD = Regex("^(序|楔子|前言|引子|后记|尾声|番外)")

    fun parse(data: ByteArray, fileName: String): ParsedBook {
        return try {
            val zip: Map<String, ByteArray> = readZipEntries(data)
            if (zip.isEmpty()) {
                ParsedBook(
                    title = PathUtil.baseNameOf(fileName),
                    fileName = fileName,
                    format = "docx",
                    notes = listOf("DOCX: 无法读取压缩包内容，文件可能已损坏")
                )
            } else {
                parseZip(zip, fileName)
            }
        } catch (e: Throwable) {
            ParsedBook(
                title = PathUtil.baseNameOf(fileName),
                fileName = fileName,
                format = "docx",
                notes = listOf("DOCX 解析失败：" + (e.message ?: e.javaClass.simpleName))
            )
        }
    }

    private fun parseZip(zip: Map<String, ByteArray>, fileName: String): ParsedBook {
        val docEntryName = zip.keys.firstOrNull { it == "word/document.xml" }
            ?: zip.keys.firstOrNull { it.endsWith("word/document.xml", ignoreCase = true) }
        if (docEntryName == null) {
            return ParsedBook(
                title = PathUtil.baseNameOf(fileName),
                fileName = fileName,
                format = "docx",
                notes = listOf("DOCX: 找不到 word/document.xml")
            )
        }
        val docXml = Charset.detectAndDecode(zip[docEntryName] ?: ByteArray(0))

        // 元数据
        var title = PathUtil.baseNameOf(fileName)
        var author = ""
        val coreBytes = zip["docProps/core.xml"]
        if (coreBytes != null) {
            val coreDoc = parseXml(Charset.detectAndDecode(coreBytes))
            if (coreDoc != null) {
                val t = elementsByLocalName(coreDoc.documentElement, "title").firstOrNull()
                    ?.textContent?.trim()
                if (!t.isNullOrEmpty()) {
                    title = t
                }
                val c = elementsByLocalName(coreDoc.documentElement, "creator").firstOrNull()
                    ?.textContent?.trim()
                if (!c.isNullOrEmpty()) {
                    author = c
                }
            }
        }

        // 正文分段
        val paragraphs: List<String> = extractParagraphs(docXml)

        // 以标题样式切章
        val chapters = ArrayList<ParsedChapter>()
        var currentTitle = ""
        val buffer = ArrayList<String>()
        var index = 0
        var offset = 0

        fun flush() {
            val body = buffer.joinToString("\n").trim()
            buffer.clear()
            if (body.isEmpty() && currentTitle.isEmpty()) {
                currentTitle = ""
                return
            }
            val idx = index++
            val name = if (currentTitle.isNotEmpty()) currentTitle else "第 $idx 节"
            chapters.add(
                ParsedChapter(
                    index = idx,
                    title = name,
                    content = body,
                    charCount = body.length,
                    startOffset = offset
                )
            )
            offset += body.length
            currentTitle = ""
        }

        for (p in paragraphs) {
            if (p.isEmpty()) {
                continue
            }
            if (isHeading(p) && p.length <= 60) {
                flush()
                currentTitle = p
                continue
            }
            buffer.add(p)
        }
        flush()

        if (chapters.isEmpty()) {
            val body = paragraphs.joinToString("\n")
            chapters.add(
                ParsedChapter(
                    index = 0,
                    title = if (title.isNotEmpty()) title else "正文",
                    content = body,
                    charCount = body.length,
                    startOffset = 0
                )
            )
        }

        return ParsedBook(
            title = if (title.isNotEmpty()) title else "未命名电子书",
            author = author,
            chapters = chapters,
            fileName = fileName,
            format = "docx",
            totalChars = chapters.sumOf { it.charCount }
        )
    }

    /** 粗判标题段：以"第X章"开头，或序/楔子/前言等 */
    private fun isHeading(text: String): Boolean {
        if (HEADING_NUM.containsMatchIn(text)) {
            return true
        }
        return HEADING_WORD.containsMatchIn(text)
    }

    /** 用 SAX 流式读取段落文本（只取 <w:t>，保留 <w:tab>/<w:br>） */
    private fun extractParagraphs(docXml: String): List<String> {
        val handler = ParagraphHandler()
        return try {
            val factory = SAXParserFactory.newInstance()
            factory.isNamespaceAware = false
            factory.isValidating = false
            val parser = factory.newSAXParser()
            // SAXParser 本身没有 setErrorHandler，要设置到 XMLReader 上
            val reader: XMLReader = parser.getXMLReader()
            reader.setErrorHandler(QuietErrorHandler)
            reader.setContentHandler(handler)
            reader.parse(InputSource(StringReader(docXml)))
            handler.paragraphs
        } catch (e: Throwable) {
            handler.paragraphs
        }
    }

    /** 段落收集器 */
    private class ParagraphHandler : DefaultHandler() {
        val paragraphs = ArrayList<String>()
        private val sb = StringBuilder()
        private var inParagraph = false
        private var textDepth = 0

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
            when (localTag(qName, localName)) {
                "p" -> {
                    inParagraph = true
                    sb.setLength(0)
                }
                "t" -> textDepth++
                "tab" -> if (inParagraph) sb.append('\t')
                "br" -> if (inParagraph) sb.append('\n')
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (inParagraph && textDepth > 0) {
                sb.append(ch, start, length)
            }
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            when (localTag(qName, localName)) {
                "t" -> if (textDepth > 0) textDepth--
                "p" -> {
                    if (inParagraph) {
                        paragraphs.add(sb.toString().trim())
                        sb.setLength(0)
                        inParagraph = false
                    }
                }
            }
        }
    }

    /** 去掉命名空间前缀后的标签名 */
    private fun localTag(qName: String?, localName: String?): String {
        val name = if (!qName.isNullOrEmpty()) qName else (localName ?: "")
        val i = name.indexOf(':')
        return if (i >= 0) name.substring(i + 1) else name
    }

    /** 读取 ZIP 中的全部条目（名字 → 内容） */
    private fun readZipEntries(data: ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        try {
            ZipInputStream(ByteArrayInputStream(data)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val name = entry.name
                    if (!entry.isDirectory) {
                        try {
                            out[name] = zis.readBytes()
                        } catch (e: Throwable) {
                            // 单个条目损坏不影响其它条目
                        }
                    }
                    zis.closeEntry()
                }
            }
        } catch (e: Throwable) {
            // 不是合法压缩包时返回已读到的内容
        }
        return out
    }

    /** DOM 解析；失败返回 null */
    private fun parseXml(text: String): Document? {
        return try {
            val factory = DocumentBuilderFactory.newInstance()
            factory.setNamespaceAware(false)
            factory.isIgnoringComments = true
            val builder = factory.newDocumentBuilder()
            // EntityResolver 置空：禁止解析外部 DTD / 实体，全程不触碰网络
            builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
            builder.setErrorHandler(QuietErrorHandler)
            builder.parse(InputSource(StringReader(text)))
        } catch (e: Throwable) {
            null
        }
    }

    /** 安静地吞掉可恢复的解析错误 */
    private object QuietErrorHandler : DefaultHandler() {
        override fun fatalError(e: SAXParseException) {
            throw e
        }
    }

    /** 所有同名后代元素 */
    private fun elementsByLocalName(root: Element, name: String): List<Element> {
        val out = ArrayList<Element>()
        val nodes = root.getElementsByTagName("*")
        for (i in 0 until nodes.length) {
            val e = nodes.item(i) as? Element ?: continue
            if (localName(e) == name) {
                out.add(e)
            }
        }
        return out
    }

    /** 去掉命名空间前缀后的标签名 */
    private fun localName(node: Node): String {
        val name = node.nodeName ?: return ""
        val i = name.indexOf(':')
        return if (i >= 0) name.substring(i + 1) else name
    }
}
