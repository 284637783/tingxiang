package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.player.PlaybackRate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 语速/音调唯一真源的单元测试。
 *
 * 这里守的是用户实测反馈的那条：**设了加速播放，速度就要恒定**。
 */
class PlaybackRateTest {

    @Test
    fun `用户设几倍就是几倍`() {
        assertEquals(1.5f, PlaybackRate.effectiveSpeed(1.5f), 0.0001f)
        assertEquals(0.75f, PlaybackRate.effectiveSpeed(0.75f), 0.0001f)
        assertEquals(2.0f, PlaybackRate.effectiveSpeed(2.0f), 0.0001f)
        assertEquals(1.2f, PlaybackRate.effectivePitch(1.2f), 0.0001f)
    }

    @Test
    fun `等于1时归一到1`() {
        assertEquals(1.0f, PlaybackRate.effectiveSpeed(1.0f), 0.0001f)
        assertEquals(1.0f, PlaybackRate.effectiveSpeed(1.002f), 0.0001f)
        assertEquals(1.0f, PlaybackRate.effectivePitch(0.999f), 0.0001f)
    }

    @Test
    fun `超出范围被夹住`() {
        assertEquals(PlaybackRate.MAX_SPEED, PlaybackRate.effectiveSpeed(9f), 0.0001f)
        assertEquals(PlaybackRate.MIN_SPEED, PlaybackRate.effectiveSpeed(0.01f), 0.0001f)
        assertEquals(PlaybackRate.MAX_PITCH, PlaybackRate.effectivePitch(5f), 0.0001f)
        assertEquals(PlaybackRate.MIN_PITCH, PlaybackRate.effectivePitch(0.01f), 0.0001f)
    }

    @Test
    fun `播放层能变速时文件按1倍合成`() {
        // 播放层做变速 → 文件保持 1.0，改速不用重新合成
        assertEquals(1.0f, PlaybackRate.engineRate(true, 1.5f), 0.0001f)
        // 播放层做不了 → 文件按目标倍率合成，播放层按 1.0 放
        assertEquals(1.5f, PlaybackRate.engineRate(false, 1.5f), 0.0001f)
        assertEquals(1.0f, PlaybackRate.enginePitch(true, 1.2f), 0.0001f)
        assertEquals(1.2f, PlaybackRate.enginePitch(false, 1.2f), 0.0001f)
    }

    @Test
    fun `引擎直读用的是用户的倍率而不是文件合成的倍率`() {
        // 这就是「速度忽快忽慢」的根因：
        // 以前引擎直读拿的是文件合成的倍率 —— 播放层能变速时它恒等于 1.0，
        // 于是文件播放那句 1.5×、引擎直读那句 1.0×。
        assertEquals(1.5f, PlaybackRate.directSpeakRate(1.5f), 0.0001f)
        assertEquals(1.5f, PlaybackRate.directSpeakPitch(1.5f), 0.0001f)
    }

    @Test
    fun `直读超时阈值慢放时放宽快放时不变`() {
        assertEquals(1.0f, PlaybackRate.directSpeakTimeoutScale(1.0f), 0.0001f)
        assertEquals(2.0f, PlaybackRate.directSpeakTimeoutScale(0.5f), 0.0001f)
        assertEquals(1.0f, PlaybackRate.directSpeakTimeoutScale(2.0f), 0.0001f)
    }

    @Test
    fun `换气停顿按语速缩放`() {
        // 1.5 倍速时停顿缩短到 2/3，节奏才和原来一样
        assertEquals(600L, PlaybackRate.scalePause(900L, 1.5f))
        assertEquals(0L, PlaybackRate.scalePause(0L, 1.5f))
        // 有下限，不会缩到没有
        assertTrue(PlaybackRate.scalePause(100L, 4.0f) >= 120L)
    }

    @Test
    fun `判定1的容差`() {
        assertTrue(PlaybackRate.isNeutral(1.0f))
        assertTrue(PlaybackRate.isNeutral(1.004f))
        assertTrue(!PlaybackRate.isNeutral(1.5f))
    }
}
