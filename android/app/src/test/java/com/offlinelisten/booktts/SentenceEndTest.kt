package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.text.SentenceEnd
import com.offlinelisten.booktts.core.text.SsmlBuilder
import com.offlinelisten.booktts.core.text.Utterance
import com.offlinelisten.booktts.core.text.UtteranceKind
import com.offlinelisten.booktts.core.text.VoiceProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 句尾优化：去掉送给引擎的文本末尾的句末标点。
 *
 * 引擎读到句末标点会给最后一个字套上句末语调，汉字的声调轮廓被改动，
 * 听着就是「每句话结尾那个字声调很怪」。这一组测试守住两件事：
 *  - 末尾的标点确实被去掉了；
 *  - 正文一个字都没少。
 */
class SentenceEndTest {

    @Test
    fun `句号被去掉`() {
        assertEquals("今天天气不错", SentenceEnd.strip("今天天气不错。"))
    }

    @Test
    fun `问号感叹号被去掉`() {
        assertEquals("真的吗", SentenceEnd.strip("真的吗？"))
        assertEquals("太好了", SentenceEnd.strip("太好了！"))
    }

    @Test
    fun `收尾的引号一起去掉`() {
        // 引号同样在告诉引擎「这里是一句话的结尾」，
        // 留着的话最后一个字照样会被套上句末语调。
        // 开引号留着没关系 —— 引擎不靠它判断句尾。
        assertEquals("他说：“好", SentenceEnd.strip("他说：“好。”"))
    }

    @Test
    fun `正文一个字都不少`() {
        val s = "重庆的银行行长都很厉害"
        assertEquals(s, SentenceEnd.strip(s + "。"))
    }

    @Test
    fun `句中的标点不动`() {
        assertEquals("他说，好", SentenceEnd.strip("他说，好"))
    }

    @Test
    fun `没有句末标点时原样返回`() {
        val s = "没有标点的标题"
        assertEquals(s, SentenceEnd.strip(s))
    }

    @Test
    fun `整段都是标点时原样返回`() {
        // 去掉就变成空文本，引擎会合成出一段没有内容的音频，反而是故障
        assertEquals("……", SentenceEnd.strip("……"))
    }

    @Test
    fun `空白也算句末`() {
        assertEquals("正文", SentenceEnd.strip("正文  \n"))
    }

    // ------------------------------------------------------------ 接到朗读管线里

    @Test
    fun `纯文本模式下去掉末尾标点`() {
        val u = Utterance("重庆真好看。", UtteranceKind.BODY, 100)
        val text = SsmlBuilder.build(u, VoiceProfile())
        assertEquals("重庆真好看", text)
    }

    @Test
    fun `关掉句尾优化时保留末尾标点`() {
        val u = Utterance("重庆真好看。", UtteranceKind.BODY, 100)
        val text = SsmlBuilder.build(u, VoiceProfile(stripSentenceEnd = false))
        assertEquals("重庆真好看。", text)
    }

    @Test
    fun `SSML 模式下同样去掉末尾标点`() {
        // 标点被包进 <speak> 之后同样会触发句末语调，所以要在包之前去
        val u = Utterance("重庆真好看。", UtteranceKind.BODY, 100)
        val text = SsmlBuilder.build(u, VoiceProfile(useSsml = true))
        assertTrue(text.startsWith("<speak>"))
        assertTrue(text.endsWith("</speak>"))
        assertFalse("句号不该留在里面，实际: $text", text.contains("。"))
    }

    @Test
    fun `省略号的停顿不会被一起去掉`() {
        // 「……」要变成 <break>，停顿不能因为去标点而丢掉
        val u = Utterance("重庆真好看……", UtteranceKind.BODY, 100)
        val text = SsmlBuilder.build(u, VoiceProfile(useSsml = true))
        assertTrue("省略号应变成 break，实际: $text", text.contains("<break time=\"420ms\"/>"))
    }

    @Test
    fun `多音字标记在去标点之后依然能被改写`() {
        val u = Utterance("[=chóng]重庆。", UtteranceKind.BODY, 100)
        val text = SsmlBuilder.build(u, VoiceProfile(usePhoneme = true, useSsml = true))
        assertTrue("应含 phoneme，实际: $text", text.contains("<phoneme alphabet=\"ipa\" ph=\""))
        assertTrue(text.contains("重"))
    }
}
