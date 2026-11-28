package com.offlinelisten.booktts.core.text

/**
 * 汉语拼音 → 近似 IPA（Android 专用）。
 *
 * 全程用算法实现，不为每个拼音写查表：
 *   1. 剥离声调符号（ā á ǎ à … ǖ ǘ ǚ ǜ ü / u:），同时记下声调（1/2/3/4/5/0）
 *   2. 拆分「声母 + 韵母」：zh/ch/sh 是双字母，必须先匹配长的
 *   3. y / w 按汉语拼音正字法折算成 i / u / ü 开头的韵母
 *   4. 韵母与声母分别查 IPA 对照表，再拼上声调后缀
 *
 * 例："chóng" → "t͡ʂʰʊŋ˧˥"
 */

/** 不圆唇双弧符（t͡ɕ / t͡ʂ），用转义写法避免源码里出现不可见组合字符 */
private const val TIE_BAR = "\u0361"

/** 带调元音 → (基础元音, 声调)；无调元音 ü → 声调 0 */
private val TONE_MAP: Map<Char, Pair<Char, Int>> = mapOf(
    'ā' to ('a' to 1), 'á' to ('a' to 2), 'ǎ' to ('a' to 3), 'à' to ('a' to 4),
    'ē' to ('e' to 1), 'é' to ('e' to 2), 'ě' to ('e' to 3), 'è' to ('e' to 4),
    'ī' to ('i' to 1), 'í' to ('i' to 2), 'ǐ' to ('i' to 3), 'ì' to ('i' to 4),
    'ō' to ('o' to 1), 'ó' to ('o' to 2), 'ǒ' to ('o' to 3), 'ò' to ('o' to 4),
    'ū' to ('u' to 1), 'ú' to ('u' to 2), 'ǔ' to ('u' to 3), 'ù' to ('u' to 4),
    'ǖ' to ('ü' to 1), 'ǘ' to ('ü' to 2), 'ǚ' to ('ü' to 3), 'ǜ' to ('ü' to 4),
    'ü' to ('ü' to 0)
)

/** ê 后跟的组合声调符号（U+0304/0301/030C/0300） */
private val COMBINING_TONE: Map<Char, Int> = mapOf(
    '\u0304' to 1, '\u0301' to 2, '\u030C' to 3, '\u0300' to 4
)

/** 声母表（长的排前面：zh / ch / sh 必须先于 z / c / s 匹配） */
private val INITIALS: List<String> = listOf(
    "zh", "ch", "sh",
    "b", "p", "m", "f",
    "d", "t", "n", "l",
    "g", "k", "h",
    "j", "q", "x",
    "r",
    "z", "c", "s"
)

/** 声母 → IPA */
private val INITIAL_IPA: Map<String, String> = mapOf(
    "b" to "p", "p" to "pʰ", "m" to "m", "f" to "f",
    "d" to "t", "t" to "tʰ", "n" to "n", "l" to "l",
    "g" to "k", "k" to "kʰ", "h" to "x",
    "j" to "t${TIE_BAR}ɕ", "q" to "t${TIE_BAR}ɕʰ", "x" to "ɕ",
    "zh" to "t${TIE_BAR}ʂ", "ch" to "t${TIE_BAR}ʂʰ", "sh" to "ʂ", "r" to "ɻ",
    "z" to "ts", "c" to "tsʰ", "s" to "s"
)

/** 韵母 → IPA */
private val FINAL_IPA: Map<String, String> = mapOf(
    "a" to "a", "o" to "o", "e" to "ɤ", "ê" to "ɛ",
    "i" to "i", "u" to "u", "ü" to "ü",
    "ai" to "ai", "ei" to "ei", "ao" to "ɑu", "ou" to "ou",
    "an" to "an", "en" to "ən", "ang" to "aŋ", "eng" to "əŋ", "ong" to "ʊŋ",
    "er" to "ɤɻ",
    "ia" to "ia", "ie" to "ie", "iao" to "iɑu", "iou" to "iou",
    "ian" to "ian", "in" to "in", "iang" to "iaŋ", "ing" to "iŋ", "iong" to "iʊŋ",
    "ua" to "ua", "uo" to "uo", "uai" to "uai", "uei" to "uei",
    "uan" to "uan", "uen" to "uən", "uang" to "uaŋ", "ueng" to "uəŋ",
    "üe" to "üe", "üan" to "üan", "ün" to "ün",
    // 「yo」折算出的 io，表中未列，此处补一条近似值
    "io" to "jo"
)

/** 声调后缀（IPA 标调符号） */
private val TONE_SUFFIX: Map<Int, String> = mapOf(
    1 to "˥",
    2 to "˧˥",
    3 to "˨˩˧",
    4 to "˩˥",
    5 to "˧"
)

/**
 * 拼音 → 近似 IPA。
 */
object PinyinIpa {

    /** 把带声调的汉语拼音转成近似 IPA，例如 "chóng" -> "t͡ʂʰʊŋ˧˥" */
    fun toIpa(pinyin: String): String {
        val src = pinyin.trim()
        if (src.isEmpty()) {
            return ""
        }

        // 1. 剥离声调
        val sb = StringBuilder()
        var tone = 0
        var i = 0
        while (i < src.length) {
            val ch = src[i]
            val mapped = TONE_MAP[ch]
            if (mapped != null) {
                sb.append(mapped.first)
                if (tone == 0 && mapped.second > 0) {
                    tone = mapped.second
                }
                i++
                continue
            }
            if (ch == 'u' && i + 1 < src.length && src[i + 1] == ':') {
                // u: 是 ü 的另一种写法
                sb.append('ü')
                i += 2
                continue
            }
            if (ch == 'ê') {
                var mark = 0
                var j = i + 1
                while (j < src.length) {
                    val t = COMBINING_TONE[src[j]]
                    if (t == null) {
                        break
                    }
                    if (mark == 0) {
                        mark = t
                    }
                    j++
                }
                sb.append('ê')
                if (tone == 0 && mark > 0) {
                    tone = mark
                }
                i = j
                continue
            }
            sb.append(ch)
            i++
        }

        val syllable = sb.toString()
        if (syllable.isEmpty()) {
            return ""
        }

        // 2. 拆分声母 + 韵母
        var initial = ""
        var finalPart: String
        if (syllable.startsWith("y")) {
            finalPart = yFinal(syllable)
        } else if (syllable.startsWith("w")) {
            finalPart = wFinal(syllable)
        } else {
            var matched = ""
            for (k in INITIALS.indices) {
                if (syllable.startsWith(INITIALS[k])) {
                    matched = INITIALS[k]
                    break
                }
            }
            if (matched.isEmpty()) {
                // 零声母音节：a o e ê ai ei ao ou an en ang eng er …
                finalPart = syllable
            } else {
                initial = matched
                finalPart = syllable.substring(matched.length)
                finalPart = normalizeFinal(finalPart, initial)
            }
        }

        // 3. 韵母 → IPA
        var finalIpa = FINAL_IPA[finalPart] ?: return ""

        // ü 在 j/q/x 后写作 ɥ；在 n/l 后仍写 ü
        if (initial == "j" || initial == "q" || initial == "x") {
            finalIpa = finalIpa.replace("ü", "ɥ")
        }

        // 4. 声母 → IPA
        val initialIpa = if (initial.isEmpty()) "" else (INITIAL_IPA[initial] ?: return "")

        // 5. 拼上声调后缀
        return initialIpa + finalIpa + (TONE_SUFFIX[tone] ?: "")
    }

    /**
     * y 开头的音节折算：
     *   yi→i, yu→ü, ye→ie, you→iou, yan→ian, yin→in, yang→iang,
     *   ying→ing, yong→iong, ya→ia, yo→io
     */
    private fun yFinal(s: String): String {
        return when {
            s.startsWith("yu") -> "ü" + s.substring(2)
            s.startsWith("yi") -> s.substring(1)
            else -> "i" + s.substring(1)
        }
    }

    /**
     * w 开头的音节折算：
     *   wu→u, wa→ua, wo→uo, wai→uai, wei→uei, wan→uan,
     *   wen→uen, wang→uang, weng→ueng
     */
    private fun wFinal(s: String): String {
        // w + u 合并成一个 u（wu→u），其余是 u + 韵母
        return if (s.startsWith("wu")) "u" + s.substring(2) else "u" + s.substring(1)
    }

    /**
     * 声母之后的韵母正字法归一：
     *   iu→iou, ui→uei（缩写的复韵母）
     *   un→uen（lun/chun 之类）
     *   ue→üe（nüe / lüe）
     *   j/q/x 后的 u 实为 ü：ju→jü, jue→jüe, juan→jüan, jun→jün
     */
    private fun normalizeFinal(finalPart: String, initial: String): String {
        val palatal = initial == "j" || initial == "q" || initial == "x"
        if (palatal) {
            return when {
                finalPart == "iu" -> "iou"
                finalPart == "ui" -> "uei"
                finalPart.startsWith("u") -> "ü" + finalPart.substring(1)
                else -> finalPart
            }
        }
        return when (finalPart) {
            "iu" -> "iou"
            "ui" -> "uei"
            "un" -> "uen"
            "ue" -> "üe"
            else -> finalPart
        }
    }
}
