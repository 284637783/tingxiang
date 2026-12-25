package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.tts.WavLevel
import com.offlinelisten.booktts.core.tts.WavWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 合成音频电平归一化测试。
 *
 * 背景：用户反馈车机蓝牙上听享「音量比别的音乐播放器小很多」。
 * 除了路由问题，**素材本身的电平**也是原因 ——
 * TTS 输出的是讲话音量，音乐是按满刻度做的，差个 6 ~ 12 dB。
 *
 * 这里把行为钉死：只提升不压低、有上限、不削波、失败不动原文件。
 */
class WavLevelTest {

    private fun tempDir(): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "wavlevel-test-${System.nanoTime()}")
        dir.mkdirs()
        return dir
    }

    /** 生成一段固定幅度的「语音」（正弦波，避免直流信号干扰统计） */
    private fun tone(amplitude: Float, samples: Int = 4000): FloatArray {
        val out = FloatArray(samples)
        for (i in out.indices) {
            out[i] = amplitude * kotlin.math.sin(2.0 * Math.PI * 440.0 * i / 8000.0).toFloat()
        }
        return out
    }

    private fun pcmOf(samples: FloatArray): ByteArray {
        val out = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val v = (samples[i].coerceIn(-1f, 1f) * 32767f).toInt()
            out[i * 2] = (v and 0xFF).toByte()
            out[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        return out
    }

    @Test
    fun `安静的语音会被提升到目标响度`() {
        // 幅度 0.05 的声音，有声部分的有效值约 0.035 —— 典型的「讲话音量」
        val gain = WavLevel.gainFor(activeRms = 0.035f, peak = 0.05f)
        assertTrue("安静的声音应该被提升，实际增益=$gain", gain > 1.5f)
        // 提升后有效值接近目标
        val boosted = 0.035f * gain
        assertTrue(
            "提升后的有效值应该接近目标 ${WavLevel.TARGET_ACTIVE_RMS}，实际=$boosted",
            boosted in 0.14f..0.16f
        )
    }

    @Test
    fun `已经够响的音频不会被压低`() {
        assertEquals(1.0f, WavLevel.gainFor(activeRms = 0.3f, peak = 0.8f), 0.0001f)
    }

    @Test
    fun `静音不会被放大`() {
        assertEquals(1.0f, WavLevel.gainFor(activeRms = 0.0f, peak = 0.0f), 0.0001f)
        assertEquals(1.0f, WavLevel.gainFor(activeRms = 0.0001f, peak = 0.0001f), 0.0001f)
    }

    @Test
    fun `增益有上限不会无限放大`() {
        val gain = WavLevel.gainFor(activeRms = 0.0005f, peak = 0.001f)
        assertTrue("增益不能超过上限，实际=$gain", gain <= WavLevel.MAX_GAIN + 0.0001f)
    }

    @Test
    fun `增益不会让峰值越界`() {
        // 有效值很低但有个尖峰：只能提到峰值上限为止
        val gain = WavLevel.gainFor(activeRms = 0.01f, peak = 0.9f)
        assertTrue("处理后峰值不能越界，实际=$gain", 0.9f * gain <= WavLevel.PEAK_LIMIT + 0.0001f)
    }

    @Test
    fun `有效值与峰值统计正确`() {
        val pcm = pcmOf(floatArrayOf(0.5f, -0.5f, 0.25f, -0.25f))
        val (rms, peak) = WavLevel.measure(pcm)
        assertEquals(0.5f, peak, 0.001f)
        // 四个采样的均方根 = sqrt((0.25 + 0.25 + 0.0625 + 0.0625) / 4) = sqrt(0.15625) ≈ 0.3953
        assertEquals(0.3953f, rms, 0.001f)
    }

    @Test
    fun `加增益不会溢出`() {
        val pcm = pcmOf(floatArrayOf(1.0f, -1.0f, 0.5f))
        val out = WavLevel.applyGain(pcm, 4.0f)
        val first = ((out[1].toInt() shl 8) or (out[0].toInt() and 0xFF)).toShort().toInt()
        assertEquals("限幅后不能超过 16 位上限", 32767, first)
    }

    @Test
    fun `能解析标准WAV结构`() {
        val dir = tempDir()
        val f = File(dir, "a.wav")
        WavWriter.write(tone(0.3f), 8000, f)
        val layout = WavLevel.parseWav(f.readBytes())
        assertNotNull(layout)
        assertEquals(1, layout!!.format)
        assertEquals(16, layout.bits)
        assertEquals(44, layout.dataStart)
        assertEquals(4000 * 2, layout.dataSize)
    }

    @Test
    fun `不是WAV的文件解析失败`() {
        assertNull(WavLevel.parseWav(ByteArray(100)))
        assertNull(WavLevel.parseWav("hello".toByteArray()))
    }

    @Test
    fun `归一化之后响度被拉上来`() {
        val dir = tempDir()
        val f = File(dir, "b.wav")
        WavWriter.write(tone(0.05f), 8000, f)
        val before = WavLevel.measure(f.readBytes().copyOfRange(44, f.length().toInt()))
        assertTrue("原始有效值应该偏低", before.first < 0.06f)

        val changed = WavLevel.normalizeFile(f)
        assertTrue("安静的文件应该被处理", changed)

        val after = WavLevel.measure(f.readBytes().copyOfRange(44, f.length().toInt()))
        assertTrue("处理后有效值应该明显变大", after.first > before.first * 1.5f)
        assertTrue("处理后峰值不能越界", after.second <= WavLevel.PEAK_LIMIT + 0.001f)
    }

    @Test
    fun `已经够响的文件原样保留`() {
        val dir = tempDir()
        val f = File(dir, "c.wav")
        WavWriter.write(tone(0.8f), 8000, f)
        val before = f.readBytes()
        val changed = WavLevel.normalizeFile(f)
        assertFalse("够响的文件不该被改动", changed)
        assertTrue("文件内容应完全一致", before.contentEquals(f.readBytes()))
    }

    @Test
    fun `归一化之后文件依然是完整可播的WAV`() {
        val dir = tempDir()
        val f = File(dir, "d.wav")
        WavWriter.write(tone(0.04f), 8000, f)
        WavLevel.normalizeFile(f)
        // 结构没坏，长度也没变（只改采样值，不改块大小）
        assertEquals(44L + 8000L, f.length())
        val layout = WavLevel.parseWav(f.readBytes())
        assertNotNull(layout)
        assertEquals(16, layout!!.bits)
        // 缓存完整性校验必须还能认出来
        val cache = com.offlinelisten.booktts.core.tts.WavCache(dir)
        val key = "level-test"
        f.renameTo(cache.fileFor(key))
        assertTrue("归一化之后的文件应当通过完整性校验", cache.has(key))
    }

    @Test
    fun `非WAV文件处理失败但不会破坏原文件`() {
        val dir = tempDir()
        val f = File(dir, "e.bin")
        f.writeBytes(ByteArray(200) { 0x7F })
        val changed = WavLevel.normalizeFile(f)
        assertFalse("不是 WAV 就该放弃", changed)
        assertEquals(200L, f.length())
    }

    @Test
    fun `软限幅把小信号放大又不让峰值越界`() {
        // 幅度 0.05 的小信号：放大 4 倍后仍在限幅值以内
        val pcm = pcmOf(floatArrayOf(0.05f, -0.05f))
        val out = WavLevel.applySoftLimit(pcm, 4.0f)
        val v = ((out[1].toInt() shl 8) or (out[0].toInt() and 0xFF)).toShort().toInt()
        assertTrue("小信号应该被明显放大，实际=${v / 32768f}", v / 32768f > 0.15f)
        assertTrue("峰值不能越界", v / 32768f <= WavLevel.PEAK_LIMIT + 0.001f)
    }

    @Test
    fun `软限幅把大信号压在限幅值以内`() {
        val pcm = pcmOf(floatArrayOf(1.0f, -1.0f))
        val out = WavLevel.applySoftLimit(pcm, 8.0f)
        val v = ((out[1].toInt() shl 8) or (out[0].toInt() and 0xFF)).toShort().toInt()
        assertTrue("满幅信号必须被压回限幅值以内，实际=${v / 32768f}", v / 32768f <= WavLevel.PEAK_LIMIT)
        assertTrue("但也不能压没", v / 32768f > 0.5f)
    }

    @Test
    fun `很安静的文件经过多轮也能拉到目标响度`() {
        val dir = tempDir()
        val f = File(dir, "f.wav")
        WavWriter.write(tone(0.012f), 8000, f)
        val r = WavLevel.normalizeFileDetailed(f)
        assertTrue("应该处理成功：${r.note}", r.ok)
        val (_, peakAfter) = WavLevel.measure(f.readBytes().copyOfRange(44, f.length().toInt()))
        assertTrue("峰值不能越界", peakAfter <= WavLevel.PEAK_LIMIT + 0.001f)
        assertTrue("增益应该明显大于 1，实际=${r.gain}", r.gain > 2f)
    }

    @Test
    fun `归一化结果带上了可读的诊断信息`() {
        val dir = tempDir()
        val f = File(dir, "g.wav")
        WavWriter.write(tone(0.05f), 8000, f)
        val r = WavLevel.normalizeFileDetailed(f)
        val s = r.summary()
        assertTrue("摘要里应该写明语音电平", s.contains("语音电平"))
        assertTrue("摘要里应该写明增益", s.contains("增益"))
    }

    @Test
    fun `有声部分的计量不会被句子间的停顿稀释`() {
        // 一段「有声音 + 大量静音」：整体有效值很低，有声部分的有效值才是真正发声的电平
        val speech = FloatArray(400) { 0.1f }
        val silence = FloatArray(12000) { 0f }
        val pcm = pcmOf(speech + silence)
        val (wholeRms, _) = WavLevel.measure(pcm)
        val (activeRms, peak, count) = WavLevel.measureActive(pcm)
        assertTrue("整体有效值被静音稀释了：$wholeRms", wholeRms < 0.02f)
        assertTrue("有声部分的有效值应该接近真实电平：$activeRms", activeRms > 0.09f)
        assertEquals("峰值应与原始一致", 0.1f, peak, 0.001f)
        assertTrue("有声采样数应该只统计非静音部分", count in 300..600)
    }

    @Test
    fun `有声部分的有效值决定增益而不是整体有效值`() {
        // 同样的语音、不同的静音占比，应该算出同样的增益 ——
        // 否则同一本书里有的段落很响、有的段落很轻
        val speech = FloatArray(400) { 0.1f }
        val a = WavLevel.measureActive(pcmOf(speech + FloatArray(4000)))
        val b = WavLevel.measureActive(pcmOf(speech + FloatArray(20000)))
        assertEquals("静音占比不同，有声部分的电平应该一样", a.first, b.first, 0.001f)
        assertEquals(
            "增益也应该一样",
            WavLevel.gainFor(a.first, a.second),
            WavLevel.gainFor(b.first, b.second),
            0.0001f
        )
    }

    @Test
    fun `电平档位的目标响度依次递增`() {
        assertEquals(0f, WavLevel.Mode.OFF.targetRms, 0.0001f)
        assertTrue(WavLevel.Mode.NORMAL.targetRms > 0f)
        assertTrue(WavLevel.Mode.STRONG.targetRms > WavLevel.Mode.NORMAL.targetRms)
    }

    @Test
    fun `档位可以按标识取回也能从旧开关迁移`() {
        assertEquals(WavLevel.Mode.STRONG, WavLevel.Mode.byId("strong"))
        assertEquals(WavLevel.Mode.NORMAL, WavLevel.Mode.byId("normal"))
        assertEquals(WavLevel.Mode.OFF, WavLevel.Mode.byId("off"))
        assertEquals(WavLevel.Mode.NORMAL, WavLevel.Mode.byId("不存在的档位"))
        assertEquals(WavLevel.Mode.OFF, WavLevel.Mode.fromLegacyFlag(false))
        assertEquals(WavLevel.Mode.NORMAL, WavLevel.Mode.fromLegacyFlag(true))
    }
}
