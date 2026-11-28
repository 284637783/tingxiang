/**
 * 文本管线通用类型定义。
 */

/** 一条可朗读的语句单元 */
export class Utterance {
  /** 朗读文本（已归一化、已做多音字标注） */
  text: string = '';
  /** 语句类型，决定韵律处理 */
  kind: string = UtteranceKind.BODY;
  /** 本句结束后的额外静默（毫秒） */
  pauseAfterMs: number = 0;
  /** 是否为章节标题 */
  isTitle: boolean = false;
  /** 在原文中的字符偏移（用于高亮定位） */
  offset: number = 0;

  constructor(text: string = '', kind: string = UtteranceKind.BODY, pauseAfterMs: number = 0) {
    this.text = text;
    this.kind = kind;
    this.pauseAfterMs = pauseAfterMs;
  }
}

export class UtteranceKind {
  /** 普通正文 */
  static readonly BODY: string = 'body';
  /** 对话（引号内内容） */
  static readonly DIALOGUE: string = 'dialogue';
  /** 列表项 */
  static readonly LIST: string = 'list';
  /** 标题 */
  static readonly TITLE: string = 'title';
  /** 引用/诗词 */
  static readonly QUOTE: string = 'quote';
}

/** 文本处理设置 */
export class TextSettings {
  /** 跳过圆括号/方括号内的补充说明 */
  skipBrackets: boolean = false;
  /** 跳过代码块与等宽缩进内容 */
  skipCodeBlocks: boolean = false;
  /** 跳过 EPUB 的注释（annotation）与脚注 */
  skipAnnotations: boolean = true;
  /** 把阿拉伯数字转成中文读法 */
  expandNumbers: boolean = true;
  /** 多音字纠偏 */
  correctPolyphone: boolean = true;
  /** 英文缩写逐字母读出 */
  spellOutAcronyms: boolean = false;
  /** 段落之间的静默时长（毫秒） */
  paragraphPauseMs: number = 520;
  /** 句末静默时长（毫秒） */
  sentencePauseMs: number = 220;
  /** 逗号级停顿时长（毫秒） */
  commaPauseMs: number = 110;

  static default(): TextSettings {
    return new TextSettings();
  }
}
