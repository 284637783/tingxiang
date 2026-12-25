package com.offlinelisten.booktts.core.player

/**
 * 「是不是已经读到全书最后了」的判定。
 *
 * 一本书读完以后再按播放，以前是把状态机推进一个「没有内容可播」的位置 ——
 * 轻则没反应，重则直接闪退。
 * 现在改成明确的行为：从第 1 章重新开始读。
 *
 * 纯函数，不碰 Android 框架，可以直接写单元测试。
 */
object PlaybackEnd {

    /**
     * @param chapterIndex 当前在第几章（0 起）
     * @param chapterCount 全书一共几章
     * @param utteranceIndex 本章读到第几条朗读单元（0 起）
     * @param utteranceCount 本章一共几条朗读单元
     */
    fun atBookEnd(
        chapterIndex: Int,
        chapterCount: Int,
        utteranceIndex: Int,
        utteranceCount: Int
    ): Boolean {
        // 连章都没有 → 谈不上读完
        if (chapterCount <= 0) return false
        // 后面还有章 → 还没读完
        if (chapterIndex < chapterCount - 1) return false
        // 已经是最后一章，且本章的内容也读完了
        // （本章一条朗读单元都没有时，同样算读到了头）
        return utteranceIndex >= utteranceCount
    }
}
