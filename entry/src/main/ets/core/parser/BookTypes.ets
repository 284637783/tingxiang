/**
 * 解析结果的数据模型。
 */

/** 一个章节 */
export class ParsedChapter {
  /** 章节标题 */
  title: string = '';
  /** 章节正文（纯文本，段落用 \n 分隔） */
  content: string = '';
  /** 章节序号 */
  index: number = 0;
  /** 字数（用于进度百分比估算） */
  charCount: number = 0;
  /** 正文的原始偏移（用于定位） */
  startOffset: number = 0;
}

/** 一本书 */
export class ParsedBook {
  /** 书名 */
  title: string = '';
  /** 作者 */
  author: string = '';
  /** 章节列表 */
  chapters: ParsedChapter[] = [];
  /** 封面图片的二进制数据（为空表示无封面） */
  cover: Uint8Array | null = null;
  /** 封面扩展名（jpeg/png） */
  coverExt: string = 'jpeg';
  /** 原始文件名 */
  fileName: string = '';
  /** 格式标识 */
  format: string = '';
  /** 全文总字数 */
  totalChars: number = 0;
  /** 解析过程中的提示信息 */
  notes: string[] = [];
}

/** 解析进度回调参数 */
export class ParseProgress {
  done: number = 0;
  total: number = 0;
  message: string = '';
}
