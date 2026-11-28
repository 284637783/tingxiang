/**
 * 导入服务：文件选择 → 复制进沙箱 → 解析 → 建立书目。
 *
 * 解析结果会落盘缓存，之后打开这本书不需要重新解析。
 */
import { common } from '@kit.AbilityKit';
import { fileIo, picker } from '@kit.CoreFileKit';
import { BookEntry, LibraryStore } from './LibraryStore';
import { ParsedBook } from '../parser/BookTypes';
import { ParserRegistry } from '../parser/ParserRegistry';
import { ensureDir, fileExists, fileNameOf, readFileBytes, writeFileBytes } from '../util/FileUtil';

/** 导入结果 */
export class ImportResult {
  ok: boolean = false;
  entry: BookEntry | null = null;
  message: string = '';
}

export class ImportService {
  private library: LibraryStore;
  private ctx: common.UIAbilityContext;

  constructor(ctx: common.UIAbilityContext, library: LibraryStore) {
    this.ctx = ctx;
    this.library = library;
  }

  /**
   * 弹出系统文件选择器，返回选中的文件 URI 列表。
   * 不限制后缀：不同来源的电子书后缀五花八门（.epub/.txt/.pdf/.azw3/.mobi/.docx），
   * 选中后由嗅探逻辑判断真实格式。
   */
  async pickFiles(): Promise<string[]> {
    const documentPicker: picker.DocumentViewPicker = new picker.DocumentViewPicker();
    const result: picker.DocumentSelectOptions = await documentPicker.select({ maxSelectNumber: 10 });
    const uris: string[] = [];
    for (let i = 0; i < result.length; i++) {
      uris.push(result[i].uri);
    }
    return uris;
  }

  /**
   * 导入单个文件。
   */
  async importUri(uri: string): Promise<ImportResult> {
    const result: ImportResult = new ImportResult();
    const name: string = fileNameOf(uri);
    const id: string = ImportService.makeId();

    // 1) 复制进沙箱（优先直接复制，失败则读出来再写）
    const dest: string = this.library.pathForBook(id, name);
    try {
      ensureDir(this.ctx.filesDir + '/books');
      let copied: boolean = false;
      try {
        fileIo.copyFileSync(uri, dest);
        copied = true;
      } catch (e) {
        copied = false;
      }
      if (!copied) {
        const bytes: Uint8Array = ImportService.readUriBytes(uri);
        writeFileBytes(dest, bytes);
      }
    } catch (err) {
      result.message = '无法读取所选文件：' + (err as Error).message;
      return result;
    }

    if (!fileExists(dest)) {
      result.message = '文件复制失败';
      return result;
    }

    // 2) 解析
    let parsed: ParsedBook;
    try {
      const bytes: Uint8Array = readFileBytes(dest);
      parsed = ParserRegistry.parse(bytes, name);
    } catch (err) {
      result.message = '解析失败：' + (err as Error).message;
      return result;
    }
    if (parsed.chapters.length === 0) {
      result.message = '没有解析出任何正文内容';
      return result;
    }

    // 3) 章节缓存
    this.library.writeChapters(id, parsed.chapters);

    // 4) 封面
    let coverPath: string = '';
    if (parsed.cover !== null && parsed.cover.length > 0) {
      coverPath = this.library.pathForCover(id, parsed.coverExt);
      try {
        writeFileBytes(coverPath, parsed.cover);
      } catch (e) {
        coverPath = '';
      }
    }

    // 5) 登记
    const entry: BookEntry = new BookEntry();
    entry.id = id;
    entry.title = parsed.title.length > 0 ? parsed.title : name;
    entry.author = parsed.author;
    entry.format = parsed.format;
    entry.fileName = name;
    entry.filePath = dest;
    entry.chapterFile = this.library.pathForChapters(id);
    entry.coverPath = coverPath;
    entry.totalChars = parsed.totalChars;
    entry.chapterCount = parsed.chapters.length;
    entry.addedAt = Date.now();
    entry.updatedAt = Date.now();
    entry.lastChapter = 0;
    entry.lastUtterance = 0;
    entry.notes = parsed.notes.join('；');
    await this.library.add(entry);

    result.ok = true;
    result.entry = entry;
    result.message = '导入成功';
    return result;
  }

  /** 读取 URI 指向的文件（fileIo 失败时退回 fs） */
  private static readUriBytes(uri: string): Uint8Array {
    try {
      return readFileBytes(uri);
    } catch (e) {
      throw new Error('无法读取文件（请确认已授予访问权限）');
    }
  }

  private static makeId(): string {
    return Date.now().toString(36) + '_' + Math.floor(Math.random() * 100000).toString(36);
  }
}
