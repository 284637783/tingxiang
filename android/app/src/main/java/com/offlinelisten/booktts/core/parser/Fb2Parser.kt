package com.offlinelisten.booktts.core.parser

import java.io.StringReader
import java.util.Base64
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler

/**
 * FB2 解析器（俄文/中文常见的 FictionBook 2 格式）。
 * 结构：<FictionBook><description>…</description><body><section>…</section></body></FictionBook>
 */
object Fb2Parser {

    fun parse(data: ByteArray, fileName: String): ParsedBook {
        return try {
            val xml = Charset.detectAndDecode(data)
            val doc = parseXml(xml)
            if (doc == null) {
                ParsedBook(
                    title = PathUtil.baseNameOf(fileName),
                    fileName = fileName,
                    format = "fb2",
                    notes = listOf("FB2: XML 解析失败，文件可能已损坏")
                )
            } else {
                parseDocument(doc, fileName)
            }
        } catch (e: Throwable) {
            ParsedBook(
                title = PathUtil.baseNameOf(fileName),
                fileName = fileName,
                format = "fb2",
                notes = listOf("FB2 解析失败：" + (e.message ?: e.javaClass.simpleName))
            )
        }
    }

    private fun parseDocument(doc: Document, fileName: String): ParsedBook {
        val root = doc.documentElement
        val fiction: Element = if (localName(root) == "FictionBook") {
            root
        } else {
            elementsByLocalName(root, "FictionBook").firstOrNull() ?: root
        }

        // 元数据
        var title = ""
        var author = ""
        val description = elementsByLocalName(fiction, "description").firstOrNull()
        if (description != null) {
            val titleInfo = elementsByLocalName(description, "title-info").firstOrNull() ?: description
            val bookTitle = elementsByLocalName(titleInfo, "book-title").firstOrNull()?.textContent?.trim()
            if (!bookTitle.isNullOrEmpty()) {
                title = bookTitle
            }
            val authorNode = elementsByLocalName(titleInfo, "author").firstOrNull()
            if (authorNode != null) {
                val first = elementsByLocalName(authorNode, "first-name").firstOrNull()?.textContent?.trim() ?: ""
                val last = elementsByLocalName(authorNode, "last-name").firstOrNull()?.textContent?.trim() ?: ""
                val parts = ArrayList<String>()
                if (first.isNotEmpty()) parts.add(first)
                if (last.isNotEmpty()) parts.add(last)
                author = parts.joinToString(" ")
            }
        }

        // 正文
        val body = elementsByLocalName(fiction, "body").firstOrNull()
        val chapters = ArrayList<ParsedChapter>()
        var offset = 0
        if (body != null) {
            val sections = directChildren(body, "section")
            if (sections.isNotEmpty()) {
                for (section in sections) {
                    val content = sectionBody(section)
                    val titleNode = directChildren(section, "title").firstOrNull()?.textContent?.trim()
                    val name = if (!titleNode.isNullOrEmpty()) titleNode else "第 ${chapters.size + 1} 节"
                    chapters.add(
                        ParsedChapter(
                            index = chapters.size,
                            title = name,
                            content = content,
                            charCount = content.length,
                            startOffset = offset
                        )
                    )
                    offset += content.length
                }
            } else {
                val content = sectionBody(body)
                chapters.add(
                    ParsedChapter(
                        index = 0,
                        title = "正文",
                        content = content,
                        charCount = content.length,
                        startOffset = 0
                    )
                )
            }
        }

        // 封面（<binary content-type="image/jpeg">base64</binary>）
        var cover: ByteArray? = null
        var coverExt = "jpeg"
        for (binary in elementsByLocalName(fiction, "binary")) {
            val contentType = binary.getAttribute("content-type")
            if (!contentType.startsWith("image/")) {
                continue
            }
            val bytes = decodeBase64(binary.textContent)
            if (bytes != null && bytes.isNotEmpty()) {
                cover = bytes
                coverExt = when {
                    contentType.contains("png") -> "png"
                    contentType.contains("gif") -> "gif"
                    else -> "jpeg"
                }
                break
            }
        }

        return ParsedBook(
            title = if (title.isNotEmpty()) title else "未命名电子书",
            author = author,
            chapters = chapters,
            cover = cover,
            coverExt = coverExt,
            fileName = fileName,
            format = "fb2",
            totalChars = chapters.sumOf { it.charCount }
        )
    }

    private fun sectionBody(section: Element): String {
        val lines = ArrayList<String>()
        for (p in elementsByLocalName(section, "p")) {
            // 跳过被内联在别的 p 里的重复段落
            if (elementsByLocalName(p, "p").isNotEmpty()) {
                continue
            }
            var text = p.textContent.trim()
            if (text.isEmpty()) {
                continue
            }
            val hint = p.getAttribute("title")
            if (hint.isNotEmpty()) {
                text = hint + "。" + text
            }
            lines.add(text)
        }
        return lines.joinToString("\n")
    }

    private fun decodeBase64(text: String): ByteArray? {
        val cleaned = text.filterNot { it.isWhitespace() }
        if (cleaned.isEmpty()) {
            return null
        }
        return try {
            // MIME 解码器容忍换行与缺失的填充字符
            Base64.getMimeDecoder().decode(cleaned)
        } catch (e: Throwable) {
            null
        }
    }

    // ---------------- XML 基础工具 ----------------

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

    /** 去掉命名空间前缀后的标签名 */
    private fun localName(node: Node): String {
        val name = node.nodeName ?: return ""
        val i = name.indexOf(':')
        return if (i >= 0) name.substring(i + 1) else name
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

    /** 直接子元素 */
    private fun directChildren(parent: Node, name: String): List<Element> {
        val out = ArrayList<Element>()
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val n = children.item(i)
            if (n.nodeType == Node.ELEMENT_NODE && localName(n) == name) {
                out.add(n as Element)
            }
        }
        return out
    }
}
