package com.offlinelisten.booktts.core.tts

import java.io.File
import kotlin.math.tanh

/**
 * 合成音频的电平归一化。
 *
 * ## 为什么需要它
 *
 * 用户反馈：连上车机蓝牙后，听享的音量**比别的音乐播放器小很多**，
 * 手机音量已经调到听书正合适的水平，切到别的播放器声音却特别大。
 *
 * 原因之一是**素材本身的电平**：TTS 引擎输出的是「讲话用的音量」，
 * 峰值一般只到 -10 ~ -20 dBFS；而音乐是按「满刻度」做的，
 * 峰值基本顶到 0 dBFS。两边差个 6 ~ 12 dB（也就是 2 ~ 4 倍的听感响度），
 * 这在同一个系统音量下听，就是「听书刚刚好、音乐吵得要命」。
 *
 * 所以这里把每一段合成音频的响度拉到人声播报的常规水平，
 * 让听享和别的播放器在**同一个系统音量**下响度一致。
 *
 * ## 用软限幅而不是硬限幅
 *
 * 硬限幅（增益 = 峰值上限 / 峰值）会被峰值卡住：
 * 一段声音只要有一个尖峰，整体增益就上不去 —— 那种「一个音特别响、
 * 整体还是小」的文件最常见。
 *
 * 软限幅 `y = 限幅值 × tanh(增益 × x / 限幅值)` 的做法是：
 * 小信号几乎线性放大，大信号平滑地压向限幅值。
 * 于是能**把整体响度推上去又不削波**，这正是专业音频里压缩器的用法。
 *
 * ## 规矩
 *
 *  - **只提升不压低**：增益永远 >= 1。已经够响的音频原样放过。
 *  - **有上限**：最多提升 [MAX_GAIN]，免得把底噪也一起拉到最大。
 *  - **不削波**：软限幅后峰值不超过 [PEAK_LIMIT]。
 *  - **处理失败就原样保留**：宁可音量小一点，也不能把音频搞坏。
 */
object WavLevel {

    /**
     * 标准档的目标：**有声部分**的有效值（约 -16.5 dBFS），对齐一般音乐的响度。
     *
     * 注意基准是「有声部分」而不是整段文件：
     * 合成出来的一句话里，句子与句子之间有大量停顿，
     * 用整段文件的有效值会把电平稀释掉 —— 算出来的增益偏小，
     * 结果就是「归一化了但还是不够响」。
     * 只统计有声部分（高于峰值 10% 的采样），量到的才是真正发声的电平。
     */
    const val TARGET_ACTIVE_RMS = 0.15f

    /** 强档的目标（约 -14 dBFS），比一般音乐还响一点 */
    const val TARGET_ACTIVE_RMS_STRONG = 0.20f

    /** 软限幅的限幅值（约 -0.3 dBFS），留一点余量防爆音 */
    const val PEAK_LIMIT = 0.97f

    /** 单次最多提升多少倍（24 dB） */
    const val MAX_GAIN = 8.0f

    /** 比这还安静就当静音，不做处理 */
    const val MIN_RMS = 0.002f

    /** 最多迭代几轮（软限幅之后有效值还够不到目标，就再来一轮） */
    const val MAX_PASSES = 3

    /**
     * 电平处理的档位。
     *
     * 档位变了，合成出来的文件就不一样，所以**必须进缓存键** ——
     * 否则改了档位还在播老文件，看起来就是「设置没生效」。
     */
    enum class Mode(val id: String, val targetRms: Float, val label: String) {
        /** 关：保持引擎原始电平 */
        OFF("off", 0f, "关闭"),

        /** 标准：拉到与一般音乐相当的响度 */
        NORMAL("normal", TARGET_ACTIVE_RMS, "标准"),

        /** 强：比一般音乐还响一些 */
        STRONG("strong", TARGET_ACTIVE_RMS_STRONG, "增强");

        companion object {
            fun byId(id: String?): Mode =
                values().firstOrNull { it.id == id } ?: NORMAL

            /** 由旧版的开关（true/false）迁移过来 */
            fun fromLegacyFlag(enabled: Boolean): Mode = if (enabled) NORMAL else OFF
        }
    }

    /**
     * 归一化结果（供日志与诊断展示）。
     *
     * @param ok 是否真的改了文件
     * @param activeBefore 归一化前「有声部分」的有效值（0~1）
     * @param activeAfter 归一化后「有声部分」的有效值
     * @param peakBefore 归一化前的峰值（0~1）
     * @param peakAfter 归一化后的峰值
     * @param gain 实际施加的总增益
     * @param note 说明（没处理时写明原因）
     */
    data class Result(
        val ok: Boolean,
        val activeBefore: Float,
        val activeAfter: Float,
        val peakBefore: Float,
        val peakAfter: Float,
        val gain: Float,
        val note: String
    ) {
        /** 给日志用的一行摘要 */
        fun summary(): String {
            fun db(v: Float): String =
                if (v <= 0.0001f) "-inf dB" else "${(20 * Math.log10(v.toDouble())).let { "%.1f".format(it) }} dB"
            return "语音电平 ${db(activeBefore)}→${db(activeAfter)}、峰值 ${db(peakBefore)}→${db(peakAfter)}、" +
                "增益 ${"%.2f".format(gain)}×${if (ok) "" else "（未处理：$note）"}"
        }
    }

    /**
     * 由「有声部分」的有效值与峰值算出增益（纯函数，保留给测试与诊断）。
     *
     * @param activeRms 有声部分的有效值，0~1
     * @param peak 峰值，0~1
     */
    fun gainFor(activeRms: Float, peak: Float): Float {
        if (activeRms < MIN_RMS || peak <= 0f) return 1f
        var gain = TARGET_ACTIVE_RMS / activeRms
        if (gain > MAX_GAIN) gain = MAX_GAIN
        // 峰值不能越界：增益再大也不能削波
        val peakGain = PEAK_LIMIT / peak
        if (gain > peakGain) gain = peakGain
        // 只提升，不压低 —— 用户已经习惯的音量不能被改小
        if (gain < 1f) gain = 1f
        return gain
    }

    /**
     * 统计「有声部分」的有效值、峰值与有声采样数（纯函数）。
     *
     * 门限取**峰值的 10%**：低于它的采样算静音（句子之间的停顿、文件头尾的空白）。
     * 只统计有声部分，量到的才是真正发声的电平 ——
     * 用整段文件的有效值会把电平稀释掉，归一化就会「做了但不够响」。
     *
     * @return [有声部分有效值, 峰值, 有声采样数]
     */
    fun measureActive(pcm: ByteArray): Triple<Float, Float, Int> {
        var peak = 0
        var i = 0
        while (i + 1 < pcm.size) {
            val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort().toInt()
            val a = if (s < 0) -s else s
            if (a > peak) peak = a
            i += 2
        }
        if (peak == 0) return Triple(0f, 0f, 0)
        val gate = peak / 10
        var sumSq = 0.0
        var count = 0
        i = 0
        while (i + 1 < pcm.size) {
            val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort().toInt()
            val a = if (s < 0) -s else s
            if (a >= gate) {
                sumSq += s.toDouble() * s.toDouble()
                count++
            }
            i += 2
        }
        if (count == 0) return Triple(0f, peak / 32768f, 0)
        val active = (kotlin.math.sqrt(sumSq / count) / 32768.0).toFloat()
        return Triple(active, peak / 32768f, count)
    }

    /**
     * 统计 16 位 PCM 数据的有效值与峰值（纯函数）。
     *
     * @return [RMS, 峰值]，都是 0~1 的比例值
     */
    fun measure(pcm: ByteArray): Pair<Float, Float> {
        var sumSq = 0.0
        var peak = 0
        var count = 0
        var i = 0
        while (i + 1 < pcm.size) {
            val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort().toInt()
            val a = if (s < 0) -s else s
            if (a > peak) peak = a
            sumSq += s.toDouble() * s.toDouble()
            count++
            i += 2
        }
        if (count == 0) return 0f to 0f
        val rms = (kotlin.math.sqrt(sumSq / count) / 32768.0).toFloat()
        val peakF = peak / 32768f
        return rms to peakF
    }

    /**
     * 给 16 位 PCM 数据加增益（纯函数，返回新数组）。
     *
     * 超出 16 位范围时按限幅处理 —— 理论上不会触发（增益受峰值上限约束），
     * 但真触发了也不能让波形整个翻掉。
     */
    fun applyGain(pcm: ByteArray, gain: Float): ByteArray {
        if (gain <= 1.0001f) return pcm
        val out = pcm.copyOf()
        var i = 0
        while (i + 1 < out.size) {
            val s = ((out[i + 1].toInt() shl 8) or (out[i].toInt() and 0xFF)).toShort().toInt()
            var v = (s * gain).toInt()
            if (v > 32767) v = 32767
            if (v < -32768) v = -32768
            out[i] = (v and 0xFF).toByte()
            out[i + 1] = ((v shr 8) and 0xFF).toByte()
            i += 2
        }
        return out
    }

    /**
     * 软限幅（纯函数，返回新数组）。
     *
     * `y = 限幅值 × tanh(增益 × x / 限幅值)`：
     * 小信号几乎线性放大（该多响就多响），大信号平滑地压向限幅值（不削波）。
     */
    fun applySoftLimit(pcm: ByteArray, gain: Float, limit: Float = PEAK_LIMIT): ByteArray {
        if (gain <= 1.0001f) return pcm
        val out = pcm.copyOf()
        var i = 0
        while (i + 1 < out.size) {
            val s = ((out[i + 1].toInt() shl 8) or (out[i].toInt() and 0xFF)).toShort().toInt()
            val x = s / 32768.0
            val y = limit * tanh(gain * x / limit)
            var v = Math.round(y * 32767.0).toInt()
            if (v > 32767) v = 32767
            if (v < -32768) v = -32768
            out[i] = (v and 0xFF).toByte()
            out[i + 1] = ((v shr 8) and 0xFF).toByte()
            i += 2
        }
        return out
    }

    /**
     * 归一化一个 WAV 文件（16 位 PCM）。
     *
     * 处理成功返回 true；**任何一步出问题都保持原文件不动**并返回 false ——
     * 音量小一点只是不够爽，音频坏了那就真没法听了。
     */
    fun normalizeFile(file: File, targetRms: Float = TARGET_ACTIVE_RMS): Boolean =
        normalizeFileDetailed(file, targetRms).ok

    /**
     * 归一化一个 WAV 文件，并返回详细的处理结果（供日志展示）。
     */
    fun normalizeFileDetailed(file: File, targetRms: Float = TARGET_ACTIVE_RMS): Result {
        return try {
            if (!file.exists() || file.length() < 44L) {
                return Result(false, 0f, 0f, 0f, 0f, 1f, "文件不存在或太小")
            }
            if (targetRms <= 0f) {
                return Result(false, 0f, 0f, 0f, 0f, 1f, "电平增强已关闭")
            }
            val bytes = file.readBytes()
            val layout = parseWav(bytes) ?: return Result(false, 0f, 0f, 0f, 0f, 1f, "不是能处理的 WAV")
            if (layout.format != 1 || layout.bits != 16) {
                return Result(
                    false, 0f, 0f, 0f, 0f, 1f,
                    "不是 16 位 PCM（format=${layout.format} bits=${layout.bits}）"
                )
            }
            var pcm = bytes.copyOfRange(layout.dataStart, layout.dataStart + layout.dataSize)
            val (activeBefore, peakBefore, _) = measureActive(pcm)
            if (activeBefore < MIN_RMS) {
                return Result(false, activeBefore, activeBefore, peakBefore, peakBefore, 1f, "基本是静音")
            }
            if (activeBefore >= targetRms) {
                // 已经够响了 —— 只提升不压低，原样放过
                return Result(false, activeBefore, activeBefore, peakBefore, peakBefore, 1f, "已经够响")
            }
            var totalGain = 1f
            var pass = 0
            while (pass < MAX_PASSES) {
                val (activeNow, _, _) = measureActive(pcm)
                if (activeNow <= 0f || activeNow >= targetRms) break
                val g = (targetRms / activeNow).coerceIn(1f, MAX_GAIN)
                if (g <= 1.0001f) break
                pcm = applySoftLimit(pcm, g)
                totalGain *= g
                pass++
            }
            val (activeAfter, peakAfter, _) = measureActive(pcm)
            if (totalGain <= 1.0001f) {
                return Result(
                    false, activeBefore, activeAfter, peakBefore, peakAfter, 1f,
                    "增益不足 1"
                )
            }
            // 长度不变（只改采样值，不改块大小），所以直接替换 data 块的内容即可
            System.arraycopy(pcm, 0, bytes, layout.dataStart, pcm.size)
            writeAtomically(file, bytes)
            Result(true, activeBefore, activeAfter, peakBefore, peakAfter, totalGain, "已归一化")
        } catch (e: Throwable) {
            Result(false, 0f, 0f, 0f, 0f, 1f, "处理出错：${e.message ?: e.javaClass.simpleName}")
        }
    }

    /**
     * 先写临时文件再改名，避免写到一半崩溃留下半个文件。
     *
     * 缓存里放半个 WAV 的话，播放时会直接报错 —— 比音量小严重得多。
     */
    private fun writeAtomically(file: File, bytes: ByteArray) {
        val dir = file.parentFile
        val tmp = File(dir, file.name + ".norm")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(file)) {
            // 某些文件系统上覆盖式改名会失败，退一步：先删旧的再改
            file.delete()
            if (!tmp.renameTo(file)) {
                file.writeBytes(bytes)
                tmp.delete()
            }
        }
    }

    /** WAV 的结构信息 */
    data class WavLayout(
        /** 音频格式：1 = PCM */
        val format: Int,
        /** 位深 */
        val bits: Int,
        /** data 块在字节数组里的起点 */
        val dataStart: Int,
        /** data 块的数据长度 */
        val dataSize: Int
    )

    /**
     * 解析 WAV 结构（纯函数）。
     *
     * 逐块走一遍找到 `fmt ` 与 `data`。返回 null 表示不是能处理的 WAV。
     */
    fun parseWav(bytes: ByteArray): WavLayout? {
        if (bytes.size < 44) return null
        if (String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF") return null
        if (String(bytes, 8, 4, Charsets.US_ASCII) != "WAVE") return null
        var format = -1
        var bits = -1
        var dataStart = -1
        var dataSize = -1
        var pos = 12
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = readU32(bytes, pos + 4)
            val body = pos + 8
            if (id == "fmt " && size >= 16 && body + 16 <= bytes.size) {
                format = readU16(bytes, body)
                bits = readU16(bytes, body + 14)
                // WAVE_FORMAT_EXTENSIBLE（0xFFFE）：真正的格式藏在扩展块的前两字节
                if (format == 0xFFFE && size >= 40 && body + 26 <= bytes.size) {
                    format = readU16(bytes, body + 24)
                }
            } else if (id == "data") {
                dataStart = body
                // 有些流式写法会填一个荒谬的长度值，截到文件实际长度
                dataSize = if (size >= 0 && body + size <= bytes.size) size.toInt() else bytes.size - body
                break
            }
            var next = body + size
            if (next % 2L != 0L) next += 1
            if (next <= pos || next > bytes.size) break
            pos = next.toInt()
        }
        if (format < 0 || bits < 0 || dataStart < 0 || dataSize <= 0) return null
        return WavLayout(format, bits, dataStart, dataSize)
    }

    private fun readU32(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFF) or
            ((b[off + 1].toLong() and 0xFF) shl 8) or
            ((b[off + 2].toLong() and 0xFF) shl 16) or
            ((b[off + 3].toLong() and 0xFF) shl 24)

    private fun readU16(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)
}
