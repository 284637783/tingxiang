package com.offlinelisten.booktts.core.parser

import java.nio.ByteBuffer
import java.nio.charset.Charset as JavaCharset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * 文本编码探测与解码。
 *
 * 中文 TXT / MOBI 常见 GBK、GB18030、UTF-8、UTF-16。
 * 探测顺序：BOM → 严格 UTF-8 校验 → GBK → GB18030 → Big5 → 回退 GBK。
 */
object Charset {

    const val CHARSET_UTF8 = "utf-8"
    const val CHARSET_UTF16LE = "utf-16le"
    const val CHARSET_UTF16BE = "utf-16be"
    const val CHARSET_GBK = "gbk"
    const val CHARSET_GB18030 = "gb18030"
    const val CHARSET_BIG5 = "big5"
    const val CHARSET_LATIN1 = "latin1"

    private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

    /**
     * 探测并解码文本，返回解码后的字符串。
     * 探测顺序：BOM → 严格 UTF-8 校验 → GBK → GB18030 → Big5。
     */
    fun detectAndDecode(data: ByteArray): String {
        if (data.isEmpty()) {
            return ""
        }
        if (hasBom(data, UTF8_BOM)) {
            return decodeUtf8(data, 3)
        }
        if (hasBom(data, byteArrayOf(0xFF.toByte(), 0xFE.toByte()))) {
            return decodeUtf16Le(data, 2)
        }
        if (hasBom(data, byteArrayOf(0xFE.toByte(), 0xFF.toByte()))) {
            return decodeUtf16Be(data, 2)
        }
        // 严格 UTF-8 校验：只要有一个非法字节就判定为非 UTF-8
        if (isValidUtf8(data)) {
            return decodeUtf8(data, 0)
        }
        decodeStrict(data, CHARSET_GBK)?.let { return it }
        decodeStrict(data, CHARSET_GB18030)?.let { return it }
        decodeStrict(data, CHARSET_BIG5)?.let { return it }
        // 兜底：按 GBK 解码，非法字节替换
        return decodeLenient(data, CHARSET_GBK)
    }

    /** 按指定编码解码（供 MOBI 等已知编码的格式使用） */
    fun decodeTextWith(data: ByteArray, encoding: String): String {
        val enc = encoding.lowercase()
        return when {
            enc == CHARSET_UTF8 || enc == "utf8" ->
                if (hasBom(data, UTF8_BOM)) decodeUtf8(data, 3) else decodeUtf8(data, 0)
            enc == CHARSET_UTF16LE || enc == "utf-16" ->
                if (hasBom(data, byteArrayOf(0xFF.toByte(), 0xFE.toByte()))) decodeUtf16Le(data, 2) else decodeUtf16Le(data, 0)
            enc == CHARSET_UTF16BE ->
                if (hasBom(data, byteArrayOf(0xFE.toByte(), 0xFF.toByte()))) decodeUtf16Be(data, 2) else decodeUtf16Be(data, 0)
            enc == CHARSET_LATIN1 || enc == "cp1252" || enc == "windows-1252" || enc == "iso-8859-1" ->
                decodeLatin1(data)
            else -> {
                if (charsetOrNull(enc) != null) decodeLenient(data, enc) else decodeUtf8(data, 0)
            }
        }
    }

    /** ISO-8859-1（latin1）解码：每个字节对应一个字符 */
    fun decodeLatin1(data: ByteArray): String {
        if (data.isEmpty()) return ""
        return String(data, StandardCharsets.ISO_8859_1)
    }

    /** 严格校验是否为合法 UTF-8（用于编码探测） */
    fun isValidUtf8(data: ByteArray): Boolean {
        var i = 0
        val n = data.size
        while (i < n) {
            val c = data[i].toInt() and 0xFF
            if (c < 0x80) {
                i++
                continue
            }
            var extra = 0
            if ((c and 0xE0) == 0xC0) {
                extra = 1
                if (c < 0xC2) return false
            } else if ((c and 0xF0) == 0xE0) {
                extra = 2
            } else if ((c and 0xF8) == 0xF0) {
                extra = 3
                if (c > 0xF4) return false
            } else {
                return false
            }
            if (i + extra >= n) {
                return false
            }
            for (k in 1..extra) {
                if ((data[i + k].toInt() and 0xC0) != 0x80) {
                    return false
                }
            }
            // 代理区与过长编码检查
            if (extra == 2 && c == 0xE0 && (data[i + 1].toInt() and 0xFF) < 0xA0) {
                return false
            }
            if (extra == 3 && c == 0xF0 && (data[i + 1].toInt() and 0xFF) < 0x90) {
                return false
            }
            i += extra + 1
        }
        return true
    }

    private fun hasBom(data: ByteArray, bom: ByteArray): Boolean {
        if (data.size < bom.size) return false
        for (i in bom.indices) {
            if (data[i] != bom[i]) return false
        }
        return true
    }

    private fun decodeUtf8(data: ByteArray, skip: Int): String {
        if (skip >= data.size) return ""
        return String(data, skip, data.size - skip, StandardCharsets.UTF_8)
    }

    private fun decodeUtf16Le(data: ByteArray, skip: Int): String {
        val count = (data.size - skip) / 2
        if (count <= 0) return ""
        val chars = CharArray(count)
        for (i in 0 until count) {
            val lo = data[skip + i * 2].toInt() and 0xFF
            val hi = data[skip + i * 2 + 1].toInt() and 0xFF
            chars[i] = ((hi shl 8) or lo).toChar()
        }
        return String(chars)
    }

    private fun decodeUtf16Be(data: ByteArray, skip: Int): String {
        val count = (data.size - skip) / 2
        if (count <= 0) return ""
        val chars = CharArray(count)
        for (i in 0 until count) {
            val hi = data[skip + i * 2].toInt() and 0xFF
            val lo = data[skip + i * 2 + 1].toInt() and 0xFF
            chars[i] = ((hi shl 8) or lo).toChar()
        }
        return String(chars)
    }

    /** 严格解码：遇到非法字节返回 null */
    private fun decodeStrict(data: ByteArray, encoding: String): String? {
        val cs = charsetOrNull(encoding) ?: return null
        return try {
            val decoder = cs.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(data)).toString()
        } catch (e: Throwable) {
            null
        }
    }

    /** 宽松解码：非法字节替换为 U+FFFD */
    private fun decodeLenient(data: ByteArray, encoding: String): String {
        val cs = charsetOrNull(encoding) ?: return decodeUtf8(data, 0)
        return try {
            String(data, cs)
        } catch (e: Throwable) {
            decodeUtf8(data, 0)
        }
    }

    private fun charsetOrNull(name: String): JavaCharset? {
        return try {
            JavaCharset.forName(name)
        } catch (e: Throwable) {
            null
        }
    }
}
