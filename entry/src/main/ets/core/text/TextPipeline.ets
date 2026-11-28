/**
 * 文本管线总入口：原始章节文本 → 可朗读语句序列。
 *
 * 顺序很重要：
 *   归一化 → 数字中文化 → 多音字标注 → 断句 → SSML
 * 数字提前中文化，是为了让断句器看不到小数点，避免把 "3.14" 切成两半。
 */
import { TextSettings, Utterance } from './Types';
import { normalizeText } from './Normalizer';
import { expandNumbers } from './NumberReader';
import { annotatePolyphones } from './Polyphone';
import { makeTitleUtterance, segmentText } from './Segmenter';

export class TextPipeline {
  /** 只做文本层面的处理（归一化 + 数字 + 多音字） */
  static prepareText(raw: string, settings: TextSettings): string {
    let text: string = normalizeText(raw, settings);
    if (settings.expandNumbers) {
      text = expandNumbers(text);
    }
    if (settings.correctPolyphone) {
      text = annotatePolyphones(text);
    }
    return text;
  }

  /** 处理整章正文 */
  static prepare(raw: string, settings: TextSettings): Utterance[] {
    const prepared: string = TextPipeline.prepareText(raw, settings);
    return segmentText(prepared, settings);
  }

  /** 处理章节（标题 + 正文），标题单独作为一条语句 */
  static prepareChapter(title: string, content: string, settings: TextSettings): Utterance[] {
    const list: Utterance[] = TextPipeline.prepare(content, settings);
    const titleText: string = TextPipeline.prepareText(title, settings);
    if (titleText.length > 0) {
      list.unshift(makeTitleUtterance(titleText));
    }
    return list;
  }
}
