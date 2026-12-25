package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.player.PlaybackEnd
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「这本书是不是已经读完了」的判定。
 *
 * 一本书读完以后再按播放，以前是把状态机推进一个「没有内容可播」的位置 ——
 * 轻则没反应，重则直接闪退。现在改成明确的行为：从第 1 章重新开始读。
 *
 * 这个判定必须准：
 *  - 判早了 → 还没读完就从头开始，用户白听；
 *  - 判晚了 → 走进「没有内容可播」的位置，又回到闪退。
 */
class PlaybackEndTest {

    @Test
    fun `最后一章读完就是全书读完`() {
        assertTrue(PlaybackEnd.atBookEnd(2, 3, 5, 5))
    }

    @Test
    fun `最后一章还没读完不算读完`() {
        assertFalse(PlaybackEnd.atBookEnd(2, 3, 4, 5))
    }

    @Test
    fun `前面几章永远不算读完`() {
        assertFalse(PlaybackEnd.atBookEnd(0, 3, 99, 5))
        assertFalse(PlaybackEnd.atBookEnd(1, 3, 99, 5))
    }

    @Test
    fun `只有一章时读完就是全书读完`() {
        assertTrue(PlaybackEnd.atBookEnd(0, 1, 3, 3))
        assertFalse(PlaybackEnd.atBookEnd(0, 1, 2, 3))
    }

    @Test
    fun `本章一条内容都没有也算读到了头`() {
        assertTrue(PlaybackEnd.atBookEnd(2, 3, 0, 0))
    }

    @Test
    fun `连章都没有时谈不上读完`() {
        assertFalse(PlaybackEnd.atBookEnd(0, 0, 0, 0))
    }

    @Test
    fun `章号越界时算读过了头`() {
        // 数据异常：章号比总章数还大 —— 已经越过全书末尾了
        assertTrue(PlaybackEnd.atBookEnd(3, 2, 10, 10))
    }
}
