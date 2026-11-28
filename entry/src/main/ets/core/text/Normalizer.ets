/**
 * 文本归一化：把各种来源的电子书文本整理成"适合朗读"的形态。
 *
 * 处理要点：
 *  1. 清掉零宽字符、软连字符等不可见垃圾字符
 *  2. 全角转半角（数字/字母），保留中文标点
 *  3. 去掉 EPUB 换行造成的汉字之间空格
 *  4. 统一引号/破折号/省略号等符号
 *  5. 按需剔除括号补充说明、代码块、脚注
 */
import { TextSettings } from './Types';

const ZERO_WIDTH: RegExp = new RegExp('[\\u200B-\\u200D\\uFEFF\\u2060\\u00AD]', 'g');
const FULLWIDTH: RegExp = new RegExp('[\\uFF01-\\uFF5E]', 'g');
const CJK: string = '\\u4e00-\\u9fff\\u3400-\\u4dbf';
// 用前瞻而不是把右侧汉字一起吃掉，这样连续多个空格也能全部合并：
// "你 好 吗" → "你好吗"（老写法只能得到 "你好 吗"，会留下一个多余空格）
const CJK_SPACE: RegExp = new RegExp('([' + CJK + '])[ \\t]+(?=[' + CJK + '])', 'g');
// 「第二章 分岔口」这类标题里的空格是有意义的，不能被合并汉字的规则吃掉
const KEEP_SPACE: RegExp = new RegExp('([章节回卷部篇集话幕折])([ \\t]+)(?=[' + CJK + '])', 'g');
const MULTI_SPACE: RegExp = new RegExp('[ \\t]{2,}', 'g');
const TRAILING_SPACE: RegExp = new RegExp('[ \\t]+$', 'gm');
const BOLD_MARK: RegExp = new RegExp('\\*\\*([^*\\n]{1,200})\\*\\*', 'g');
const ITALIC_MARK: RegExp = new RegExp('(?<![*\\w])\\*([^*\\n]{1,200})\\*(?![*\\w])', 'g');
const UNDERLINE_MARK: RegExp = new RegExp('__([^_\\n]{1,200})__', 'g');
const STRIKE_MARK: RegExp = new RegExp('~~([^~\\n]{1,200})~~', 'g');
const LINK_MARK: RegExp = new RegExp('\\[([^\\]\\n]{1,200})\\]\\([^)\\n]{0,300}\\)', 'g');
const CODE_FENCE: RegExp = new RegExp('^[ \\t]*```[\\s\\S]*?^[ \\t]*```[ \\t]*$', 'gm');
const INDENT_CODE: RegExp = new RegExp('^(?: {4,}|\\t{2,})[^\\n]*\\n?', 'gm');
const ANNOTATION: RegExp = new RegExp('<aside[\\s\\S]*?</aside>', 'gi');
const EPUB_NOTE: RegExp = new RegExp('<(?:epub:)?(?:note|footnote|endnote)[\\s\\S]*?</(?:epub:)?(?:note|footnote|endnote)>', 'gi');
const CN_BRACKET: RegExp = new RegExp('[（(【\\[［]([^）)】\\]］]{0,200})[）)】\\]］]', 'g');

/** 归一化主入口 */
export function normalizeText(raw: string, settings: TextSettings): string {
  if (raw.length === 0) {
    return '';
  }
  let text: string = raw;
  text = text.replace(/\r\n/g, '\n').replace(/\r/g, '\n');
  text = text.replace(ZERO_WIDTH, '');
  if (settings.skipAnnotations) {
    text = text.replace(ANNOTATION, '');
    text = text.replace(EPUB_NOTE, '');
  }
  if (settings.skipCodeBlocks) {
    text = text.replace(CODE_FENCE, '');
    text = text.replace(INDENT_CODE, '');
  }
  text = text.replace(FULLWIDTH, (s: string): string => String.fromCharCode(s.charCodeAt(0) - 0xfee0));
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
  if (settings.skipBrackets) {
    text = text.replace(CN_BRACKET, '');
  }
  text = text.replace(KEEP_SPACE, '$1\u0000');
  text = text.replace(CJK_SPACE, '$1');
  text = text.replace(/\u0000/g, ' ');
  text = text.replace(MULTI_SPACE, ' ');
  text = text.replace(TRAILING_SPACE, '');
  text = text.replace(/\n{3,}/g, '\n\n');
  return text.trim();
}

/** 统一引号：直角引号/英文引号 → 中文引号；保留内容 */
export function normalizeQuotes(text: string): string {
  let out: string = text;
  out = out.replace(/「/g, '“').replace(/」/g, '”');
  out = out.replace(/『/g, '‘').replace(/』/g, '’');
  // 成对的英文双引号 → 中文双引号
  let quoteOpen: boolean = true;
  out = out.replace(/"/g, (): string => {
    const ch: string = quoteOpen ? '“' : '”';
    quoteOpen = !quoteOpen;
    return ch;
  });
  return out;
}

/** 去掉包裹在引号内的标记（用于判定对话句） */
export function isWrappedByQuote(text: string): boolean {
  const t: string = text.trim();
  if (t.length < 2) {
    return false;
  }
  const head: string = t.charAt(0);
  const tail: string = t.charAt(t.length - 1);
  return (head === '“' && tail === '”') || (head === '‘' && tail === '’');
}

/** 去掉首尾引号，保留正文 */
export function stripQuotes(text: string): string {
  let t: string = text.trim();
  if (t.length >= 2) {
    const head: string = t.charAt(0);
    const tail: string = t.charAt(t.length - 1);
    if ((head === '“' && tail === '”') || (head === '‘' && tail === '’')) {
      t = t.substring(1, t.length - 1);
    }
  }
  return t;
}

/** 去掉句末标点（用于计算停顿） */
export function stripTerminalPunctuation(text: string): string {
  return text.replace(/[。！？!?；;，,、…\s]+$/g, '');
}

/** 判断是否是"目录/索引"类噪声行 */
export function isNoiseLine(text: string): boolean {
  const t: string = text.trim();
  if (t.length === 0) {
    return true;
  }
  if (t.length > 120) {
    return false;
  }
  // 大量连续的点或横线（页眉页脚、目录引导点）
  if (/[.．·]{5,}/.test(t) || /_{5,}/.test(t) || /-{5,}/.test(t)) {
    return true;
  }
  // 纯数字页码
  if (/^\d{1,4}$/.test(t)) {
    return true;
  }
  return false;
}
