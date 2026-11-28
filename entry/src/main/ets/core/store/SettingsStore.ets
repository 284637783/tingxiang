/**
 * 用户设置（Preferences 持久化）。
 */
import { common } from '@kit.AbilityKit';
import { preferences } from '@kit.ArkData';
import { TextSettings } from '../text/Types';

export class AppSettings {
  /** 发音人 id */
  voiceId: number = 0;
  /** 语速 0.5 - 2.0 */
  speed: number = 1.0;
  /** 音调 0.5 - 2.0 */
  pitch: number = 1.0;
  /** 音量 0.0 - 1.0 */
  volume: number = 1.0;
  /** 是否使用显式停顿标签 */
  useBreaks: boolean = true;
  /** 段落停顿（毫秒） */
  paragraphPauseMs: number = 520;
  /** 句末停顿（毫秒） */
  sentencePauseMs: number = 220;
  /** 逗号停顿（毫秒） */
  commaPauseMs: number = 110;
  /** 跳过括号补充说明 */
  skipBrackets: boolean = false;
  /** 跳过代码块 */
  skipCodeBlocks: boolean = false;
  /** 数字中文化 */
  expandNumbers: boolean = true;
  /** 多音字纠偏 */
  correctPolyphone: boolean = true;
  /** 缓存合成音频 */
  cacheAudio: boolean = true;
  /** 锁屏后继续播放 */
  keepPlayingInBackground: boolean = true;
  /** 睡眠定时（分钟，0 = 不限） */
  sleepTimerMinutes: number = 0;
}

export class SettingsStore {
  private store: preferences.Preferences | null = null;

  private static shared: SettingsStore | null = null;

  /** 全局单例 */
  static getInstance(): SettingsStore {
    if (SettingsStore.shared === null) {
      SettingsStore.shared = new SettingsStore();
    }
    return SettingsStore.shared;
  }

  async init(ctx: common.UIAbilityContext): Promise<void> {
    try {
      this.store = await preferences.getPreferences(ctx, { name: 'offlinelisten_settings' });
    } catch (e) {
      console.error('[SettingsStore] 初始化失败');
      this.store = null;
    }
  }

  async load(): Promise<AppSettings> {
    const s: AppSettings = new AppSettings();
    if (this.store === null) {
      return s;
    }
    try {
      s.voiceId = await this.store.get('voiceId', 0) as number;
      s.speed = await this.store.get('speed', 1.0) as number;
      s.pitch = await this.store.get('pitch', 1.0) as number;
      s.volume = await this.store.get('volume', 1.0) as number;
      s.useBreaks = await this.store.get('useBreaks', true) as boolean;
      s.paragraphPauseMs = await this.store.get('paragraphPauseMs', 520) as number;
      s.sentencePauseMs = await this.store.get('sentencePauseMs', 220) as number;
      s.commaPauseMs = await this.store.get('commaPauseMs', 110) as number;
      s.skipBrackets = await this.store.get('skipBrackets', false) as boolean;
      s.skipCodeBlocks = await this.store.get('skipCodeBlocks', false) as boolean;
      s.expandNumbers = await this.store.get('expandNumbers', true) as boolean;
      s.correctPolyphone = await this.store.get('correctPolyphone', true) as boolean;
      s.cacheAudio = await this.store.get('cacheAudio', true) as boolean;
      s.keepPlayingInBackground = await this.store.get('keepPlayingInBackground', true) as boolean;
      s.sleepTimerMinutes = await this.store.get('sleepTimerMinutes', 0) as number;
    } catch (e) {
      console.warn('[SettingsStore] 读取设置失败，使用默认值');
    }
    return s;
  }

  async save(settings: AppSettings): Promise<void> {
    if (this.store === null) {
      return;
    }
    try {
      await this.store.put('voiceId', settings.voiceId);
      await this.store.put('speed', settings.speed);
      await this.store.put('pitch', settings.pitch);
      await this.store.put('volume', settings.volume);
      await this.store.put('useBreaks', settings.useBreaks);
      await this.store.put('paragraphPauseMs', settings.paragraphPauseMs);
      await this.store.put('sentencePauseMs', settings.sentencePauseMs);
      await this.store.put('commaPauseMs', settings.commaPauseMs);
      await this.store.put('skipBrackets', settings.skipBrackets);
      await this.store.put('skipCodeBlocks', settings.skipCodeBlocks);
      await this.store.put('expandNumbers', settings.expandNumbers);
      await this.store.put('correctPolyphone', settings.correctPolyphone);
      await this.store.put('cacheAudio', settings.cacheAudio);
      await this.store.put('keepPlayingInBackground', settings.keepPlayingInBackground);
      await this.store.put('sleepTimerMinutes', settings.sleepTimerMinutes);
      await this.store.flush();
    } catch (e) {
      console.error('[SettingsStore] 保存失败');
    }
  }

  /** 转成文本处理设置 */
  static toTextSettings(s: AppSettings): TextSettings {
    const t: TextSettings = TextSettings.default();
    t.skipBrackets = s.skipBrackets;
    t.skipCodeBlocks = s.skipCodeBlocks;
    t.expandNumbers = s.expandNumbers;
    t.correctPolyphone = s.correctPolyphone;
    t.paragraphPauseMs = s.paragraphPauseMs;
    t.sentencePauseMs = s.sentencePauseMs;
    t.commaPauseMs = s.commaPauseMs;
    return t;
  }
}
