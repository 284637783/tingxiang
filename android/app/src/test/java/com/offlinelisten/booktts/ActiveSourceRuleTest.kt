package com.offlinelisten.booktts

import com.offlinelisten.booktts.ui.ActiveSourceRule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「最后活跃的播放来源」的判定。
 *
 * 守住的是这条：**冷启动时听书自动还原上次读到哪里，不能把来源改写成听书。**
 * 以前把 `preparing` 也算成「用户在听书」，于是每次冷启动都会把
 * 「上次听的是音乐」覆盖成「听书」，底部播放条永远显示成听书的状态。
 */
class ActiveSourceRuleTest {

    @Test
    fun `正在播就算动起来了`() {
        assertTrue(ActiveSourceRule.claims(playing = true, loading = false))
    }

    @Test
    fun `刚点开也算动起来了`() {
        // 在书架上点开一本书 / 在曲库点播放一首歌
        assertTrue(ActiveSourceRule.claims(playing = false, loading = true))
    }

    @Test
    fun `两边都停着就不改写`() {
        assertFalse(ActiveSourceRule.claims(playing = false, loading = false))
    }

    @Test
    fun `冷启动还原章节不会改写来源`() {
        // 冷启动时 restoreSession 会把 preparing 置成 true，
        // 但 playing / loading 都是 false —— 不能因此判成「用户在听书」
        assertFalse(ActiveSourceRule.claims(playing = false, loading = false))
    }

    @Test
    fun `同时在播也在加载同样算`() {
        assertTrue(ActiveSourceRule.claims(playing = true, loading = true))
    }

    // ---------------------------------------------------------------- 底部播放条

    @Test
    fun `音乐在播就显示音乐`() {
        assertTrue(
            ActiveSourceRule.preferMusic(
                musicActive = true,
                bookActive = false,
                lastIsMusic = false
            )
        )
    }

    @Test
    fun `听书在播就显示听书`() {
        assertFalse(
            ActiveSourceRule.preferMusic(
                musicActive = false,
                bookActive = true,
                lastIsMusic = true
            )
        )
    }

    @Test
    fun `两边都停着时显示最后活跃的那个`() {
        assertTrue(
            ActiveSourceRule.preferMusic(
                musicActive = false,
                bookActive = false,
                lastIsMusic = true
            )
        )
        assertFalse(
            ActiveSourceRule.preferMusic(
                musicActive = false,
                bookActive = false,
                lastIsMusic = false
            )
        )
    }

    @Test
    fun `两边都在动时看最后活跃的那个`() {
        assertTrue(
            ActiveSourceRule.preferMusic(
                musicActive = true,
                bookActive = true,
                lastIsMusic = true
            )
        )
        assertFalse(
            ActiveSourceRule.preferMusic(
                musicActive = true,
                bookActive = true,
                lastIsMusic = false
            )
        )
    }

    /**
     * v1.10.8 漏掉的就是这一条：
     * 冷启动时听书自动还原断点，preparing = true，
     * 底部条如果把它算成「听书在动」，就永远显示听书 —— 存得再对也没用。
     */
    @Test
    fun `冷启动还原断点不能把底部条抢成听书`() {
        // 还原断点只置 preparing，playing / loading 都是 false
        val bookActive = ActiveSourceRule.claims(playing = false, loading = false)
        assertFalse(bookActive)
        // 上次听的是音乐 —— 底部条必须还是音乐
        assertTrue(
            ActiveSourceRule.preferMusic(
                musicActive = false,
                bookActive = bookActive,
                lastIsMusic = true
            )
        )
    }
}
