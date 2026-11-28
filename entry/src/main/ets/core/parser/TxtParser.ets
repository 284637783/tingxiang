/**
 * TXT 解析器。
 *
 * 两大难点：
 *  1. 编码：中文 TXT 大量使用 GBK/GB18030，靠 Charset.ets 探测
 *  2. 分章：交给 ChapterSplitter 按"第X章"切分；切不出就按长度硬切，
 *     保证播放器始终能给出可用的章节结构（而不是一整本当成一章）
 */
import { decodeTextAuto } from '../util/Charset';
import { ParsedBook, ParsedChapter } from './BookTypes';
import { ChapterSplitter } from './ChapterSplitter';
import { baseNameOf } from './PathUtil';

export class TxtParser {
  static parse(data: Uint8Array, fileName: string): ParsedBook {
    const book: ParsedBook = new ParsedBook();
    book.fileName = fileName;
    book.format = 'txt';
    book.title = baseNameOf(fileName);

    const text: string = decodeTextAuto(data);
    const chapters: ParsedChapter[] = ChapterSplitter.split(text);
    book.chapters = chapters;

    if (chapters.length === 1 && chapters[0].title.indexOf('部分') >= 0) {
      book.notes.push('未识别到章节标题，已按长度自动分段');
    }

    let total: number = 0;
    for (let i = 0; i < chapters.length; i++) {
      total += chapters[i].charCount;
    }
    book.totalChars = total;
    if (book.title.length === 0) {
      book.title = baseNameOf(fileName);
    }
    return book;
  }
}
