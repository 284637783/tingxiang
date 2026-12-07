package com.offlinelisten.booktts.core.music

/**
 * 曲库搜索的「最近搜索」记录。
 *
 * 曲库里的歌多了以后，想听某一首得先搜索；而搜索是边打字边筛的，
 * 每次想再听同一首都得把词重新打一遍。这里把搜过的词留下来：
 * 打开搜索框就能看到最近搜过什么，点一下直接筛。
 *
 * 纯函数，不碰 Android 框架，可以直接写单元测试。
 */
object SearchHistory {

    /** 最多留多少条 —— 太多就不是「最近」了，十条足够覆盖日常 */
    const val MAX = 10

    /**
     * 记一条搜索词。
     *
     * - 首尾空白去掉，换行压成空格（搜索框是单行的，正常不会有换行）；
     * - 空白词直接忽略，**原样返回原列表**（这样调用方能靠「列表没变」跳过写盘）；
     * - 忽略大小写去重：搜过的词再搜一次，就把它挪到最前面，不留两条；
     * - 超出 [MAX] 时丢掉最旧的。
     */
    fun add(current: List<String>, raw: String): List<String> {
        val q = raw.trim().replace('\n', ' ').replace('\r', ' ')
        if (q.isBlank()) return current
        val rest = current.filterNot { it.equals(q, ignoreCase = true) }
        return (listOf(q) + rest).take(MAX)
    }

    /** 删掉一条（忽略大小写）。没有这条就原样返回。 */
    fun remove(current: List<String>, target: String): List<String> {
        val t = target.trim()
        if (t.isBlank()) return current
        val next = current.filterNot { it.equals(t, ignoreCase = true) }
        return if (next.size == current.size) current else next
    }

    /** 编成一行文本存起来：一条一行。 */
    fun encode(list: List<String>): String = list.joinToString("\n")

    /** 解码：读不出来、空行、超过上限的，都收拾干净。 */
    fun decode(text: String): List<String> =
        text.split('\n')
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .take(MAX)
}
