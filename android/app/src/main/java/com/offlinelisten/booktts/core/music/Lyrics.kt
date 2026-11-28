package com.offlinelisten.booktts.core.music

/**
 * 一行歌词。
 *
 * [timeMs] 为 -1 表示**没有时间戳** —— 纯文本歌词（粘贴来的、没对齐时间的）
 * 也能显示，只是不能跟着歌滚动高亮。
 */
data class LyricLine(val timeMs: Long, val text: String)

/**
 * 一首歌的歌词。
 *
 * 分成两段：
 *  - [lines]：带时间戳的，**按时间升序**，用来做同步高亮；
 *  - [plainLines]：没有时间戳的纯文本，附在后面展示。
 *
 * 这样分是因为「带时间戳的行」要参与二分查找，
 * 混进无时间戳的行会把顺序弄乱。
 */
data class Lyrics(
    val lines: List<LyricLine> = emptyList(),
    val plainLines: List<String> = emptyList(),
    /** 手动微调（毫秒），正值 = 歌词整体提前显示 */
    val offsetMs: Long = 0L
) {
    val isEmpty: Boolean get() = lines.isEmpty() && plainLines.isEmpty()

    /** 有没有可用于同步的时间戳 */
    val hasTiming: Boolean get() = lines.isNotEmpty()

    /** 展示用的全部行（带时间的在前，纯文本的在后） */
    fun displayLines(): List<LyricLine> {
        if (plainLines.isEmpty()) return lines
        return lines + plainLines.map { LyricLine(-1L, it) }
    }

    /**
     * 播放到 [positionMs] 时应该高亮第几行；-1 表示暂时不高亮任何一行。
     *
     * 用二分查找：找最后一条「时间 <= 当前位置」的行。
     */
    fun indexAt(positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        // offset 为正 = 歌词整体提前显示（LRC 标准里 [offset:+500] 就是这个意思）
        val t = positionMs + offsetMs
        var lo = 0
        var hi = lines.size - 1
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= t) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }

    companion object {
        val EMPTY = Lyrics()
    }
}

/**
 * LRC 歌词解析 / 生成。
 *
 * 纯函数，不碰 Android 框架，可以直接写单元测试。
 *
 * 支持的格式：
 * ```
 * [ti:歌曲名]
 * [00:12.34]第一句
 * [00:15.6]第二句
 * [00:20.00][01:10.00]重复出现两次的一句
 * ```
 *
 * - 时间戳：`[mm:ss]`、`[mm:ss.xx]`、`[mm:ss.xxx]` 都能认；
 * - 一行可以有多个时间戳（同一句唱两遍）；
 * - `[ti:] [ar:] [al:] [by:] [offset:]` 这些元信息会被跳过，
 *   其中 `[offset:±毫秒]` 会被采纳为整体偏移；
 * - 完全没有时间戳的纯文本，也能解析（作为「无时间歌词」显示）。
 */
object LrcParser {

    /** 匹配行首的时间戳：`[mm:ss]` / `[mm:ss.xx]` / `[mm:ss.xxx]` */
    private val TIME = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")

    /** 元信息行，例如 `[ti:标题]` */
    private val META = Regex("""^\[[a-zA-Z]+:.*]$""")

    /** 增强 LRC 的逐字时间戳 `<00:12.34>`，直接丢掉 */
    private val WORD_TIME = Regex("""<[^>]*>""")

    /** `[offset:+500]` */
    private val OFFSET = Regex("""^\[offset:([+-]?\d+)]""")

    fun parse(text: String): Lyrics {
        if (text.isBlank()) return Lyrics.EMPTY
        val timed = ArrayList<LyricLine>()
        val plain = ArrayList<String>()
        var offset = 0L

        for (raw in text.split('\n')) {
            val line = raw.trim().removePrefix("\uFEFF")
            if (line.isEmpty()) continue

            // 元信息行
            if (META.matches(line)) {
                val m = OFFSET.find(line)
                if (m != null) offset = m.groupValues[1].toLongOrNull() ?: 0L
                continue
            }

            // 抓行首连续的若干个时间戳
            val times = ArrayList<Long>()
            var cursor = 0
            while (cursor < line.length) {
                val m = TIME.find(line, cursor) ?: break
                if (m.range.first != cursor) break
                times.add(toMillis(m))
                cursor = m.range.last + 1
            }
            val body = WORD_TIME.replace(line.substring(cursor), "").trim()

            if (times.isEmpty()) {
                // 没有时间戳：纯文本歌词
                if (body.isNotEmpty()) plain.add(body)
            } else {
                for (t in times) {
                    timed.add(LyricLine(t, body))
                }
            }
        }

        if (timed.isEmpty() && plain.isEmpty()) return Lyrics.EMPTY
        timed.sortBy { it.timeMs }
        return Lyrics(timed, plain, offset)
    }

    /** 把毫秒转回 LRC 的时间戳文本（写回文件时用） */
    fun formatTime(timeMs: Long): String {
        val safe = timeMs.coerceAtLeast(0L)
        val mm = safe / 60_000L
        val ss = (safe % 60_000L) / 1_000L
        val cs = (safe % 1_000L) / 10L
        return "[%02d:%02d.%02d]".format(mm, ss, cs)
    }

    /** 生成标准 LRC 文本（写回文件时用） */
    fun toLrc(lyrics: Lyrics): String {
        val sb = StringBuilder()
        if (lyrics.offsetMs != 0L) {
            sb.append("[offset:").append(lyrics.offsetMs).append("]\n")
        }
        for (line in lyrics.lines) {
            sb.append(formatTime(line.timeMs)).append(line.text).append('\n')
        }
        for (p in lyrics.plainLines) {
            sb.append(p).append('\n')
        }
        return sb.toString()
    }

    private fun toMillis(m: MatchResult): Long {
        val mm = m.groupValues[1].toLongOrNull() ?: 0L
        val ss = m.groupValues[2].toLongOrNull() ?: 0L
        val frac = when (val f = m.groupValues[3].length) {
            0 -> 0L
            1 -> (m.groupValues[3].toLongOrNull() ?: 0L) * 100L
            2 -> (m.groupValues[3].toLongOrNull() ?: 0L) * 10L
            else -> m.groupValues[3].toLongOrNull() ?: 0L
        }
        return mm * 60_000L + ss * 1_000L + frac
    }
}
