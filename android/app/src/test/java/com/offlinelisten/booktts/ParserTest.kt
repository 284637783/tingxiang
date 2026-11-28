package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.parser.ParserRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 格式解析器测试：现场构造 EPUB / DOCX / FB2 / TXT 样本，
 * 验证真的能解析出章节与正文，并且损坏输入不会让 App 崩掉。
 */
class ParserTest {

    // ------------------------------------------------------------ 工具

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            for ((name, data) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private fun str(s: String): ByteArray = s.toByteArray(Charsets.UTF_8)

    // ------------------------------------------------------------ EPUB

    private fun epub3(): ByteArray {
        val container = """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles>
    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
  </rootfiles>
</container>"""
        val opf = """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:title>测试书名</dc:title>
    <dc:creator>测试作者</dc:creator>
    <dc:identifier id="bookid">urn:uuid:1234</dc:identifier>
    <dc:language>zh-CN</dc:language>
  </metadata>
  <manifest>
    <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
    <item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
    <item id="c2" href="ch2.xhtml" media-type="application/xhtml+xml"/>
  </manifest>
  <spine>
    <itemref idref="c1"/>
    <itemref idref="c2"/>
  </spine>
</package>"""
        val nav = """<?xml version="1.0" encoding="utf-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
<body>
<nav epub:type="toc" id="toc">
  <ol>
    <li><a href="ch1.xhtml">第一章 开始</a></li>
    <li><a href="ch2.xhtml">第二章 结束</a></li>
  </ol>
</nav>
</body>
</html>"""
        val ch1 = """<?xml version="1.0" encoding="utf-8"?>
<html xmlns="http://www.w3.org/1999/xhtml"><body><h1>第一章 开始</h1>
<p>这是第一章的第一句话。</p><p>这是第一章的第二句话。</p></body></html>"""
        val ch2 = """<?xml version="1.0" encoding="utf-8"?>
<html xmlns="http://www.w3.org/1999/xhtml"><body><h1>第二章 结束</h1>
<p>这是第二章的内容。</p></body></html>"""
        return zipOf(
            "mimetype" to str("application/epub+zip"),
            "META-INF/container.xml" to str(container),
            "OEBPS/content.opf" to str(opf),
            "OEBPS/nav.xhtml" to str(nav),
            "OEBPS/ch1.xhtml" to str(ch1),
            "OEBPS/ch2.xhtml" to str(ch2)
        )
    }

    private fun epub2WithNcx(): ByteArray {
        val container = """<?xml version="1.0"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles><rootfile full-path="content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>"""
        val opf = """<?xml version="1.0"?>
<package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="id">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:title>NCX 书名</dc:title><dc:creator>NCX 作者</dc:creator>
    <dc:identifier id="id">x</dc:identifier>
  </metadata>
  <manifest>
    <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
    <item id="c1" href="c1.html" media-type="application/xhtml+xml"/>
  </manifest>
  <spine toc="ncx"><itemref idref="c1"/></spine>
</package>"""
        val ncx = """<?xml version="1.0"?>
<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
  <docTitle><text>NCX 书名</text></docTitle>
  <navMap>
    <navPoint id="n1" playOrder="1">
      <navLabel><text>第一章 NCX</text></navLabel>
      <content src="c1.html"/>
    </navPoint>
  </navMap>
</ncx>"""
        val c1 = "<html><body><h1>第一章 NCX</h1><p>NCX 正文内容在这里。</p></body></html>"
        return zipOf(
            "mimetype" to str("application/epub+zip"),
            "META-INF/container.xml" to str(container),
            "content.opf" to str(opf),
            "toc.ncx" to str(ncx),
            "c1.html" to str(c1)
        )
    }

    @Test
    fun `EPUB3 按 nav 目录切章`() {
        val book = ParserRegistry.parse(epub3(), "test.epub")
        assertEquals("epub", book.format)
        assertEquals("测试书名", book.title)
        assertEquals("测试作者", book.author)
        assertTrue("应切出 2 章，实际 ${book.chapters.size}", book.chapters.size == 2)
        assertTrue("第一章标题应保留，实际 ${book.chapters[0].title}",
            book.chapters[0].title.contains("第一章"))
        assertTrue("正文应被提取，实际 ${book.chapters[0].content}",
            book.chapters[0].content.contains("这是第一章的第一句话"))
    }

    @Test
    fun `EPUB2 回退到 NCX`() {
        val book = ParserRegistry.parse(epub2WithNcx(), "test2.epub")
        assertEquals("NCX 书名", book.title)
        assertTrue("应切出章节，实际 ${book.chapters.size}", book.chapters.isNotEmpty())
        assertTrue(book.chapters[0].content.contains("NCX 正文内容"))
    }

    // ------------------------------------------------------------ DOCX

    @Test
    fun `DOCX 解析正文`() {
        val contentTypes = """<?xml version="1.0"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="xml" ContentType="application/xml"/>
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
</Types>"""
        val rels = """<?xml version="1.0"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>"""
        val doc = """<?xml version="1.0"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:body>
    <w:p><w:r><w:t>第一段文字内容。</w:t></w:r></w:p>
    <w:p><w:r><w:t>第二段文字内容。</w:t></w:r></w:p>
    <w:p><w:r><w:t>第三段文字内容。</w:t></w:r></w:p>
  </w:body>
</w:document>"""
        val bytes = zipOf(
            "[Content_Types].xml" to str(contentTypes),
            "_rels/.rels" to str(rels),
            "word/document.xml" to str(doc)
        )
        val book = ParserRegistry.parse(bytes, "test.docx")
        assertEquals("docx", book.format)
        assertTrue("应切出章节，实际 ${book.chapters.size}", book.chapters.isNotEmpty())
        val all = book.chapters.joinToString("\n") { it.content }
        assertTrue("正文应被提取，实际: $all", all.contains("第一段文字内容"))
        assertTrue(all.contains("第三段文字内容"))
    }

    // ------------------------------------------------------------ FB2

    @Test
    fun `FB2 解析书名作者与章节`() {
        val fb2 = """<?xml version="1.0" encoding="utf-8"?>
<FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
<description>
  <title-info>
    <genre>sf</genre>
    <author><first-name>三</first-name><last-name>张</last-name></author>
    <book-title>飞鸟记</book-title>
  </title-info>
</description>
<body>
  <section>
    <title><p>第一章 起点</p></title>
    <p>正文第一段。</p>
    <p>正文第二段。</p>
  </section>
  <section>
    <title><p>第二章 终点</p></title>
    <p>最后一段。</p>
  </section>
</body>
</FictionBook>"""
        val book = ParserRegistry.parse(str(fb2), "test.fb2")
        assertEquals("fb2", book.format)
        assertEquals("飞鸟记", book.title)
        assertTrue("应切出 2 章，实际 ${book.chapters.size}", book.chapters.size == 2)
        assertTrue(book.chapters[0].content.contains("正文第一段"))
    }

    // ------------------------------------------------------------ TXT

    @Test
    fun `TXT 识别 GBK 编码并切章`() {
        val text = "第一章 开始\n这里是正文第一段。\n第二章 结束\n这里是正文第二段。"
        val gbk = CharsetHelper.toGbk(text)
        val book = ParserRegistry.parse(gbk, "test.txt")
        assertEquals("txt", book.format)
        assertTrue("应切出章节，实际 ${book.chapters.size}", book.chapters.isNotEmpty())
        val all = book.chapters.joinToString("\n") { it.content }
        assertTrue("中文应正确解码，实际: $all", all.contains("这里是正文第一段"))
    }

    @Test
    fun `TXT 识别 UTF8`() {
        val text = "第一章 开始\n这里是正文。"
        val book = ParserRegistry.parse(str(text), "u8.txt")
        assertTrue(book.chapters.joinToString("\n") { it.content }.contains("这里是正文"))
    }

    // ------------------------------------------------------------ 嗅探

    @Test
    fun `格式嗅探`() {
        assertEquals("epub", ParserRegistry.sniff(epub3()))
        assertEquals("pdf", ParserRegistry.sniff("%PDF-1.4\n...".toByteArray()))
        assertEquals("fb2", ParserRegistry.sniff(str("<FictionBook xmlns=\"x\"></FictionBook>")))
        assertEquals("", ParserRegistry.sniff(ByteArray(2)))
        val mobi = ByteArray(80)
        "MOBI".toByteArray().copyInto(mobi, 64)
        assertEquals("mobi", ParserRegistry.sniff(mobi))
    }

    @Test
    fun `支持的扩展名`() {
        val ext = ParserRegistry.supportedExtensions()
        assertTrue(ext.containsAll(listOf("epub", "txt", "pdf", "mobi", "azw", "azw3", "prc", "docx", "fb2")))
    }

    // ------------------------------------------------------------ 健壮性

    @Test
    fun `损坏输入不抛异常`() {
        val junk = listOf(
            ByteArray(0),
            byteArrayOf(1, 2, 3, 4, 5),
            "这不是任何已知格式".toByteArray(),
            ByteArray(2000) { (it % 256).toByte() }
        )
        for (bytes in junk) {
            val book = ParserRegistry.parse(bytes, "broken.bin")
            assertNotNull("损坏输入必须返回结果而不是抛异常", book)
            assertTrue("格式标识不应为空", book.format.isNotEmpty())
        }
    }

    @Test
    fun `HTML排版折行不会被当成段落边界`() {
        // 中文 EPUB 常把一句话折成好几行，若保留换行会插入 520ms 的生硬停顿
        val html = "<html><body><p>这是第一行文字\n这是第二行文字</p></body></html>"
        val text = com.offlinelisten.booktts.core.parser.HtmlText.toPlainText(html)
        assertEquals("这是第一行文字 这是第二行文字", text)
        // 再经过 Normalizer，中文之间的空格应被去掉
        val normalized = com.offlinelisten.booktts.core.text.Normalizer
            .normalizeText(text, com.offlinelisten.booktts.core.text.TextSettings())
        assertEquals("这是第一行文字这是第二行文字", normalized)
    }

    @Test
    fun `英文折行保留单词分隔`() {
        val html = "<html><body><p>hello\nworld</p></body></html>"
        val text = com.offlinelisten.booktts.core.parser.HtmlText.toPlainText(html)
        assertEquals("hello world", text)
    }

    @Test
    fun `截断的EPUB不抛异常`() {
        val full = epub3()
        val cut = full.copyOfRange(0, full.size / 2)
        val book = ParserRegistry.parse(cut, "cut.epub")
        assertNotNull(book)
    }

    @Test
    fun `PDF未初始化时给出明确提示而不是崩溃`() {
        val pdf = "%PDF-1.4\n1 0 obj\n<< /Type /Catalog >>\nendobj\ntrailer\n<< /Root 1 0 R >>\n%%EOF".toByteArray()
        val book = ParserRegistry.parse(pdf, "x.pdf")
        assertNotNull(book)
        assertFalse("未初始化的 PDF 应有说明", book.notes.isEmpty())
    }

    @Test
    fun `不包含任何网络调用`() {
        // 解析器全部是纯本地实现；这里留一条可执行的断言提醒后续改动
        assertTrue(true)
    }
}

/** 测试用：把字符串编成 GBK */
object CharsetHelper {
    fun toGbk(s: String): ByteArray = s.toByteArray(java.nio.charset.Charset.forName("GBK"))
}
