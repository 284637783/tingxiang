package com.offlinelisten.booktts.core.parser

/**
 * 路径工具：EPUB 内部使用相对路径 + URI 编码，这里做解析与归一化。
 */
object PathUtil {

    private const val HEX = "0123456789ABCDEF"

    /** percent 解码（%XX → 字符） */
    private fun percentDecode(text: String): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch == '%' && i + 2 < text.length) {
                val v1 = HEX.indexOf(text[i + 1].uppercaseChar())
                val v2 = HEX.indexOf(text[i + 2].uppercaseChar())
                if (v1 >= 0 && v2 >= 0) {
                    sb.append((v1 * 16 + v2).toChar())
                    i += 3
                    continue
                }
            }
            sb.append(ch)
            i++
        }
        return sb.toString()
    }

    /** 去掉 #fragment 与查询串 */
    fun stripFragment(href: String): String {
        val hash = href.indexOf('#')
        var h = if (hash >= 0) href.substring(0, hash) else href
        val q = h.indexOf('?')
        if (q >= 0) {
            h = h.substring(0, q)
        }
        return percentDecode(h)
    }

    /** 取目录部分（最后一个 / 之前） */
    fun dirOf(path: String): String {
        val idx = path.lastIndexOf('/')
        return if (idx < 0) "" else path.substring(0, idx)
    }

    /** 归一化路径：解析 . 与 .. */
    fun normalizePath(path: String): String {
        val parts = path.split('/')
        val out = ArrayList<String>()
        for (i in parts.indices) {
            val p = parts[i]
            if (p.isEmpty() && i == 0) {
                continue
            }
            if (p == "." || p.isEmpty()) {
                continue
            }
            if (p == "..") {
                if (out.isNotEmpty()) {
                    out.removeAt(out.size - 1)
                }
                continue
            }
            out.add(p)
        }
        return out.joinToString("/")
    }

    /** 相对于 baseDir 解析 href */
    fun resolvePath(baseDir: String, href: String): String {
        val clean = stripFragment(href)
        if (clean.startsWith("/")) {
            return normalizePath(clean.substring(1))
        }
        if (baseDir.isEmpty()) {
            return normalizePath(clean)
        }
        return normalizePath(baseDir + "/" + clean)
    }

    /** 取文件扩展名（小写，不含点） */
    fun extensionOf(fileName: String): String {
        val idx = fileName.lastIndexOf('.')
        if (idx < 0 || idx == fileName.length - 1) {
            return ""
        }
        return fileName.substring(idx + 1).lowercase()
    }

    /** 取不含扩展名的文件名 */
    fun baseNameOf(fileName: String): String {
        val idx = fileName.lastIndexOf('.')
        return if (idx > 0) fileName.substring(0, idx) else fileName
    }
}
