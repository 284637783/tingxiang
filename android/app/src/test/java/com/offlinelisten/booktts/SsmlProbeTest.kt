package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.text.PinyinIpa
import com.offlinelisten.booktts.core.tts.SsmlProbe
import com.offlinelisten.booktts.core.tts.SsmlSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SSML 支持探测的判定逻辑。
 *
 * 这一组测试守住两件事：
 *  - 判定偏松 → 用户听到「speak 小于」「phoneme alphabet equals ipa」；
 *  - 判定偏紧 → 多音字纠偏用不了，「重」「行」「长」这类字一直读错。
 *
 * 探测是**对比式**的：拿带标签的合成时长和纯文本的合成时长比。
 * 绝对阈值会被慢引擎坑到（冷启动慢一点就被判成「不支持」），
 * 所以这里重点测「引擎慢多少、比值不变」。
 */
class SsmlProbeTest {

    @Test
    fun `引擎认标签时判定为支持`() {
        // 两段几乎一样长
        assertEquals(SsmlSupport.YES, SsmlProbe.verdict(320L, 300L))
    }

    @Test
    fun `引擎把标签念出来时判定为不支持`() {
        // 「phoneme alphabet equals ipa」念完要多好几秒
        assertEquals(SsmlSupport.NO, SsmlProbe.verdict(5_000L, 300L))
    }

    @Test
    fun `慢引擎不会被误判成不支持`() {
        // 冷启动慢的引擎：纯文本就要 3 秒，带标签的也差不多 3.1 秒。
        // 以前用 1.5 秒的绝对阈值，这里会被判成「不支持」，
        // 多音字纠偏从此再也没生效过。
        assertEquals(SsmlSupport.YES, SsmlProbe.verdict(3_100L, 3_000L))
    }

    @Test
    fun `慢引擎把标签念出来时仍然判为不支持`() {
        // 慢引擎念标签：比值一样很大，不能因为慢就放过
        assertEquals(SsmlSupport.NO, SsmlProbe.verdict(30_000L, 3_000L))
    }

    @Test
    fun `只多一点抖动也算支持`() {
        // 多出来不到容差 → 合成抖动，不是把标签念出来了
        assertEquals(SsmlSupport.YES, SsmlProbe.verdict(800L, 300L))
    }

    @Test
    fun `比值正好卡在阈值上算支持`() {
        val plain = 1_000L
        val tagged = (plain * SsmlProbe.MAX_RATIO).toLong()
        assertEquals(SsmlSupport.YES, SsmlProbe.verdict(tagged, plain))
    }

    @Test
    fun `比值超过阈值一毫秒就不算支持`() {
        val plain = 1_000L
        val tagged = (plain * SsmlProbe.MAX_RATIO).toLong() + 1
        assertEquals(SsmlSupport.NO, SsmlProbe.verdict(tagged, plain))
    }

    @Test
    fun `测不出时长时按不支持处理`() {
        // 宁可信「不支持」也不发标签 —— 这是安全的那一边
        assertEquals(SsmlSupport.UNKNOWN, SsmlProbe.verdict(null, 300L))
        assertEquals(SsmlSupport.UNKNOWN, SsmlProbe.verdict(300L, null))
        assertEquals(SsmlSupport.UNKNOWN, SsmlProbe.verdict(null, null))
    }

    @Test
    fun `基准时长为零时按测不出来处理`() {
        assertEquals(SsmlSupport.UNKNOWN, SsmlProbe.verdict(300L, 0L))
    }

    @Test
    fun `未知状态不能算可用`() {
        assertFalse(SsmlSupport.UNKNOWN.usable)
        assertFalse(SsmlSupport.NO.usable)
        assertTrue(SsmlSupport.YES.usable)
    }

    @Test
    fun `核心探测文本包含 speak 与 phoneme`() {
        // 这两个是多音字纠偏的命脉
        assertTrue(SsmlProbe.CORE_TEXT.contains("<speak>"))
        assertTrue(SsmlProbe.CORE_TEXT.contains("<phoneme"))
    }

    @Test
    fun `附加探测文本包含 voice 与 break`() {
        // 这两个只影响换男声与插停顿
        assertTrue(SsmlProbe.EXTRA_TEXT.contains("<voice gender="))
        assertTrue(SsmlProbe.EXTRA_TEXT.contains("<break"))
    }

    @Test
    fun `探测文本里必须有正文否则测不准`() {
        // 标签全被剥掉的话，测出来的时长和「被念出来」没法区分
        assertTrue(SsmlProbe.PLAIN_TEXT.contains("重"))
        assertTrue(SsmlProbe.CORE_TEXT.contains("重"))
        assertTrue(SsmlProbe.EXTRA_TEXT.contains("重"))
    }

    @Test
    fun `基准与核心探测的正文必须一致`() {
        // 两段内容不一样的话，时长比就没有意义了
        assertEquals(SsmlProbe.PLAIN_TEXT, "重")
        assertTrue(SsmlProbe.CORE_TEXT.contains(SsmlProbe.PLAIN_TEXT))
        assertTrue(SsmlProbe.EXTRA_TEXT.contains(SsmlProbe.PLAIN_TEXT))
    }

    @Test
    fun `核心探测用的是真正会下发的音素串`() {
        // 用简单串（如 "yi"）测不出来：引擎把音素当文字念出来也就多半秒，
        // 跟「一」的时长差不多，比值看不出问题。
        // 真正的 IPA 串念出来长得多，才测得准。
        val ipa = PinyinIpa.toIpa("chóng")
        assertTrue("音素串不应为空", ipa.isNotEmpty())
        assertTrue(
            "探测文本应含真正的音素串，实际: ${SsmlProbe.CORE_TEXT}",
            SsmlProbe.CORE_TEXT.contains(ipa)
        )
    }
}
