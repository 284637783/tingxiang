/*
 * core.js —— 与 ArkTS 文本管线的 JS 镜像
 *
 * 对应工程内的文件：
 *   entry/src/main/ets/core/text/Normalizer.ets
 *   entry/src/main/ets/core/text/NumberReader.ets
 *   entry/src/main/ets/core/text/Polyphone.ets
 *   entry/src/main/ets/core/text/Segmenter.ets
 *   entry/src/main/ets/core/text/SsmlBuilder.ets
 *
 * 作用：在浏览器里验证"归一化 → 数字中文化 → 多音字纠偏 → 断句 → SSML"这套算法的实际输出，
 * 不用装到手机上就能看效果。修改 .ets 端逻辑后，请同步本文件。
 */
(function (global) {
  'use strict';

  // ============================================================ Normalizer
  var ZERO_WIDTH = /[\u200B-\u200D\uFEFF\u2060\u00AD]/g;
  var FULLWIDTH = /[\uFF01-\uFF5E]/g;
  // 用前瞻而不是把右侧汉字一起吃掉，这样连续多个空格也能全部合并
  var CJK_SPACE = /([\u4e00-\u9fff\u3400-\u4dbf])[ \t]+(?=[\u4e00-\u9fff\u3400-\u4dbf])/g;
  var KEEP_SPACE = /([章节回卷部篇集话幕折])([ \t]+)(?=[\u4e00-\u9fff\u3400-\u4dbf])/g;
  var MULTI_SPACE = /[ \t]{2,}/g;
  var TRAILING_SPACE = /[ \t]+$/gm;
  var BOLD_MARK = /\*\*([^*\n]{1,200})\*\*/g;
  var ITALIC_MARK = /(?<![*\w])\*([^*\n]{1,200})\*(?![*\w])/g;
  var UNDERLINE_MARK = /__([^_\n]{1,200})__/g;
  var STRIKE_MARK = /~~([^~\n]{1,200})~~/g;
  var LINK_MARK = /\[([^\]\n]{1,200})\]\([^\)\n]{0,300}\)/g;
  var CODE_FENCE = /^[ \t]*```[\s\S]*?^[ \t]*```[ \t]*$/gm;
  var INDENT_CODE = /^(?: {4,}|\t{2,})[^\n]*\n?/gm;
  var ANNOTATION = /<aside[\s\S]*?<\/aside>/gi;
  var EPUB_NOTE = /<(?:epub:)?(?:note|footnote|endnote)[\s\S]*?<\/(?:epub:)?(?:note|footnote|endnote)>/gi;
  var CN_BRACKET = /[（(【\[［]([^）)】\]］]{0,200})[）)】\]］]/g;

  function normalizeQuotes(text) {
    var out = text.replace(/「/g, '“').replace(/」/g, '”');
    out = out.replace(/『/g, '‘').replace(/』/g, '’');
    var open = true;
    out = out.replace(/"/g, function () {
      var ch = open ? '“' : '”';
      open = !open;
      return ch;
    });
    return out;
  }

  function normalizeText(raw, settings) {
    if (!raw || raw.length === 0) { return ''; }
    var text = raw.replace(/\r\n/g, '\n').replace(/\r/g, '\n');
    text = text.replace(ZERO_WIDTH, '');
    if (settings.skipAnnotations) {
      text = text.replace(ANNOTATION, '');
      text = text.replace(EPUB_NOTE, '');
    }
    if (settings.skipCodeBlocks) {
      text = text.replace(CODE_FENCE, '');
      text = text.replace(INDENT_CODE, '');
    }
    text = text.replace(FULLWIDTH, function (s) {
      return String.fromCharCode(s.charCodeAt(0) - 0xfee0);
    });
    text = text.replace(/　/g, ' ');
    text = text.replace(BOLD_MARK, '$1');
    text = text.replace(ITALIC_MARK, '$1');
    text = text.replace(UNDERLINE_MARK, '$1');
    text = text.replace(STRIKE_MARK, '$1');
    text = text.replace(LINK_MARK, '$1');
    text = text.replace(/&nbsp;/g, ' ');
    text = text.replace(/&amp;/g, '&');
    text = text.replace(/&lt;/g, '<');
    text = text.replace(/&gt;/g, '>');
    text = text.replace(/&quot;/g, '"');
    text = text.replace(/&apos;/g, "'");
    text = normalizeQuotes(text);
    if (settings.skipBrackets) { text = text.replace(CN_BRACKET, ''); }
    text = text.replace(KEEP_SPACE, '$1\u0000');
    text = text.replace(CJK_SPACE, '$1');
    text = text.replace(/\u0000/g, ' ');
    text = text.replace(MULTI_SPACE, ' ');
    text = text.replace(TRAILING_SPACE, '');
    text = text.replace(/\n{3,}/g, '\n\n');
    return text.trim();
  }

  function isWrappedByQuote(text) {
    var t = text.trim();
    if (t.length < 2) { return false; }
    var head = t.charAt(0);
    var tail = t.charAt(t.length - 1);
    return (head === '“' && tail === '”') || (head === '‘' && tail === '’');
  }

  function isNoiseLine(text) {
    var t = text.trim();
    if (t.length === 0) { return true; }
    if (t.length > 120) { return false; }
    if (/[.．·]{5,}/.test(t) || /_{5,}/.test(t) || /-{5,}/.test(t)) { return true; }
    if (/^\d{1,4}$/.test(t)) { return true; }
    return false;
  }

  // ============================================================ NumberReader
  var CN_DIGITS = ['零', '一', '二', '三', '四', '五', '六', '七', '八', '九'];
  var CN_UNITS = ['', '十', '百', '千'];
  var CN_BIG = ['', '万', '亿', '兆'];
  var UNIT_MAP = [
    ['kg', '千克'], ['mg', '毫克'], ['km', '千米'], ['cm', '厘米'], ['mm', '毫米'],
    ['ml', '毫升'], ['hz', '赫兹'], ['mb', '兆字节'], ['gb', '吉字节'], ['tb', '太字节'],
    ['kb', '千字节'], ['px', '像素'], ['ms', '毫秒']
  ];

  function isDigit(ch) { return ch >= '0' && ch <= '9'; }

  function spellDigits(digits) {
    var out = '';
    for (var i = 0; i < digits.length; i++) {
      out += CN_DIGITS[parseInt(digits.charAt(i), 10)];
    }
    return out;
  }

  function sectionToChinese(sec, hasLeadingZero) {
    var out = '';
    var zeroPending = false;
    for (var i = 0; i < sec.length; i++) {
      var d = sec[i];
      var pos = sec.length - 1 - i;
      if (d === 0) { zeroPending = true; continue; }
      if (zeroPending && out.length > 0) { out += '零'; }
      zeroPending = false;
      var piece = CN_DIGITS[d] + CN_UNITS[pos];
      if (out.length === 0 && pos === 1 && d === 1 && !hasLeadingZero) { piece = '十'; }
      out += piece;
    }
    return out;
  }

  function intToChinese(numText) {
    var trimmed = numText.replace(/^0+/, '');
    if (trimmed.length === 0) { return '零'; }
    // 防御：只处理纯数字，混入非数字字符时原样返回，避免出现 NaN / undefined
    for (var g = 0; g < trimmed.length; g++) {
      if (!isDigit(trimmed.charAt(g))) { return numText; }
    }
    if (trimmed.length > 16) { return numText; }
    var digits = [];
    for (var i = 0; i < trimmed.length; i++) { digits.push(parseInt(trimmed.charAt(i), 10)); }
    var sections = [];
    for (var end = digits.length; end > 0; end -= 4) {
      sections.push(digits.slice(Math.max(0, end - 4), end));
    }
    var out = '';
    var pendingZero = false;
    for (var si = sections.length - 1; si >= 0; si--) {
      var sec = sections[si];
      var leadingZero = sec.length > 1 && sec[0] === 0;
      var text = sectionToChinese(sec, leadingZero);
      if (text.length === 0) { pendingZero = true; continue; }
      if (out.length > 0 && (pendingZero || (leadingZero && out.slice(-1) !== '零'))) { out += '零'; }
      pendingZero = false;
      out += text + CN_BIG[si];
    }
    return out.length === 0 ? '零' : out;
  }

  function fracToChinese(frac) {
    var out = '点';
    for (var i = 0; i < frac.length; i++) {
      out += CN_DIGITS[parseInt(frac.charAt(i), 10)];
    }
    return out;
  }

  /* 两位数读法：05 → 零五，30 → 三十 */
  function readTwoDigits(value) {
    var s = value;
    if (s.length === 1) { s = '0' + s; }
    if (s.length < 2) { return s; }
    if (s.charAt(0) === '0') { return '零' + CN_DIGITS[parseInt(s.charAt(1), 10)]; }
    return intToChinese(s);
  }

  function readTime(hh, mm, ss) {
    var out = intToChinese(hh) + '点';
    if (ss.length > 0) {
      if (mm !== '00') { out += readTwoDigits(mm) + '分'; }
      return out + readTwoDigits(ss) + '秒';
    }
    if (mm === '00') { return out + '整'; }
    return out + readTwoDigits(mm) + '分';
  }

  function readNumeric(digits, frac) {
    var out = intToChinese(digits);
    if (frac.length > 0) { out += fracToChinese(frac); }
    return out;
  }

  function replaceDates(text) {
    var re = /(\d{4})\s*[-/.年]\s*(\d{1,2})\s*[-/.月]\s*(\d{1,2})\s*日?/g;
    var out = '';
    var last = 0;
    var m;
    while ((m = re.exec(text)) !== null) {
      out += text.substring(last, m.index);
      out += spellDigits(m[1]) + '年' + intToChinese(m[2]) + '月' + intToChinese(m[3]) + '日';
      last = m.index + m[0].length;
    }
    return out + text.substring(last);
  }

  function readNumberAt(src, start) {
    var i = start;
    var n = src.length;
    var digits = '';
    while (i < n && isDigit(src.charAt(i))) { digits += src.charAt(i); i++; }
    while (i < n && src.charAt(i) === ',' && i + 1 < n && isDigit(src.charAt(i + 1))) {
      i++;
      while (i < n && isDigit(src.charAt(i))) { digits += src.charAt(i); i++; }
    }
    var frac = '';
    if (i < n && src.charAt(i) === '.' && i + 1 < n && isDigit(src.charAt(i + 1))) {
      i++;
      while (i < n && isDigit(src.charAt(i))) { frac += src.charAt(i); i++; }
    }
    return { digits: digits, frac: frac, end: i };
  }

  function replaceUnits(text) {
    var out = text;
    for (var i = 0; i < UNIT_MAP.length; i++) {
      var re = new RegExp('([0-9])' + UNIT_MAP[i][0] + '(?![A-Za-z])', 'g');
      out = out.replace(re, '$1' + UNIT_MAP[i][1]);
    }
    out = out.replace(/℃/g, '摄氏度');
    out = out.replace(/°C/g, '摄氏度');
    return out;
  }

  function expandNumbers(text) {
    if (!text || text.length === 0) { return text; }
    var src = replaceDates(text);
    var out = '';
    var i = 0;
    var n = src.length;

    while (i < n) {
      var ch = src.charAt(i);

      if ((ch === '¥' || ch === '￥') && i + 1 < n && isDigit(src.charAt(i + 1))) {
        var tok0 = readNumberAt(src, i + 1);
        out += readNumeric(tok0.digits, tok0.frac) + '元';
        i = tok0.end;
        continue;
      }
      if ((ch === '$' || ch === '€' || ch === '£') && i + 1 < n && isDigit(src.charAt(i + 1))) {
        var tok1 = readNumberAt(src, i + 1);
        out += readNumeric(tok1.digits, tok1.frac) + (ch === '$' ? '美元' : (ch === '€' ? '欧元' : '英镑'));
        i = tok1.end;
        continue;
      }
      if (!isDigit(ch)) { out += ch; i++; continue; }

      // 时间（小时可能 1 位或 2 位）：先扫数字串，再看后面是不是冒号
      if (i === 0 || !isDigit(src.charAt(i - 1))) {
        var hEnd = i;
        while (hEnd < n && isDigit(src.charAt(hEnd))) { hEnd++; }
        if (hEnd < n && src.charAt(hEnd) === ':' && hEnd + 1 < n && isDigit(src.charAt(hEnd + 1))) {
          var hh = src.substring(i, hEnd);
          var j = hEnd + 1;
          while (j < n && isDigit(src.charAt(j))) { j++; }
          var mm = src.substring(hEnd + 1, j);
          var ss = '';
          var end = j;
          if (j < n && src.charAt(j) === ':' && j + 1 < n && isDigit(src.charAt(j + 1))) {
            var k = j + 1;
            while (k < n && isDigit(src.charAt(k))) { k++; }
            ss = src.substring(j + 1, k);
            end = k;
          }
          out += readTime(hh, mm, ss);
          i = end;
          continue;
        }
      }

      var token = readNumberAt(src, i);
      var digits = token.digits;
      var frac = token.frac;

      if (token.end < n && (src.charAt(token.end) === '%' || src.charAt(token.end) === '％')) {
        out += '百分之' + readNumeric(digits, frac);
        i = token.end + 1;
        continue;
      }
      if (digits.length === 4 && token.end < n && src.charAt(token.end) === '年') {
        out += spellDigits(digits);
        i = token.end;
        continue;
      }
      if (digits.length >= 8) {
        out += spellDigits(digits);
        i = token.end;
        continue;
      }
      // 分钟 / 秒：两位数且带前导零时保留零，否则 "3点05分" 会读成"三点五分"
      var nextCh = token.end < n ? src.charAt(token.end) : '';
      if ((nextCh === '分' || nextCh === '秒') && digits.length === 2 && digits.charAt(0) === '0') {
        out += readTwoDigits(digits);
        i = token.end;
        continue;
      }

      out += readNumeric(digits, frac);
      i = token.end;

      if (i < n) {
        var sep = src.charAt(i);
        if ((sep === '-' || sep === '~' || sep === '～') && i + 1 < n && isDigit(src.charAt(i + 1))) {
          var token2 = readNumberAt(src, i + 1);
          out += '到' + readNumeric(token2.digits, token2.frac);
          i = token2.end;
        }
      }
    }
    return replaceUnits(out);
  }

  // ============================================================ Polyphone
  var RAW_DICT = [
  '行|xíng|háng|银,同,一,车,商,本,分,支|业',
  '行|xíng|zhǎng||长',
  '重|zhòng|chóng|复,新,叠,逢,影,修,印,听,读,启,来|庆,复,新,叠,逢,影,修,印,听,读,启,来',
  '长|cháng|zhǎng|校,班,部,家,生,队,组,村,市,省,县,会,董,书|大,成',
  '了|le|liǎo|明,解,结,不,一|解,结',
  '的|de|dí||确',
  '还|hái|huán|归,偿,退,返|钱,本,给,去,书,债,回',
  '得|de|dé|获,到,觉,显,懂,免,值,记,舍,特|力,罪,意',
  '得|de|děi|就,总|亏',
  '地|de|dì|土,大,陆,产,本,当,此,每,随,阵,基,领|上,下,面,方,点,位,区,球,图,理,铁',
  '差|chā|chà|相,误,偏,一,不,多,太,劲,异|不,多,太,劲,一',
  '差|chā|chāi|出,任,遣|',
  '传|chuán|zhuàn|自,列|记,略',
  '朝|cháo|zhāo|唐,王,宋,明,元,清|代,阳',
  '兴|xīng|xìng|高,扫,助,即,不,幸,尽|趣,致,高,头,味',
  '曲|qū|qǔ|歌,乐,小,旋,赞,组,交,戏,唱,谱|子,调,谱',
  '血|xuè|xiě|流,鲜,出|大|液,汗,块',
  '觉|jué|jiào|睡,午,一,卧,困|',
  '冠|guān|guàn|夺,连,三|军,名',
  '率|lǜ|shuài|领,坦,直,轻|真,先',
  '参|cān|shēn|人,海,党,丹|',
  '参|cān|cēn||差',
  '藏|cáng|zàng|西,宝|族',
  '弹|dàn|tán||琴,劾,压,奏,唱,跳,力,性',
  '调|diào|tiáo||皮,戏,侃,匀,教',
  '累|lèi|lěi||计',
  '累|lèi|léi|疲,劳|',
  '薄|bó|báo||饼,纸,片,被,酒',
  '薄|bó|bò||荷',
  '处|chǔ|chù|罚,惩|好,坏,到,各,住,事,部',
  '畜|chù|xù|生|牧',
  '塞|sāi|sè|闭,堵,瓶|车,子,闭',
  '塞|sāi|sài|边,要|外,上',
  '散|sàn|sǎn|分,松,懒,零,披|文,开,漫,落',
  '折|zhé|shé||了,本,价',
  '折|zhé|zhē||腾',
  '中|zhōng|zhòng|看,打,被,一|奖,弹,毒,暑,意,枪,招,签',
  '露|lù|lòu|出,显|面,馅,脸,马',
  '落|luò|là||下',
  '落|luò|lào||枕',
  '模|mó|mú|规,大|样,具,型,仿,拟,式',
  '宁|níng|nìng|可,愿|死,缺',
  '强|qiáng|qiǎng|勉|迫,逼,求,人',
  '强|qiáng|jiàng|倔|嘴',
  '屏|píng|bǐng||息,气',
  '干|gān|gàn|能,树,才,骨,主,事,大|部,活,流,劲,线',
  '空|kōng|kòng|有,抽|白,地,隙,闲,儿',
  '便|biàn|pián||宜',
  '划|huá|huà|计,规,策|分,线,代,画,船,时',
  '好|hǎo|hào|嗜,爱|学,客,胜,强,奇,战',
  '假|jiǎ|jià|放,请,事,病|期,暑,寒,条',
  '教|jiāo|jiào||育,室,学,材,训,请,师,务',
  '相|xiāng|xiàng|长,印,宰|片,册,机,貌',
  '应|yīng|yìng|供,回,适|该,当,答,用,聘,届',
  '乐|lè|yuè|音,民,交,作|器,曲,团,谱',
  '校|xiào|jiào||对,正,验,准,场,阅',
  '系|xì|jì||鞋,扣',
  '扎|zhā|zā|包|针,绷',
  '扎|zhā|zhá||进,手,挣',
  '为|wéi|wèi|以,认|了,因,何,成,作',
  '似|sì|shì||的',
  '种|zhǒng|zhòng||地,田',
  '当|dāng|dàng|上,恰,适,妥,作,成|铺,票',
  '倒|dǎo|dào|是,偏|退,立,过,春',
  '恶|è|ě||心',
  '恶|è|wù||厌,可,万',
  '发|fā|fà|理,白,头|型,丝,辫',
  '分|fēn|fèn|成,身,过,本,养,缘|子',
  '缝|féng|fèng||隙,裂,门',
  '更|gēng|gèng||加,改,换,正',
  '供|gōng|gòng||品,桌',
  '喝|hē|hè||彩,令,问',
  '和|hé|hè||面',
  '和|hé|huò||药,弄',
  '荷|hé|hè||枪',
  '华|huá|huà||山,佗',
  '渐|jiàn|jiān||进,变',
  '角|jiǎo|jué|主,配,唱|色,逐',
  '结|jié|jiē||巴,实,子',
  '尽|jǐn|jìn|无,不,早|管,快,量,早,情,可,是',
  '咖|kā|gā||喱',
  '卡|kǎ|qiǎ|关|住,壳,子',
  '壳|ké|qiào||子,地,甲,贝',
  '拉|lā|lá||稀,肚',
  '勒|lè|lēi||紧,住,令',
  '淋|lín|lìn||雨,湿',
  '溜|liū|liù||冰,走,烟',
  '蒙|méng|mēng||骗,混',
  '蒙|méng|měng||古,族',
  '难|nán|nàn|灾,遇,患|住,民',
  '呢|ne|ní||子,绒',
  '拧|níng|nǐng||螺,开,紧',
  '迫|pò|pǎi||炮',
  '铺|pū|pù|床,店|子,位',
  '奇|qí|jī||数',
  '翘|qiáo|qiào||辫',
  '切|qiē|qiè|一,亲,确,殷,贴,关,真|',
  '亲|qīn|qìng||家',
  '圈|quān|juàn|猪,羊,书,戏|子',
  '扫|sǎo|sào||帚',
  '色|sè|shǎi|掉,褪,染,串|',
  '舍|shě|shè||宿,下',
  '盛|shèng|chéng||饭,汤,东',
  '宿|sù|xiǔ|一|夜',
  '宿|sù|xiù||星,八',
  '挑|tiāo|tiǎo||战,衅,逗,明',
  '帖|tiē|tiě|请,字,画|',
  '帖|tiē|tiè||服,妥',
  '吐|tǔ|tù||出,血',
  '拓|tà|tuò||片,本,印',
  '尉|wèi|yù||迟',
  '纤|xiān|xiàn||维',
  '鲜|xiān|xiǎn||为',
  '要|yào|yāo||挟',
  '占|zhàn|zhān||卜',
  '涨|zhǎng|zhàng||红,脑',
  '着|zhe|zháo||急,火,凉',
  '着|zhe|zhuó||重,装,落,手',
  '着|zhe|zhāo||数',
  '正|zhèng|zhēng||月',
  '只|zhǐ|zhī|一,两,几|',
  '转|zhuǎn|zhuàn||圈,子,自,公',
  '待|dài|dāi||会,着',
  '载|zài|zǎi|下,装,记|重,客,誉,体',
  '挣|zhēng|zhèng||脱,钱',
  '削|xiāo|xuē||弱,减,去,剥',
  '咽|yàn|yān||气',
  '咽|yàn|yè|呜|',
  '钻|zuān|zuàn||石',
  '澄|chéng|dèng||清',
  '称|chēng|chèn|匀,对|称,职',
  '乘|chéng|shèng||之',
  '匙|chí|shi||钥',
  '创|chuàng|chuāng||伤,口,面',
  '答|dá|dā||应',
  '提|tí|dī||防',
  '给|gěi|jǐ||予',
  '哈|hā|hǎ||欠',
  '汗|hàn|hán||马,血,可',
  '号|hào|háo||叫,啕',
  '横|héng|hèng|蛮|行',
  '几|jǐ|jī|茶,明|案,净',
  '济|jǐ|jì|经,救,同|济,世,宁',
  '劲|jìn|jìng|强,刚,带|头,旅,敌',
  '肋|lèi|lē||骨',
  '泡|pào|pāo||饭',
  '缩|suō|sù||砂,绒',
  '曾|céng|zēng||祖,父',
  '臭|chòu|xiù||味',
  '担|dān|dàn|扁|子',
  '度|dù|duó|揣,忖|',
  '背|bèi|bēi||包,负',
  '扁|biǎn|piān||担,豆',
  '与|yǔ|yù||共,参'
  ];

  var DICT = {};
  (function buildDict() {
    for (var i = 0; i < RAW_DICT.length; i++) {
      var cols = RAW_DICT[i].split('|');
      if (cols.length < 3) { continue; }
      var ch = cols[0];
      if (ch.length !== 1) { continue; }
      if (!DICT[ch]) { DICT[ch] = { defaultPinyin: cols[1], triggers: [] }; }
      DICT[ch].triggers.push({
        pinyin: cols[2],
        before: (cols[3] || '').split(',').filter(function (s) { return s.length > 0; }),
        after: (cols[4] || '').split(',').filter(function (s) { return s.length > 0; })
      });
    }
  })();

  var WINDOW = 6;

  function endsWithAny(text, list) {
    for (var i = 0; i < list.length; i++) {
      var kw = list[i];
      if (kw.length <= text.length && text.slice(text.length - kw.length) === kw) { return true; }
    }
    return false;
  }

  function startsWithAny(text, list) {
    for (var i = 0; i < list.length; i++) {
      var kw = list[i];
      if (kw.length <= text.length && text.slice(0, kw.length) === kw) { return true; }
    }
    return false;
  }

  function resolvePinyin(text, index) {
    var entry = DICT[text.charAt(index)];
    if (!entry) { return ''; }
    var before = text.slice(Math.max(0, index - WINDOW), index);
    var after = text.slice(index + 1, Math.min(text.length, index + 1 + WINDOW));
    var onlyBefore = '';
    var onlyAfter = '';
    for (var i = 0; i < entry.triggers.length; i++) {
      var t = entry.triggers[i];
      var hitBefore = t.before.length > 0 && endsWithAny(before, t.before);
      var hitAfter = t.after.length > 0 && startsWithAny(after, t.after);
      if (hitBefore && hitAfter) { return t.pinyin; }
      if (hitBefore && onlyBefore === '') { onlyBefore = t.pinyin; }
      if (hitAfter && onlyAfter === '') { onlyAfter = t.pinyin; }
    }
    if (onlyBefore) { return onlyBefore; }
    if (onlyAfter) { return onlyAfter; }
    return entry.defaultPinyin;
  }

  function annotatePolyphones(text) {
    if (!text || text.length === 0) { return text; }
    var out = '';
    var changed = false;
    for (var i = 0; i < text.length; i++) {
      var entry = DICT[text.charAt(i)];
      if (entry) {
        var pinyin = resolvePinyin(text, i);
        // 只在与默认读音不同时才标注，避免整段塞满 [=de] 之类噪声
        if (pinyin && pinyin !== entry.defaultPinyin) {
          out += '[=' + pinyin + ']';
          changed = true;
        }
      }
      out += text.charAt(i);
    }
    return changed ? out : text;
  }

  // ============================================================ Segmenter
  var TERMINALS = '。！？!?…‥';
  var CLOSERS = '”’」』"\')）】';
  var TITLE_PATTERN = /^(第[一二三四五六七八九十百千零〇\d]{1,12}[章节回卷部篇集话幕折]|序[章言曲]?|楔子|前言|引子|后记|尾声|附录|番外|自序|跋)/;
  var LIST_PATTERN = /^(\s*)((\d{1,2}[.、)])|([一二三四五六七八九十]+[、.)])|([-•*·]\s))/;

  function splitSentences(paragraph) {
    var out = [];
    var buf = '';
    for (var i = 0; i < paragraph.length; i++) {
      var ch = paragraph.charAt(i);
      buf += ch;
      if (TERMINALS.indexOf(ch) >= 0) {
        while (i + 1 < paragraph.length && TERMINALS.indexOf(paragraph.charAt(i + 1)) >= 0) {
          i++; buf += paragraph.charAt(i);
        }
        while (i + 1 < paragraph.length && CLOSERS.indexOf(paragraph.charAt(i + 1)) >= 0) {
          i++; buf += paragraph.charAt(i);
        }
        out.push(buf);
        buf = '';
      }
    }
    var rest = buf.trim();
    if (rest.length > 0) { out.push(rest); }
    return out;
  }

  function mergeShortSentences(sentences, minLen) {
    var out = [];
    for (var i = 0; i < sentences.length; i++) {
      var cur = sentences[i].trim();
      if (cur.length === 0) { continue; }
      if (cur.length < minLen && i + 1 < sentences.length) {
        sentences[i + 1] = cur + sentences[i + 1].trim();
        continue;
      }
      out.push(cur);
    }
    return out;
  }

  function splitLongSentence(sentence, maxLen) {
    if (sentence.length <= maxLen) { return [sentence]; }
    var pieces = [];
    var buf = '';
    for (var i = 0; i < sentence.length; i++) {
      var ch = sentence.charAt(i);
      buf += ch;
      var isBreak = (ch === '，' || ch === ',' || ch === '；' || ch === ';');
      if (isBreak && buf.length >= maxLen * 0.5) { pieces.push(buf); buf = ''; }
    }
    var tail = buf.trim();
    if (tail.length > 0) { pieces.push(tail); }
    return pieces;
  }

  function pauseFor(text, settings) {
    var last = text.length > 0 ? text.charAt(text.length - 1) : '';
    if (last === '？' || last === '?' || last === '!' || last === '！') {
      return Math.round(settings.sentencePauseMs * 1.8);
    }
    if (last === '；' || last === ';') { return Math.round(settings.sentencePauseMs * 1.3); }
    if (last === '，' || last === ',' || last === '、') { return settings.commaPauseMs; }
    if (last === '…' || last === '‥') { return Math.round(settings.sentencePauseMs * 1.6); }
    return settings.sentencePauseMs;
  }

  function segmentText(text, settings) {
    var result = [];
    if (!text || text.length === 0) { return result; }
    var paragraphs = text.split('\n');
    var maxLen = 90;

    for (var p = 0; p < paragraphs.length; p++) {
      var raw = paragraphs[p].trim();
      if (raw.length === 0) { continue; }
      if (isNoiseLine(raw)) { continue; }

      var paragraphKind = 'body';
      if (raw.length <= 40 && TITLE_PATTERN.test(raw)) { paragraphKind = 'title'; }
      else if (raw.length <= 60 && LIST_PATTERN.test(raw)) { paragraphKind = 'list'; }

      var sentences = mergeShortSentences(splitSentences(raw), 4);

      for (var s = 0; s < sentences.length; s++) {
        var isLastOfParagraph = (s === sentences.length - 1);
        var sentence = sentences[s];
        if (sentence.length === 0) { continue; }
        var kind = paragraphKind;
        if (kind === 'body' && isWrappedByQuote(sentence)) { kind = 'dialogue'; }
        var pieces = splitLongSentence(sentence, maxLen);
        for (var pi = 0; pi < pieces.length; pi++) {
          var piece = pieces[pi].trim();
          if (piece.length === 0) { continue; }
          var isFinalPiece = (pi === pieces.length - 1) && isLastOfParagraph;
          var pause = pauseFor(piece, settings);
          if (isFinalPiece) { pause = settings.paragraphPauseMs; }
          else if (pi < pieces.length - 1) { pause = settings.commaPauseMs; }
          if (kind === 'title') { pause = Math.max(pause, 700); }
          result.push({ text: piece, kind: kind, pauseAfterMs: pause, isTitle: kind === 'title' });
        }
      }
    }
    return result;
  }

  // ============================================================ SsmlBuilder
  var ELLIPSIS = /(?:…|‥)+/g;
  var DASH = /—+/g;

  function clamp(v, min, max) { return v < min ? min : (v > max ? max : v); }

  function sanitize(text) {
    var out = text.replace(/</g, ' ').replace(/>/g, ' ').replace(/&/g, '和');
    out = out.replace(/[ \t]{2,}/g, ' ');
    return out.trim();
  }

  function buildSsml(utterance, profile) {
    var text = sanitize(utterance.text);
    if (profile.useBreaks) {
      text = text.replace(ELLIPSIS, '<break time="420ms"/>');
      text = text.replace(DASH, '<break time="260ms"/>');
    }
    if (utterance.kind === 'title' && profile.useBreaks) {
      text = '<prosody rate="' + profile.titleRate.toFixed(2) + '">' + text + '</prosody>';
    }
    return text;
  }

  function adjustFor(utterance, profile) {
    var speed = profile.speed;
    var pitch = profile.pitch;
    if (utterance.kind === 'title') {
      speed = profile.speed * profile.titleRate;
      pitch = profile.pitch * 0.98;
    } else if (utterance.kind === 'dialogue') {
      pitch = profile.pitch * (1 + profile.dialoguePitch);
    }
    return {
      speed: clamp(speed, 0.5, 2.0),
      volume: clamp(profile.volume, 0.0, 1.0),
      pitch: clamp(pitch, 0.5, 2.0)
    };
  }

  // ============================================================ Pipeline
  function defaultSettings() {
    return {
      skipBrackets: false,
      skipCodeBlocks: false,
      skipAnnotations: true,
      expandNumbers: true,
      correctPolyphone: true,
      paragraphPauseMs: 520,
      sentencePauseMs: 220,
      commaPauseMs: 110
    };
  }

  function defaultProfile() {
    return {
      speed: 1.0,
      volume: 1.0,
      pitch: 1.0,
      useBreaks: true,
      titleRate: 0.94,
      dialoguePitch: 0.03
    };
  }

  function prepareText(raw, settings) {
    var text = normalizeText(raw, settings);
    if (settings.expandNumbers) { text = expandNumbers(text); }
    if (settings.correctPolyphone) { text = annotatePolyphones(text); }
    return text;
  }

  function prepare(raw, settings) {
    return segmentText(prepareText(raw, settings), settings);
  }

  global.OT = {
    normalizeText: normalizeText,
    expandNumbers: expandNumbers,
    annotatePolyphones: annotatePolyphones,
    segmentText: segmentText,
    buildSsml: buildSsml,
    adjustFor: adjustFor,
    prepareText: prepareText,
    prepare: prepare,
    intToChinese: intToChinese,
    spellDigits: spellDigits,
    defaultSettings: defaultSettings,
    defaultProfile: defaultProfile,
    dictSize: function () { return Object.keys(DICT).length; }
  };
})(window);
