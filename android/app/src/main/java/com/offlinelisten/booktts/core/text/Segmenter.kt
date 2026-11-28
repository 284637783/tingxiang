package com.offlinelisten.booktts.core.text

import com.offlinelisten.booktts.core.text.Normalizer.isNoiseLine
import com.offlinelisten.booktts.core.text.Normalizer.isWrappedByQuote

/**
 * 断句引擎：把一整章文字切成适合朗读的单元。
 *
 * ## 为什么要改成「段落级」
 *
 * 早期版本是**一句一合成**：按句号把段落拆成若干句，每句单独合成一个音频文件，
 * 播完一句就在文件之间插一段固定毫秒的静音再播下一句。
 * 这样听起来必然是「一顿一顿」的，根因有三：
 *
 *  1. 引擎每次只拿到一句，**没有上下文**，无法做连读与语气衔接；
 *  2. 引擎在句末标点处**本来就会停**，播放层再叠一段静音 → **双重停顿**；
 *  3. 每个句子边界都是一次**音频硬切**，接缝生硬。
 *
 * 现在改成 **一个自然段 = 一个朗读单元**，整段文本一次性交给引擎合成：
 *  - 句间停顿完全由引擎依据标点自行决定，节奏连贯；
 *  - 段落之间才由播放层补一段可调的换气停顿（真人读段落本来就要换气）；
 *  - 合成次数从「一句一次」降到「一段一次」，合成等待也被预合成掩盖。
 *
 * 超长段落（没有分段的长文、表格、诗歌）才会在标点处二次切开，
 * 切点优先选**句末标点** —— 引擎在那里会自然收尾，接缝最不突兀。
 *
 * 逐行对应 ArkTS：entry/src/main/ets/core/text/Segmenter.ets
 */

private const val TERMINALS = "。！？!?…‥"
private const val SENTENCE_CLOSERS = "”’」』\"')）】"
private const val CLAUSE_BREAKS = "，,、；;：:"

private val TITLE_PATTERN = Regex(
    "^(第[一二三四五六七八九十百千零〇\\d]+[章节回卷部篇集话幕折]|序[章言曲]?|楔子|前言|引子|后记|尾声|附录|番外|自序|跋)"
)
private val LIST_PATTERN = Regex("^(\\s*)((\\d{1,2}[.、)])|([一二三四五六七八九十]+[、.)])|([-•*·]\\s))")

/**
 * 断句引擎。
 */
object Segmenter {

    /** 句子切分：保留终止标点与其后的右引号 */
    private fun splitSentences(paragraph: String): List<String> {
        val out = mutableListOf<String>()
        val buf = StringBuilder()
        var i = 0
        while (i < paragraph.length) {
            val ch: Char = paragraph[i]
            buf.append(ch)
            if (TERMINALS.indexOf(ch) >= 0) {
                while (i + 1 < paragraph.length && TERMINALS.indexOf(paragraph[i + 1]) >= 0) {
                    i++
                    buf.append(paragraph[i])
                }
                while (i + 1 < paragraph.length && SENTENCE_CLOSERS.indexOf(paragraph[i + 1]) >= 0) {
                    i++
                    buf.append(paragraph[i])
                }
                out.add(buf.toString())
                buf.clear()
            }
            i++
        }
        val rest: String = buf.toString().trim()
        if (rest.isNotEmpty()) {
            out.add(rest)
        }
        return out
    }

    /**
     * 判断一个朗读块是不是「纯对话」。
     *
     * 保守判定：整块被一对引号包住，或者块里每一句都被引号包住，才算对话。
     * 混着叙述的段落仍按正文处理，不会莫名其妙变调。
     */
    private fun isDialogueBlock(text: String): Boolean {
        val t: String = text.trim()
        if (t.length < 2) {
            return false
        }
        if (isWrappedByQuote(t)) {
            return true
        }
        val sentences = splitSentences(t)
        if (sentences.size < 2) {
            return false
        }
        return sentences.all { isWrappedByQuote(it) }
    }

    /**
     * 在文本里找一个切点（返回切点之后的下标；0 表示找不到合适的切点）。
     *
     * 优先切在**句末标点**之后：引擎读到那里会自然收尾，接缝最不突兀。
     * 找不到就退到逗号级停顿点，最后才硬切。
     */
    private fun findCutPoint(text: String, maxChars: Int): Int {
        val lower: Int = (maxChars * 0.45f).toInt().coerceAtLeast(1)
        val upper: Int = minOf(maxChars, text.length)
        if (upper <= lower) {
            return 0
        }
        // 1) 句末标点
        for (i in upper - 1 downTo lower) {
            if (TERMINALS.indexOf(text[i]) >= 0) {
                var end = i + 1
                while (end < text.length && SENTENCE_CLOSERS.indexOf(text[end]) >= 0) {
                    end++
                }
                return end
            }
        }
        // 2) 逗号级停顿点
        for (i in upper - 1 downTo lower) {
            if (CLAUSE_BREAKS.indexOf(text[i]) >= 0) {
                return i + 1
            }
        }
        return 0
    }

    /**
     * 避免把多音字标记 `[=pinyin]` 切成两半。
     *
     * 标记是断句**之前**就插进文本的，切口正好落在标记中间的话，
     * 两块文本里都会留下半个标记，合成时会被念出来或被丢掉。
     * 遇到这种切口就往后挪到标记结束处。
     */
    private fun avoidSplittingMarker(text: String, cut: Int): Int {
        if (cut <= 0 || cut >= text.length) return cut
        val open = text.lastIndexOf("[=", cut - 1)
        if (open < 0) return cut
        val close = text.indexOf(']', open)
        // close < open 说明没有闭合，不是标记；close < cut 说明标记没被切开
        if (close < 0 || close < cut) return cut
        return close + 1
    }

    /**
     * 把一段（可能很长的）正文切成若干朗读块。
     *
     * 返回的块之间，句末标点不会被吃掉 —— 标点是引擎判断停顿的依据，必须留在块里。
     */
    private fun splitIntoChunks(text: String, maxChars: Int): List<String> {
        if (text.length <= maxChars) {
            return listOf(text)
        }
        val chunks = mutableListOf<String>()
        var rest = text
        while (rest.length > maxChars) {
            val cut = findCutPoint(rest, maxChars)
            if (cut <= 0) {
                // 连标点都没有：硬切
                chunks.add(rest.substring(0, maxChars))
                rest = rest.substring(maxChars)
            } else {
                val safe = avoidSplittingMarker(rest, cut)
                chunks.add(rest.substring(0, safe))
                rest = rest.substring(safe)
            }
        }
        val tail: String = rest.trim()
        if (tail.isNotEmpty()) {
            chunks.add(tail)
        }
        return chunks.map { it.trim() }.filter { it.isNotEmpty() }
    }

    /**
     * 把整章文字切成朗读单元。
     *
     * 段落序号必须连续：空行与噪声行被跳过时不占用编号，
     * 否则阅读模式按段落列表定位时会与朗读单元错位。
     */
    fun segmentText(text: String, settings: TextSettings): List<Utterance> {
        val result = mutableListOf<Utterance>()
        if (text.isEmpty()) {
            return result
        }
        val paragraphs: List<String> = text.split("\n")
        val maxLen: Int = settings.maxChunkChars.coerceIn(60, 1200)
        val seam: Int = settings.chunkSeamMs.coerceIn(0, 1000)
        val paragraphPause: Int =
            Math.round(settings.paragraphPauseMs * settings.pauseScale.coerceIn(0.5f, 2.0f)).toInt()
        var paragraphIndex = 0

        for (p in paragraphs.indices) {
            val raw: String = paragraphs[p].trim()
            if (raw.isEmpty()) {
                continue
            }
            if (isNoiseLine(raw)) {
                continue
            }

            // 标题行：短 + 命中标题特征
            var paragraphKind: String = UtteranceKind.BODY
            if (raw.length <= 40 && TITLE_PATTERN.containsMatchIn(raw)) {
                paragraphKind = UtteranceKind.TITLE
            } else if (raw.length <= 60 && LIST_PATTERN.containsMatchIn(raw)) {
                paragraphKind = UtteranceKind.LIST
            }

            val chunks: List<String> = splitIntoChunks(raw, maxLen)
            for (ci in chunks.indices) {
                val chunk: String = chunks[ci]
                if (chunk.isEmpty()) {
                    continue
                }
                var kind: String = paragraphKind
                if (kind == UtteranceKind.BODY && isDialogueBlock(chunk)) {
                    kind = UtteranceKind.DIALOGUE
                }
                // 段落最后一块后面才是换气停顿；中间的块之间只留技术性接缝。
                val pause: Int = if (ci == chunks.size - 1) paragraphPause else seam
                result.add(Utterance(chunk, kind, pause, paragraphIndex = paragraphIndex))
            }
            paragraphIndex++
        }
        return result
    }

    /**
     * 把章节标题单独切一条（标题通常不带句号，会被并入正文，这里单独处理）。
     */
    fun makeTitleUtterance(title: String): Utterance {
        return Utterance(title.trim(), UtteranceKind.TITLE, 720).copy(isTitle = true)
    }
}
