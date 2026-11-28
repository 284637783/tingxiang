package com.offlinelisten.booktts.core.player

import com.offlinelisten.booktts.core.text.Utterance

/**
 * 断点续播：从「本章已读字数」算出该从哪一条朗读单元接着读。
 *
 * 以前重开一本书只会回到**章节开头**，章内读了半章也白读。
 * 现在把「读到第几个字」记下来，重开时精确落到那一条上接着读。
 *
 * 纯函数，不碰 Android 框架，可以直接写单元测试。
 */
object ResumePoint {

    /** 断点位置 */
    data class Point(
        /** 从第几条朗读单元继续（等于条数表示本章已读完） */
        val utteranceIndex: Int,
        /** 断点之前已读的字数 */
        val charDone: Int,
        /** 断点所在的原文段落序号（-1 表示章节标题本身或未知） */
        val paragraphIndex: Int
    )

    /**
     * 定位断点。
     *
     * 字数的口径和播放时完全一致：读完一条就把这条的字数加进 `charDone`。
     * 所以定位时从头累加，找到**第一条「累加后会超过已读字数」的**那条，
     * 它就是要接着读的那一条；它之前所有条的字数就是新的 `charDone`。
     *
     * @param utterances 本章的朗读单元
     * @param charDone 本章已读字数（<= 0 表示从头开始）
     */
    fun locate(utterances: List<Utterance>, charDone: Int): Point {
        if (utterances.isEmpty()) return Point(0, 0, -1)
        if (charDone <= 0) return Point(0, 0, -1)
        var acc = 0
        for (i in utterances.indices) {
            val len = utterances[i].text.length
            if (acc + len > charDone) {
                return Point(i, acc, utterances[i].paragraphIndex)
            }
            acc += len
        }
        // 本章已经读完
        return Point(utterances.size, acc, -1)
    }
}
