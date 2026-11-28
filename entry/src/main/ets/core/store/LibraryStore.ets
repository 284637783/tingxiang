/**
 * 书目库：书籍元信息 + 解析结果缓存。
 *
 * 设计要点：
 *  - 导入时解析一次，章节结果落盘为 JSON，之后启动/切换书籍是秒开
 *  - 原文件复制进沙箱，避免用户移动原文件后失效
 *  - 阅读进度（章 + 句）随播随存，下次打开自动续播
 */
import { common } from '@kit.AbilityKit';
import { ensureDir, fileExists, joinPath, readTextFile, writeTextFile } from '../util/FileUtil';
import { ParsedChapter } from '../parser/BookTypes';

/** 书架上的一条书目 */
export class BookEntry {
  id: string = '';
  title: string = '';
  author: string = '';
  format: string = '';
  fileName: string = '';
  /** 沙箱内的原文件路径 */
  filePath: string = '';
  /** 解析结果（章节）缓存文件 */
  chapterFile: string = '';
  /** 封面路径 */
  coverPath: string = '';
  totalChars: number = 0;
  chapterCount: number = 0;
  addedAt: number = 0;
  updatedAt: number = 0;
  /** 上次阅读到的章节下标 */
  lastChapter: number = 0;
  /** 上次阅读到的语句下标 */
  lastUtterance: number = 0;
  /** 解析提示 */
  notes: string = '';
}

export class LibraryStore {
  private books: BookEntry[] = [];
  private ctx: common.UIAbilityContext | null = null;
  private booksDir: string = '';
  private indexPath: string = '';

  private static shared: LibraryStore | null = null;

  /** 全局单例：页面与导入服务共用 */
  static getInstance(): LibraryStore {
    if (LibraryStore.shared === null) {
      LibraryStore.shared = new LibraryStore();
    }
    return LibraryStore.shared;
  }

  async init(ctx: common.UIAbilityContext): Promise<void> {
    this.ctx = ctx;
    this.booksDir = joinPath(ctx.filesDir, 'books');
    ensureDir(this.booksDir);
    this.indexPath = joinPath(ctx.filesDir, 'library.json');
    this.books = [];
    if (fileExists(this.indexPath)) {
      try {
        const raw: string = readTextFile(this.indexPath);
        const parsed: BookEntry[] = JSON.parse(raw) as BookEntry[];
        this.books = parsed;
      } catch (e) {
        console.warn('[LibraryStore] 索引读取失败，重建');
        this.books = [];
      }
    }
  }

  list(): BookEntry[] {
    return this.books;
  }

  find(id: string): BookEntry | undefined {
    for (let i = 0; i < this.books.length; i++) {
      if (this.books[i].id === id) {
        return this.books[i];
      }
    }
    return undefined;
  }

  /** 生成书籍存放路径 */
  pathForBook(id: string, fileName: string): string {
    return joinPath(this.booksDir, id + '_' + fileName);
  }

  pathForChapters(id: string): string {
    return joinPath(this.booksDir, id + '.chapters.json');
  }

  pathForCover(id: string, ext: string): string {
    return joinPath(this.booksDir, id + '_cover.' + ext);
  }

  async add(entry: BookEntry): Promise<void> {
    this.books.unshift(entry);
    await this.save();
  }

  async remove(id: string): Promise<void> {
    for (let i = 0; i < this.books.length; i++) {
      if (this.books[i].id === id) {
        this.books.splice(i, 1);
        break;
      }
    }
    await this.save();
  }

  async updateProgress(id: string, chapter: number, utterance: number): Promise<void> {
    const entry: BookEntry | undefined = this.find(id);
    if (entry === undefined) {
      return;
    }
    entry.lastChapter = chapter;
    entry.lastUtterance = utterance;
    entry.updatedAt = Date.now();
    await this.save();
  }

  async save(): Promise<void> {
    try {
      writeTextFile(this.indexPath, JSON.stringify(this.books));
    } catch (e) {
      console.error('[LibraryStore] 保存失败');
    }
  }

  /** 写入章节缓存 */
  writeChapters(id: string, chapters: ParsedChapter[]): void {
    try {
      writeTextFile(this.pathForChapters(id), JSON.stringify(chapters));
    } catch (e) {
      console.error('[LibraryStore] 章节缓存写入失败');
    }
  }

  /** 读取章节缓存 */
  readChapters(id: string): ParsedChapter[] {
    const path: string = this.pathForChapters(id);
    if (!fileExists(path)) {
      return [];
    }
    try {
      const raw: string = readTextFile(path);
      const parsed: ParsedChapter[] = JSON.parse(raw) as ParsedChapter[];
      return parsed;
    } catch (e) {
      console.warn('[LibraryStore] 章节缓存读取失败');
      return [];
    }
  }
}
