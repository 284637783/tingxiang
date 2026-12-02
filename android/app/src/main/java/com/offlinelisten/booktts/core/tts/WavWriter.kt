package com.offlinelisten.booktts.core.tts

import java.io.File
import java.io.RandomAccessFile

/**
 * 把神经语音合成的浮点采样写成 WAV 文件。
 *
 * 神经模型输出的是 [-1, 1] 的浮点采样，这里转成 16 位 PCM，
 * 和系统 TTS 引擎落盘的 WAV 格式一致 —— 这样播放层（MediaPlayer）
 * 和缓存校验（[WavCache]）都不用为神经语音改一行。
 */
object WavWriter {

    /**
     * 写一个 16 位单声道 WAV。
     *
     * @param samples 浮点采样，取值范围 [-1, 1]
     * @param sampleRate 采样率（Hz）
     * @param file 目标文件（会覆盖已有内容）
     */
    fun write(samples: FloatArray, sampleRate: Int, file: File) {
        val dataBytes = samples.size * 2
        val byteRate = sampleRate * 2
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(0)
            // RIFF 头
            raf.writeBytes("RIFF")
            writeIntLE(raf, 36 + dataBytes)
            raf.writeBytes("WAVE")
            // fmt 块
            raf.writeBytes("fmt ")
            writeIntLE(raf, 16)          // 块长度
            writeShortLE(raf, 1)         // PCM
            writeShortLE(raf, 1)         // 单声道
            writeIntLE(raf, sampleRate)
            writeIntLE(raf, byteRate)
            writeShortLE(raf, 2)         // 块对齐
            writeShortLE(raf, 16)        // 位深
            // data 块
            raf.writeBytes("data")
            writeIntLE(raf, dataBytes)
            val buf = ByteArray(dataBytes)
            var i = 0
            for (s in samples) {
                // 限幅后再转成有符号 16 位，避免溢出被截成噪音
                var v = if (s > 1f) 1f else if (s < -1f) -1f else s
                val pcm = (v * 32767f).toInt()
                buf[i++] = (pcm and 0xFF).toByte()
                buf[i++] = ((pcm shr 8) and 0xFF).toByte()
            }
            raf.write(buf)
        }
    }

    private fun writeIntLE(raf: RandomAccessFile, v: Int) {
        raf.write(v and 0xFF)
        raf.write((v shr 8) and 0xFF)
        raf.write((v shr 16) and 0xFF)
        raf.write((v shr 24) and 0xFF)
    }

    private fun writeShortLE(raf: RandomAccessFile, v: Int) {
        raf.write(v and 0xFF)
        raf.write((v shr 8) and 0xFF)
    }
}
