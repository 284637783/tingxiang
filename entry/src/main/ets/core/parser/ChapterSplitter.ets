/**
 * 章节切分：把一整本纯文本按"第X章"这类标题行切成章节。
 * TXT / MOBI / PDF 抽出来的正文都走这里，保证不同格式的章节体验一致。
 */
import { ParsedChapter } from './BookTypes';

const CHAPTER_HEAD: RegExp = new RegExp(
  '^[ \\t　]*(?:' +
  '第[零一二三四五六七八九十百千万0-9]{1,12}[章节回卷部篇集话幕折]|' +
  '卷[零一二三四五六七八九十百千万0-9]{1,6}|' +
  '序[章言曲]?(?:\\s.*)?|' +
  '楔子(?:\\s.*)?|' +
  '前言(?:\\s.*)?|引子(?:\\s.*)?|后记(?:\\s.*)?|尾声(?:\\s.*)?|番外(?:\\s.*)?|' +
  'chapter\\s+[0-9ivxlcdm]{1,8}[^\\n]{0,60}|' +
  'part\\s+[0-9ivxlcdm]{1,8}[^\\n]{0,60}' +
  ')[ \\t　]*$',
  'i'
);

const ANY_CHAPTER: RegExp = new RegExp(
  '^[ \\t　]*(第[零一二三四五六七八九十百千万0-9]{1,12}[章节回卷部篇集话幕折]|序[章言曲]?|楔子|前言|引子|后记|尾声|番外)[ \\t　]*'
);

/** 单章最大字符数（没有章节结构时按此硬切） */
export const HARD_SPLIT_SIZE: number = 12000;

export class ChapterSplitter {
  /**
   * 按标题行切分；切不出结构时按长度硬切，保证播放器永远有可用的章节。
   */
  static split(text: string): ParsedChapter[] {
    const lines: string[] = text.split('\n');
    const chapters: ParsedChapter[] = [];
    let currentTitle: string = '';
    let buffer: string[] = [];
    let index: number = 0;

    const flush: () => void = () => {
      const body: string = buffer.join('\n').trim();
      buffer = [];
      if (body.length === 0 && currentTitle.length === 0) {
        currentTitle = '';
        return;
      }
      const chapter: ParsedChapter = new ParsedChapter();
      chapter.index = index++;
      chapter.title = currentTitle.length > 0 ? currentTitle : '第 ' + chapter.index + ' 节';
      chapter.content = body;
      chapter.charCount = body.length;
      chapters.push(chapter);
      currentTitle = '';
    };

    for (let i = 0; i < lines.length; i++) {
      const line: string = lines[i];
      const trimmed: string = line.trim();
      if (trimmed.length === 0) {
        buffer.push('');
        continue;
      }
      if (CHAPTER_HEAD.test(trimmed)) {
        flush();
        currentTitle = trimmed;
        continue;
      }
      if (trimmed.length <= 40 && ANY_CHAPTER.test(trimmed) && !/[。！？，,.!?]$/.test(trimmed)) {
        flush();
        currentTitle = trimmed;
        continue;
      }
      buffer.push(line);
    }
    flush();

    const cleaned: ParsedChapter[] = ChapterSplitter.dropTocChapters(chapters);
    if (cleaned.length <= 1 && cleaned.length > 0 && cleaned[0].content.length > HARD_SPLIT_SIZE) {
      return ChapterSplitter.hardSplit(cleaned[0]);
    }
    for (let i = 0; i < cleaned.length; i++) {
      cleaned[i].index = i;
    }
    return cleaned;
  }

  /** 去掉"目录页"：内容几乎全是标题行且正文极少 */
  private static dropTocChapters(chapters: ParsedChapter[]): ParsedChapter[] {
    const out: ParsedChapter[] = [];
    for (let i = 0; i < chapters.length; i++) {
      const c: ParsedChapter = chapters[i];
      if (c.content.length < 400 && c.title.length > 0) {
        const lines: string[] = c.content.split('\n');
        let titleLike: number = 0;
        let bodyLike: number = 0;
        for (let k = 0; k < lines.length; k++) {
          const l: string = lines[k].trim();
          if (l.length === 0) {
            continue;
          }
          if (ANY_CHAPTER.test(l)) {
            titleLike++;
          } else if (l.length > 30) {
            bodyLike++;
          }
        }
        if (titleLike >= 4 && bodyLike <= 1) {
          continue;
        }
      }
      out.push(c);
    }
    return out;
  }

  private static hardSplit(source: ParsedChapter): ParsedChapter[] {
    const out: ParsedChapter[] = [];
    const content: string = source.content;
    const partCount: number = Math.max(1, Math.ceil(content.length / HARD_SPLIT_SIZE));
    for (let i = 0; i < partCount; i++) {
      const part: ParsedChapter = new ParsedChapter();
      part.index = i;
      part.title = partCount === 1 ? source.title : '第 ' + (i + 1) + ' 部分';
      part.content = content.substring(i * HARD_SPLIT_SIZE, (i + 1) * HARD_SPLIT_SIZE);
      part.charCount = part.content.length;
      out.push(part);
    }
    return out;
  }
}
