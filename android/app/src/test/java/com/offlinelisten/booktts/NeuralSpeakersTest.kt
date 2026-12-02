package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.tts.NeuralSpeakers
import com.offlinelisten.booktts.core.tts.VoiceGender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 内置神经语音的说话人信息测试。
 *
 * 这里的每个数字都来自**实测**：把 AISHELL-3 模型的 174 个说话人
 * 逐个合成一遍、量基频（F0），按 185Hz 的阈值分成男女两簇。
 * 测完之后这些结论就固定下来了，测试就是为了防止以后手滑改坏。
 */
class NeuralSpeakersTest {

    @Test
    fun `说话人总数是174`() {
        assertEquals(174, NeuralSpeakers.TOTAL)
    }

    @Test
    fun `男声有36个说话人`() {
        assertEquals(36, NeuralSpeakers.MALE_IDS.size)
    }

    @Test
    fun `男声编号不重复且都在有效范围内`() {
        val ids = NeuralSpeakers.MALE_IDS
        assertEquals(ids.size, ids.distinct().size)
        for (id in ids) {
            assertTrue("编号 $id 越界", id in 0 until NeuralSpeakers.TOTAL)
        }
    }

    @Test
    fun `男女两簇不重叠`() {
        val male = NeuralSpeakers.MALE_IDS.toSet()
        val female = (0 until NeuralSpeakers.TOTAL).filter { it !in male }
        assertEquals(174, male.size + female.size)
    }

    @Test
    fun `精选列表里的男声确实都是男声`() {
        for (id in NeuralSpeakers.CURATED_MALE) {
            assertTrue("编号 $id 不是男声", NeuralSpeakers.isMale(id))
        }
    }

    @Test
    fun `精选列表里的女声确实都是女声`() {
        for (id in NeuralSpeakers.CURATED_FEMALE) {
            assertFalse("编号 $id 不是女声", NeuralSpeakers.isMale(id))
        }
    }

    @Test
    fun `性别判定`() {
        assertEquals(VoiceGender.MALE, NeuralSpeakers.gender(69))
        assertEquals(VoiceGender.FEMALE, NeuralSpeakers.gender(42))
    }

    @Test
    fun `音色名按性别区分`() {
        assertEquals("神经男声 #69", NeuralSpeakers.voiceName(69))
        assertEquals("神经女声 #42", NeuralSpeakers.voiceName(42))
    }

    @Test
    fun `从音色名能反查回说话人编号`() {
        assertEquals(69, NeuralSpeakers.sidOf("神经男声 #69"))
        assertEquals(42, NeuralSpeakers.sidOf("神经女声 #42"))
    }

    @Test
    fun `系统引擎的音色不会被误认成内置音色`() {
        assertNull(NeuralSpeakers.sidOf("zh-CN-XiaoxiaoNeural"))
        assertNull(NeuralSpeakers.sidOf(""))
        assertFalse(NeuralSpeakers.isNeuralVoice("zh-CN-YunxiNeural"))
    }

    @Test
    fun `内置音色能被认出来`() {
        assertTrue(NeuralSpeakers.isNeuralVoice("神经男声 #10"))
        assertNotNull(NeuralSpeakers.sidOf("神经女声 #10"))
    }

    @Test
    fun `挑男声时优先用给定的编号`() {
        assertEquals(10, NeuralSpeakers.pickMale(10))
        // 给的是女声编号就退回精选男声里的第一个
        assertEquals(NeuralSpeakers.CURATED_MALE.first(), NeuralSpeakers.pickMale(11))
    }

    @Test
    fun `挑女声时优先用给定的编号`() {
        assertEquals(42, NeuralSpeakers.pickFemale(42))
        // 给的是男声编号就退回精选女声
        assertTrue(NeuralSpeakers.pickFemale(69) in NeuralSpeakers.CURATED_FEMALE)
    }

    @Test
    fun `全部音色名覆盖174个说话人`() {
        val names = NeuralSpeakers.allVoiceNames()
        assertEquals(174, names.size)
        assertEquals(174, names.distinct().size)
    }

    @Test
    fun `男声音色名列表只含男声`() {
        val names = NeuralSpeakers.maleVoiceNames()
        assertEquals(36, names.size)
        for (n in names) {
            val sid = NeuralSpeakers.sidOf(n)!!
            assertTrue(NeuralSpeakers.isMale(sid))
        }
    }

    @Test
    fun `采样率是八千赫兹`() {
        assertEquals(8000, NeuralSpeakers.SAMPLE_RATE)
    }
}
