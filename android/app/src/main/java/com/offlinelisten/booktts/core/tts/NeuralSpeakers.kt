package com.offlinelisten.booktts.core.tts

/**
 * 内置神经语音（AISHELL-3 VITS）的说话人信息。
 *
 * ## 为什么要有这个
 *
 * 用户反馈「播放声音没有男声」。查下来，绝大多数国产 ROM 的系统 TTS 引擎
 * （华为的引擎就是典型）只带一两个女声音色，而且 `setPitch` / `setSpeechRate`
 * 这类设置要么被忽略、要么把声音压得发闷 —— 听着仍然是女声。
 *
 * 想给出**真正的男声**，只能自己带一个多说话人的神经语音模型。
 * 这里用的是 AISHELL-3 的 VITS 模型：174 个说话人，男女都有。
 *
 * ## 性别是怎么定的
 *
 * **不靠任何外部的性别对照表**，而是拿模型自己合成一遍、量基频（F0）：
 * 男声基频一般在 100~160 Hz，女声在 190~300 Hz，中间有明显的空档。
 * 实测这批说话人的基频分布是 min 103.9 / p10 148.2 / median 235.3 /
 * p90 258.1 / max 296.3 Hz，确实是双峰。
 *
 * 阈值取 185 Hz —— 落在两簇之间的空档里（最高的男声 181.8 Hz，
 * 最低的女声 190.5 Hz），怎么微调都不会改变分类结果。
 *
 * 这样判性别是**可复现**的：任何人都能用同样的方法重新验证，
 * 不依赖某张不知道从哪来的表。
 */
object NeuralSpeakers {

    /** 模型里的说话人总数 */
    const val TOTAL = 174

    /** 采样率（AISHELL-3 VITS 是 8kHz） */
    const val SAMPLE_RATE = 8000

    /** 判定为男声的基频上限（Hz）。两簇之间的空档。 */
    const val MALE_F0_THRESHOLD = 185.0

    /**
     * 实测基频低于 [MALE_F0_THRESHOLD] 的说话人。
     *
     * 括号里是实测基频（Hz），方便核对：
     * 10(137.9) 15(142.9) 21(156.9) 23(177.8) 25(142.9) 32(173.9)
     * 40(136.8) 46(148.1) 48(173.9) 52(160.0) 58(133.3) 60(137.9)
     * 65(170.2) 69(131.2) 72(153.8) 74(109.6) 75(148.1) 76(137.9)
     * 83(179.8) 95(156.9) 98(142.9) 100(139.1) 102(160.0) 107(133.3)
     * 110(148.1) 119(115.9) 124(103.9) 136(129.0) 143(150.9) 148(181.8)
     * 151(160.0) 153(170.2) 156(166.7) 163(142.9) 167(148.1) 171(150.9)
     */
    val MALE_IDS: List<Int> = listOf(
        10, 15, 21, 23, 25, 32, 40, 46, 48, 52, 58, 60, 65, 69, 72, 74, 75,
        76, 83, 95, 98, 100, 102, 107, 110, 119, 124, 136, 143, 148, 151,
        153, 156, 163, 167, 171
    )

    /**
     * 界面上的精选男声。
     *
     * 36 个全列出来太长，挑一组基频分布均匀、好听的放在最前面。
     */
    val CURATED_MALE: List<Int> = listOf(69, 124, 58, 136, 74, 119, 40, 107, 10, 60, 98, 163)

    /** 界面上的精选女声（基频明显偏高的一批） */
    val CURATED_FEMALE: List<Int> = listOf(42, 44, 116, 33, 105, 92, 39, 121, 50, 14, 103, 111)

    /** 这个说话人是不是男声 */
    fun isMale(sid: Int): Boolean = sid in MALE_IDS

    /** 这个说话人的性别 */
    fun gender(sid: Int): VoiceGender = if (isMale(sid)) VoiceGender.MALE else VoiceGender.FEMALE

    /**
     * 音色名。
     *
     * 形如「神经男声 #69」。这个名字会进缓存键，所以必须**稳定**：
     * 改了名字，之前合成的缓存就全部失效，要重新合成一遍。
     */
    fun voiceName(sid: Int): String =
        if (isMale(sid)) "神经男声 #$sid" else "神经女声 #$sid"

    /** 从音色名反查说话人编号；不是内置音色则返回 null */
    fun sidOf(voiceName: String): Int? {
        if (!voiceName.startsWith("神经")) return null
        val hash = voiceName.lastIndexOf('#')
        if (hash < 0 || hash == voiceName.length - 1) return null
        return voiceName.substring(hash + 1).toIntOrNull()
    }

    /** 这个名字是不是内置神经音色 */
    fun isNeuralVoice(voiceName: String): Boolean = sidOf(voiceName) != null

    /** 所有内置音色（男声在前，女声在后） */
    fun allVoiceNames(): List<String> {
        val male = MALE_IDS.map { voiceName(it) }
        val female = (0 until TOTAL).filter { !isMale(it) }.map { voiceName(it) }
        return male + female
    }

    /** 男声音色的名字列表 */
    fun maleVoiceNames(): List<String> = MALE_IDS.map { voiceName(it) }

    /**
     * 挑一个男声说话人。
     *
     * @param preferred 首选编号；不在男声列表里就退回精选列表的第一个
     */
    fun pickMale(preferred: Int? = null): Int {
        if (preferred != null && isMale(preferred)) return preferred
        return CURATED_MALE.first()
    }

    /** 挑一个女声说话人 */
    fun pickFemale(preferred: Int? = null): Int {
        if (preferred != null && !isMale(preferred)) return preferred
        return CURATED_FEMALE.first()
    }
}
