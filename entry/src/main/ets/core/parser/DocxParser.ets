/**
 * DOCX 解析器（OOXML）。
 * 读 word/document.xml，逐段提取 <w:t> 文本；书名/作者取 docProps/core.xml。
 */
import { decodeTextAuto } from '../util/Charset';
import { XmlLite, XmlNode } from '../xml/XmlLite';
import { ZipReader, ZipEntry } from '../zip/ZipReader';
import { ParsedBook, ParsedChapter } from './BookTypes';
import { baseNameOf } from './PathUtil';

const P_RE: RegExp = new RegExp('<w:p(?:\\s[^>]*)?>([\\s\\S]*?)</w:p>', 'g');
const TAB_RE: RegExp = new RegExp('<w:tab\\s*/>', 'g');
const BR_RE: RegExp = new RegExp('<w:br[^>]*?/?>', 'g');

export class DocxParser {
  static parse(data: Uint8Array, fileName: string): ParsedBook {
    const book: ParsedBook = new ParsedBook();
    book.fileName = fileName;
    book.format = 'docx';
    book.title = baseNameOf(fileName);

    const zip: ZipReader = new ZipReader(data);
    const docEntry: ZipEntry | undefined = zip.find('word/document.xml');
    if (docEntry === undefined) {
      throw new Error('DOCX: 找不到 word/document.xml');
    }
    const docXml: string = decodeTextAuto(zip.read(docEntry));

    // 元数据
    const coreEntry: ZipEntry | undefined = zip.find('docProps/core.xml');
    if (coreEntry !== undefined) {
      const coreXml: string = decodeTextAuto(zip.read(coreEntry));
      const root: XmlNode = XmlLite.parse(coreXml);
      const titleNode: XmlNode | undefined = root.find('title');
      if (titleNode !== undefined) {
        const t: string = titleNode.textContent().trim();
        if (t.length > 0) {
          book.title = t;
        }
      }
      const creatorNode: XmlNode | undefined = root.find('creator');
      if (creatorNode !== undefined) {
        book.author = creatorNode.textContent().trim();
      }
    }

    // 正文分段
    const paragraphs: string[] = [];
    let m: RegExpExecArray | null = P_RE.exec(docXml);
    while (m !== null) {
      paragraphs.push(DocxParser.paragraphText(m[1]));
      m = P_RE.exec(docXml);
    }
    P_RE.lastIndex = 0;

    // 以 Heading 样式切章，或按标题样式段落切分
    const chapters: ParsedChapter[] = [];
    let currentTitle: string = '';
    let buffer: string[] = [];
    let index: number = 0;

    const flush: () => void = () => {
      const body: string = buffer.join('\n').trim();
      if (body.length === 0 && currentTitle.length === 0) {
        buffer = [];
        return;
      }
      const chapter: ParsedChapter = new ParsedChapter();
      chapter.index = index++;
      chapter.title = currentTitle.length > 0 ? currentTitle : '第 ' + chapter.index + ' 节';
      chapter.content = body;
      chapter.charCount = body.length;
      chapters.push(chapter);
      buffer = [];
    };

    for (let i = 0; i < paragraphs.length; i++) {
      const p: string = paragraphs[i];
      if (p.length === 0) {
        continue;
      }
      if (DocxParser.isHeading(p) && p.length <= 60) {
        flush();
        currentTitle = p;
        continue;
      }
      buffer.push(p);
    }
    flush();

    if (chapters.length === 0) {
      const chapter: ParsedChapter = new ParsedChapter();
      chapter.index = 0;
      chapter.title = book.title;
      chapter.content = paragraphs.join('\n');
      chapter.charCount = chapter.content.length;
      chapters.push(chapter);
    }
    book.chapters = chapters;

    let total: number = 0;
    for (let i = 0; i < chapters.length; i++) {
      total += chapters[i].charCount;
    }
    book.totalChars = total;
    return book;
  }

  private static paragraphText(xml: string): string {
    let out: string = xml.replace(TAB_RE, '\t').replace(BR_RE, '\n');
    const re: RegExp = new RegExp('<w:t(?:\\s[^>]*)?>([\\s\\S]*?)</w:t>', 'g');
    let text: string = '';
    let m: RegExpExecArray | null = re.exec(out);
    while (m !== null) {
      text += m[1];
      m = re.exec(out);
    }
    return XmlLite.decodeEntities(text).trim();
  }

  /** 粗判标题段：以"第X章"开头，或整段很短且不以句号结尾 */
  private static isHeading(text: string): boolean {
    if (/^第[零一二三四五六七八九十百千万0-9]{1,12}[章节回卷部篇]/.test(text)) {
      return true;
    }
    if (/^(序|楔子|前言|引子|后记|尾声|番外)/.test(text)) {
      return true;
    }
    return false;
  }
}
