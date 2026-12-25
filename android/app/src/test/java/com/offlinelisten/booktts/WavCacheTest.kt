package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.tts.WavCache
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files

/**
 * 语音缓存的完整性校验。
 *
 * 合成被打断（暂停、切章、进程被杀）时，磁盘上会留下半截音频。
 * 这类文件如果被当成有效缓存直接播出来，就是一句被截断的话。
 */
class WavCacheTest {

    private fun tempDir(): File {
        val dir = Files.createTempDirectory("wavcache").toFile()
        dir.deleteOnExit()
        return dir
    }

    private fun writeInt(raf: RandomAccessFile, v: Int) {
        raf.write(v and 0xFF)
        raf.write((v shr 8) and 0xFF)
        raf.write((v shr 16) and 0xFF)
        raf.write((v shr 24) and 0xFF)
    }

    private fun writeShort(raf: RandomAccessFile, v: Int) {
        raf.write(v and 0xFF)
        raf.write((v shr 8) and 0xFF)
    }

    /** 写一个 WAV；declaredDataSize 可以故意写大，用来模拟被截断的文件 */
    private fun writeWav(file: File, dataBytes: Int, declaredDataSize: Int = dataBytes) {
        val sampleRate = 16000
        val bits = 16
        val channels = 1
        val byteRate = sampleRate * bits / 8 * channels
        val blockAlign = channels * bits / 8
        RandomAccessFile(file, "rw").use { raf ->
            raf.writeBytes("RIFF")
            writeInt(raf, 36 + declaredDataSize)
            raf.writeBytes("WAVE")
            raf.writeBytes("fmt ")
            writeInt(raf, 16)
            writeShort(raf, 1)
            writeShort(raf, channels)
            writeInt(raf, sampleRate)
            writeInt(raf, byteRate)
            writeShort(raf, blockAlign)
            writeShort(raf, bits)
            raf.writeBytes("data")
            writeInt(raf, declaredDataSize)
            raf.write(ByteArray(dataBytes))
        }
    }

    @Test
    fun `完整的WAV算命中`() {
        val cache = WavCache(tempDir())
        val file = cache.fileFor("k1")
        writeWav(file, 3200)
        assertTrue("完整音频应命中缓存", cache.has("k1"))
    }

    @Test
    fun `被截断的WAV不算命中`() {
        val cache = WavCache(tempDir())
        val file = cache.fileFor("k2")
        // 声明 32000 字节，实际只写 100 字节 —— 合成中途被打断的样子
        writeWav(file, 100, declaredDataSize = 32000)
        assertFalse("半截音频不能当成有效缓存", cache.has("k2"))
    }

    @Test
    fun `文件不存在不算命中`() {
        val cache = WavCache(tempDir())
        assertFalse(cache.has("nope"))
    }

    @Test
    fun `空文件不算命中`() {
        val cache = WavCache(tempDir())
        cache.fileFor("k3").writeBytes(ByteArray(0))
        assertFalse(cache.has("k3"))
    }

    @Test
    fun `非WAV格式只看长度`() {
        // 少数引擎输出的不是 WAV，这种没法判断完整性，退回按长度算
        val cache = WavCache(tempDir())
        val file = cache.fileFor("k4")
        file.writeBytes(ByteArray(2000))
        assertTrue(cache.has("k4"))
    }

    @Test
    fun `缓存键随参数变化`() {
        val cache = WavCache(tempDir())
        val a = cache.keyOf("文本", "voice", 1.0f, 1.0f, false, false)
        val b = cache.keyOf("文本", "voice", 1.2f, 1.0f, false, false)
        val c = cache.keyOf("文本", "voice", 1.0f, 1.0f, true, false)
        assertTrue("语速不同应产生不同键", a != b)
        assertTrue("音素开关不同应产生不同键", a != c)
        assertEquals2(a, cache.keyOf("文本", "voice", 1.0f, 1.0f, false, false))
    }

    @Test
    fun `电平档位不同应产生不同键`() {
        val cache = WavCache(tempDir())
        // 这一条很关键：电平处理变了，缓存必须分开，
        // 否则改了档位还在播老电平的老音频（v1.10.13 就是栽在这儿）。
        val off = cache.keyOf("文本", "voice", 1.0f, 1.0f, false, false, "L2-off")
        val normal = cache.keyOf("文本", "voice", 1.0f, 1.0f, false, false, "L2-normal")
        val strong = cache.keyOf("文本", "voice", 1.0f, 1.0f, false, false, "L2-strong")
        assertTrue("关闭与标准应产生不同键", off != normal)
        assertTrue("标准与增强应产生不同键", normal != strong)
        assertEquals2(normal, cache.keyOf("文本", "voice", 1.0f, 1.0f, false, false, "L2-normal"))
    }

    private fun assertEquals2(a: String, b: String) {
        assertTrue("同样的参数应产生同样的键", a == b)
    }
}
