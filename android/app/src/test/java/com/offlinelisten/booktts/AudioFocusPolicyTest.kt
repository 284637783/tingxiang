package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.player.AudioFocusPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 音频焦点策略测试。
 *
 * 这一套逻辑只在真机上才看得出来（车机倒车、系统来电、导航播报），
 * 所以把判断抽成了纯函数，这里逐条钉死行为：
 *
 *  - 失去焦点**不能**等于「永久停止」——否则车机退出倒车档之后回不来；
 *  - 但也别无限重试——那会变成和别的应用互相掐的焦点战。
 */
class AudioFocusPolicyTest {

    @Test
    fun `永久失去焦点时要挂起而不是永久停止`() {
        // 关键行为：车机倒车时系统抢焦点，退出后要能自动接回来。
        assertEquals(
            AudioFocusPolicy.Action.SUSPEND,
            AudioFocusPolicy.onFocusChange(
                AudioFocusPolicy.LOSS,
                playing = true,
                engineSpeaking = false
            )
        )
    }

    @Test
    fun `本来就没在播时忽略焦点变化`() {
        assertEquals(
            AudioFocusPolicy.Action.IGNORE,
            AudioFocusPolicy.onFocusChange(
                AudioFocusPolicy.LOSS,
                playing = false,
                engineSpeaking = false
            )
        )
    }

    @Test
    fun `临时失去焦点时挂起等待焦点回来`() {
        assertEquals(
            AudioFocusPolicy.Action.SUSPEND,
            AudioFocusPolicy.onFocusChange(
                AudioFocusPolicy.LOSS_TRANSIENT,
                playing = true,
                engineSpeaking = false
            )
        )
    }

    @Test
    fun `引擎正在直接朗读时不打断`() {
        // 打断等于把话说到一半掐掉，而且引擎自己也要抢焦点
        assertEquals(
            AudioFocusPolicy.Action.IGNORE,
            AudioFocusPolicy.onFocusChange(
                AudioFocusPolicy.LOSS_TRANSIENT,
                playing = true,
                engineSpeaking = true
            )
        )
    }

    @Test
    fun `可以压低音量时继续播`() {
        assertEquals(
            AudioFocusPolicy.Action.DUCK,
            AudioFocusPolicy.onFocusChange(
                AudioFocusPolicy.LOSS_TRANSIENT_CAN_DUCK,
                playing = true,
                engineSpeaking = false
            )
        )
    }

    @Test
    fun `焦点回来时续播`() {
        assertEquals(
            AudioFocusPolicy.Action.RESUME,
            AudioFocusPolicy.onFocusChange(
                AudioFocusPolicy.GAIN,
                playing = true,
                engineSpeaking = false
            )
        )
    }

    @Test
    fun `未知的变化类型被忽略`() {
        assertEquals(
            AudioFocusPolicy.Action.IGNORE,
            AudioFocusPolicy.onFocusChange(999, playing = true, engineSpeaking = false)
        )
    }

    @Test
    fun `重新申请焦点的次数有限`() {
        assertTrue(AudioFocusPolicy.canReacquire(0))
        assertTrue(AudioFocusPolicy.canReacquire(1))
        assertTrue(AudioFocusPolicy.canReacquire(2))
        assertFalse(AudioFocusPolicy.canReacquire(AudioFocusPolicy.MAX_REACQUIRE))
        assertFalse(AudioFocusPolicy.canReacquire(99))
    }

    @Test
    fun `重试间隔逐次变长`() {
        val d0 = AudioFocusPolicy.reacquireDelayMs(0)
        val d1 = AudioFocusPolicy.reacquireDelayMs(1)
        val d2 = AudioFocusPolicy.reacquireDelayMs(2)
        assertEquals(AudioFocusPolicy.REACQUIRE_FIRST_DELAY_MS, d0)
        assertTrue(d1 > d0)
        assertTrue(d2 > d1)
        // 越往后等得越久，但要有上限，不能无限拖下去
        assertTrue(AudioFocusPolicy.reacquireDelayMs(99) <= d0 * 8)
    }

    @Test
    fun `超过时限就彻底让位`() {
        assertFalse(AudioFocusPolicy.shouldGiveUp(0))
        assertFalse(AudioFocusPolicy.shouldGiveUp(AudioFocusPolicy.GIVE_UP_AFTER_MS - 1))
        assertTrue(AudioFocusPolicy.shouldGiveUp(AudioFocusPolicy.GIVE_UP_AFTER_MS))
        assertTrue(AudioFocusPolicy.shouldGiveUp(AudioFocusPolicy.GIVE_UP_AFTER_MS + 1000))
    }

    @Test
    fun `焦点常量的取值与平台一致`() {
        // 与 android.media.AudioManager 的常量一一对应
        assertEquals(-1, AudioFocusPolicy.LOSS)
        assertEquals(-2, AudioFocusPolicy.LOSS_TRANSIENT)
        assertEquals(-3, AudioFocusPolicy.LOSS_TRANSIENT_CAN_DUCK)
        assertEquals(1, AudioFocusPolicy.GAIN)
    }
}
