package com.offlinelisten.booktts.core.parser

import java.io.ByteArrayInputStream
import java.io.StringReader
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler

/**
 * EPUB 解析器。
 *
 * 完整支持 EPUB2（NCX 目录）与 EPUB3（nav 目录），流程：
 *   META-INF/container.xml → OPF → metadata / manifest / spine → 目录 → 正文
 * 正文按 spine 阅读顺序切分成章节，章节标题优先取目录（NCX/nav），没有就取正文首个标题。
 */
object EpubParser {

    /** manifest 条目 */
    private class ManifestItem(
        val id: String,
        val href: String,
        val mediaType: String,
        val properties: String,
        val path: String
    )

    private val NAV_BLOCK_RE = Regex("<nav\\b[^>]*>[\\s\\S]*?</nav>", RegexOption.IGNORE_CASE)
    private val EPUB_TYPE_RE = Regex("epub:type\\s*=\\s*[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE)
    private val ROLE_RE = Regex("role\\s*=\\s*[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE)
    private val NAV_A_RE = Regex("<a\\b[^>]*href\\s*=\\s*[\"']([^\"']*)[\"'][^>]*>([\\s\\S]*?)</a>", RegexOption.IGNORE_CASE)

    fun parse(data: ByteArray, fileName: String): ParsedBook {
        val notes = ArrayList<String>()
        return try {
            val zip: Map<String, ByteArray> = readZipEntries(data)
            if (zip.isEmpty()) {
                ParsedBook(
                    title = PathUtil.baseNameOf(fileName),
                    fileName = fileName,
                    format = "epub",
                    notes = listOf("EPUB: 无法读取压缩包内容，文件可能已损坏")
                )
            } else {
                parseZip(zip, fileName, notes)
            }
        } catch (e: Throwable) {
            ParsedBook(
                title = PathUtil.baseNameOf(fileName),
                fileName = fileName,
                format = "epub",
                notes = listOf("EPUB 解析失败：" + (e.message ?: e.javaClass.simpleName))
            )
        }
    }

    private fun parseZip(
        zip: Map<String, ByteArray>,
        fileName: String,
        notes: ArrayList<String>
    ): ParsedBook {
        // 1) 找到 OPF
        var opfPath = ""
        val containerBytes = zip["META-INF/container.xml"]
        if (containerBytes != null) {
            val doc = parseXml(Charset.detectAndDecode(containerBytes))
            if (doc != null) {
                for (e in elementsByLocalName(doc.documentElement, "rootfile")) {
                    val p = e.getAttribute("full-path")
                    if (p.isNotEmpty()) {
                        opfPath = p
                        break
                    }
                }
            }
        }
        if (opfPath.isEmpty()) {
            val guess = zip.keys.firstOrNull { it.endsWith(".opf", ignoreCase = true) }
            if (guess != null) {
                opfPath = guess
            }
        }
        if (opfPath.isEmpty()) {
            return ParsedBook(
                title = PathUtil.baseNameOf(fileName),
                fileName = fileName,
                format = "epub",
                notes = listOf("EPUB: 找不到 OPF 文件，可能不是有效的 EPUB")
            )
        }
        val opfBytes = zip[opfPath]
        if (opfBytes == null) {
            return ParsedBook(
                title = PathUtil.baseNameOf(fileName),
                fileName = fileName,
                format = "epub",
                notes = listOf("EPUB: OPF 不在压缩包内")
            )
        }
        val opfDoc = parseXml(Charset.detectAndDecode(opfBytes))
        if (opfDoc == null) {
            return ParsedBook(
                title = PathUtil.baseNameOf(fileName),
                fileName = fileName,
                format = "epub",
                notes = listOf("EPUB: OPF 格式异常")
            )
        }
        val pkg: Element = resolvePackage(opfDoc)
        val opfDir = PathUtil.dirOf(opfPath)

        // 2) 元数据
        var title = ""
        var author = ""
        val metadata = directChildren(pkg, "metadata").firstOrNull()
        if (metadata != null) {
            val titleNode = elementsByLocalName(metadata, "title").firstOrNull {
                it.textContent.trim().isNotEmpty()
            }
            if (titleNode != null) {
                title = titleNode.textContent.trim()
            }
            val creatorNode = elementsByLocalName(metadata, "creator").firstOrNull {
                it.textContent.trim().isNotEmpty()
            }
            if (creatorNode != null) {
                author = creatorNode.textContent.trim()
            }
        }

        // 3) manifest
        val manifest = ArrayList<ManifestItem>()
        val manifestNode = directChildren(pkg, "manifest").firstOrNull()
        if (manifestNode != null) {
            for (it in directChildren(manifestNode, "item")) {
                val href = it.getAttribute("href")
                manifest.add(
                    ManifestItem(
                        id = it.getAttribute("id"),
                        href = href,
                        mediaType = it.getAttribute("media-type"),
                        properties = it.getAttribute("properties"),
                        path = PathUtil.resolvePath(opfDir, href)
                    )
                )
            }
        }

        // 4) spine 阅读顺序
        val spineNode = directChildren(pkg, "spine").firstOrNull()
        var tocId = ""
        val order = ArrayList<ManifestItem>()
        if (spineNode != null) {
            tocId = spineNode.getAttribute("toc")
            for (ref in directChildren(spineNode, "itemref")) {
                if (ref.getAttribute("linear") == "no") {
                    continue
                }
                val idref = ref.getAttribute("idref")
                val item = manifest.firstOrNull { it.id == idref }
                if (item != null) {
                    order.add(item)
                }
            }
        }
        if (order.isEmpty()) {
            // spine 缺失时退化为按 manifest 顺序
            for (m in manifest) {
                if (m.mediaType.contains("xhtml") || m.mediaType.contains("html")) {
                    order.add(m)
                }
            }
        }

        // 5) 目录（EPUB3 nav 优先，EPUB2 NCX 兜底）
        val tocMap = LinkedHashMap<String, String>()
        for (m in manifest) {
            if (m.properties.contains("nav")) {
                val bytes = zip[m.path] ?: continue
                parseNavDocument(Charset.detectAndDecode(bytes), m.path, tocMap)
            }
        }
        if (tocMap.isEmpty()) {
            var ncx = if (tocId.isNotEmpty()) manifest.firstOrNull { it.id == tocId } else null
            if (ncx == null) {
                ncx = manifest.firstOrNull { it.path.lowercase().endsWith(".ncx") }
            }
            if (ncx != null) {
                val bytes = zip[ncx.path]
                if (bytes != null) {
                    parseNcx(Charset.detectAndDecode(bytes), ncx.path, tocMap)
                }
            }
        }

        // 6) 正文
        val chapters = ArrayList<ParsedChapter>()
        var index = 0
        var offset = 0
        for (item in order) {
            val bytes = zip[item.path]
            if (bytes == null) {
                notes.add("章节读取失败：" + item.path)
                continue
            }
            val html = try {
                Charset.detectAndDecode(bytes)
            } catch (e: Throwable) {
                notes.add("章节读取失败：" + item.path)
                continue
            }
            val content = HtmlText.toPlainText(html)
            val fromToc = tocMap[item.path]
            val heading = HtmlText.firstHeading(html)
            val chapterTitle = when {
                !fromToc.isNullOrEmpty() -> fromToc
                heading.isNotEmpty() -> heading
                else -> "第 ${index + 1} 章"
            }
            chapters.add(
                ParsedChapter(
                    index = index++,
                    title = chapterTitle,
                    content = content,
                    charCount = content.length,
                    startOffset = offset
                )
            )
            offset += content.length
        }

        // 7) 封面
        var cover: ByteArray? = null
        var coverExt = "jpeg"
        val coverItem = findCover(manifest, metadata)
        if (coverItem != null) {
            val bytes = zip[coverItem.path]
            if (bytes != null) {
                cover = bytes
                coverExt = extFromMediaType(coverItem.mediaType)
            } else {
                notes.add("封面读取失败")
            }
        }

        return ParsedBook(
            title = if (title.isNotEmpty()) title else "未命名电子书",
            author = author,
            chapters = chapters,
            cover = cover,
            coverExt = coverExt,
            fileName = fileName,
            format = "epub",
            totalChars = chapters.sumOf { it.charCount },
            notes = notes
        )
    }

    /** EPUB3 nav.xhtml：nav[epub:type=toc] 下的 a 标签 */
    private fun parseNavDocument(navXml: String, basePath: String, map: MutableMap<String, String>) {
        val doc = parseXml(navXml)
        if (doc != null) {
            for (nav in elementsByLocalName(doc.documentElement, "nav")) {
                var type = nav.getAttribute("epub:type")
                if (type.isEmpty()) {
                    type = nav.getAttribute("type")
                }
                val role = nav.getAttribute("role")
                if (type != "toc" && role != "doc-toc") {
                    continue
                }
                for (a in elementsByLocalName(nav, "a")) {
                    val href = a.getAttribute("href")
                    val label = a.textContent.trim()
                    if (href.isNotEmpty() && label.isNotEmpty()) {
                        val path = PathUtil.resolvePath(PathUtil.dirOf(basePath), href)
                        if (!map.containsKey(path)) {
                            map[path] = label
                        }
                    }
                }
            }
        }
        if (map.isEmpty()) {
            // XML 解析失败（XHTML 不合法）时退回正则扫描，尽量把目录读出来
            parseNavByRegex(navXml, basePath, map)
        }
    }

    private fun parseNavByRegex(navXml: String, basePath: String, map: MutableMap<String, String>) {
        for (block in NAV_BLOCK_RE.findAll(navXml)) {
            val text = block.value
            val head = text.substring(0, text.indexOf('>').coerceAtLeast(0))
            val type = EPUB_TYPE_RE.find(head)?.groupValues?.get(1) ?: ""
            val role = ROLE_RE.find(head)?.groupValues?.get(1) ?: ""
            if (type != "toc" && role != "doc-toc") {
                continue
            }
            for (a in NAV_A_RE.findAll(text)) {
                val href = a.groupValues[1]
                val label = HtmlText.toPlainText(a.groupValues[2]).trim()
                if (href.isNotEmpty() && label.isNotEmpty()) {
                    val path = PathUtil.resolvePath(PathUtil.dirOf(basePath), href)
                    if (!map.containsKey(path)) {
                        map[path] = label
                    }
                }
            }
        }
    }

    /** EPUB2 NCX：navMap/navPoint */
    private fun parseNcx(ncxXml: String, basePath: String, map: MutableMap<String, String>) {
        val doc = parseXml(ncxXml) ?: return
        val navMap = elementsByLocalName(doc.documentElement, "navMap").firstOrNull() ?: return
        for (point in elementsByLocalName(navMap, "navPoint")) {
            val label = directChildren(point, "navLabel").firstOrNull() ?: continue
            val content = directChildren(point, "content").firstOrNull() ?: continue
            val textNode = directChildren(label, "text").firstOrNull()
            val title = textNode?.textContent?.trim() ?: ""
            val src = content.getAttribute("src")
            if (src.isNotEmpty() && title.isNotEmpty()) {
                val path = PathUtil.resolvePath(PathUtil.dirOf(basePath), src)
                if (!map.containsKey(path)) {
                    map[path] = title
                }
            }
        }
    }

    private fun findCover(manifest: List<ManifestItem>, metadata: Element?): ManifestItem? {
        manifest.firstOrNull { it.properties.contains("cover-image") }?.let { return it }
        if (metadata != null) {
            for (meta in directChildren(metadata, "meta")) {
                if (meta.getAttribute("name").lowercase() == "cover") {
                    val id = meta.getAttribute("content")
                    manifest.firstOrNull { it.id == id }?.let { return it }
                }
            }
        }
        // 兜底：取 manifest 里第一张图片
        return manifest.firstOrNull { it.mediaType.startsWith("image") }
    }

    private fun extFromMediaType(mediaType: String): String {
        if (mediaType.contains("png")) return "png"
        if (mediaType.contains("gif")) return "gif"
        if (mediaType.contains("webp")) return "webp"
        return "jpeg"
    }

    private fun resolvePackage(doc: Document): Element {
        val root = doc.documentElement
        if (localName(root) == "package") {
            return root
        }
        return elementsByLocalName(root, "package").firstOrNull() ?: root
    }

    // ---------------- ZIP / XML 基础工具 ----------------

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

    /** DOM 解析；失败返回 null（调用方自行降级） */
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
