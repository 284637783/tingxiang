package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.tts.WavProbe
import com.offlinelisten.booktts.core.tts.WavWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

/**
 * WAV 时长读取。
 *
 * 探测引擎认不认 SSML，靠的就是「它念出来的这段有多长」——
 * 所以这里得保证读出来的时长是准的。
 */
class WavProbeTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** newFile 同名会抛异常，所以每次给一个不同的名字 */
    private var seq = 0

    private fun writeWav(seconds: Float, sampleRate: Int = 8000): File {
        seq += 1
        val f = tmp.newFile("probe-$seq.wav")
        val n = (seconds * sampleRate).toInt()
        WavWriter.write(FloatArray(n) { 0f }, sampleRate, f)
        return f
    }

    @Test
    fun `一秒的音频读出来就是一千毫秒`() {
        val f = writeWav(1.0f)
        val d = WavProbe.durationMs(f)
        assertTrue("时长应该是 1000 附近，实际 $d", d != null && d >= 990L && d <= 1010L)
    }

    @Test
    fun `半秒的音频读出来就是五百毫秒`() {
        val f = writeWav(0.5f)
        val d = WavProbe.durationMs(f)
        assertTrue("时长应该是 500 附近，实际 $d", d != null && d >= 490L && d <= 510L)
    }

    @Test
    fun `采样率不同但秒数相同时长也一样`() {
        val a = writeWav(1.0f, 8000)
        val b = writeWav(1.0f, 16000)
        val da = WavProbe.durationMs(a)
        val db = WavProbe.durationMs(b)
        assertTrue("两个时长应该接近：$da vs $db", da != null && db != null && kotlin.math.abs(da - db) <= 10L)
    }

    @Test
    fun `文件不存在时返回空`() {
        assertNull(WavProbe.durationMs(File(tmp.root, "nope.wav")))
    }

    @Test
    fun `不是 WAV 的文件返回空`() {
        val f = tmp.newFile("text.wav")
        f.writeText("这不是 wav")
        assertNull(WavProbe.durationMs(f))
    }

    @Test
    fun `文件太短时返回空`() {
        val f = tmp.newFile("tiny.wav")
        RandomAccessFile(f, "rw").use {
            it.writeBytes("RIFF")
            it.setLength(10)
        }
        assertNull(WavProbe.durationMs(f))
    }
}
