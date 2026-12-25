package com.offlinelisten.booktts.core.tts

import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * 合成音频的本地缓存。
 *
 * 每条朗读单元单独合成一个音频文件并落盘缓存：
 *  - 播放时用 MediaPlayer 直接播 WAV，延迟稳定、进度精确
 *  - 重复阅读同一本书时零合成耗时
 *  - 缓存键包含文本 + 音色 + 语速 + 音调 + 标记开关，改设置后自动失效
 */
class WavCache(private val dir: File) {

    companion object {
        /**
         * 电平处理的版本号。
         *
         * 归一化算法一改，**旧缓存必须作废** ——
         * 不然升级之后播放的还是老电平的老音频，
         * 用户看到的就是「明明改了，音量一点没变」。
         */
        const val LEVEL_VERSION = 3

        /** 默认的电平标记（电平增强关闭） */
        const val LEVEL_TAG_DEFAULT = "L$LEVEL_VERSION-off"
    }

    init {
        if (!dir.exists()) dir.mkdirs()
    }

    fun fileFor(key: String): File = File(dir, key + ".wav")

    /**
     * 缓存里有没有这个键。
     *
     * 除了「文件存在」，还要确认它是**完整**的：
     * 合成被打断（暂停、切章、进程被杀）时，磁盘上会留下半截音频，
     * 直接播出来就是一句被截断的话。所以这里校验 WAV 的 data 块长度是否真的落在文件里。
     */
    fun has(key: String): Boolean {
        val f = fileFor(key)
        if (!f.exists() || f.length() <= 44L) return false
        return isComplete(f)
    }

    fun keyOf(
        text: String,
        voiceId: String,
        speed: Float,
        pitch: Float,
        usePhoneme: Boolean,
        useSsml: Boolean,
        levelTag: String = LEVEL_TAG_DEFAULT
    ): String {
        val raw = StringBuilder()
        raw.append(voiceId).append('|')
        raw.append(Math.round(speed * 100f)).append('|')
        raw.append(Math.round(pitch * 100f)).append('|')
        raw.append(if (usePhoneme) 1 else 0).append('|')
        raw.append(if (useSsml) 1 else 0).append('|')
        // 电平处理也要进键：
        //  1) 归一化算法一改，旧缓存就得作废 —— 否则升级后播的还是老电平的老音频，
        //     看起来就是「改了也没用」（v1.10.13 就是栽在这儿）；
        //  2) 电平档位一改，文件内容就不一样，也不能复用。
        raw.append(levelTag).append('|')
        raw.append(text)
        return sha1(raw.toString())
    }

    fun remove(key: String) {
        val f = fileFor(key)
        if (f.exists()) f.delete()
    }

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    fun sizeBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L

    fun fileCount(): Int = dir.listFiles()?.size ?: 0

    /**
     * 校验音频文件是否完整。
     *
     * WAV 的 RIFF 结构里，每个块都声明了自己的长度。逐块走一遍，
     * 找到 data 块并确认它声明的数据长度确实落在文件内 —— 落在外面就说明文件被截断了。
     *
     * 少数引擎输出的不是 WAV，这种文件没法判断完整性，退回「只看长度」。
     */
    private fun isComplete(f: File): Boolean {
        return try {
            RandomAccessFile(f, "r").use { raf -> checkWav(raf) }
        } catch (e: Throwable) {
            false
        }
    }

    private fun checkWav(raf: RandomAccessFile): Boolean {
        val len = raf.length()
        if (len < 44L) return false
        fun readU32(): Long {
            val b = ByteArray(4)
            raf.readFully(b)
            return (b[0].toLong() and 0xFF) or
                ((b[1].toLong() and 0xFF) shl 8) or
                ((b[2].toLong() and 0xFF) shl 16) or
                ((b[3].toLong() and 0xFF) shl 24)
        }

        fun readId(): String {
            val b = ByteArray(4)
            raf.readFully(b)
            return String(b, Charsets.US_ASCII)
        }

        if (readId() != "RIFF") {
            // 不是 WAV：无法判定完整性，按长度算
            return true
        }
        readU32() // RIFF 总长度
        if (readId() != "WAVE") {
            return true
        }
        var sawData = false
        while (raf.filePointer + 8 <= len) {
            val chunkId = readId()
            val chunkSize = readU32()
            val dataStart = raf.filePointer
            if (chunkId == "data") {
                sawData = true
                // 流式写法会填一个荒谬的长度值，那种没法判断，按完整处理
                if (chunkSize < 0x7F000000L && dataStart + chunkSize > len) {
                    return false
                }
                break
            }
            var next = dataStart + chunkSize
            if (next % 2L != 0L) next += 1
            if (next <= dataStart || next > len) break
            raf.seek(next)
        }
        return sawData
    }

    private fun sha1(s: String): String {
        val md = MessageDigest.getInstance("SHA-1")
        val bytes = md.digest(s.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }
}
