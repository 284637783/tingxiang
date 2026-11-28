package com.offlinelisten.booktts.core.parser

/**
 * MOBI / AZW3 解析器。
 *
 * 结构：PalmDB 容器 → record 0（PalmDOC 头 + MOBI 头 + EXTH）→ 正文记录 → HTML
 * 关键点：
 *  - PalmDOC LZ77 压缩需要自己解（Android 没有现成实现）
 *  - 带 DRM 加密的书（AZW/KFX）明确拒绝并提示，而不是吐出乱码
 *  - EXTH 里取书名(503)/作者(100)，MOBI 头里取 full name 兜底
 */
object MobiParser {

    fun parse(data: ByteArray, fileName: String): ParsedBook {
        return try {
            parseInternal(data, fileName)
        } catch (e: Throwable) {
            ParsedBook(
                title = PathUtil.baseNameOf(fileName),
                fileName = fileName,
                format = "mobi",
                notes = listOf("MOBI 解析失败：" + (e.message ?: e.javaClass.simpleName))
            )
        }
    }

    private fun parseInternal(data: ByteArray, fileName: String): ParsedBook {
        var title = PathUtil.baseNameOf(fileName)
        var author = ""

        if (data.size < 200) {
            return failed(fileName, "MOBI: 文件过小或已损坏")
        }
        val creator = readAscii(data, 64, 4)
        if (creator != "MOBI") {
            return failed(fileName, "MOBI/AZW3: 文件头不匹配，不是 MOBI 格式")
        }

        val numRecords = readU16Le(data, 76)
        val offsets = ArrayList<Int>()
        var p = 78
        for (i in 0 until numRecords) {
            if (p + 4 > data.size) break
            offsets.add(readU32Le(data, p))
            p += 8
        }
        if (offsets.isEmpty()) {
            return failed(fileName, "MOBI: 记录表为空")
        }

        val rec0 = offsets[0]
        if (rec0 < 0 || rec0 + 16 > data.size) {
            return failed(fileName, "MOBI: 记录偏移越界，文件已损坏")
        }
        val compression = readU16Le(data, rec0)
        val textLength = readU32Le(data, rec0 + 4)
        val encryptionType = readU16Le(data, rec0 + 12)

        if (encryptionType != 0) {
            return failed(fileName, "该文件带 DRM，无法解析")
        }

        val mobiStart = rec0 + 16
        val magic = readAscii(data, mobiStart, 4)
        if (magic != "MOBI") {
            return failed(fileName, "MOBI: 缺少 MOBI 头")
        }
        val headerLength = readU32Le(data, mobiStart + 4)
        val textEncoding = readU32Le(data, mobiStart + 0x0C)
        val firstNonBookIndex = readU32Le(data, mobiStart + 0x40)
        val fullNameOffset = readU32Le(data, mobiStart + 0x44)
        val fullNameLength = readU32Le(data, mobiStart + 0x48)
        val exthFlags = readU32Le(data, mobiStart + 0x70)
        val encoding = encodingName(textEncoding)

        // EXTH 元数据
        if ((exthFlags and 0x40) != 0) {
            val exthStart = mobiStart + headerLength
            if (exthStart >= 0 && exthStart + 12 <= data.size && readAscii(data, exthStart, 4) == "EXTH") {
                val count = readU32Le(data, exthStart + 8)
                var q = exthStart + 12
                var i = 0
                while (i < count && q + 8 <= data.size) {
                    val type = readU32Le(data, q)
                    val len = readU32Le(data, q + 4)
                    if (len <= 0 || q + len > data.size) {
                        break
                    }
                    if (type == 0x03) {
                        return failed(fileName, "该文件带 DRM，无法解析")
                    }
                    val payload = data.copyOfRange(q + 8, q + len)
                    val text = Charset.detectAndDecode(payload).replace("\u0000", "").trim()
                    if (type == 503 && title.isEmpty()) {
                        title = text
                    } else if (type == 100 && author.isEmpty()) {
                        author = text
                    }
                    q += len
                    i++
                }
            }
        }

        // MOBI 头里的 full name 兜底
        if (title.isEmpty() && fullNameOffset > 0 && fullNameLength in 1..1023) {
            val s = mobiStart + fullNameOffset
            if (s >= 0 && s + fullNameLength <= data.size) {
                val text = Charset.decodeTextWith(data.copyOfRange(s, s + fullNameLength), encoding)
                    .replace("\u0000", "")
                    .trim()
                if (text.isNotEmpty()) {
                    title = text
                }
            }
        }

        // 正文记录
        val endRecord = if (firstNonBookIndex > 1 && firstNonBookIndex <= numRecords) {
            firstNonBookIndex
        } else {
            numRecords
        }
        var totalLen = 0
        for (i in 1 until endRecord) {
            val start = offsets[i]
            val end = if (i + 1 < numRecords) offsets[i + 1] else data.size
            if (start in 0..data.size && end in 0..data.size) {
                totalLen += maxOf(0, end - start)
            }
        }
        val all = ByteArray(totalLen)
        var off = 0
        for (i in 1 until endRecord) {
            val start = offsets[i]
            val end = if (i + 1 < numRecords) offsets[i + 1] else data.size
            if (start < 0 || end > data.size || end <= start) {
                continue
            }
            val len = end - start
            System.arraycopy(data, start, all, off, len)
            off += len
        }
        var textBytes = all
        if (textLength > 0 && textLength <= all.size) {
            textBytes = all.copyOfRange(0, textLength)
        }
        when (compression) {
            2 -> textBytes = palmDocDecompress(textBytes)
            0, 1 -> {
                // 不压缩 / 未压缩
            }
            else -> return failed(fileName, "该 MOBI 使用了暂不支持的压缩算法（HUFF/CDIC）")
        }

        val html = Charset.decodeTextWith(textBytes, encoding)
        val plain = HtmlText.toPlainText(html)
        if (plain.length < 20) {
            return failed(fileName, "MOBI: 未能提取到正文")
        }

        val chapters: List<ParsedChapter> = ChapterSplitter.split(plain)
        return ParsedBook(
            title = if (title.isNotEmpty()) title else "未命名电子书",
            author = author,
            chapters = chapters,
            fileName = fileName,
            format = "mobi",
            totalChars = chapters.sumOf { it.charCount }
        )
    }

    /** 出错时返回带说明的空结果，绝不抛异常 */
    private fun failed(fileName: String, note: String): ParsedBook {
        return ParsedBook(
            title = PathUtil.baseNameOf(fileName),
            fileName = fileName,
            format = "mobi",
            notes = listOf(note)
        )
    }

    /** PalmDOC LZ77 解压（忠实移植 ArkTS 版实现） */
    private fun palmDocDecompress(data: ByteArray): ByteArray {
        val out = ByteSink(data.size * 2)
        var i = 0
        while (i < data.size) {
            val c = data[i].toInt() and 0xFF
            i++
            if (c in 1..8) {
                val count = minOf(c, data.size - i)
                out.pushBytes(data, i, count)
                i += count
            } else if (c <= 0x7F) {
                out.push(c)
            } else if (c >= 0xC0) {
                out.push(c xor 0x80)
            } else {
                if (i >= data.size) {
                    break
                }
                val b = data[i].toInt() and 0xFF
                i++
                val length = (c and 0x07) + 3
                val distance = ((c and 0x38) shl 5) or b
                out.copyBack(distance, length)
            }
        }
        return out.toByteArray()
    }

    private fun encodingName(code: Int): String {
        return when (code) {
            65001 -> "utf-8"
            1252 -> "windows-1252"
            1251, 1250 -> "latin1"
            936 -> "gbk"
            950 -> "big5"
            else -> "utf-8"
        }
    }

    private fun readAscii(data: ByteArray, offset: Int, length: Int): String {
        if (offset < 0 || offset >= data.size || length <= 0) {
            return ""
        }
        val end = minOf(data.size, offset + length)
        return String(data, offset, end - offset, Charsets.ISO_8859_1)
    }

    private fun readU16Le(data: ByteArray, offset: Int): Int {
        if (offset < 0 || offset + 1 >= data.size) {
            return 0
        }
        return (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8)
    }

    private fun readU32Le(data: ByteArray, offset: Int): Int {
        if (offset < 0 || offset + 3 >= data.size) {
            return 0
        }
        return (data[offset].toInt() and 0xFF) or
            ((data[offset + 1].toInt() and 0xFF) shl 8) or
            ((data[offset + 2].toInt() and 0xFF) shl 16) or
            ((data[offset + 3].toInt() and 0xFF) shl 24)
    }

    /** 可增长的输出缓冲区（对应 ArkTS 的 ByteSink） */
    private class ByteSink(initial: Int) {
        private var buf: ByteArray = ByteArray(if (initial < 16) 16 else initial)
        private var len: Int = 0

        private fun ensure(extra: Int) {
            if (len + extra <= buf.size) {
                return
            }
            var cap = buf.size * 2
            while (cap < len + extra) {
                cap *= 2
            }
            val nb = ByteArray(cap)
            System.arraycopy(buf, 0, nb, 0, len)
            buf = nb
        }

        fun push(b: Int) {
            ensure(1)
            buf[len++] = (b and 0xFF).toByte()
        }

        fun pushBytes(src: ByteArray, start: Int, count: Int) {
            if (count <= 0) {
                return
            }
            ensure(count)
            System.arraycopy(src, start, buf, len, count)
            len += count
        }

        /** LZ77 回溯拷贝（允许重叠） */
        fun copyBack(dist: Int, count: Int) {
            if (dist <= 0 || dist > len) {
                return
            }
            ensure(count)
            var src = len - dist
            for (i in 0 until count) {
                buf[len++] = buf[src++]
            }
        }

        fun toByteArray(): ByteArray = buf.copyOf(len)
    }
}
