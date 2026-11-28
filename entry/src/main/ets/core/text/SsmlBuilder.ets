/**
 * SSML / 韵律构造器。
 *
 * 鸿蒙 Core Speech Kit 支持"类 SSML"标签（<prosody> / <break>）与 [=pinyin] 发音标注。
 * 这里只使用文档明确支持的两个标签，避免解析器不兼容导致整段播不出来；
 * 音色/语速的微调走 speak 的 extraParams（逐句可调），比全局参数自然得多。
 */
import { Utterance, UtteranceKind } from './Types';

/** 逐句的语音参数 */
export class SpeechAdjust {
  speed: number = 1.0;
  volume: number = 1.0;
  pitch: number = 1.0;
}

/** 全局语音参数（用户在设置页调节） */
export class VoiceProfile {
  /** 语速倍率 0.5 - 2.0 */
  speed: number = 1.0;
  /** 音量 0.0 - 1.0 */
  volume: number = 1.0;
  /** 音调倍率 0.5 - 2.0 */
  pitch: number = 1.0;
  /** 是否插入显式停顿标签 */
  useBreaks: boolean = true;
  /** 标题朗读时的减速比例 */
  titleRate: number = 0.94;
  /** 对话的音调微调（正数=更亮） */
  dialoguePitch: number = 0.03;
}

const ELLIPSIS: RegExp = new RegExp('(?:\\u2026\\u2026|\\u2026|\\u2025)+', 'g');
const DASH: RegExp = new RegExp('\\u2014\\u2014|\\u2014+', 'g');

export class SsmlBuilder {
  /**
   * 生成送入 TTS 引擎的文本（含韵律标注）。
   */
  static build(utterance: Utterance, profile: VoiceProfile): string {
    let text: string = utterance.text;
    text = SsmlBuilder.sanitize(text);
    if (profile.useBreaks) {
      text = text.replace(ELLIPSIS, '<break time="420ms"/>');
      text = text.replace(DASH, '<break time="260ms"/>');
    }
    if (utterance.kind === UtteranceKind.TITLE && profile.useBreaks) {
      text = '<prosody rate="' + profile.titleRate.toFixed(2) + '">' + text + '</prosody>';
    }
    return text;
  }

  /**
   * 逐句的语速/音调微调。
   */
  static adjust(utterance: Utterance, profile: VoiceProfile): SpeechAdjust {
    const adjust: SpeechAdjust = new SpeechAdjust();
    adjust.speed = profile.speed;
    adjust.volume = profile.volume;
    adjust.pitch = profile.pitch;
    if (utterance.kind === UtteranceKind.TITLE) {
      adjust.speed = profile.speed * profile.titleRate;
      adjust.pitch = profile.pitch * 0.98;
    } else if (utterance.kind === UtteranceKind.DIALOGUE) {
      adjust.pitch = profile.pitch * (1 + profile.dialoguePitch);
    }
    adjust.speed = clamp(adjust.speed, 0.5, 2.0);
    adjust.volume = clamp(adjust.volume, 0.0, 1.0);
    adjust.pitch = clamp(adjust.pitch, 0.5, 2.0);
    return adjust;
  }

  /**
   * 清洗文本中会被 XML 解析器误判的字符。
   * 不做 &amp; 这类转义 —— 部分引擎会把转义序列当字面量读出来，
   * 所以这里直接把这类符号换成口语说法。
   */
  static sanitize(text: string): string {
    let out: string = text;
    out = out.replace(/</g, ' ');
    out = out.replace(/>/g, ' ');
    out = out.replace(/&/g, '和');
    out = out.replace(/[ \t]{2,}/g, ' ');
    return out.trim();
  }
}

function clamp(value: number, min: number, max: number): number {
  if (value < min) {
    return min;
  }
  if (value > max) {
    return max;
  }
  return value;
}
