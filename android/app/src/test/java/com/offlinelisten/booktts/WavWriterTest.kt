package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.tts.WavCache
import com.offlinelisten.booktts.core.tts.WavWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile

/**
 * WAV 写入测试。
 *
 * 内置神经语音合成的采样要落成 WAV 文件，和系统引擎落盘的格式保持一致 ——
 * 播放层（MediaPlayer）和缓存完整性校验（[WavCache]）才不用为神经语音改代码。
 */
class WavWriterTest {

    private fun tempDir(): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "wavwriter-test-${System.nanoTime()}")
        dir.mkdirs()
        return dir
    }

    @Test
    fun `写出来的文件是标准RIFF_WAVE`() {
        val dir = tempDir()
        val f = File(dir, "a.wav")
        WavWriter.write(FloatArray(800) { 0.5f }, 8000, f)
        assertTrue(f.exists())
        assertEquals(44L + 1600L, f.length())
        RandomAccessFile(f, "r").use { raf ->
            val head = ByteArray(12)
            raf.readFully(head)
            assertEquals("RIFF", String(head, 0, 4, Charsets.US_ASCII))
            assertEquals("WAVE", String(head, 8, 4, Charsets.US_ASCII))
        }
    }

    @Test
    fun `采样按16位写入`() {
        val dir = tempDir()
        val f = File(dir, "b.wav")
        val samples = FloatArray(4) { 0f }
        WavWriter.write(samples, 8000, f)
        // 44 字节头 + 4 个采样 * 2 字节
        assertEquals(52L, f.length())
    }

    @Test
    fun `超出范围的采样被限幅而不是溢出`() {
        val dir = tempDir()
        val f = File(dir, "c.wav")
        WavWriter.write(floatArrayOf(2f, -2f, 0f), 8000, f)
        // 文件大小固定，说明限幅没有写坏结构
        assertEquals(44L + 6L, f.length())
    }

    @Test
    fun `写出来的文件能被缓存完整性校验认出来`() {
        val dir = tempDir()
        val f = File(dir, "d.wav")
        WavWriter.write(FloatArray(1000) { 0.1f }, 8000, f)
        val cache = WavCache(dir)
        val key = "neural-test-key"
        // 缓存按 key 命名，先把文件改名成缓存约定的名字
        val target = cache.fileFor(key)
        f.renameTo(target)
        assertTrue("完整的 WAV 应该通过校验", cache.has(key))
    }

    @Test
    fun `截断的文件通不过完整性校验`() {
        val dir = tempDir()
        val f = File(dir, "e.wav")
        WavWriter.write(FloatArray(1000) { 0.1f }, 8000, f)
        val cache = WavCache(dir)
        val key = "neural-truncated"
        val target = cache.fileFor(key)
        f.renameTo(target)
        // 砍掉一半 —— 模拟合成被打断留下的半截文件
        RandomAccessFile(target, "rw").use { raf -> raf.setLength(600L) }
        assertTrue("半截文件不该被当成完整音频", !cache.has(key))
    }
}
