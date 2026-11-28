/**
 * 断句引擎：把一整章文字切成一条条适合朗读的语句单元。
 *
 * 处理策略（模仿真人朗读的呼吸节奏）：
 *  - 段落之间停顿最长，句号次之，逗号级最短
 *  - 过短的碎句（比如"嗯。""是啊。"）并入下一句，避免听起来像在播报数据
 *  - 过长的句子在逗号处二次切分，保证单条合成延迟低、可精确定位
 *  - 引号内的内容标记为"对话"，交给韵律层做轻微音色变化
 *  - "第X章/序/楔子"这类短行标记为"标题"
 */
import { TextSettings, Utterance, UtteranceKind } from './Types';
import { isNoiseLine, isWrappedByQuote } from './Normalizer';

const TERMINALS: string = '。！？!?…‥';
const CLOSERS: string = '”’」』"\')）】';
const TITLE_PATTERN: RegExp =
  new RegExp('^(第[一二三四五六七八九十百千零〇\\d]+[章节回卷部篇集话幕折]|序[章言曲]?|楔子|前言|引子|后记|尾声|附录|番外|自序|跋)');
const LIST_PATTERN: RegExp = new RegExp('^(\\s*)((\\d{1,2}[.、)])|([一二三四五六七八九十]+[、.)])|([-•*·]\\s))');

/** 句子切分：保留终止标点与其后的右引号 */
function splitSentences(paragraph: string): string[] {
  const out: string[] = [];
  let buf: string = '';
  for (let i = 0; i < paragraph.length; i++) {
    const ch: string = paragraph.charAt(i);
    buf += ch;
    if (TERMINALS.indexOf(ch) >= 0) {
      while (i + 1 < paragraph.length && TERMINALS.indexOf(paragraph.charAt(i + 1)) >= 0) {
        i++;
        buf += paragraph.charAt(i);
      }
      while (i + 1 < paragraph.length && CLOSERS.indexOf(paragraph.charAt(i + 1)) >= 0) {
        i++;
        buf += paragraph.charAt(i);
      }
      out.push(buf);
      buf = '';
    }
  }
  const rest: string = buf.trim();
  if (rest.length > 0) {
    out.push(rest);
  }
  return out;
}

/** 合并过短的碎句 */
function mergeShortSentences(sentences: string[], minLen: number): string[] {
  const out: string[] = [];
  for (let i = 0; i < sentences.length; i++) {
    const cur: string = sentences[i].trim();
    if (cur.length === 0) {
      continue;
    }
    if (cur.length < minLen && i + 1 < sentences.length) {
      // 与下一句合并
      const next: string = sentences[i + 1].trim();
      sentences[i + 1] = cur + next;
      continue;
    }
    out.push(cur);
  }
  return out;
}

/** 长句在逗号处二次切分 */
function splitLongSentence(sentence: string, maxLen: number): string[] {
  if (sentence.length <= maxLen) {
    return [sentence];
  }
  const pieces: string[] = [];
  let buf: string = '';
  for (let i = 0; i < sentence.length; i++) {
    const ch: string = sentence.charAt(i);
    buf += ch;
    const isBreak: boolean = ch === '，' || ch === ',' || ch === '；' || ch === ';';
    if (isBreak && buf.length >= maxLen * 0.5) {
      pieces.push(buf);
      buf = '';
    }
  }
  const tail: string = buf.trim();
  if (tail.length > 0) {
    pieces.push(tail);
  }
  return pieces;
}

/** 根据结尾标点估算停顿 */
function pauseFor(text: string, settings: TextSettings): number {
  const last: string = text.length > 0 ? text.charAt(text.length - 1) : '';
  if (last === '？' || last === '?' || last === '!' || last === '！') {
    return Math.round(settings.sentencePauseMs * 1.8);
  }
  if (last === '；' || last === ';') {
    return Math.round(settings.sentencePauseMs * 1.3);
  }
  if (last === '，' || last === ',' || last === '、') {
    return settings.commaPauseMs;
  }
  if (last === '…' || last === '‥') {
    return Math.round(settings.sentencePauseMs * 1.6);
  }
  return settings.sentencePauseMs;
}

/**
 * 把整章文字切成语句单元。
 */
export function segmentText(text: string, settings: TextSettings): Utterance[] {
  const result: Utterance[] = [];
  if (text.length === 0) {
    return result;
  }
  const paragraphs: string[] = text.split('\n');
  const maxLen: number = 90;

  for (let p = 0; p < paragraphs.length; p++) {
    const raw: string = paragraphs[p].trim();
    if (raw.length === 0) {
      continue;
    }
    if (isNoiseLine(raw)) {
      continue;
    }

    // 标题行：短 + 命中标题特征
    let paragraphKind: string = UtteranceKind.BODY;
    if (raw.length <= 40 && TITLE_PATTERN.test(raw)) {
      paragraphKind = UtteranceKind.TITLE;
    } else if (raw.length <= 60 && LIST_PATTERN.test(raw)) {
      paragraphKind = UtteranceKind.LIST;
    }

    let sentences: string[] = splitSentences(raw);
    sentences = mergeShortSentences(sentences, 4);

    let isLastOfParagraph: boolean = false;
    for (let s = 0; s < sentences.length; s++) {
      isLastOfParagraph = (s === sentences.length - 1);
      const sentence: string = sentences[s];
      if (sentence.length === 0) {
        continue;
      }
      let kind: string = paragraphKind;
      if (kind === UtteranceKind.BODY && isWrappedByQuote(sentence)) {
        kind = UtteranceKind.DIALOGUE;
      }
      const pieces: string[] = splitLongSentence(sentence, maxLen);
      for (let pi = 0; pi < pieces.length; pi++) {
        const piece: string = pieces[pi].trim();
        if (piece.length === 0) {
          continue;
        }
        const isFinalPiece: boolean = (pi === pieces.length - 1) && isLastOfParagraph;
        let pause: number = pauseFor(piece, settings);
        if (isFinalPiece) {
          pause = settings.paragraphPauseMs;
        } else if (pi < pieces.length - 1) {
          pause = settings.commaPauseMs;
        }
        if (kind === UtteranceKind.TITLE) {
          pause = Math.max(pause, 700);
        }
        result.push(new Utterance(piece, kind, pause));
      }
    }
  }
  return result;
}

/**
 * 把章节标题单独切一条（标题通常不带句号，会被并入正文，这里单独处理）。
 */
export function makeTitleUtterance(title: string): Utterance {
  const u: Utterance = new Utterance(title.trim(), UtteranceKind.TITLE, 720);
  u.isTitle = true;
  return u;
}
