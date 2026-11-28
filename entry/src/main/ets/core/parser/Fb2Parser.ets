/**
 * FB2 解析器（俄文/中文常见的 FictionBook 2 格式）。
 * 结构：<FictionBook><description>…</description><body><section>…</section></body></FictionBook>
 */
import { decodeTextAuto } from '../util/Charset';
import { XmlLite, XmlNode } from '../xml/XmlLite';
import { ParsedBook, ParsedChapter } from './BookTypes';

export class Fb2Parser {
  static parse(data: Uint8Array, fileName: string): ParsedBook {
    const book: ParsedBook = new ParsedBook();
    book.fileName = fileName;
    book.format = 'fb2';

    const xml: string = decodeTextAuto(data);
    const root: XmlNode = XmlLite.parse(xml);
    const fiction: XmlNode | undefined = root.find('FictionBook');
    const top: XmlNode = fiction !== undefined ? fiction : root;

    // 元数据
    const description: XmlNode | undefined = top.find('description');
    if (description !== undefined) {
      const titleInfo: XmlNode | undefined = description.find('title-info');
      const source: XmlNode = titleInfo !== undefined ? titleInfo : description;
      const titleNode: XmlNode | undefined = source.find('book-title');
      if (titleNode !== undefined) {
        book.title = titleNode.textContent().trim();
      }
      const authorNode: XmlNode | undefined = source.find('author');
      if (authorNode !== undefined) {
        const first: XmlNode | undefined = authorNode.find('first-name');
        const last: XmlNode | undefined = authorNode.find('last-name');
        const parts: string[] = [];
        if (first !== undefined) {
          parts.push(first.textContent().trim());
        }
        if (last !== undefined) {
          parts.push(last.textContent().trim());
        }
        book.author = parts.join(' ').trim();
      }
    }

    // 正文
    const body: XmlNode | undefined = top.find('body');
    const chapters: ParsedChapter[] = [];
    let index: number = 0;
    if (body !== undefined) {
      const sections: XmlNode[] = body.childrenNamed('section');
      if (sections.length > 0) {
        for (let i = 0; i < sections.length; i++) {
          const chapter: ParsedChapter = new ParsedChapter();
          chapter.index = index++;
          chapter.title = Fb2Parser.sectionTitle(sections[i], index);
          chapter.content = Fb2Parser.sectionBody(sections[i]);
          chapter.charCount = chapter.content.length;
          chapters.push(chapter);
        }
      } else {
        const chapter: ParsedChapter = new ParsedChapter();
        chapter.index = 0;
        chapter.title = '正文';
        chapter.content = Fb2Parser.sectionBody(body);
        chapter.charCount = chapter.content.length;
        chapters.push(chapter);
      }
    }
    book.chapters = chapters;

    let total: number = 0;
    for (let i = 0; i < chapters.length; i++) {
      total += chapters[i].charCount;
    }
    book.totalChars = total;
    if (book.title.length === 0) {
      book.title = '未命名电子书';
    }
    return book;
  }

  private static sectionTitle(section: XmlNode, index: number): string {
    const titleNode: XmlNode | undefined = section.child('title');
    if (titleNode !== undefined) {
      const text: string = titleNode.textContent().trim();
      if (text.length > 0) {
        return text;
      }
    }
    return '第 ' + index + ' 节';
  }

  private static sectionBody(section: XmlNode): string {
    const lines: string[] = [];
    const paragraphs: XmlNode[] = section.findAll('p');
    for (let i = 0; i < paragraphs.length; i++) {
      const p: XmlNode = paragraphs[i];
      // 跳过被内联在别的 p 里的重复段落
      if (p.find('p') !== undefined) {
        continue;
      }
      const text: string = p.textContent().trim();
      if (text.length === 0) {
        continue;
      }
      const hint: string = p.attribute('title');
      if (hint.length > 0) {
        lines.push(hint + '。' + text);
      } else {
        lines.push(text);
      }
    }
    return lines.join('\n');
  }
}
