package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.tts.SsmlProbe
import com.offlinelisten.booktts.core.tts.SsmlSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SSML 支持探测的判定逻辑。
 *
 * 这一组测试守住的是「别让引擎把标签念出来」这条底线：
 * 判定偏松 → 用户听到「speak 小于」；判定偏紧 → 多音字纠偏用不了。
 */
class SsmlProbeTest {

    @Test
    fun `引擎认标签时判定为支持`() {
        // 只念出中间那个「一」，大约 0.3 秒
        assertEquals(SsmlSupport.YES, SsmlProbe.verdict(300L))
    }

    @Test
    fun `引擎把标签念出来时判定为不支持`() {
        // 「speak 小于 voice gender equals male ... speak 大于」念完要好几秒
        assertEquals(SsmlSupport.NO, SsmlProbe.verdict(5_000L))
    }

    @Test
    fun `恰好卡在阈值上算支持`() {
        assertEquals(SsmlSupport.YES, SsmlProbe.verdict(SsmlProbe.MAX_SUPPORTED_MS))
    }

    @Test
    fun `超过阈值一毫秒就不算支持`() {
        assertEquals(SsmlSupport.NO, SsmlProbe.verdict(SsmlProbe.MAX_SUPPORTED_MS + 1))
    }

    @Test
    fun `测不出时长时按不支持处理`() {
        // 宁可信「不支持」也不发标签 —— 这是安全的那一边
        assertEquals(SsmlSupport.UNKNOWN, SsmlProbe.verdict(null))
    }

    @Test
    fun `未知状态不能算可用`() {
        assertFalse(SsmlSupport.UNKNOWN.usable)
        assertFalse(SsmlSupport.NO.usable)
        assertTrue(SsmlSupport.YES.usable)
    }

    @Test
    fun `探测文本里包含我们真正会发的四种标签`() {
        val p = SsmlProbe.PROBE_TEXT
        assertTrue(p.contains("<speak>"))
        assertTrue(p.contains("<voice gender="))
        assertTrue(p.contains("<phoneme"))
        assertTrue(p.contains("<break"))
    }

    @Test
    fun `探测文本里必须有正文否则测不准`() {
        // 标签全被剥掉的话，测出来的时长和「被念出来」没法区分
        assertTrue(SsmlProbe.PROBE_TEXT.contains("一"))
    }
}
