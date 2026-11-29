package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.music.EndAction
import com.offlinelisten.booktts.core.music.NextAction
import com.offlinelisten.booktts.core.music.PlayMode
import com.offlinelisten.booktts.core.music.PlaybackRules
import com.offlinelisten.booktts.core.music.PrevAction
import com.offlinelisten.booktts.core.music.RepeatMode
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 播放决策规则的单元测试。
 *
 * 重点盯住两件事：
 *  - 单曲循环时，一首播完要**接着放**（不能停）；
 *  - 单曲循环时，手动点上一首 / 下一首要**真的换歌**。
 */
class PlaybackRulesTest {

    // ------------------------------------------------------------ 播放模式推导

    @Test
    fun `播放模式推导出循环方式`() {
        assertEquals(RepeatMode.OFF, PlayMode.SHUFFLE.repeat)
        assertEquals(RepeatMode.ONE, PlayMode.ONE.repeat)
        assertEquals(RepeatMode.ALL, PlayMode.ALL.repeat)
    }

    // ------------------------------------------------------------ 一首播完之后

    @Test
    fun `单曲循环时一首播完要重播这一首`() {
        assertEquals(EndAction.REPEAT_CURRENT, PlaybackRules.endAction(PlayMode.ONE))
    }

    @Test
    fun `列表和随机播完都进下一首`() {
        assertEquals(EndAction.ADVANCE, PlaybackRules.endAction(PlayMode.ALL))
        assertEquals(EndAction.ADVANCE, PlaybackRules.endAction(PlayMode.SHUFFLE))
    }

    // ------------------------------------------------------------ 手动下一首

    @Test
    fun `单曲循环时点下一首要切到下一首而不是重播当前`() {
        assertEquals(
            NextAction.Switch(3),
            PlaybackRules.nextAction(index = 2, size = 5, mode = PlayMode.ONE)
        )
    }

    @Test
    fun `单曲循环时在队尾点下一首绕回队首`() {
        assertEquals(NextAction.Switch(0), PlaybackRules.nextAction(4, 5, PlayMode.ONE))
    }

    @Test
    fun `列表循环到队尾绕回队首`() {
        assertEquals(NextAction.Switch(0), PlaybackRules.nextAction(4, 5, PlayMode.ALL))
    }

    @Test
    fun `随机播到队尾停下来`() {
        assertEquals(NextAction.Stop, PlaybackRules.nextAction(4, 5, PlayMode.SHUFFLE))
    }

    @Test
    fun `队列只有一首歌时单曲循环继续放它`() {
        assertEquals(NextAction.Switch(0), PlaybackRules.nextAction(0, 1, PlayMode.ONE))
    }

    @Test
    fun `空队列点下一首直接停`() {
        assertEquals(NextAction.Stop, PlaybackRules.nextAction(0, 0, PlayMode.ONE))
    }

    // ------------------------------------------------------------ 手动上一首

    @Test
    fun `单曲循环时点上一首要切到上一首`() {
        // 即便已经播了 30 秒（超过 3 秒的「回到开头」门槛），单曲模式也照样切歌
        assertEquals(
            PrevAction.Switch(1),
            PlaybackRules.prevAction(index = 2, size = 5, mode = PlayMode.ONE, positionMs = 30_000)
        )
    }

    @Test
    fun `单曲循环时在队首点上一首绕到队尾`() {
        assertEquals(
            PrevAction.Switch(4),
            PlaybackRules.prevAction(index = 0, size = 5, mode = PlayMode.ONE, positionMs = 1_000)
        )
    }

    @Test
    fun `列表循环播超过三秒按上一首先回到本曲开头`() {
        assertEquals(
            PrevAction.Restart,
            PlaybackRules.prevAction(index = 2, size = 5, mode = PlayMode.ALL, positionMs = 30_000)
        )
    }

    @Test
    fun `列表循环在三秒内按上一首直接切上一首`() {
        assertEquals(
            PrevAction.Switch(1),
            PlaybackRules.prevAction(index = 2, size = 5, mode = PlayMode.ALL, positionMs = 2_000)
        )
    }

    @Test
    fun `随机在队首按上一首停在队首`() {
        assertEquals(
            PrevAction.Switch(0),
            PlaybackRules.prevAction(index = 0, size = 5, mode = PlayMode.SHUFFLE, positionMs = 1_000)
        )
    }

    @Test
    fun `只有一首歌时按上一首回到开头`() {
        assertEquals(
            PrevAction.Restart,
            PlaybackRules.prevAction(index = 0, size = 1, mode = PlayMode.ONE, positionMs = 30_000)
        )
    }

    @Test
    fun `空队列按上一首回到开头`() {
        assertEquals(
            PrevAction.Restart,
            PlaybackRules.prevAction(index = 0, size = 0, mode = PlayMode.ONE, positionMs = 0)
        )
    }
}
