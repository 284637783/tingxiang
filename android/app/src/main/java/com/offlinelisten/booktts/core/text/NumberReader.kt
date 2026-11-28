package com.offlinelisten.booktts.core.text

/**
 * 中文数字读法引擎。
 *
 * 机械 TTS 最容易露馅的地方就是数字："第3章"读成"第三章"还算能忍，
 * "2024年"读成"两千零二十四"就完全不像人话。这里把数字按语境翻成口语读法：
 *   2024年     → 二零二四年
 *   第3章      → 第三章
 *   12.5%      → 百分之十二点五
 *   10:30      → 十点三十分
 *   2300000    → 二百三十万
 *
 * 逐行对应 ArkTS：entry/src/main/ets/core/text/NumberReader.ets
 */

/** 阿拉伯数字 → 中文数字 */
private val CN_DIGITS: Array<String> = arrayOf("零", "一", "二", "三", "四", "五", "六", "七", "八", "九")
private val CN_UNITS: Array<String> = arrayOf("", "十", "百", "千")
private val CN_BIG: Array<String> = arrayOf("", "万", "亿", "兆")

/** 常见单位缩写 → 中文读法（按长度倒序匹配，避免 kg / k 冲突） */
private val UNIT_MAP: Array<Pair<String, String>> = arrayOf(
    "kg" to "千克",
    "mg" to "毫克",
    "km" to "千米",
    "cm" to "厘米",
    "mm" to "毫米",
    "ml" to "毫升",
    "hz" to "赫兹",
    "mb" to "兆字节",
    "gb" to "吉字节",
    "tb" to "太字节",
    "kb" to "千字节",
    "px" to "像素",
    "ms" to "毫秒"
)

/** 日期：2024-03-05 / 2024年3月5日 / 2024.3.5 */
private val DATE_RE = Regex("(\\d{4})\\s*[-/.年]\\s*(\\d{1,2})\\s*[-/.月]\\s*(\\d{1,2})\\s*日?")

private fun isDigit(ch: Char): Boolean {
    return ch in '0'..'9'
}

/** 取单个数字对应的中文；非数字原样保留（ArkTS 此处会得到 undefined） */
private fun digitToChinese(ch: Char): String {
    val d = ch - '0'
    return if (d in 0..9) CN_DIGITS[d] else ch.toString()
}

/**
 * 中文数字读法引擎。
 */
object NumberReader {

    /** 解析出来的一个数字 */
    private class NumToken {
        var digits: String = ""
        var frac: String = ""
        var end: Int = 0
    }

    /** 逐位读：2024 → 二零二四 */
    fun spellDigits(digits: String): String {
        val out = StringBuilder()
        for (i in digits.indices) {
            out.append(digitToChinese(digits[i]))
        }
        return out.toString()
    }

    /** 处理 4 位以内的一节（含前导零时的读法差异） */
    private fun sectionToChinese(sec: IntArray, hasLeadingZero: Boolean): String {
        val out = StringBuilder()
        var zeroPending = false
        for (i in sec.indices) {
            val d = sec[i]
            val pos = sec.size - 1 - i
            if (d == 0) {
                zeroPending = true
                continue
            }
            if (zeroPending && out.isNotEmpty()) {
                out.append('零')
            }
            zeroPending = false
            var piece: String = CN_DIGITS[d] + CN_UNITS[pos]
            // "12" 读作"十二"而不是"一十二"；若本节有前导零（前面补过零），则保留"一十"
            if (out.isEmpty() && pos == 1 && d == 1 && !hasLeadingZero) {
                piece = "十"
            }
            out.append(piece)
        }
        return out.toString()
    }

    /** 整数 → 中文（自动处理万/亿分节与零的补读） */
    fun intToChinese(numText: String): String {
        val trimmed: String = numText.replace(Regex("^0+"), "")
        if (trimmed.isEmpty()) {
            return "零"
        }
        // 防御：只处理纯数字，混入非数字字符时原样返回，避免出现 NaN / undefined
        for (i in trimmed.indices) {
            if (!isDigit(trimmed[i])) {
                return numText
            }
        }
        if (trimmed.length > 16) {
            return numText
        }
        val digits = IntArray(trimmed.length) { trimmed[it] - '0' }
        val sections = ArrayList<IntArray>()
        var end = digits.size
        while (end > 0) {
            val start = if (end - 4 > 0) end - 4 else 0
            sections.add(digits.copyOfRange(start, end))
            end -= 4
        }
        val out = StringBuilder()
        var pendingZero = false
        for (si in sections.indices.reversed()) {
            val sec: IntArray = sections[si]
            val leadingZero: Boolean = sec.size > 1 && sec[0] == 0
            val text: String = sectionToChinese(sec, leadingZero)
            if (text.isEmpty()) {
                pendingZero = true
                continue
            }
            if (out.isNotEmpty() && (pendingZero || (leadingZero && !out.toString().endsWith("零")))) {
                out.append('零')
            }
            pendingZero = false
            out.append(text).append(CN_BIG[si])
        }
        return if (out.isEmpty()) "零" else out.toString()
    }

    /** 小数部分 → 逐位读 */
    private fun fracToChinese(frac: String): String {
        val out = StringBuilder("点")
        for (i in frac.indices) {
            out.append(digitToChinese(frac[i]))
        }
        return out.toString()
    }

    /** 两位数读法：05 → 零五，30 → 三十（分钟/秒必须保留前导零，否则 3:05 会读成"三点五分"） */
    private fun readTwoDigits(value: String): String {
        var s: String = value
        if (s.length == 1) {
            s = "0" + s
        }
        if (s.length < 2) {
            return s
        }
        if (s[0] == '0') {
            return "零" + digitToChinese(s[1])
        }
        return intToChinese(s)
    }

    /** 时间读法 */
    private fun readTime(hh: String, mm: String, ss: String): String {
        var out: String = intToChinese(hh) + "点"
        if (ss.isNotEmpty()) {
            if (mm != "00") {
                out += readTwoDigits(mm) + "分"
            }
            out += readTwoDigits(ss) + "秒"
            return out
        }
        if (mm == "00") {
            return out + "整"
        }
        return out + readTwoDigits(mm) + "分"
    }

    /** 数字（整数或小数）的统一读法 */
    private fun readNumeric(digits: String, frac: String): String {
        var out: String = intToChinese(digits)
        if (frac.isNotEmpty()) {
            out += fracToChinese(frac)
        }
        return out
    }

    /** 预扫描：日期 2024-03-05 / 2024年3月5日 / 2024.3.5 */
    private fun replaceDates(text: String): String {
        val out = StringBuilder()
        var last = 0
        for (m in DATE_RE.findAll(text)) {
            out.append(text, last, m.range.first)
            out.append(spellDigits(m.groupValues[1])).append("年")
                .append(intToChinese(m.groupValues[2])).append("月")
                .append(intToChinese(m.groupValues[3])).append("日")
            last = m.range.last + 1
        }
        out.append(text, last, text.length)
        return out.toString()
    }

    /** 从 start 处读取一个数字（整数 + 可选小数 + 可选千分位） */
    private fun readNumberAt(src: String, start: Int): NumToken {
        val token = NumToken()
        var i = start
        val n = src.length
        val digits = StringBuilder()
        while (i < n && isDigit(src[i])) {
            digits.append(src[i])
            i++
        }
        // 千分位
        while (i < n && src[i] == ',' && i + 1 < n && isDigit(src[i + 1])) {
            i++
            while (i < n && isDigit(src[i])) {
                digits.append(src[i])
                i++
            }
        }
        token.digits = digits.toString()
        if (i < n && src[i] == '.' && i + 1 < n && isDigit(src[i + 1])) {
            i++
            val frac = StringBuilder()
            while (i < n && isDigit(src[i])) {
                frac.append(src[i])
                i++
            }
            token.frac = frac.toString()
        }
        token.end = i
        return token
    }

    /**
     * 主入口：把文本中的阿拉伯数字转成中文口语读法。
     */
    fun expandNumbers(text: String): String {
        if (text.isEmpty()) {
            return text
        }
        val src: String = replaceDates(text)
        val out = StringBuilder()
        var i = 0
        val n = src.length

        while (i < n) {
            val ch: Char = src[i]

            // 货币符号：¥100 → 一百元
            if ((ch == '¥' || ch == '￥') && i + 1 < n && isDigit(src[i + 1])) {
                val token: NumToken = readNumberAt(src, i + 1)
                out.append(readNumeric(token.digits, token.frac)).append("元")
                i = token.end
                continue
            }
            if ((ch == '$' || ch == '€' || ch == '£') && i + 1 < n && isDigit(src[i + 1])) {
                val token: NumToken = readNumberAt(src, i + 1)
                val unit: String = when (ch) {
                    '$' -> "美元"
                    '€' -> "欧元"
                    else -> "英镑"
                }
                out.append(readNumeric(token.digits, token.frac)).append(unit)
                i = token.end
                continue
            }

            if (!isDigit(ch)) {
                out.append(ch)
                i++
                continue
            }

            // 时间 10:30 / 8:00:15（小时可能是 1 位或 2 位）
            //
            // 与 ArkTS 的差异（有意为之）：ArkTS 的判定写的是 src[i + 1] === ':'，
            // 那样只能匹配「一位小时」，两位小时会退化成 "10:30" → "十:三十"（连冒号都被念出来），
            // 与 ArkTS 文件头注释里写的 "10:30 → 十点三十分" 自相矛盾，
            // 且分支内的 hEnd 变长扫描在该判定下永远只扫到 1 位。
            // 这里改成「先扫出数字串，再看后面是不是冒号」，恢复注释与验收标准描述的行为；
            // 一位小时（4:30 / 8:00:15）的读法与 ArkTS 完全一致。
            // 另修：ArkTS 秒字段从 j + 2 开始扫描，会丢掉秒的第一位数字
            //（"8:00:15" → "八点零五秒"），这里从 j + 1 开始，与注释里列出的格式一致。
            if (i == 0 || !isDigit(src[i - 1])) {
                var hEnd = i
                while (hEnd < n && isDigit(src[hEnd])) {
                    hEnd++
                }
                if (hEnd < n && src[hEnd] == ':' && hEnd + 1 < n && isDigit(src[hEnd + 1])) {
                    val hh: String = src.substring(i, hEnd)
                    var j = hEnd + 1
                    while (j < n && isDigit(src[j])) {
                        j++
                    }
                    val mm: String = src.substring(hEnd + 1, j)
                    var ss = ""
                    var end = j
                    if (j < n && src[j] == ':' && j + 1 < n && isDigit(src[j + 1])) {
                        var k = j + 1
                        while (k < n && isDigit(src[k])) {
                            k++
                        }
                        ss = src.substring(j + 1, k)
                        end = k
                    }
                    out.append(readTime(hh, mm, ss))
                    i = end
                    continue
                }
            }

            val token: NumToken = readNumberAt(src, i)
            val digits: String = token.digits
            val frac: String = token.frac
            val end: Int = token.end

            // 百分号
            if (end < n && (src[end] == '%' || src[end] == '％')) {
                out.append("百分之").append(readNumeric(digits, frac))
                i = end + 1
                continue
            }

            // 年份：2024年 → 二零二四年
            if (digits.length == 4 && end < n && src[end] == '年') {
                out.append(spellDigits(digits))
                i = end
                continue
            }

            // 长数字串（手机号 / 订单号 / 身份证）逐位读
            if (digits.length >= 8) {
                out.append(spellDigits(digits))
                i = end
                continue
            }

            // 分钟 / 秒：两位数且带前导零时保留零，否则 "3点05分" 会读成"三点五分"
            val nextCh: String = if (end < n) src[end].toString() else ""
            if ((nextCh == "分" || nextCh == "秒") && digits.length == 2 && digits[0] == '0') {
                out.append(readTwoDigits(digits))
                i = end
                continue
            }

            out.append(readNumeric(digits, frac))
            i = end

            // 区间 3-5 → 三到五
            if (i < n) {
                val sep: Char = src[i]
                if ((sep == '-' || sep == '~' || sep == '～') && i + 1 < n && isDigit(src[i + 1])) {
                    val token2: NumToken = readNumberAt(src, i + 1)
                    out.append("到").append(readNumeric(token2.digits, token2.frac))
                    i = token2.end
                }
            }
        }

        return replaceUnits(out.toString())
    }

    /** 单位缩写替换：12kg → 十二千克 */
    private fun replaceUnits(text: String): String {
        var out: String = text
        for (i in UNIT_MAP.indices) {
            val from: String = UNIT_MAP[i].first
            val to: String = UNIT_MAP[i].second
            val re = Regex("([0-9])" + from + "(?![A-Za-z])")
            out = re.replace(out, "$1" + to)
        }
        out = out.replace("℃", "摄氏度")
        out = out.replace("°C", "摄氏度")
        return out
    }
}
