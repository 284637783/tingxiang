package com.offlinelisten.booktts.core.text

/**
 * 多音字纠偏引擎。
 *
 * TTS 引擎没有上下文时会把"重庆"读成怪音、"银行"读成"yín xíng"，
 * 这是"机械音"最典型的破绽。这里用「字符 + 默认读音 + 上下文触发词」做规则判定，
 * 命中后在字符前插入 [=pinyin] 发音标注。
 *
 * 词典格式：字符|默认读音|异读音|前置触发字(逗号分隔)|后置触发字(逗号分隔)
 * 触发字是与多音字"相邻"的单字（个别为双字词），前置=出现在该字之前、后置=出现在该字之后。
 * 例如：行|xíng|háng|银,同,一,车,商,本,分,支|业
 *   → "银行"(银在行前)、"同行"(同在前)、"行业"(业在后) 读 háng
 *
 * 逐行对应 ArkTS：entry/src/main/ets/core/text/Polyphone.ets
 * RAW_DICT 与 ArkTS 版逐字一致（154 条原始记录，覆盖 135 个不同汉字）。
 */

/** 一条触发规则 */
private class PolyphoneTrigger {
    var pinyin: String = ""
    var before: List<String> = emptyList()
    var after: List<String> = emptyList()
}

/** 一个多音字条目 */
private class PolyphoneEntry {
    var char: String = ""
    var defaultPinyin: String = ""
    val triggers: MutableList<PolyphoneTrigger> = mutableListOf()
}

/**
 * 多音字纠偏引擎。
 */
object Polyphone {

    /** 词典原始记录：字符|默认读音|异读音|前置触发字|后置触发字 */
    private val RAW_DICT: Array<String> = arrayOf(
        "行|xíng|háng|银,同,一,车,商,本,分,支|业",
        "行|xíng|zhǎng||长",
        "重|zhòng|chóng|复,新,叠,逢,影,修,印,听,读,启,来|庆,复,新,叠,逢,影,修,印,听,读,启,来",
        "长|cháng|zhǎng|校,班,部,家,生,队,组,村,市,省,县,会,董,书|大,成",
        "了|le|liǎo|明,解,结,不,一|解,结",
        "的|de|dí||确",
        "还|hái|huán|归,偿,退,返|钱,本,给,去,书,债,回",
        "得|de|dé|获,到,觉,显,懂,免,值,记,舍,特|力,罪,意",
        "得|de|děi|就,总|亏",
        "地|de|dì|土,大,陆,产,本,当,此,每,随,阵,基,领|上,下,面,方,点,位,区,球,图,理,铁",
        "差|chā|chà|相,误,偏,一,不,多,太,劲,异|不,多,太,劲,一",
        "差|chā|chāi|出,任,遣|",
        "传|chuán|zhuàn|自,列|记,略",
        "朝|cháo|zhāo|唐,王,宋,明,元,清|代,阳",
        "兴|xīng|xìng|高,扫,助,即,不,幸,尽|趣,致,高,头,味",
        "曲|qū|qǔ|歌,乐,小,旋,赞,组,交,戏,唱,谱|子,调,谱",
        "血|xuè|xiě|流,鲜,出|大|液,汗,块",
        "觉|jué|jiào|睡,午,一,卧,困|",
        "冠|guān|guàn|夺,连,三|军,名",
        "率|lǜ|shuài|领,坦,直,轻|真,先",
        "参|cān|shēn|人,海,党,丹|",
        "参|cān|cēn||差",
        "藏|cáng|zàng|西,宝|族",
        "弹|dàn|tán||琴,劾,压,奏,唱,跳,力,性",
        "调|diào|tiáo||皮,戏,侃,匀,教",
        "累|lèi|lěi||计",
        "累|lèi|léi|疲,劳|",
        "薄|bó|báo||饼,纸,片,被,酒",
        "薄|bó|bò||荷",
        "处|chǔ|chù|罚,惩|好,坏,到,各,住,事,部",
        "畜|chù|xù|生|牧",
        "塞|sāi|sè|闭,堵,瓶|车,子,闭",
        "塞|sāi|sài|边,要|外,上",
        "散|sàn|sǎn|分,松,懒,零,披|文,开,漫,落",
        "折|zhé|shé||了,本,价",
        "折|zhé|zhē||腾",
        "中|zhōng|zhòng|看,打,被,一|奖,弹,毒,暑,意,枪,招,签",
        "露|lù|lòu|出,显|面,馅,脸,马",
        "落|luò|là||下",
        "落|luò|lào||枕",
        "模|mó|mú|规,大|样,具,型,仿,拟,式",
        "宁|níng|nìng|可,愿|死,缺",
        "强|qiáng|qiǎng|勉|迫,逼,求,人",
        "强|qiáng|jiàng|倔|嘴",
        "屏|píng|bǐng||息,气",
        "干|gān|gàn|能,树,才,骨,主,事,大|部,活,流,劲,线",
        "空|kōng|kòng|有,抽|白,地,隙,闲,儿",
        "便|biàn|pián||宜",
        "划|huá|huà|计,规,策|分,线,代,画,船,时",
        "好|hǎo|hào|嗜,爱|学,客,胜,强,奇,战",
        "假|jiǎ|jià|放,请,事,病|期,暑,寒,条",
        "教|jiāo|jiào||育,室,学,材,训,请,师,务",
        "相|xiāng|xiàng|长,印,宰|片,册,机,貌",
        "应|yīng|yìng|供,回,适|该,当,答,用,聘,届",
        "乐|lè|yuè|音,民,交,作|器,曲,团,谱",
        "校|xiào|jiào||对,正,验,准,场,阅",
        "系|xì|jì||鞋,扣",
        "扎|zhā|zā|包|针,绷",
        "扎|zhā|zhá||进,手,挣",
        "为|wéi|wèi|以,认|了,因,何,成,作",
        "似|sì|shì||的",
        "种|zhǒng|zhòng||地,田",
        "当|dāng|dàng|上,恰,适,妥,作,成|铺,票",
        "倒|dǎo|dào|是,偏|退,立,过,春",
        "恶|è|ě||心",
        "恶|è|wù||厌,可,万",
        "发|fā|fà|理,白,头|型,丝,辫",
        "分|fēn|fèn|成,身,过,本,养,缘|子",
        "缝|féng|fèng||隙,裂,门",
        "更|gēng|gèng||加,改,换,正",
        "供|gōng|gòng||品,桌",
        "喝|hē|hè||彩,令,问",
        "和|hé|hè||面",
        "和|hé|huò||药,弄",
        "荷|hé|hè||枪",
        "华|huá|huà||山,佗",
        "渐|jiàn|jiān||进,变",
        "角|jiǎo|jué|主,配,唱|色,逐",
        "结|jié|jiē||巴,实,子",
        "尽|jǐn|jìn|无,不,早|管,快,量,早,情,可,是",
        "咖|kā|gā||喱",
        "卡|kǎ|qiǎ|关|住,壳,子",
        "壳|ké|qiào||子,地,甲,贝",
        "拉|lā|lá||稀,肚",
        "勒|lè|lēi||紧,住,令",
        "淋|lín|lìn||雨,湿",
        "溜|liū|liù||冰,走,烟",
        "蒙|méng|mēng||骗,混",
        "蒙|méng|měng||古,族",
        "难|nán|nàn|灾,遇,患|住,民",
        "呢|ne|ní||子,绒",
        "拧|níng|nǐng||螺,开,紧",
        "迫|pò|pǎi||炮",
        "铺|pū|pù|床,店|子,位",
        "奇|qí|jī||数",
        "翘|qiáo|qiào||辫",
        "切|qiē|qiè|一,亲,确,殷,贴,关,真|",
        "亲|qīn|qìng||家",
        "圈|quān|juàn|猪,羊,书,戏|子",
        "扫|sǎo|sào||帚",
        "色|sè|shǎi|掉,褪,染,串|",
        "舍|shě|shè||宿,下",
        "盛|shèng|chéng||饭,汤,东",
        "宿|sù|xiǔ|一|夜",
        "宿|sù|xiù||星,八",
        "挑|tiāo|tiǎo||战,衅,逗,明",
        "帖|tiē|tiě|请,字,画|",
        "帖|tiē|tiè||服,妥",
        "吐|tǔ|tù||出,血",
        "拓|tà|tuò||片,本,印",
        "尉|wèi|yù||迟",
        "纤|xiān|xiàn||维",
        "鲜|xiān|xiǎn||为",
        "要|yào|yāo||挟",
        "占|zhàn|zhān||卜",
        "涨|zhǎng|zhàng||红,脑",
        "着|zhe|zháo||急,火,凉",
        "着|zhe|zhuó||重,装,落,手",
        "着|zhe|zhāo||数",
        "正|zhèng|zhēng||月",
        "只|zhǐ|zhī|一,两,几|",
        "转|zhuǎn|zhuàn||圈,子,自,公",
        "待|dài|dāi||会,着",
        "载|zài|zǎi|下,装,记|重,客,誉,体",
        "挣|zhēng|zhèng||脱,钱",
        "削|xiāo|xuē||弱,减,去,剥",
        "咽|yàn|yān||气",
        "咽|yàn|yè|呜|",
        "钻|zuān|zuàn||石",
        "澄|chéng|dèng||清",
        "称|chēng|chèn|匀,对|称,职",
        "乘|chéng|shèng||之",
        "匙|chí|shi||钥",
        "创|chuàng|chuāng||伤,口,面",
        "答|dá|dā||应",
        "提|tí|dī||防",
        "给|gěi|jǐ||予",
        "哈|hā|hǎ||欠",
        "汗|hàn|hán||马,血,可",
        "号|hào|háo||叫,啕",
        "横|héng|hèng|蛮|行",
        "几|jǐ|jī|茶,明|案,净",
        "济|jǐ|jì|经,救,同|济,世,宁",
        "劲|jìn|jìng|强,刚,带|头,旅,敌",
        "肋|lèi|lē||骨",
        "泡|pào|pāo||饭",
        "缩|suō|sù||砂,绒",
        "曾|céng|zēng||祖,父",
        "臭|chòu|xiù||味",
        "担|dān|dàn|扁|子",
        "度|dù|duó|揣,忖|",
        "背|bèi|bēi||包,负",
        "扁|biǎn|piān||担,豆",
        "与|yǔ|yù||共,参",

    )

    private val DICT: MutableMap<String, PolyphoneEntry> = LinkedHashMap()

    /** 上下文窗口大小（前后各取几个字） */
    private const val WINDOW = 6

    init {
        buildDict()
    }

    private fun splitList(raw: String): List<String> {
        val out = mutableListOf<String>()
        if (raw.isEmpty()) {
            return out
        }
        val parts: List<String> = raw.split(",")
        for (i in parts.indices) {
            val p: String = parts[i].trim()
            if (p.isNotEmpty()) {
                out.add(p)
            }
        }
        return out
    }

    private fun buildDict() {
        for (i in RAW_DICT.indices) {
            val row: String = RAW_DICT[i]
            val cols: List<String> = row.split("|")
            if (cols.size < 3) {
                continue
            }
            val ch: String = cols[0]
            if (ch.length != 1) {
                continue
            }
            val existing: PolyphoneEntry? = DICT[ch]
            val entry: PolyphoneEntry = existing ?: PolyphoneEntry().also {
                it.char = ch
                it.defaultPinyin = cols[1]
                DICT[ch] = it
            }
            val trigger = PolyphoneTrigger()
            trigger.pinyin = cols[2]
            trigger.before = if (cols.size > 3) splitList(cols[3]) else emptyList()
            trigger.after = if (cols.size > 4) splitList(cols[4]) else emptyList()
            entry.triggers.add(trigger)
        }
    }

    /** 与 ArkTS String.substring 语义一致（越界钳制、起止颠倒时交换） */
    private fun jsSubstring(s: String, start: Int, end: Int): String {
        val len = s.length
        var a = start.coerceIn(0, len)
        var b = end.coerceIn(0, len)
        if (a > b) {
            val tmp = a
            a = b
            b = tmp
        }
        return s.substring(a, b)
    }

    /**
     * 判断某个字在当前上下文下该读哪个音。
     * 优先级：前后都命中的触发词 > 仅前置 > 仅后置 > 默认读音。
     */
    fun resolvePinyin(text: String, index: Int): String {
        val ch: String = if (index in text.indices) text[index].toString() else ""
        val entry: PolyphoneEntry = DICT[ch] ?: return ""
        val beforeStart: Int = if (index - WINDOW > 0) index - WINDOW else 0
        val before: String = jsSubstring(text, beforeStart, index)
        val afterStart: Int = index + 1
        val afterEnd: Int = minOf(text.length, index + 1 + WINDOW)
        val after: String = jsSubstring(text, afterStart, afterEnd)

        var onlyBefore = ""
        var onlyAfter = ""
        for (i in entry.triggers.indices) {
            val t: PolyphoneTrigger = entry.triggers[i]
            val hitBefore: Boolean = t.before.isNotEmpty() && endsWithAny(before, t.before)
            val hitAfter: Boolean = t.after.isNotEmpty() && startsWithAny(after, t.after)
            if (hitBefore && hitAfter) {
                return t.pinyin
            }
            if (hitBefore && onlyBefore.isEmpty()) {
                onlyBefore = t.pinyin
            }
            if (hitAfter && onlyAfter.isEmpty()) {
                onlyAfter = t.pinyin
            }
        }
        if (onlyBefore.isNotEmpty()) {
            return onlyBefore
        }
        if (onlyAfter.isNotEmpty()) {
            return onlyAfter
        }
        return entry.defaultPinyin
    }

    private fun endsWithAny(text: String, list: List<String>): Boolean {
        for (i in list.indices) {
            val kw: String = list[i]
            if (kw.length <= text.length && text.substring(text.length - kw.length) == kw) {
                return true
            }
        }
        return false
    }

    private fun startsWithAny(text: String, list: List<String>): Boolean {
        for (i in list.indices) {
            val kw: String = list[i]
            if (kw.length <= text.length && text.substring(0, kw.length) == kw) {
                return true
            }
        }
        return false
    }

    /**
     * 给整段文本加上多音字发音标注。
     * 标注格式：[=pinyin] 紧跟在被标注字符之前。
     *
     * 只在"读音与默认读音不同"时才加标注 —— 默认读音本来就是引擎的默认行为，
     * 无差别标注会让整段文本塞满 [=de] 之类的噪声。
     *
     * @param contextBefore 紧挨在本段**之前**的原文。用来判断段首那个字。
     * @param contextAfter 紧挨在本段**之后**的原文。用来判断段尾那个字。
     *
     * ## 为什么要跨段
     *
     * 触发词经常落在段落外面，中文电子书又常常一句一段：
     * 「银」在上一段末尾、「行」在下一段开头，两个字合起来才是「银行」。
     * 只看本段的话，段尾那个字永远等不到后文，只能按默认读音念 ——
     * 听起来就是「这个字的声调好怪」。
     * 把相邻段落接进来一起判断，段尾字与段首字就都能定准。
     *
     * 注意（Android）：这里保留 ArkTS 的 [=pinyin] 内部标记原样输出。
     * Android 语音引擎不识别该标记，后续由 PhonemeAnnotator / SsmlBuilder
     * 负责把它改写成 <phoneme alphabet="ipa" ph="..."> 或彻底删除。
     */
    fun annotatePolyphones(
        text: String,
        contextBefore: String = "",
        contextAfter: String = ""
    ): String {
        if (text.isEmpty()) {
            return text
        }
        // 相邻段落各取一段拼到前后，判定窗口（前后各 WINDOW 个字）
        // 自然就能跨过段落边界。
        val prefix: String = if (contextBefore.isEmpty()) "" else contextBefore.takeLast(WINDOW * 2)
        val suffix: String = if (contextAfter.isEmpty()) "" else contextAfter.take(WINDOW * 2)
        val combined: String = prefix + text + suffix
        val offset: Int = prefix.length
        val out = StringBuilder()
        var changed = false
        for (i in text.indices) {
            val ch: Char = text[i]
            val entry: PolyphoneEntry? = DICT[ch.toString()]
            if (entry != null) {
                val pinyin: String = resolvePinyin(combined, offset + i)
                if (pinyin.isNotEmpty() && pinyin != entry.defaultPinyin) {
                    out.append("[=").append(pinyin).append("]")
                    changed = true
                }
            }
            out.append(ch)
        }
        return if (changed) out.toString() else text
    }

    /** 词典规模（自测用） */
    fun dictSize(): Int {
        return DICT.size
    }
}