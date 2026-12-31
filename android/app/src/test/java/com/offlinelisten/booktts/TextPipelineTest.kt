package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.text.NumberReader
import com.offlinelisten.booktts.core.text.PhonemeAnnotator
import com.offlinelisten.booktts.core.text.Polyphone
import com.offlinelisten.booktts.core.text.PinyinIpa
import com.offlinelisten.booktts.core.text.Segmenter
import com.offlinelisten.booktts.core.text.SsmlBuilder
import com.offlinelisten.booktts.core.text.TextPipeline
import com.offlinelisten.booktts.core.text.TextSettings
import com.offlinelisten.booktts.core.text.Utterance
import com.offlinelisten.booktts.core.text.UtteranceKind
import com.offlinelisten.booktts.core.text.VoiceProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「拟人化朗读管线」的单元测试。
 *
 * 这一层是整个应用的灵魂：数字读法、多音字、断句停顿一旦退化，
 * 朗读就会立刻变得像机器人。这里把关键行为钉死。
 */
class TextPipelineTest {

    private val settings = TextSettings()

    // ------------------------------------------------------------ 数字读法

    @Test
    fun `年份逐位读`() {
        assertEquals("二零二四年", NumberReader.expandNumbers("2024年"))
    }

    @Test
    fun `章节序号转中文`() {
        assertEquals("第三章", NumberReader.expandNumbers("第3章"))
    }

    @Test
    fun `百分号`() {
        assertEquals("百分之十二点五", NumberReader.expandNumbers("12.5%"))
    }

    @Test
    fun `两位小时的时间读法`() {
        assertEquals("十点三十分", NumberReader.expandNumbers("10:30"))
    }

    @Test
    fun `一位小时的时间读法`() {
        assertEquals("四点三十分", NumberReader.expandNumbers("4:30"))
    }

    @Test
    fun `带秒的时间读法`() {
        // 分钟为 00 时不念「零分」，这才是自然中文：八点十五秒
        assertEquals("八点十五秒", NumberReader.expandNumbers("8:00:15"))
        assertEquals("八点三十分十五秒", NumberReader.expandNumbers("8:30:15"))
    }

    @Test
    fun `分钟保留前导零`() {
        assertEquals("三点零五分", NumberReader.expandNumbers("3点05分"))
    }

    @Test
    fun `万位分组`() {
        assertEquals("二百三十万", NumberReader.expandNumbers("2300000"))
    }

    @Test
    fun `千分位`() {
        assertEquals("二万三千五百", NumberReader.expandNumbers("23,500"))
    }

    @Test
    fun `货币`() {
        assertEquals("一百元", NumberReader.expandNumbers("¥100"))
    }

    @Test
    fun `日期`() {
        assertEquals("二零二四年三月五日", NumberReader.expandNumbers("2024-03-05"))
    }

    @Test
    fun `手机号逐位读`() {
        assertEquals("一三八零零一三八零零零", NumberReader.expandNumbers("13800138000"))
    }

    @Test
    fun `区间读作到`() {
        assertEquals("三到五", NumberReader.expandNumbers("3-5"))
    }

    // ------------------------------------------------------------ 多音字

    @Test
    fun `重庆读重`() {
        assertEquals("[=chóng]重庆", Polyphone.annotatePolyphones("重庆"))
    }

    @Test
    fun `银行读行`() {
        assertEquals("银[=háng]行", Polyphone.annotatePolyphones("银行"))
    }

    @Test
    fun `银行行长两个行都纠偏`() {
        val out = Polyphone.annotatePolyphones("银行行长")
        assertTrue("应含 háng，实际: $out", out.contains("[=háng]"))
        assertTrue("应含 zhǎng，实际: $out", out.contains("[=zhǎng]"))
        // 剥掉标记后必须与原文逐字相同
        assertEquals("银行行长", PhonemeAnnotator.stripMarkers(out))
    }

    @Test
    fun `词典规模`() {
        assertTrue("词典条目应不少于 90，实际 ${Polyphone.dictSize()}", Polyphone.dictSize() >= 90)
    }

    @Test
    fun `默认读音不加标注`() {
        // 「一行」中的行 读 háng，但默认 xíng；「一行」上下文无触发词时用默认读音
        val out = Polyphone.annotatePolyphones("一切行动")
        assertFalse("不应无谓标注，实际: $out", out.contains("[=de]"))
    }

    // ------------------------------------------------------------ 多音字跨段上下文

    @Test
    fun `段首字能借上一段的触发词`() {
        // 「银」在上一段末尾、「行」在下一段开头，两个字合起来才是「银行」。
        // 只看本段的话，段首那个字永远等不到前文，只能按默认读音念。
        val out = Polyphone.annotatePolyphones("行里", contextBefore = "他把钱存进银")
        assertEquals("[=háng]行里", out)
    }

    @Test
    fun `段尾字能借下一段的触发词`() {
        // 「行」在段尾、「业」在下一段开头 —— 「行业」读 háng
        val out = Polyphone.annotatePolyphones("这行", contextAfter = "业竞争激烈")
        assertEquals("这[=háng]行", out)
    }

    @Test
    fun `没有上下文时行为不变`() {
        assertEquals("[=chóng]重庆", Polyphone.annotatePolyphones("重庆"))
        assertEquals("银[=háng]行", Polyphone.annotatePolyphones("银行"))
    }

    @Test
    fun `相邻段落不会影响段内判定`() {
        // 上下文只是把判定窗口接长，段内本来就对的读音不能被改坏
        assertEquals("[=chóng]重庆", Polyphone.annotatePolyphones("重庆", "前面的话", "后面的话"))
    }

    @Test
    fun `跨段上下文不会改变正文`() {
        val out = Polyphone.annotatePolyphones("行里", contextBefore = "他把钱存进银")
        assertEquals("行里", PhonemeAnnotator.stripMarkers(out))
    }

    @Test
    fun `管线也能把相邻段落传进去`() {
        val settings = TextSettings(correctPolyphone = true)
        val out = TextPipeline.prepareText("行里", settings, "他把钱存进银", "")
        assertTrue("应含 háng，实际: $out", out.contains("[=háng]"))
    }

    // ------------------------------------------------------------ 拼音转 IPA

    @Test
    fun `拼音转IPA`() {
        val ipa = PinyinIpa.toIpa("chóng")
        assertTrue("应包含声母与韵母，实际: $ipa", ipa.contains("ʂ") && ipa.contains("ŋ"))
    }

    @Test
    fun `零声母音节也能转换`() {
        assertFalse("a 不应为空", PinyinIpa.toIpa("a").isEmpty())
        assertFalse("ai 不应为空", PinyinIpa.toIpa("ai").isEmpty())
    }

    @Test
    fun `wu折叠成单u`() {
        assertFalse(PinyinIpa.toIpa("wu").isEmpty())
    }

    @Test
    fun `无法识别的拼音返回空`() {
        assertEquals("", PinyinIpa.toIpa("xyz"))
    }

    // ------------------------------------------------------------ 断句与停顿

    @Test
    fun `一个自然段合成一条朗读单元`() {
        // 整段交给引擎一次合成，句间韵律才连得起来。
        // 早期版本按句号拆开，每句一个音频文件，听感是「机关枪」。
        val list = TextPipeline.prepare("第一句话。第二句话。", settings)
        assertEquals("同一段内的多个句子应合成一条，实际 ${list.map { it.text }}", 1, list.size)
        assertTrue("整段文字应完整保留", list[0].text.contains("第一句话"))
        assertTrue("整段文字应完整保留", list[0].text.contains("第二句话"))
    }

    @Test
    fun `段落之间用换气停顿连接`() {
        val list = TextPipeline.prepare("第一句话。第二句话。\n第三句话。", settings)
        assertEquals("两段应切出两条，实际 ${list.size}", 2, list.size)
        assertEquals("段落之间应留换气停顿", settings.paragraphPauseMs, list[0].pauseAfterMs)
    }

    @Test
    fun `句间停顿交给引擎不再叠加静音`() {
        // 引擎在句末标点处本来就会停；播放层再叠一段静音就成了「双重停顿」。
        val list = TextPipeline.prepare("这是第一句。这是第二句。这是第三句。", settings)
        assertEquals("整段应只有一条，不按句号拆", 1, list.size)
        assertEquals(
            "不应再叠加句末静音，只保留段落换气",
            settings.paragraphPauseMs, list[0].pauseAfterMs
        )
    }

    @Test
    fun `段落停顿随倍率缩放`() {
        val scaled = settings.copy(pauseScale = 2.0f)
        val list = TextPipeline.prepare("一段话。\n另一段话。", scaled)
        assertEquals(settings.paragraphPauseMs * 2, list[0].pauseAfterMs)
    }

    @Test
    fun `短碎句不再被强行合并`() {
        // 「嗯。」「是啊。」本来就是完整句子，真人读到这里会有停顿和语气变化，
        // 强行并进下一句反而更假。整段合成后引擎会自己处理。
        val list = TextPipeline.prepare("嗯。是啊。我们出发吧。", settings)
        assertEquals("短句应原样保留在段落里", 1, list.size)
        assertTrue("开头应是完整的短句", list[0].text.startsWith("嗯。"))
    }

    @Test
    fun `标题单独成句`() {
        val list = TextPipeline.prepareChapter("第二章 分岔口", "正文内容在这里。", settings)
        assertTrue("首条应为标题", list.first().kind == UtteranceKind.TITLE)
        assertEquals("第二章 分岔口", list.first().text)
    }

    @Test
    fun `超长段落在标点处切开并留技术性接缝`() {
        val long = (1..60).joinToString("，") { "这是第${it}个很长的分句" } + "。"
        val list = TextPipeline.prepare(long, settings)
        assertTrue("长段应被切开，实际 ${list.size}", list.size > 1)
        // 多音字标记会占几个字符，留一点余量
        assertTrue(
            "单块过长：${list.map { it.text.length }}",
            list.all { it.text.length <= settings.maxChunkChars + 24 }
        )
        assertEquals("块之间是技术性接缝", settings.chunkSeamMs, list[0].pauseAfterMs)
        assertEquals(
            "最后一块之后才是段落停顿",
            settings.paragraphPauseMs, list[list.size - 1].pauseAfterMs
        )
    }

    @Test
    fun `切块不会把多音字标记切成两半`() {
        // 「长大」是 polyphone，标记会在断句前插进文本
        val text = "他慢慢地长大。".repeat(60)
        val list = TextPipeline.prepare(text, settings)
        for (u in list) {
            val opens = u.text.count { it == '[' }
            val closes = u.text.count { it == ']' }
            assertTrue("标记被切开了: ${u.text}", opens == closes)
        }
    }

    // ------------------------------------------------------------ SSML 输出

    @Test
    fun `纯文本模式不含任何标签`() {
        val u = Utterance("[=chóng]重庆真好看……", UtteranceKind.BODY, 100)
        val text = SsmlBuilder.build(u, VoiceProfile())
        assertFalse("不应有 <", text.contains("<"))
        assertFalse("不应有 [=", text.contains("[="))
        assertTrue("应保留正文", text.contains("重庆"))
    }

    @Test
    fun `SSML模式包speak并插入break`() {
        val u = Utterance("重庆真好看……", UtteranceKind.BODY, 100)
        val text = SsmlBuilder.build(u, VoiceProfile(useSsml = true))
        assertTrue(text.startsWith("<speak>"))
        assertTrue(text.endsWith("</speak>"))
        assertTrue("省略号应变成 break，实际: $text", text.contains("<break time=\"420ms\"/>"))
    }

    @Test
    fun `SSML模式不输出语速标签`() {
        // 语速由播放层的 MediaPlayer.setPlaybackParams 承担（与引擎无关、带音高保持）。
        // 如果这里再输出 <prosody rate>，两者叠加会变成双倍语速。
        val body = Utterance("重庆真好看。", UtteranceKind.BODY, 100)
        val bodyText = SsmlBuilder.build(body, VoiceProfile(useSsml = true, speed = 1.5f))
        assertFalse("不应输出语速标签，实际: $bodyText", bodyText.contains("prosody"))

        val title = Utterance("第二章", UtteranceKind.TITLE, 700)
        val titleText = SsmlBuilder.build(title, VoiceProfile(useSsml = true, speed = 1.5f))
        assertFalse("标题也不应输出语速标签，实际: $titleText", titleText.contains("prosody"))
        assertTrue(titleText.startsWith("<speak>"))
    }

    @Test
    fun `SSML模式按风格请求对应性别的音色`() {
        // <voice gender="male"> 是 SSML 标准标签：认它的引擎能直接给出真正的男声，
        // 不认的引擎会忽略（表现为和现在一样，靠变调模拟）。
        val u = Utterance("重庆真好看。", UtteranceKind.BODY, 100)
        val male = SsmlBuilder.build(u, VoiceProfile(useSsml = true, voiceGender = "male"))
        assertTrue("应请求男声，实际: $male", male.contains("<voice gender=\"male\">"))
        assertTrue(male.endsWith("</voice></speak>"))

        val female = SsmlBuilder.build(u, VoiceProfile(useSsml = true, voiceGender = "female"))
        assertTrue("应请求女声，实际: $female", female.contains("<voice gender=\"female\">"))

        // 没指定性别时不要加这个标签
        val none = SsmlBuilder.build(u, VoiceProfile(useSsml = true))
        assertFalse("不应带 voice 标签，实际: $none", none.contains("voice gender"))
        assertTrue(none.startsWith("<speak>"))

        // 关掉 SSML 时绝不能出现标签（否则引擎会把标签念出来）
        val plain = SsmlBuilder.build(u, VoiceProfile(useSsml = false, voiceGender = "male"))
        assertFalse("纯文本模式不应有标签，实际: $plain", plain.contains("<"))
    }

    @Test
    fun `语速完全按用户设定不再逐句微调`() {
        // 以前标题句会慢 6%、对话句音调会亮 3%。
        // 用户把语速调成 1.5 之后那个微调就跟着回来 ——
        // 同一本书里「标题比正文慢一点」，听着就是「速度不稳定」。
        val title = Utterance("第二章", UtteranceKind.TITLE, 700)
        val adj = SsmlBuilder.adjust(title, VoiceProfile(speed = 1.5f, titleRate = 0.94f))
        assertEquals("标题的语速应与用户设定一致，实际 ${adj.speed}", 1.5f, adj.speed, 0.0001f)

        val body = Utterance("正文", UtteranceKind.BODY, 100)
        val adj2 = SsmlBuilder.adjust(body, VoiceProfile(speed = 1.5f))
        assertEquals("正文的语速应与用户设定一致，实际 ${adj2.speed}", 1.5f, adj2.speed, 0.0001f)
    }

    @Test
    fun `phoneme模式包音素标签`() {
        val u = Utterance("[=chóng]重庆", UtteranceKind.BODY, 100)
        val text = SsmlBuilder.build(u, VoiceProfile(usePhoneme = true, useSsml = true))
        assertTrue("应含 phoneme，实际: $text", text.contains("<phoneme alphabet=\"ipa\" ph=\""))
        assertTrue("应保留汉字", text.contains("重"))
    }

    @Test
    fun `音调也不逐句微调`() {
        val title = Utterance("第二章", UtteranceKind.TITLE, 700)
        val adj = SsmlBuilder.adjust(title, VoiceProfile(speed = 1.0f, pitch = 1.2f))
        assertEquals("标题的音调应与用户设定一致，实际 ${adj.pitch}", 1.2f, adj.pitch, 0.0001f)

        val dialogue = Utterance("“你好。”", UtteranceKind.DIALOGUE, 100)
        val adj2 = SsmlBuilder.adjust(dialogue, VoiceProfile(speed = 1.0f, pitch = 1.2f))
        assertEquals("对话的音调应与用户设定一致，实际 ${adj2.pitch}", 1.2f, adj2.pitch, 0.0001f)
    }

    @Test
    fun `语速与音调被夹在合法区间`() {
        val adj = SsmlBuilder.adjust(Utterance("x"), VoiceProfile(speed = 9f, pitch = 0.01f))
        assertTrue(adj.speed <= 2.0f)
        assertTrue(adj.pitch >= 0.5f)
    }

    // ------------------------------------------------------------ 归一化

    @Test
    fun `去掉汉字之间的空格但保留标题空格`() {
        val out = com.offlinelisten.booktts.core.text.Normalizer.normalizeText("你 好 吗", settings)
        assertEquals("你好吗", out)
        val out2 = com.offlinelisten.booktts.core.text.Normalizer.normalizeText("第二章 分岔口", settings)
        assertEquals("第二章 分岔口", out2)
    }

    @Test
    fun `全角数字转半角`() {
        val out = com.offlinelisten.booktts.core.text.Normalizer.normalizeText("２０２４年", settings)
        assertTrue(out.startsWith("2024"))
    }

    @Test
    fun `管线顺序保证数字先于断句`() {
        val out = TextPipeline.prepareText("3.14 是一个常数", settings)
        assertTrue("小数点不应残留，实际: $out", !out.contains("3.14"))
    }

    // ------------------------------------------------------------ 技术书的标签与代码

    @Test
    fun `完整标签整块去掉不会把标签名念出来`() {
        // 书里举 SSML 例子时，<speak> 被念成「speak」—— 真实踩过的坑。
        // 只把尖括号换成空格是不够的，标签名会留下来被念出来。
        val u = Utterance("<speak>你好</speak>", UtteranceKind.BODY, 100)
        val text = SsmlBuilder.build(u, VoiceProfile())
        assertFalse("不应残留标签名，实际: $text", text.contains("speak"))
        assertTrue("正文要保留，实际: $text", text.contains("你好"))
    }

    @Test
    fun `带属性的标签也整块去掉`() {
        val u = Utterance("<voice gender=\"male\">你好</voice>", UtteranceKind.BODY, 100)
        val text = SsmlBuilder.build(u, VoiceProfile())
        assertFalse("不应残留 gender，实际: $text", text.contains("gender"))
        assertFalse("不应残留 voice，实际: $text", text.contains("voice"))
        assertTrue("正文要保留，实际: $text", text.contains("你好"))
    }

    @Test
    fun `数学里的不等号不会被当成标签吃掉`() {
        // 尖括号后面跟的是空格，不是标签名 —— 不能把它当成标签整块删掉，
        // 不然「当 a < b 时成立」会变成「当 a 时成立」，意思都变了。
        val u = Utterance("当 a < b 时成立", UtteranceKind.BODY, 100)
        val text = SsmlBuilder.build(u, VoiceProfile())
        assertTrue("a 与 b 之间的内容不该被吃掉，实际: $text", text.contains("b 时成立"))
        assertTrue("正文要保留，实际: $text", text.contains("当 a"))
    }

    @Test
    fun `代码块可以按开关跳过`() {
        val code = "正文开始。\n```kotlin\nif (speak < 100) { return }\n```\n正文结束。"
        val skipped = com.offlinelisten.booktts.core.text.Normalizer.normalizeText(
            code,
            settings.copy(skipCodeBlocks = true)
        )
        assertFalse("代码块不该留下，实际: $skipped", skipped.contains("speak"))
        assertTrue("正文要保留，实际: $skipped", skipped.contains("正文开始"))
        assertTrue("正文要保留，实际: $skipped", skipped.contains("正文结束"))

        val kept = com.offlinelisten.booktts.core.text.Normalizer.normalizeText(
            code,
            settings.copy(skipCodeBlocks = false)
        )
        assertTrue("关掉开关时代码要保留，实际: $kept", kept.contains("speak"))
    }

    @Test
    fun `缩进代码也能被跳过`() {
        val code = "正文开始。\n    if (speak < 100) { return }\n正文结束。"
        val skipped = com.offlinelisten.booktts.core.text.Normalizer.normalizeText(
            code,
            settings.copy(skipCodeBlocks = true)
        )
        assertFalse("缩进代码不该留下，实际: $skipped", skipped.contains("speak"))
        assertTrue("正文要保留，实际: $skipped", skipped.contains("正文开始"))
    }
}
