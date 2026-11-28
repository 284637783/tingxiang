/**
 * 语音引擎封装（Core Speech Kit，完全离线）。
 *
 * 说明：Core Speech Kit 的接口在 HarmonyOS 5 / 6 / 7 之间有小幅差异，
 * 所有与 SDK 直接交互的代码都集中在本文件，版本不同时只需改这里。
 *
 * 关键参数：
 *   extraParams.online = '0'  → 端侧离线合成，不走网络
 *   person: 0 聆小珊(女声) / 1 凌飞哲(男声) / 2 劳拉(英文女声)
 */
import { textToSpeech } from '@kit.CoreSpeechKit';
import { BusinessError } from '@kit.BasicServicesKit';
import { SpeechAdjust } from '../text/SsmlBuilder';

/** 可选发音人 */
export class TtsVoice {
  /** Core Speech Kit 的 person 值 */
  id: number = 0;
  /** 展示名 */
  name: string = '';
  /** 语言 */
  language: string = 'zh-CN';
  /** 性别标签 */
  gender: string = '';

  constructor(id: number, name: string, language: string, gender: string) {
    this.id = id;
    this.name = name;
    this.language = language;
    this.gender = gender;
  }
}

export class TtsVoices {
  /** 聆小珊：温柔女声 */
  static readonly XIAOSHAN: TtsVoice = new TtsVoice(0, '聆小珊', 'zh-CN', '女声');
  /** 凌飞哲：沉稳男声 */
  static readonly LINGFEIZHE: TtsVoice = new TtsVoice(1, '凌飞哲', 'zh-CN', '男声');
  /** 劳拉：英文女声 */
  static readonly LAURA: TtsVoice = new TtsVoice(2, '劳拉', 'en-US', '女声');

  static list(): TtsVoice[] {
    return [TtsVoices.XIAOSHAN, TtsVoices.LINGFEIZHE, TtsVoices.LAURA];
  }

  static byId(id: number): TtsVoice {
    const all: TtsVoice[] = TtsVoices.list();
    for (let i = 0; i < all.length; i++) {
      if (all[i].id === id) {
        return all[i];
      }
    }
    return TtsVoices.XIAOSHAN;
  }
}

/** PCM 音频回调 */
export type PcmListener = (buffer: ArrayBuffer, sampleRate: number) => void;
/** 合成结束回调 */
export type CompleteListener = (requestId: string) => void;
/** 出错回调 */
export type ErrorListener = (code: number, message: string) => void;

export class TtsEngine {
  private engine: textToSpeech.TextToSpeechEngine | null = null;
  private voiceId: number = 0;
  private language: string = 'zh-CN';
  private pcmListener: PcmListener | null = null;
  private completeListener: CompleteListener | null = null;
  private errorListener: ErrorListener | null = null;
  private currentRequestId: string = '';
  private lastSampleRate: number = 24000;
  /** 引擎是否已经可以合成 */
  private ready: boolean = false;

  /** 创建引擎（离线模式） */
  async init(voice: TtsVoice, onError: ErrorListener | null = null): Promise<boolean> {
    this.voiceId = voice.id;
    this.language = voice.language;
    this.errorListener = onError;
    await this.destroyEngine();
    const params: textToSpeech.CreateEngineParams = {
      language: voice.language,
      person: voice.id,
      extraParams: {
        // '0' = 端侧离线合成，'1' = 在线（需要联网，违背离线需求，默认不启用）
        'online': '0'
      }
    };
    try {
      const engine: textToSpeech.TextToSpeechEngine = await new Promise<textToSpeech.TextToSpeechEngine>(
        (resolve: (e: textToSpeech.TextToSpeechEngine) => void, reject: (err: BusinessError) => void): void => {
          textToSpeech.createEngine(params, (err: BusinessError, e: textToSpeech.TextToSpeechEngine): void => {
            if (err) {
              reject(err);
              return;
            }
            resolve(e);
          });
        });
      this.engine = engine;
      this.setupListener(engine);
      this.ready = true;
      return true;
    } catch (err) {
      this.ready = false;
      const e = err as BusinessError;
      const message: string = e !== undefined && e !== null ? (e.message || ('错误码 ' + e.code)) : '未知错误';
      console.error('[TtsEngine] 引擎创建失败：' + message);
      if (this.errorListener !== null) {
        this.errorListener(e !== undefined && e !== null ? e.code : -1, message);
      }
      return false;
    }
  }

  private setupListener(engine: textToSpeech.TextToSpeechEngine): void {
    const listener: textToSpeech.CallbackListener = {
      onStart: (sessionId: string): void => {
        console.info('[TtsEngine] 开始合成：' + sessionId);
      },
      onAudioAvailable: (sessionId: string, audioData: textToSpeech.AudioDataInfo): void => {
        if (this.pcmListener !== null) {
          this.pcmListener(audioData.audioData, this.lastSampleRate);
        }
      },
      onComplete: (sessionId: string): void => {
        if (this.completeListener !== null) {
          this.completeListener(sessionId);
        }
      },
      onError: (sessionId: string, code: number, message: string): void => {
        console.error('[TtsEngine] 合成出错：' + code + ' ' + message);
        if (this.errorListener !== null) {
          this.errorListener(code, message);
        }
      },
      onAudioVolume: (sessionId: string, volume: number, start: number, end: number): void => {
      },
      onMarkReached: (sessionId: string, mark: string): void => {
      }
    };
    engine.setListener(listener);
  }

  /** 切换发音人（需要重建引擎） */
  async setVoice(voice: TtsVoice): Promise<boolean> {
    if (this.voiceId === voice.id && this.ready) {
      return true;
    }
    return this.init(voice, this.errorListener);
  }

  /** 注册回调 */
  setListeners(pcm: PcmListener | null, complete: CompleteListener | null, error: ErrorListener | null): void {
    this.pcmListener = pcm;
    this.completeListener = complete;
    this.errorListener = error;
  }

  /**
   * 合成并朗读一段文本。
   * 开启 capturePcm 时通过 onAudioAvailable 回调输出 PCM 原始数据，
   * 由播放器自己送进 AudioRenderer（这样才能做缓存与精确的暂停/跳转）。
   */
  speak(text: string, adjust: SpeechAdjust, requestId: string, queueMode: number = 0): void {
    if (this.engine === null || !this.ready) {
      if (this.errorListener !== null) {
        this.errorListener(-1, '语音引擎未就绪');
      }
      return;
    }
    this.currentRequestId = requestId;
    const speakParams: textToSpeech.SpeakParams = {
      requestId: requestId,
      text: text,
      extraParams: {
        'speed': adjust.speed,
        'volume': adjust.volume,
        'pitch': adjust.pitch,
        // 0 = 打断当前任务立即播，1 = 追加到队列末尾
        'queueMode': queueMode
      }
    };
    this.engine.speak(speakParams);
  }

  pause(requestId: string = this.currentRequestId): void {
    if (this.engine !== null) {
      this.engine.pause(requestId);
    }
  }

  resume(requestId: string = this.currentRequestId): void {
    if (this.engine !== null) {
      this.engine.resume(requestId);
    }
  }

  stop(requestId: string = this.currentRequestId): void {
    if (this.engine !== null) {
      this.engine.stop(requestId);
    }
  }

  /** 释放引擎（占用 NPU 与音频通道，必须及时调用） */
  async destroyEngine(): Promise<void> {
    if (this.engine !== null) {
      try {
        this.engine.stop(this.currentRequestId);
        this.engine.shutdown();
      } catch (e) {
        console.warn('[TtsEngine] 释放引擎异常');
      }
      this.engine = null;
    }
    this.ready = false;
  }

  isReady(): boolean {
    return this.ready;
  }
}
