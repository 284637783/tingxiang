package com.offlinelisten.booktts.core.player

import kotlin.math.abs

/**
 * 语速与音调的**唯一真源**。
 *
 * ## 为什么要抽成这一个模块
 *
 * 听享的语速有两条实现路径：
 *
 *  1. **文件播放**（主路径）：先把这一句合成成音频文件，
 *     再用 `MediaPlayer.setPlaybackParams` 放，变速由播放层做；
 *  2. **引擎直读**（兜底路径）：合成到文件失败时，声音由 TTS 引擎自己放，
 *     语速只能靠 `TextToSpeech.setSpeechRate`。
 *
 * 以前这两条路各算各的倍率，于是：
 *
 *  - 文件播放那条：文件按 **1.0** 合成，播放层按用户设的倍率放 → 1.5×；
 *  - 引擎直读那条：传给引擎的是文件合成用的那个倍率 —— 也就是 **1.0** → 1.0×。
 *
 * 同一本书里，一部分句子 1.5×、另一部分 1.0×，
 * 听着就是「**速度忽快忽慢**」（用户实测反馈）。
 *
 * 现在两条路都用这里的 [effectiveSpeed] / [effectivePitch]，
 * 用户只该感觉到**一个**速度。
 *
 * ## 为什么不再做逐句微调
 *
 * 以前标题句会慢 6%（`titleRate = 0.94`）、对话句音调会亮 3%。
 * 但那个微调是**跟着用户的倍率走的**：用户把语速设成 1.5 之后它就回来了，
 * 于是同一本书里「标题比正文慢一点」—— 听着又变成「速度不稳定」。
 *
 * 而且微调会让播放参数偏离 1.0，播放器被迫走时间拉伸通道，
 * 电平会掉一截（车机蓝牙上尤其明显，v1.10.13 修过一轮）。
 *
 * 所以：**语速与音调完全按用户设的来**，一个字都不多不少。
 * 「播音风格」预设的风格仍然保留 —— 切换预设时它会把倍率写进设置
 * （见 `PlayerController.setPreset`）。
 *
 * 纯逻辑，不碰 Android API，可以直接写单元测试。
 */
object PlaybackRate {

    /** 播放参数的最小/最大值（与 `PlaybackParams` 的取值范围对齐） */
    const val MIN_SPEED = 0.25f
    const val MAX_SPEED = 4.0f
    const val MIN_PITCH = 0.5f
    const val MAX_PITCH = 2.0f

    /** 判定「等于 1.0」的容差 */
    const val NEUTRAL_EPSILON = 0.005f

    /**
     * 回读核对时允许的偏差。
     *
     * 平台把倍率存成 float，读回来可能有极小的误差；
     * 差得太多才说明这台机器根本给不了这个倍率。
     */
    const val VERIFY_TOLERANCE = 0.02f

    /** 这个倍率是不是「基本等于 1.0」 */
    fun isNeutral(v: Float): Boolean = abs(v - 1.0f) <= NEUTRAL_EPSILON

    /**
     * 最终生效的语速。
     *
     * 完全按用户设的来；等于 1.0 时归一到 1.0（让播放层一个参数都不设，
     * 走平台原生的播放路径 —— 车机蓝牙上的音量问题就是这么保住的）。
     */
    fun effectiveSpeed(userSpeed: Float): Float {
        val v = userSpeed.coerceIn(MIN_SPEED, MAX_SPEED)
        return if (isNeutral(v)) 1.0f else v
    }

    /** 最终生效的音调（同 [effectiveSpeed]） */
    fun effectivePitch(userPitch: Float): Float {
        val v = userPitch.coerceIn(MIN_PITCH, MAX_PITCH)
        return if (isNeutral(v)) 1.0f else v
    }

    /**
     * 合成这一句时，引擎该用多少语速。
     *
     * - 播放层能变速 → 文件按 1.0 合成，变速交给播放层。
     *   这样缓存与语速无关，改速不用重新合成，立刻就能听到。
     * - 播放层不能变速 → 文件按目标语速合成，播放层按 1.0 放。
     */
    fun engineRate(playbackLayerSupported: Boolean, effective: Float): Float =
        if (playbackLayerSupported) 1.0f else effective

    /** 合成这一句时，引擎该用多少音调（与 [engineRate] 同理） */
    fun enginePitch(playbackLayerSupported: Boolean, effective: Float): Float =
        if (playbackLayerSupported) 1.0f else effective

    /**
     * 「引擎直读」这条路该用的语速。
     *
     * 这条路没有播放器参与，语速只能由引擎给 ——
     * 但**必须给用户设的那个倍率**，不能给文件合成用的那个（往往是 1.0）。
     * 否则文件播放是 1.5×、引擎直读是 1.0×，听着就是「速度忽快忽慢」。
     */
    fun directSpeakRate(effective: Float): Float = effective

    /** 「引擎直读」这条路该用的音调（同 [directSpeakRate]） */
    fun directSpeakPitch(effective: Float): Float = effective

    /**
     * 看门狗判定「引擎直读卡死」的阈值，按当前语速放宽。
     *
     * 同一句话，1.0× 念要 45 秒，1.5× 念只要 30 秒。
     * 阈值不跟着语速走，慢放的时候就会把正常的长句误判成卡死，
     * 然后一遍遍重来 —— 听着就是「莫名其妙暂停」。
     *
     * 慢放最多放宽到 2.5 倍；快放不需要放宽（句子只会更短）。
     */
    fun directSpeakTimeoutScale(effective: Float): Float {
        val s = effective.coerceIn(0.5f, 2.0f)
        return (1.0f / s).coerceIn(1.0f, 2.5f)
    }

    /**
     * 段落之间的换气停顿，按语速等比缩短。
     *
     * 停顿是**墙钟时间**，而语速加快后正文变短、停顿不变，
     * 相对节奏就断了 —— 听着「一顿一顿的」。
     * 按 1/倍率 缩放，节奏才和原来一样。
     */
    fun scalePause(pauseMs: Long, effective: Float): Long {
        if (pauseMs <= 0L) return 0L
        val s = effective.coerceIn(0.5f, 4.0f)
        val scaled = (pauseMs / s).toLong()
        return scaled.coerceAtLeast(120L)
    }
}
