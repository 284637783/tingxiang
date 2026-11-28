/**
 * 中文数字读法引擎。
 *
 * 机械 TTS 最容易露馅的地方就是数字："第3章"读成"第三章"还算能忍，
 * "2024年"读成"两千零二十四"就完全不像人话。这里把数字按语境翻成口语读法：
 *   2024年     → 二零二四年
 *   第3章      → 第三章
 *   12.5%      → 百分之十二点五
 *   10:30      → 十点三十分
 *   2300000    → 二百三十万
 */

/** 阿拉伯数字 → 中文数字 */
const CN_DIGITS: string[] = ['零', '一', '二', '三', '四', '五', '六', '七', '八', '九'];
const CN_UNITS: string[] = ['', '十', '百', '千'];
const CN_BIG: string[] = ['', '万', '亿', '兆'];

/** 常见单位缩写 → 中文读法（按长度倒序匹配，避免 kg / k 冲突） */
const UNIT_MAP: string[][] = [
  ['kg', '千克'],
  ['mg', '毫克'],
  ['km', '千米'],
  ['cm', '厘米'],
  ['mm', '毫米'],
  ['ml', '毫升'],
  ['hz', '赫兹'],
  ['mb', '兆字节'],
  ['gb', '吉字节'],
  ['tb', '太字节'],
  ['kb', '千字节'],
  ['px', '像素'],
  ['ms', '毫秒']
];

/** 解析出来的一个数字 */
export class NumToken {
  digits: string = '';
  frac: string = '';
  end: number = 0;
}

function isDigit(ch: string): boolean {
  return ch >= '0' && ch <= '9';
}

/** 逐位读：2024 → 二零二四 */
export function spellDigits(digits: string): string {
  let out: string = '';
  for (let i = 0; i < digits.length; i++) {
    out += CN_DIGITS[parseInt(digits.charAt(i), 10)];
  }
  return out;
}

/** 处理 4 位以内的一节（含前导零时的读法差异） */
function sectionToChinese(sec: number[], hasLeadingZero: boolean): string {
  let out: string = '';
  let zeroPending: boolean = false;
  for (let i = 0; i < sec.length; i++) {
    const d: number = sec[i];
    const pos: number = sec.length - 1 - i;
    if (d === 0) {
      zeroPending = true;
      continue;
    }
    if (zeroPending && out.length > 0) {
      out += '零';
    }
    zeroPending = false;
    let piece: string = CN_DIGITS[d] + CN_UNITS[pos];
    // "12" 读作"十二"而不是"一十二"；若本节有前导零（前面补过零），则保留"一十"
    if (out.length === 0 && pos === 1 && d === 1 && !hasLeadingZero) {
      piece = '十';
    }
    out += piece;
  }
  return out;
}

/** 整数 → 中文（自动处理万/亿分节与零的补读） */
export function intToChinese(numText: string): string {
  const trimmed: string = numText.replace(/^0+/, '');
  if (trimmed.length === 0) {
    return '零';
  }
  // 防御：只处理纯数字，混入非数字字符时原样返回，避免出现 NaN / undefined
  for (let i = 0; i < trimmed.length; i++) {
    if (!isDigit(trimmed.charAt(i))) {
      return numText;
    }
  }
  if (trimmed.length > 16) {
    return numText;
  }
  const digits: number[] = [];
  for (let i = 0; i < trimmed.length; i++) {
    digits.push(parseInt(trimmed.charAt(i), 10));
  }
  const sections: number[][] = [];
  for (let end = digits.length; end > 0; end -= 4) {
    sections.push(digits.slice(Math.max(0, end - 4), end));
  }
  let out: string = '';
  let pendingZero: boolean = false;
  for (let si = sections.length - 1; si >= 0; si--) {
    const sec: number[] = sections[si];
    const leadingZero: boolean = sec.length > 1 && sec[0] === 0;
    const text: string = sectionToChinese(sec, leadingZero);
    if (text.length === 0) {
      pendingZero = true;
      continue;
    }
    if (out.length > 0 && (pendingZero || (leadingZero && !out.endsWith('零')))) {
      out += '零';
    }
    pendingZero = false;
    out += text + CN_BIG[si];
  }
  return out.length === 0 ? '零' : out;
}

/** 小数部分 → 逐位读 */
function fracToChinese(frac: string): string {
  let out: string = '点';
  for (let i = 0; i < frac.length; i++) {
    out += CN_DIGITS[parseInt(frac.charAt(i), 10)];
  }
  return out;
}

/** 两位数读法：05 → 零五，30 → 三十（分钟/秒必须保留前导零，否则 3:05 会读成"三点五分"） */
function readTwoDigits(value: string): string {
  let s: string = value;
  if (s.length === 1) {
    s = '0' + s;
  }
  if (s.length < 2) {
    return s;
  }
  if (s.charAt(0) === '0') {
    return '零' + CN_DIGITS[parseInt(s.charAt(1), 10)];
  }
  return intToChinese(s);
}

/** 时间读法 */
function readTime(hh: string, mm: string, ss: string): string {
  let out: string = intToChinese(hh) + '点';
  if (ss.length > 0) {
    if (mm !== '00') {
      out += readTwoDigits(mm) + '分';
    }
    out += readTwoDigits(ss) + '秒';
    return out;
  }
  if (mm === '00') {
    return out + '整';
  }
  return out + readTwoDigits(mm) + '分';
}

/** 数字（整数或小数）的统一读法 */
function readNumeric(digits: string, frac: string): string {
  let out: string = intToChinese(digits);
  if (frac.length > 0) {
    out += fracToChinese(frac);
  }
  return out;
}

/** 预扫描：日期 2024-03-05 / 2024年3月5日 / 2024.3.5 */
function replaceDates(text: string): string {
  const re: RegExp = new RegExp('(\\d{4})\\s*[-/.年]\\s*(\\d{1,2})\\s*[-/.月]\\s*(\\d{1,2})\\s*日?', 'g');
  let out: string = '';
  let last: number = 0;
  let m: RegExpExecArray | null = re.exec(text);
  while (m !== null) {
    out += text.substring(last, m.index);
    out += spellDigits(m[1]) + '年' + intToChinese(m[2]) + '月' + intToChinese(m[3]) + '日';
    last = m.index + m[0].length;
    m = re.exec(text);
  }
  out += text.substring(last);
  return out;
}

/** 从 start 处读取一个数字（整数 + 可选小数 + 可选千分位） */
function readNumberAt(src: string, start: number): NumToken {
  const token: NumToken = new NumToken();
  let i: number = start;
  const n: number = src.length;
  let digits: string = '';
  while (i < n && isDigit(src.charAt(i))) {
    digits += src.charAt(i);
    i++;
  }
  // 千分位
  while (i < n && src.charAt(i) === ',' && i + 1 < n && isDigit(src.charAt(i + 1))) {
    i++;
    while (i < n && isDigit(src.charAt(i))) {
      digits += src.charAt(i);
      i++;
    }
  }
  token.digits = digits;
  if (i < n && src.charAt(i) === '.' && i + 1 < n && isDigit(src.charAt(i + 1))) {
    i++;
    let frac: string = '';
    while (i < n && isDigit(src.charAt(i))) {
      frac += src.charAt(i);
      i++;
    }
    token.frac = frac;
  }
  token.end = i;
  return token;
}

/**
 * 主入口：把文本中的阿拉伯数字转成中文口语读法。
 */
export function expandNumbers(text: string): string {
  if (text.length === 0) {
    return text;
  }
  const src: string = replaceDates(text);
  let out: string = '';
  let i: number = 0;
  const n: number = src.length;

  while (i < n) {
    const ch: string = src.charAt(i);

    // 货币符号：¥100 → 一百元
    if ((ch === '¥' || ch === '￥') && i + 1 < n && isDigit(src.charAt(i + 1))) {
      const token: NumToken = readNumberAt(src, i + 1);
      out += readNumeric(token.digits, token.frac) + '元';
      i = token.end;
      continue;
    }
    if ((ch === '$' || ch === '€' || ch === '£') && i + 1 < n && isDigit(src.charAt(i + 1))) {
      const token: NumToken = readNumberAt(src, i + 1);
      const unit: string = ch === '$' ? '美元' : (ch === '€' ? '欧元' : '英镑');
      out += readNumeric(token.digits, token.frac) + unit;
      i = token.end;
      continue;
    }

    if (!isDigit(ch)) {
      out += ch;
      i++;
      continue;
    }

    // 时间 10:30 / 8:00:15（小时可能是 1 位或 2 位）
    // 先扫出数字串，再看后面是不是冒号 —— 这样两位小时（10:30）也能正确读成「十点三十分」；
    // 早先的判定是 src.charAt(i + 1) === ':'，只能匹配一位小时，且分支内的变长扫描成了死代码。
    if (i === 0 || !isDigit(src.charAt(i - 1))) {
      let hEnd: number = i;
      while (hEnd < n && isDigit(src.charAt(hEnd))) {
        hEnd++;
      }
      if (hEnd < n && src.charAt(hEnd) === ':' && hEnd + 1 < n && isDigit(src.charAt(hEnd + 1))) {
        const hh: string = src.substring(i, hEnd);
        let j: number = hEnd + 1;
        while (j < n && isDigit(src.charAt(j))) {
          j++;
        }
        const mm: string = src.substring(hEnd + 1, j);
        let ss: string = '';
        let end: number = j;
        if (j < n && src.charAt(j) === ':' && j + 1 < n && isDigit(src.charAt(j + 1))) {
          let k: number = j + 1;
          while (k < n && isDigit(src.charAt(k))) {
            k++;
          }
          ss = src.substring(j + 1, k);
          end = k;
        }
        out += readTime(hh, mm, ss);
        i = end;
        continue;
      }
    }

    const token: NumToken = readNumberAt(src, i);
    const digits: string = token.digits;
    const frac: string = token.frac;
    const end: number = token.end;

    // 百分号
    if (end < n && (src.charAt(end) === '%' || src.charAt(end) === '％')) {
      out += '百分之' + readNumeric(digits, frac);
      i = end + 1;
      continue;
    }

    // 年份：2024年 → 二零二四年
    if (digits.length === 4 && end < n && src.charAt(end) === '年') {
      out += spellDigits(digits);
      i = end;
      continue;
    }

    // 长数字串（手机号 / 订单号 / 身份证）逐位读
    if (digits.length >= 8) {
      out += spellDigits(digits);
      i = end;
      continue;
    }

    // 分钟 / 秒：两位数且带前导零时保留零，否则 "3点05分" 会读成"三点五分"
    const nextCh: string = end < n ? src.charAt(end) : '';
    if ((nextCh === '分' || nextCh === '秒') && digits.length === 2 && digits.charAt(0) === '0') {
      out += readTwoDigits(digits);
      i = end;
      continue;
    }

    out += readNumeric(digits, frac);
    i = end;

    // 区间 3-5 → 三到五
    if (i < n) {
      const sep: string = src.charAt(i);
      if ((sep === '-' || sep === '~' || sep === '～') && i + 1 < n && isDigit(src.charAt(i + 1))) {
        const token2: NumToken = readNumberAt(src, i + 1);
        out += '到' + readNumeric(token2.digits, token2.frac);
        i = token2.end;
      }
    }
  }

  return replaceUnits(out);
}

/** 单位缩写替换：12kg → 十二千克 */
function replaceUnits(text: string): string {
  let out: string = text;
  for (let i = 0; i < UNIT_MAP.length; i++) {
    const from: string = UNIT_MAP[i][0];
    const to: string = UNIT_MAP[i][1];
    const re: RegExp = new RegExp('([0-9])' + from + '(?![A-Za-z])', 'g');
    out = out.replace(re, '$1' + to);
  }
  out = out.replace(/℃/g, '摄氏度');
  out = out.replace(/°C/g, '摄氏度');
  return out;
}
