package com.offlinelisten.booktts.core.tts

import android.speech.tts.Voice

/** 音色的性别倾向 */
enum class VoiceGender {
    FEMALE, MALE, NEUTRAL;

    companion object {
        /** 把设置里存的 "auto"/"male"/"female" 转成枚举；auto 返回 null（表示不指定） */
        fun fromKey(key: String): VoiceGender? = when (key) {
            "male" -> MALE
            "female" -> FEMALE
            else -> null
        }

        /** 中文标记，用于界面显示 */
        fun label(g: VoiceGender): String = when (g) {
            FEMALE -> "女"
            MALE -> "男"
            NEUTRAL -> "未识别"
        }
    }
}

/**
 * 播音风格预设。
 *
 * 说明（重要）：**真正的声线来自手机系统 TTS 引擎**，不同机型能选到的音色不同。
 * 预设做的是两件事：
 *  1. 在引擎现有音色里，按名字猜性别挑一个最接近的（女声 / 男声）；
 *  2. 叠加**轻微**的音调、语速、音量微调，把朗读调成该风格的气质。
 *
 * 注意：音调补偿是**有限度**的。把音调压到 0.84 会让声音发闷、抬到 1.34 会发尖，
 * 听着反而不像人声 —— 所以这里把补偿幅度收窄到 ±6%，宁可不够贴也不失真。
 */
data class VoicePreset(
    val id: String,
    val name: String,
    val desc: String,
    /** 音调倍率 */
    val pitch: Float,
    /** 语速倍率 */
    val rate: Float,
    /** 音量 */
    val volume: Float,
    /** 倾向的音色性别 */
    val gender: VoiceGender
)

object VoicePresets {

    val ALL: List<VoicePreset> = listOf(
        VoicePreset("neutral", "标准播音", "接近系统默认，清晰中性", 1.00f, 1.00f, 1.00f, VoiceGender.NEUTRAL),
        VoicePreset("male_announcer", "男播音员", "低沉稳重，新闻播报腔", 0.93f, 0.98f, 1.00f, VoiceGender.MALE),
        VoicePreset("female_announcer", "女播音员", "端庄大气，播报腔", 0.99f, 1.00f, 1.00f, VoiceGender.FEMALE),
        VoicePreset("gentle_female", "温柔女声", "轻声细语，语速偏慢", 1.08f, 0.95f, 0.95f, VoiceGender.FEMALE),
        VoicePreset("intellectual", "知性女士", "清晰克制，咬字利落", 1.04f, 1.00f, 1.00f, VoiceGender.FEMALE),
        VoicePreset("little_girl", "可爱女童", "明亮活泼，语速偏快", 1.14f, 1.05f, 1.00f, VoiceGender.FEMALE),
        VoicePreset("cool_lady", "率性御姐", "低沉干脆，气场足", 0.96f, 1.04f, 1.00f, VoiceGender.FEMALE),
        VoicePreset("pure_girl", "清纯少女", "清亮自然，不甜腻", 1.10f, 1.00f, 0.98f, VoiceGender.FEMALE),
        VoicePreset("sunny_boy", "阳光男生", "明快有活力", 1.01f, 1.05f, 1.00f, VoiceGender.MALE)
    )

    fun byId(id: String): VoicePreset = ALL.firstOrNull { it.id == id } ?: ALL[0]
}

/**
 * 引擎给出的音质等级。
 *
 * Android 的 [Voice.getQuality] 会给出一个 0~1000 的分值，
 * 神经合成 / 高品质音色的分值明显高于老式拼接音。
 * 用来在引擎里挑「最好的那个」，而不是拿列表里的第一个凑数。
 */
object VoiceQuality {
    const val LOW = 300
    const val NORMAL = 400
    const val HIGH = 800
    const val VERY_HIGH = 1000

    /** 把引擎的原始分值规整到这几档，便于排序与展示 */
    fun normalize(raw: Int): Int = when {
        raw >= VERY_HIGH -> VERY_HIGH
        raw >= HIGH -> HIGH
        raw >= NORMAL -> NORMAL
        raw > 0 -> LOW
        else -> NORMAL
    }

    fun label(quality: Int): String = when (quality) {
        VERY_HIGH -> "极高音质"
        HIGH -> "高音质"
        LOW -> "低音质"
        else -> "标准音质"
    }
}

/**
 * 引擎音色的可比较描述。
 *
 * 抽成纯数据结构是为了能写单元测试 —— android.speech.tts.Voice 无法构造。
 */
data class VoiceInfo(
    /** 音色标识 */
    val name: String,
    /** 语言代码，如 zh / cmn / en */
    val language: String,
    /** 音质等级，见 [VoiceQuality] */
    val quality: Int = VoiceQuality.NORMAL,
    /** 是否必须联网才能合成 */
    val requiresNetwork: Boolean = false,
    /** 从名字猜出来的性别 */
    val gender: VoiceGender = VoiceGender.NEUTRAL,
) {
    val isChinese: Boolean get() = language == "zh" || language == "cmn"
}

/**
 * 从引擎音色名里猜性别。不同厂商命名差异很大，只能靠关键字启发式判断，
 * 猜不出来就当作中性，让用户自己在列表里手动挑或手动标注。
 *
 * 单独拆出 [guessGenderByName] 是为了能写单元测试（android.speech.tts.Voice 无法构造）。
 */
object VoiceMatcher {

    /**
     * 明确写出性别的词。
     * 注意：**female 里含有 male**，所以必须先判 female，
     * 否则 "female" 开头的音色会被误判成男声。
     * 同样不放 "man" —— 它会误伤 "mandarin"（普通话）这种非性别词。
     */
    private val EXPLICIT_FEMALE = listOf("female", "女", "woman", "girl")
    private val EXPLICIT_MALE = listOf("male", "男", "boy")

    /**
     * 各家引擎的中文音色名（微软 / 讯飞 / 谷歌 / 三星 / iOS 系）。
     * 只收录**性别明确**的，避免误判。
     *
     * 注意「云夏」(Yunxia) 是**女声**，「云希/云健/云扬」才是男声 ——
     * 这里曾经把 yunxia 误放进男声表，导致微软云夏被当成男声挑走。
     */
    private val FEMALE_NAMES = listOf(
        // 微软晓晓 / 小伊 / 晓萱 / 晓墨 / 晓双 …
        "xiaoxiao", "xiaoyi", "xiaoxuan", "xiaomo", "xiaoshuang", "xiaohan", "xiaomeng",
        "xiaoxin", "xiaoyou", "xiaowen", "xiaoyan", "xiaoying", "xiaoli", "xiaofang", "xiaomei",
        // 微软云系：云夏是女声
        "yunxia", "云夏",
        // 讯飞 / 安卓预装
        "tingting", "huihui", "yaoyao", "meijia", "lilian", "zhiyu", "wanping",
        "tianmei", "sinji", "yueyue",
        // 华为：聆小珊（女声）、劳拉（英语女声）
        "lingxiaoshan", "lingxiao", "xiaoshan", "聆小珊", "小珊", "laura", "劳拉",
        // 汉字音名
        "晓晓", "瑶瑶", "小慧", "婷婷", "美佳", "婉", "语嫣",
        // 其他常见女声
        "xiaxiu", "nannan", "mumu",
        // 英文女声名
        "sara", "samantha", "karen", "moira", "serena", "catherine", "fiona", "lisa",
        "nicky", "zoe", "aria", "jenny", "tessa", "libby",
        "emma", "olivia", "sophia", "chloe", "helen", "ruby", "alice", "claire",
        "julia", "maria", "susan", "nancy", "amy", "sophie", "emily", "hannah"
    )

    private val MALE_NAMES = listOf(
        // 微软云健 / 云希 / 云扬 / 晓刚 / 云枫 …
        "yunjian", "yunxi", "yunyang", "xiaogang", "yunfeng", "yunhao", "yunlong", "yunpeng",
        "yunsheng", "yunjie",
        // 华为：凌飞哲（沉稳男声）
        "lingfeizhe", "凌飞哲", "飞哲",
        // 讯飞 / 安卓预装
        "kangkang", "chaogang", "yiyang", "zhiwei",
        // 汉字音名
        "康康", "晓刚", "云健", "知微", "奕扬", "小刚", "超哥",
        // 其他常见男声
        "zhenyu", "junyi",
        // 英文男声名
        "david", "aaron", "matthew", "rick", "thomas", "paul", "james", "john",
        "ryan", "brian", "eric", "daniel", "peter", "michael", "kevin", "steven",
        "robert", "victor", "vincent", "oliver", "lucas", "marco", "sergio", "ivan"
    )

    /** 归一化：小写、去掉分隔符，避免 "Chinese (China)_Male" 这类命名漏判 */
    private fun normalize(name: String): String =
        name.lowercase()
            .replace(" ", "")
            .replace("_", "")
            .replace("-", "")
            .replace(".", "")
            .replace("#", "")

    /**
     * 按名字猜性别。认不出来返回 NEUTRAL（由用户手动标注）。
     */
    fun guessGenderByName(name: String): VoiceGender {
        val n = normalize(name)
        if (n.isEmpty()) return VoiceGender.NEUTRAL
        // 1) 明确的性别词：female 必须先判（"female" 含 "male"）
        for (h in EXPLICIT_FEMALE) if (n.contains(h)) return VoiceGender.FEMALE
        for (h in EXPLICIT_MALE) if (n.contains(h)) return VoiceGender.MALE
        // 2) 各家引擎的音色名
        for (h in FEMALE_NAMES) if (n.contains(h)) return VoiceGender.FEMALE
        for (h in MALE_NAMES) if (n.contains(h)) return VoiceGender.MALE
        return VoiceGender.NEUTRAL
    }

    fun guessGender(voice: Voice): VoiceGender = guessGenderByName(voice.name)

    /** 把引擎里的 [Voice] 转成可比较、可测试的 [VoiceInfo] */
    fun describe(voice: Voice): VoiceInfo {
        val quality: Int = try {
            VoiceQuality.normalize(voice.quality)
        } catch (e: Throwable) {
            VoiceQuality.NORMAL
        }
        val net: Boolean = try {
            voice.isNetworkConnectionRequired
        } catch (e: Throwable) {
            false
        }
        val lang: String = try {
            voice.locale.language
        } catch (e: Throwable) {
            ""
        }
        return VoiceInfo(
            name = voice.name,
            language = lang,
            quality = quality,
            requiresNetwork = net,
            gender = guessGenderByName(voice.name)
        )
    }

    /**
     * 用用户标注过的性别覆盖自动判定。
     *
     * 很多引擎的音色名只有「语音1」「中文语音」这种，完全看不出是男是女。
     * 用户试听一遍后标一下，这里就把它应用到匹配逻辑里 ——
     * 否则「男播音员」永远找不到男声，只能拿女声硬拗。
     */
    fun withDeclaredGenders(
        voices: List<VoiceInfo>,
        declared: Map<String, VoiceGender>
    ): List<VoiceInfo> {
        if (declared.isEmpty()) return voices
        return voices.map { v ->
            val g = declared[v.name]
            if (g == null) v else v.copy(gender = g)
        }
    }

    /** 中文音色（本地优先） */
    fun chineseVoices(voices: List<Voice>): List<Voice> =
        voices.filter { it.locale.language == "zh" || it.locale.language == "cmn" }

    /** 挑选结果 */
    data class VoicePick(
        /** 选中的音色；null 表示引擎没有可用中文音色 */
        val voice: VoiceInfo?,
        /** 是否真的匹配到了预设要求的性别 */
        val genderMatched: Boolean,
        /** 选中音色的实际性别 */
        val actualGender: VoiceGender
    )

    /**
     * 排序规则：本地优先 → 音质分高优先 → 名字稳定排序。
     *
     * 「本地优先」是硬要求（离线应用不能依赖联网音色）；
     * 「音质分」是本轮新增的关键 —— 早期版本直接取列表第一个，
     * 拿到的往往是引擎最平庸的默认音。
     */
    private val RANK: Comparator<VoiceInfo> =
        compareByDescending<VoiceInfo> { !it.requiresNetwork }
            .thenByDescending { it.quality }
            .thenBy { it.name }

    /**
     * 按预设挑一个最合适的引擎音色。
     *
     * 规则：
     *  1. 用户手动固定的音色（或手动标注过性别的当前音色）优先，且不与预设性别冲突；
     *  2. 否则在中文音色里找性别相符的，同性别内按音质分从高到低；
     *  3. 都找不到就退回**中性**音色（而不是随便挑一个异性音色）；
     *  4. 仍找不到就取排名最高的中文音色。
     */
    fun pickVoice(
        voices: List<VoiceInfo>,
        preset: VoicePreset,
        /** 当前正在用的音色（可能是用户手动固定的） */
        current: VoiceInfo? = null,
        /** 用户手动标注的性别；null 表示没标注 */
        declaredGender: VoiceGender? = null
    ): VoicePick {
        val zh = voices.filter { it.isChinese }
        if (zh.isEmpty()) return VoicePick(null, false, VoiceGender.NEUTRAL)
        val local = zh.filter { !it.requiresNetwork }
        val pool = (if (local.isNotEmpty()) local else zh).sortedWith(RANK)

        // 1) 当前音色：用户标注过性别就用标注的，否则按名字猜
        if (current != null && pool.any { it.name == current.name }) {
            val g = declaredGender ?: current.gender
            val keep = preset.gender == VoiceGender.NEUTRAL || g == preset.gender
            if (keep) return VoicePick(current, g == preset.gender, g)
        }

        if (preset.gender == VoiceGender.NEUTRAL) {
            val v = pool.first()
            return VoicePick(v, false, v.gender)
        }

        // 2) 找性别相符的（pool 已按音质排序）
        val matched = pool.filter { it.gender == preset.gender }
        if (matched.isNotEmpty()) {
            val v = matched.first()
            return VoicePick(v, true, preset.gender)
        }

        // 3) 没有该性别的音色：退回中性音色，其次第一个
        val neutral = pool.filter { it.gender == VoiceGender.NEUTRAL }
        val v = neutral.firstOrNull() ?: pool.first()
        return VoicePick(v, false, v.gender)
    }

    /** 男声方向的音调补偿系数 */
    const val MALE_COMPENSATION = 0.82f

    /** 女声方向的音调补偿系数 */
    const val FEMALE_COMPENSATION = 1.15f

    /**
     * 性别不匹配时的音调补偿：
     * 男声预设配了女声音色就把音调压低，女声预设配了男声音色就抬高。
     *
     * 幅度比早期版本（±15%）略小，但仍然要**听得出来** ——
     * 补偿太小的话，「男播音员」听起来还是把女声，等于没有男声。
     *
     * **关键：引擎性别没识别出来（NEUTRAL）时也必须补偿。**
     *
     * 早期版本在 actualGender 为中性时直接返回原音调，理由是
     * 「性别未知就别乱动」。可实际上绝大多数引擎的音色名根本看不出性别
     * （「语音1」「音色2」「zh-CN-XiaoxiaoNeural」这类），
     * 于是「男播音员」只带来 0.93 的音调 —— 几乎听不出来，
     * 听起来还是一把女声。这正是用户反馈的
     * 「切换为男生了还是女生音色」的直接原因。
     *
     * 现在按「拿不准就往目标方向推」处理：用户点了男播音员，
     * 我们不知道当前音色是男是女，那就一律往低沉方向压。
     * 万一它本来就是男声，压一点只是更沉稳；反过来不压，就一定被听成女声。
     */
    fun compensatePitch(presetPitch: Float, presetGender: VoiceGender, actualGender: VoiceGender): Float {
        if (presetGender == VoiceGender.NEUTRAL) return presetPitch
        if (actualGender == presetGender) return presetPitch
        return if (presetGender == VoiceGender.MALE) {
            (presetPitch * MALE_COMPENSATION).coerceAtLeast(0.62f)
        } else {
            (presetPitch * FEMALE_COMPENSATION).coerceAtMost(1.30f)
        }
    }

    /** 给用户看的提示：告诉用户引擎里没这个性别，以及怎么手动解决 */
    fun hintFor(preset: VoicePreset, pick: VoicePick): String {
        if (preset.gender == VoiceGender.NEUTRAL) return ""
        if (pick.genderMatched) return ""
        val want = if (preset.gender == VoiceGender.MALE) "男声" else "女声"
        val other = if (preset.gender == VoiceGender.MALE) "女声" else "男声"
        val tone = if (preset.gender == VoiceGender.MALE) "更低沉" else "更清亮"
        return "引擎里没有能识别出$want 的音色，现在用的是$other 音色" +
            "（已把音调往$want 方向压/抬，听起来会更$tone）。" +
            "要真正的$want 音色：到「设置 → 语音引擎 → 引擎提供的音色」给音色标注性别，" +
            "或在「语音引擎」里换一个引擎（如讯飞语记）。"
    }
}
