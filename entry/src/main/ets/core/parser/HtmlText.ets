/**
 * HTML / XHTML → 纯文本。
 * EPUB 正文是 XHTML，DOCX/FB2/MOBI 也有大量 HTML 片段，统一在这里处理。
 */
import { XmlLite } from '../xml/XmlLite';

export class HtmlText {
  /** 块级边界的占位符：先标记，最后才还原成换行 */
  private static readonly BLOCK_MARK: string = '\u0001';

  /**
   * 把 HTML 转成适合朗读的纯文本：块级元素转换为换行，剥掉所有标签。
   */
  static toPlainText(html: string): string {
    let t: string = html;
    t = t.replace(/<script[\s\S]*?<\/script>/gi, '');
    t = t.replace(/<style[\s\S]*?<\/style>/gi, '');
    t = t.replace(/<head[\s\S]*?<\/head>/gi, '');
    t = t.replace(/<!--[\s\S]*?-->/g, '');
    t = t.replace(/<br\s*\/?>/gi, HtmlText.BLOCK_MARK);
    t = t.replace(/<\/(p|div|li|h[1-6]|blockquote|tr|section|article|td|dd|dt|figcaption|hr)>/gi, HtmlText.BLOCK_MARK);
    t = t.replace(/<(p|div|li|h[1-6]|blockquote|tr|section|article|td|dd|dt|figcaption|pre)[^>]*>/gi, HtmlText.BLOCK_MARK);
    t = t.replace(/<hr\s*\/?>/gi, HtmlText.BLOCK_MARK);
    t = t.replace(/<[^>]+>/g, '');
    t = XmlLite.decodeEntities(t);
    // 源文件里的排版折行不是段落边界：先换成空格。
    // 中文之间的空格随后由 Normalizer 的 CJK 规则去掉，英文单词则保持分隔。
    // 若保留这些换行，句中会插入 520ms 的生硬停顿，听起来像在读报表。
    t = t.replace(/\r\n/g, ' ').replace(/\n/g, ' ').replace(/\r/g, ' ');
    t = t.split(HtmlText.BLOCK_MARK).join('\n');
    t = t.replace(/[ \t]+\n/g, '\n');
    t = t.replace(/[ \t]{2,}/g, ' ');
    t = t.replace(/\n{3,}/g, '\n\n');
    return t.trim();
  }

  /**
   * 提取正文里的第一个标题（h1~h3），用于没有目录的电子书兜底命名章节。
   */
  static firstHeading(html: string): string {
    const re: RegExp = new RegExp('<h[1-3][^>]*>([\\s\\S]{0,200}?)</h[1-3]>', 'i');
    const m: RegExpExecArray | null = re.exec(html);
    if (m !== null) {
      const text: string = HtmlText.toPlainText(m[1]);
      if (text.length > 0 && text.length <= 80) {
        return text;
      }
    }
    const titleRe: RegExp = new RegExp('<title[^>]*>([\\s\\S]{0,200}?)</title>', 'i');
    const t: RegExpExecArray | null = titleRe.exec(html);
    if (t !== null) {
      const text: string = HtmlText.toPlainText(t[1]);
      if (text.length > 0 && text.length <= 80) {
        return text;
      }
    }
    return '';
  }

  /**
   * 提取图片的 alt 文本（部分 TXT/EPUB 把正文存在 alt 里，属于极端兼容处理）。
   */
  static imageAlts(html: string): string {
    const out: string[] = [];
    const re: RegExp = new RegExp('<img[^>]*alt="([^"]{0,200})"[^>]*>', 'gi');
    let m: RegExpExecArray | null = re.exec(html);
    while (m !== null) {
      const alt: string = XmlLite.decodeEntities(m[1]).trim();
      if (alt.length > 0) {
        out.push(alt);
      }
      m = re.exec(html);
    }
    return out.join('\n');
  }
}
