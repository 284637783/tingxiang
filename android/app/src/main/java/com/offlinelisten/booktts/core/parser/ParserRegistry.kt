package com.offlinelisten.booktts.core.parser

/**
 * 解析器注册表：按扩展名 / 文件特征选择解析器。
 */
object ParserRegistry {

    /** 支持的扩展名 */
    fun supportedExtensions(): List<String> {
        return listOf("epub", "txt", "pdf", "mobi", "azw", "azw3", "prc", "docx", "fb2")
    }

    /**
     * 解析电子书。
     * @param data 文件内容
     * @param fileName 原始文件名（用于取扩展名与兜底书名）
     */
    fun parse(data: ByteArray, fileName: String): ParsedBook {
        val format: String = detectFormat(data, fileName)
        return try {
            when (format) {
                "epub" -> EpubParser.parse(data, fileName)
                "pdf" -> PdfParser.parse(data, fileName)
                "mobi" -> MobiParser.parse(data, fileName)
                "docx" -> DocxParser.parse(data, fileName)
                "fb2" -> Fb2Parser.parse(data, fileName)
                "txt" -> TxtParser.parse(data, fileName)
                else -> TxtParser.parse(data, fileName)
            }
        } catch (e: Throwable) {
            // 兜底：任何解析器都不允许把异常抛给调用方
            ParsedBook(
                title = PathUtil.baseNameOf(fileName),
                fileName = fileName,
                format = format,
                notes = listOf("解析失败：" + (e.message ?: e.javaClass.simpleName))
            )
        }
    }

    /** 识别格式：先看扩展名，再看文件特征 */
    fun detectFormat(data: ByteArray, fileName: String): String {
        val ext: String = PathUtil.extensionOf(fileName)
        if (supportedExtensions().contains(ext)) {
            // 二进制特征与扩展名冲突时以特征为准
            val sniffed: String = sniff(data)
            if (sniffed.isNotEmpty() && sniffed != "txt" && sniffed != ext && sniffed != "mobi" &&
                !(ext == "azw" || ext == "azw3" || ext == "prc") && sniffed != "docx"
            ) {
                return sniffed
            }
            return ext
        }
        val sniffed: String = sniff(data)
        return if (sniffed.isNotEmpty()) sniffed else "txt"
    }

    /** 文件特征嗅探 */
    fun sniff(data: ByteArray): String {
        if (data.size < 4) {
            return ""
        }
        // ZIP 容器
        if (data[0] == 0x50.toByte() && data[1] == 0x4B.toByte()) {
            val head: String = latin1(data, 0, minOf(data.size, 4096))
            if (head.contains("META-INF/container.xml") ||
                head.lowercase().contains("mimetypeapplication/epub+zip")
            ) {
                return "epub"
            }
            if (head.contains("word/")) {
                return "docx"
            }
            return "epub"
        }
        // PDF
        if (data[0] == 0x25.toByte() && data[1] == 0x50.toByte() &&
            data[2] == 0x44.toByte() && data[3] == 0x46.toByte()
        ) {
            return "pdf"
        }
        // MOBI / AZW
        if (data.size > 68) {
            val creator: String = latin1(data, 64, 4)
            if (creator == "MOBI") {
                return "mobi"
            }
        }
        // FB2
        if (data.size > 32) {
            val head: String = latin1(data, 0, minOf(data.size, 512)).trim()
            if (head.startsWith("<?xml") && head.contains("<FictionBook")) {
                return "fb2"
            }
            if (head.startsWith("<FictionBook")) {
                return "fb2"
            }
        }
        return ""
    }

    /** latin1 解码（每个字节对应一个字符） */
    private fun latin1(data: ByteArray, offset: Int, length: Int): String {
        if (offset >= data.size || length <= 0) {
            return ""
        }
        val end = minOf(data.size, offset + length)
        return String(data, offset, end - offset, Charsets.ISO_8859_1)
    }
}
