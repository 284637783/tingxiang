package com.offlinelisten.booktts.core.tts

import java.io.File
import java.io.RandomAccessFile

/**
 * 读 WAV 文件的时长（毫秒）。
 *
 * 存在的理由只有一个：判断引擎是不是把 SSML 标签名当文字念出来了。
 * 引擎真念的话，合成出来的那段音频会明显变长 —— 这是纯靠听才能发现、
 * 但靠测时长就能确定的一件事。
 */
object WavProbe {

    /**
     * 读出音频时长（毫秒）。
     *
     * @return 时长；文件不是 WAV、或者结构不完整时返回 null
     */
    fun durationMs(file: File): Long? {
        if (!file.exists()) return null
        return try {
            RandomAccessFile(file, "r").use { raf -> readDuration(raf) }
        } catch (e: Throwable) {
            null
        }
    }

    private fun readDuration(raf: RandomAccessFile): Long? {
        val len = raf.length()
        if (len < 44L) return null

        fun readU32(): Long {
            val b = ByteArray(4)
            raf.readFully(b)
            return (b[0].toLong() and 0xFF) or
                ((b[1].toLong() and 0xFF) shl 8) or
                ((b[2].toLong() and 0xFF) shl 16) or
                ((b[3].toLong() and 0xFF) shl 24)
        }

        fun readU16(): Int {
            val b = ByteArray(2)
            raf.readFully(b)
            return (b[0].toInt() and 0xFF) or ((b[1].toInt() and 0xFF) shl 8)
        }

        fun readId(): String {
            val b = ByteArray(4)
            raf.readFully(b)
            return String(b, Charsets.US_ASCII)
        }

        if (readId() != "RIFF") return null
        readU32() // RIFF 总长度
        if (readId() != "WAVE") return null

        var byteRate = 0L
        var dataSize = -1L
        while (raf.filePointer + 8 <= len) {
            val chunkId = readId()
            val chunkSize = readU32()
            val dataStart = raf.filePointer
            if (chunkId == "fmt " && chunkSize >= 16) {
                readU16()             // 音频格式
                readU16()             // 声道数
                readU32()             // 采样率
                byteRate = readU32()  // 字节率
            } else if (chunkId == "data") {
                // 流式写法会填一个荒谬的长度值，那种就按文件实际长度算
                dataSize = if (chunkSize in 0L..0x7F000000L) chunkSize else (len - dataStart)
                break
            }
            var next = dataStart + chunkSize
            if (next % 2L != 0L) next += 1
            if (next <= dataStart || next > len) break
            raf.seek(next)
        }
        if (byteRate <= 0L || dataSize < 0L) return null
        return dataSize * 1000L / byteRate
    }
}
