package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.text.Segmenter
import com.offlinelisten.booktts.core.text.TextPipeline
import com.offlinelisten.booktts.core.text.TextSettings
import com.offlinelisten.booktts.core.tts.VoiceGender
import com.offlinelisten.booktts.core.tts.VoiceInfo
import com.offlinelisten.booktts.core.tts.VoiceMatcher
import com.offlinelisten.booktts.core.tts.VoicePresets
import com.offlinelisten.booktts.core.tts.VoiceQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 阅读模式与播音风格相关的单元测试 */
class ReaderAndPresetTest {

    private val settings = TextSettings()

    // ------------------------------------------------------------ 段落映射

    @Test
    fun `断句结果带段落序号`() {
        val text = "第一段第一句。\n第二段第一句。\n第三段第一句。"
        val list = TextPipeline.prepare(text, settings)
        assertTrue("应切出多条语句", list.size >= 3)
        // 第一段的语句都应标 0，第二段标 1……
        val byParagraph = list.groupBy { it.paragraphIndex }
        assertTrue("应至少有两个段落", byParagraph.size >= 3)
        assertEquals(0, byParagraph[0]!!.first().paragraphIndex)
        assertTrue("段落序号应递增", byParagraph.keys.max() > byParagraph.keys.min())
    }

    @Test
    fun `段落序号可用于定位朗读位置`() {
        val paragraphs = listOf("甲段落内容。", "乙段落内容。", "丙段落内容。")
        // 模拟播放器的准备方式：逐段准备并打上段落序号
        val all = paragraphs.flatMapIndexed { index, para ->
            TextPipeline.prepare(para, settings).map { it.copy(paragraphIndex = index) }
        }
        val target = all.indexOfFirst { it.paragraphIndex == 1 }
        assertTrue("应能定位到第 2 段", target >= 0)
        assertEquals(1, all[target].paragraphIndex)
        // 第 2 段之前的所有语句都属于第 1 段或标题
        assertTrue(all.take(target).none { it.paragraphIndex == 2 })
    }

    @Test
    fun `空段落与噪声行不参与切分`() {
        // 目录引导点这类页眉属于噪声行；空行与纯空白行直接跳过。
        // 注意纯数字行会先被中文化成「十二」，不再算噪声行（管线的既定顺序）。
        val text = "第一段。\n\n   \n........\n第二段。"
        val list = TextPipeline.prepare(text, settings)
        val paragraphs = list.map { it.paragraphIndex }.distinct().sorted()
        assertEquals("噪声行与空行应被跳过且序号连续", listOf(0, 1), paragraphs)
    }

    @Test
    fun `章节标题不占用正文段落序号`() {
        val list = TextPipeline.prepareChapter("第一章", "正文第一段。", settings)
        assertTrue("首条应是标题", list.first().isTitle)
        assertEquals("标题本身没有正文段落序号", -1, list.first().paragraphIndex)
        assertEquals("正文段落序号从 0 开始", 0, list[1].paragraphIndex)
    }

    // ------------------------------------------------------------ 播音风格

    @Test
    fun `预设表包含用户点名的风格`() {
        val names = VoicePresets.ALL.map { it.name }
        listOf(
            "男播音员", "女播音员", "温柔女声", "知性女士",
            "可爱女童", "率性御姐", "清纯少女", "阳光男生"
        ).forEach { assertTrue("缺少预设: $it", names.contains(it)) }
    }

    @Test
    fun `性别标注可区分`() {
        assertEquals(VoiceGender.FEMALE, VoicePresets.byId("gentle_female").gender)
        assertEquals(VoiceGender.MALE, VoicePresets.byId("male_announcer").gender)
        assertEquals(VoiceGender.FEMALE, VoicePresets.byId("female_announcer").gender)
        assertEquals(VoiceGender.MALE, VoicePresets.byId("sunny_boy").gender)
        assertEquals(VoiceGender.NEUTRAL, VoicePresets.byId("neutral").gender)
    }

    @Test
    fun `预设参数在合理区间`() {
        for (p in VoicePresets.ALL) {
            assertTrue("${p.name} 音调越界: ${p.pitch}", p.pitch in 0.5f..2.0f)
            assertTrue("${p.name} 语速越界: ${p.rate}", p.rate in 0.5f..2.0f)
            assertTrue("${p.name} 音量越界: ${p.volume}", p.volume in 0.0f..1.0f)
        }
    }

    @Test
    fun `按id取预设取不到时回退到标准播音`() {
        assertEquals("neutral", VoicePresets.byId("不存在的id").id)
        assertEquals("gentle_female", VoicePresets.byId("gentle_female").id)
    }

    // ------------------------------------------------------------ 音色性别判断

    @Test
    fun `按名字能识别常见引擎的音色性别`() {
        // 微软语音
        assertEquals(VoiceGender.FEMALE, VoiceMatcher.guessGenderByName("zh-CN-#cmn-Hans-CN-XiaoxiaoNeural"))
        assertEquals(VoiceGender.MALE, VoiceMatcher.guessGenderByName("zh-CN-#cmn-Hans-CN-YunxiNeural"))
        // 三星 / 通用英文命名
        assertEquals(VoiceGender.MALE, VoiceMatcher.guessGenderByName("Chinese (China)_Male"))
        assertEquals(VoiceGender.FEMALE, VoiceMatcher.guessGenderByName("Chinese (China)_Female"))
        // 国内预装中文名
        assertEquals(VoiceGender.MALE, VoiceMatcher.guessGenderByName("康康"))
        assertEquals(VoiceGender.FEMALE, VoiceMatcher.guessGenderByName("晓晓"))
    }

    @Test
    fun `female含male但不能被误判成男声`() {
        assertEquals(VoiceGender.FEMALE, VoiceMatcher.guessGenderByName("female"))
        assertEquals(VoiceGender.FEMALE, VoiceMatcher.guessGenderByName("Female zh-CN"))
        assertEquals(VoiceGender.MALE, VoiceMatcher.guessGenderByName("male"))
        assertEquals(VoiceGender.MALE, VoiceMatcher.guessGenderByName("Male zh-CN"))
    }

    @Test
    fun `mandarin这类词不会被误判成男声`() {
        // "man" 是 "mandarin" 的子串，不能拿它当男声标志
        assertEquals(VoiceGender.NEUTRAL, VoiceMatcher.guessGenderByName("Chinese (China) Mandarin"))
        assertEquals(VoiceGender.NEUTRAL, VoiceMatcher.guessGenderByName("音色1"))
    }

    @Test
    fun `性别对不上时音调会做补偿`() {
        val p = VoicePresets.byId("male_announcer")
        // 引擎里只有女声时，男声预设要把音调压低
        assertTrue(
            "女声配男声预设应压低音调",
            VoiceMatcher.compensatePitch(p.pitch, p.gender, VoiceGender.FEMALE) < p.pitch
        )
        // 性别一致则不补偿
        assertEquals(p.pitch, VoiceMatcher.compensatePitch(p.pitch, p.gender, VoiceGender.MALE))
        // 女声预设配男声音色则抬高
        val f = VoicePresets.byId("female_announcer")
        assertTrue(
            "男声配女声预设应抬高音调",
            VoiceMatcher.compensatePitch(f.pitch, f.gender, VoiceGender.MALE) > f.pitch
        )
        // 补偿后仍在合法区间
        for (preset in VoicePresets.ALL) {
            for (actual in VoiceGender.entries) {
                val v = VoiceMatcher.compensatePitch(preset.pitch, preset.gender, actual)
                assertTrue("${preset.name} 补偿后音调越界: $v", v in 0.5f..2.0f)
            }
        }
    }

    @Test
    fun `性别认不出来时也要补偿`() {
        // 这是「切换为男生了还是女生音色」的直接原因：
        // 绝大多数引擎的音色名看不出性别（华为的「语音1」、微软的 zh-CN-XiaoxiaoNeural），
        // 早期版本在这种时候直接不补偿 —— 「男播音员」只剩 0.93 的音调，听着还是女声。
        val p = VoicePresets.byId("male_announcer")
        val unknown = VoiceMatcher.compensatePitch(p.pitch, p.gender, VoiceGender.NEUTRAL)
        assertTrue("性别未知时也要压低音调: $unknown", unknown < p.pitch)
        assertTrue("补偿幅度要够听得出来: $unknown vs ${p.pitch}", unknown < p.pitch * 0.95f)

        val f = VoicePresets.byId("female_announcer")
        val unknownFemale = VoiceMatcher.compensatePitch(f.pitch, f.gender, VoiceGender.NEUTRAL)
        assertTrue("性别未知时也要抬高音调: $unknownFemale", unknownFemale > f.pitch)
    }

    @Test
    fun `找不到对应性别音色时会给出提示`() {
        val p = VoicePresets.byId("male_announcer")
        val matched = VoiceMatcher.VoicePick(null, true, VoiceGender.MALE)
        assertEquals("", VoiceMatcher.hintFor(p, matched))
        val mismatched = VoiceMatcher.VoicePick(null, false, VoiceGender.FEMALE)
        assertTrue(VoiceMatcher.hintFor(p, mismatched).contains("男声"))
        // 中性预设不提示
        assertEquals("", VoiceMatcher.hintFor(VoicePresets.byId("neutral"), mismatched))
    }

    // ------------------------------------------------------------ 音色挑选

    private fun voice(
        name: String,
        quality: Int = VoiceQuality.NORMAL,
        net: Boolean = false,
        gender: VoiceGender = VoiceGender.NEUTRAL,
        lang: String = "zh",
    ) = VoiceInfo(name, lang, quality, net, gender)

    @Test
    fun `自动挑选时优先用音质最高的本地音色`() {
        val voices = listOf(
            voice("音色1", VoiceQuality.NORMAL),
            voice("音色2", VoiceQuality.VERY_HIGH),
            voice("音色3", VoiceQuality.HIGH),
        )
        val pick = VoiceMatcher.pickVoice(voices, VoicePresets.byId("neutral"))
        assertEquals("应挑音质最高的", "音色2", pick.voice?.name)
    }

    @Test
    fun `需要联网的音色排在本地音色之后`() {
        val voices = listOf(
            voice("在线高清", VoiceQuality.VERY_HIGH, net = true),
            voice("本地普通", VoiceQuality.NORMAL, net = false),
        )
        val pick = VoiceMatcher.pickVoice(voices, VoicePresets.byId("neutral"))
        assertEquals("离线应用必须优先本地音色", "本地普通", pick.voice?.name)
    }

    @Test
    fun `性别相符时在同性别里挑音质最高的`() {
        val voices = listOf(
            voice("普通女声", VoiceQuality.NORMAL, gender = VoiceGender.FEMALE),
            voice("高清女声", VoiceQuality.VERY_HIGH, gender = VoiceGender.FEMALE),
            voice("男声", VoiceQuality.VERY_HIGH, gender = VoiceGender.MALE),
        )
        val pick = VoiceMatcher.pickVoice(voices, VoicePresets.byId("female_announcer"))
        assertEquals("应挑同性别里音质最高的", "高清女声", pick.voice?.name)
        assertTrue("性别应匹配", pick.genderMatched)
    }

    @Test
    fun `没有对应性别时退回中性音色而不是异性音色`() {
        val voices = listOf(
            voice("女声", VoiceQuality.VERY_HIGH, gender = VoiceGender.FEMALE),
            voice("中性音", VoiceQuality.NORMAL, gender = VoiceGender.NEUTRAL),
        )
        val pick = VoiceMatcher.pickVoice(voices, VoicePresets.byId("male_announcer"))
        assertEquals("应退回中性音色", "中性音", pick.voice?.name)
        assertTrue("性别不应算匹配", !pick.genderMatched)
    }

    @Test
    fun `非中文音色不会被选中`() {
        val voices = listOf(
            voice("English", VoiceQuality.VERY_HIGH, lang = "en"),
            voice("中文音", VoiceQuality.NORMAL, lang = "zh"),
        )
        val pick = VoiceMatcher.pickVoice(voices, VoicePresets.byId("neutral"))
        assertEquals("只应选中文音色", "中文音", pick.voice?.name)
    }

    @Test
    fun `音调补偿要听得出来但不能极端`() {
        // 补偿太小 → 「男播音员」听起来还是把女声，等于没有男声；
        // 补偿太大 → 声音发闷发尖，比性别不匹配本身更难听。
        for (preset in VoicePresets.ALL) {
            for (actual in VoiceGender.entries) {
                if (preset.gender == VoiceGender.NEUTRAL) continue
                if (actual == preset.gender) continue
                val v = VoiceMatcher.compensatePitch(preset.pitch, preset.gender, actual)
                if (preset.gender == VoiceGender.MALE) {
                    // 男声预设配女声/未知音色 → 压低
                    assertTrue("${preset.name} 补偿幅度过小: $v vs ${preset.pitch}", v < preset.pitch * 0.95f)
                    assertTrue("${preset.name} 补偿幅度过大: $v vs ${preset.pitch}", v > preset.pitch * 0.70f)
                } else {
                    // 女声预设配男声/未知音色 → 抬高
                    assertTrue("${preset.name} 补偿幅度过小: $v vs ${preset.pitch}", v > preset.pitch * 1.05f)
                    assertTrue("${preset.name} 补偿幅度过大: $v vs ${preset.pitch}", v < preset.pitch * 1.25f)
                }
            }
        }
    }

    @Test
    fun `当前音色性别与播音风格冲突时不保留它`() {
        // 「切到男播音员还是女声」的根源：手动固定的音色性别和风格冲突时，
        // 必须让风格重新挑一个，而不是死抱着原来那个不放。
        val voices = listOf(
            voice("女声", VoiceQuality.VERY_HIGH, gender = VoiceGender.FEMALE),
            voice("男声", VoiceQuality.NORMAL, gender = VoiceGender.MALE),
        )
        val pick = VoiceMatcher.pickVoice(
            voices,
            VoicePresets.byId("male_announcer"),
            current = voices[0]
        )
        assertEquals("应换成男声音色", "男声", pick.voice?.name)
        assertTrue("性别应匹配", pick.genderMatched)
    }

    @Test
    fun `当前音色性别与风格一致时保留它`() {
        val voices = listOf(
            voice("女声", VoiceQuality.NORMAL, gender = VoiceGender.FEMALE),
            voice("男声", VoiceQuality.VERY_HIGH, gender = VoiceGender.MALE),
        )
        // 风格是「女播音员」，当前也是女声 → 用户的选择优先，不该被换掉
        val pick = VoiceMatcher.pickVoice(
            voices,
            VoicePresets.byId("female_announcer"),
            current = voices[0]
        )
        assertEquals("应保留用户选的音色", "女声", pick.voice?.name)
    }

    @Test
    fun `用户标注的性别覆盖按名字的自动判定`() {        // 引擎的音色名只有「语音1」这种，靠名字判定不出性别；
        // 用户标注之后，播音风格才能挑到真正的男声。
        val voices = listOf(
            VoiceInfo("语音1", "zh", VoiceQuality.NORMAL, false, VoiceGender.NEUTRAL),
            VoiceInfo("语音2", "zh", VoiceQuality.NORMAL, false, VoiceGender.NEUTRAL),
        )
        val marked = VoiceMatcher.withDeclaredGenders(
            voices,
            mapOf("语音2" to VoiceGender.MALE)
        )
        assertEquals(VoiceGender.NEUTRAL, marked[0].gender)
        assertEquals(VoiceGender.MALE, marked[1].gender)

        val pick = VoiceMatcher.pickVoice(marked, VoicePresets.byId("male_announcer"))
        assertEquals("应挑到被标为男声的那个", "语音2", pick.voice?.name)
        assertTrue(pick.genderMatched)
    }

    @Test
    fun `能认出常见引擎的音色性别`() {
        // 华为：聆小珊(女) / 凌飞哲(男) / 劳拉(英语女)
        assertEquals(VoiceGender.MALE, VoiceMatcher.guessGenderByName("lingfeizhe"))
        assertEquals(VoiceGender.MALE, VoiceMatcher.guessGenderByName("zh-CN-lingfeizhe"))
        assertEquals(VoiceGender.MALE, VoiceMatcher.guessGenderByName("凌飞哲"))
        assertEquals(VoiceGender.FEMALE, VoiceMatcher.guessGenderByName("lingxiaoshan"))
        assertEquals(VoiceGender.FEMALE, VoiceMatcher.guessGenderByName("聆小珊"))
        assertEquals(VoiceGender.FEMALE, VoiceMatcher.guessGenderByName("laura"))
        // 微软：云希/云健/云扬是男声，云夏是女声（曾经把云夏误放进男声表）
        assertEquals(VoiceGender.MALE, VoiceMatcher.guessGenderByName("zh-CN-YunxiNeural"))
        assertEquals(VoiceGender.MALE, VoiceMatcher.guessGenderByName("zh-CN-YunjianNeural"))
        assertEquals(VoiceGender.FEMALE, VoiceMatcher.guessGenderByName("zh-CN-YunxiaNeural"))
        assertEquals(VoiceGender.FEMALE, VoiceMatcher.guessGenderByName("zh-CN-XiaoxiaoNeural"))
        // 讯飞
        assertEquals(VoiceGender.MALE, VoiceMatcher.guessGenderByName("kangkang"))
        assertEquals(VoiceGender.FEMALE, VoiceMatcher.guessGenderByName("tingting"))
    }

    @Test
    fun `有男声音色时男声预设能挑到它`() {
        val voices = listOf(
            voice("lingxiaoshan", VoiceQuality.NORMAL, gender = VoiceGender.FEMALE),
            voice("lingfeizhe", VoiceQuality.NORMAL, gender = VoiceGender.MALE),
        )
        val pick = VoiceMatcher.pickVoice(voices, VoicePresets.byId("male_announcer"))
        assertEquals("应挑到男声音色", "lingfeizhe", pick.voice?.name)
        assertTrue("性别应匹配", pick.genderMatched)
    }
}
