/**
 * 播放器控制器：整个 App 的中枢。
 *
 * 一次"播一句"的完整链路：
 *   文本 → 断句单元 → SSML/韵律 → 查音频缓存
 *        ├─ 命中：直接用 AVPlayer 播缓存的 WAV（秒开，不占 NPU）
 *        └─ 未命中：Core Speech Kit 离线合成 PCM → 写成 WAV → 落缓存 → 播放
 *   AVPlayer 播完 → 插入该句的停顿 → 下一句
 * 同时后台预合成下一句，让切换几乎无感。
 */
import { common } from '@kit.AbilityKit';
import { fileIo } from '@kit.CoreFileKit';
import { media } from '@kit.MediaKit';

import { AppSettings, SettingsStore } from '../store/SettingsStore';
import { BookEntry, LibraryStore } from '../store/LibraryStore';
import { ParsedChapter } from '../parser/BookTypes';
import { TextPipeline } from '../text/TextPipeline';
import { Utterance } from '../text/Types';
import { SpeechAdjust, SsmlBuilder, VoiceProfile } from '../text/SsmlBuilder';
import { TtsEngine, TtsVoice, TtsVoices } from '../tts/TtsEngine';
import { WavCache } from '../tts/WavCache';
import { fileSize, joinPath } from '../util/FileUtil';

/** 播放器状态快照（推给 UI 刷新） */
export class PlayerSnapshot {
  state: string = 'idle'; // idle | loading | playing | paused | ended
  bookId: string = '';
  bookTitle: string = '';
  chapterTitle: string = '';
  currentText: string = '';
  chapterIndex: number = 0;
  chapterCount: number = 0;
  utteranceIndex: number = 0;
  utteranceCount: number = 0;
  progress: number = 0;
  speed: number = 1.0;
  voiceName: string = '';
  errorMessage: string = '';
  sleepRemainMs: number = 0;
}

/** 状态监听 */
export interface PlayerListener {
  onSnapshot(snapshot: PlayerSnapshot): void;
}

let sharedInstance: PlayerController | null = null;

export class PlayerController {
  private ctx: common.UIAbilityContext | null = null;
  private library: LibraryStore | null = null;
  private settingsStore: SettingsStore | null = null;
  private settings: AppSettings = new AppSettings();

  private tts: TtsEngine = new TtsEngine();
  private cache: WavCache = new WavCache();
  private player: media.AVPlayer | null = null;
  private playerFile: fileIo.File | null = null;

  private book: BookEntry | null = null;
  private chapters: ParsedChapter[] = [];
  private utteranceCache: Map<number, Utterance[]> = new Map<number, Utterance[]>();

  private chapterIndex: number = 0;
  private utteranceIndex: number = 0;
  private state: string = 'idle';
  private currentText: string = '';
  private errorMessage: string = '';
  private listener: PlayerListener | null = null;

  private synthChain: Promise<void> = Promise.resolve();
  private pendingResolve: ((pcm: ArrayBuffer) => void) | null = null;
  private pcmChunks: ArrayBuffer[] = [];

  private advanceTimer: number = -1;
  private sleepTimer: number = -1;
  private sleepDeadline: number = 0;
  private reqCounter: number = 0;

  static getInstance(): PlayerController {
    if (sharedInstance === null) {
      sharedInstance = new PlayerController();
    }
    return sharedInstance;
  }

  async init(ctx: common.UIAbilityContext, library: LibraryStore, settingsStore: SettingsStore): Promise<void> {
    this.ctx = ctx;
    this.library = library;
    this.settingsStore = settingsStore;
    this.settings = await settingsStore.load();
    this.cache.init(ctx.cacheDir);
    this.cache.setEnabled(this.settings.cacheAudio);
    const voice: TtsVoice = TtsVoices.byId(this.settings.voiceId);
    this.tts.setVoice(voice);
  }

  setListener(listener: PlayerListener | null): void {
    this.listener = listener;
    this.emit();
  }

  // ---------------------------------------------------------------- 书籍

  /** 载入一本书（不自动播放） */
  async loadBook(entry: BookEntry): Promise<void> {
    this.stopPlayer();
    this.book = entry;
    this.chapters = this.library !== null ? this.library.readChapters(entry.id) : [];
    this.utteranceCache.clear();
    this.chapterIndex = entry.lastChapter;
    this.utteranceIndex = entry.lastUtterance;
    if (this.chapterIndex >= this.chapters.length) {
      this.chapterIndex = 0;
      this.utteranceIndex = 0;
    }
    this.state = 'paused';
    this.errorMessage = '';
    this.emit();
  }

  currentBook(): BookEntry | null {
    return this.book;
  }

  chapterList(): ParsedChapter[] {
    return this.chapters;
  }

  currentChapterTitle(): string {
    if (this.chapterIndex >= 0 && this.chapterIndex < this.chapters.length) {
      return this.chapters[this.chapterIndex].title;
    }
    return '';
  }

  // ---------------------------------------------------------------- 播放控制

  /** 播放 / 继续 */
  async play(): Promise<void> {
    if (this.book === null) {
      return;
    }
    if (this.state === 'paused' && this.player !== null) {
      try {
        this.player.play();
        this.state = 'playing';
        this.emit();
        return;
      } catch (e) {
        // 播放失败则从头重来
      }
    }
    await this.speakCurrent();
  }

  pause(): void {
    if (this.player !== null) {
      try {
        this.player.pause();
      } catch (e) {
        console.warn('[Player] 暂停异常');
      }
    }
    this.state = 'paused';
    this.emit();
  }

  toggle(): void {
    if (this.state === 'playing') {
      this.pause();
    } else {
      this.play();
    }
  }

  stop(): void {
    this.stopPlayer();
    this.state = 'idle';
    this.emit();
  }

  /** 下一句 */
  async nextUtterance(): Promise<void> {
    this.utteranceIndex++;
    this.saveProgress();
    await this.speakCurrent();
  }

  /** 上一句 */
  async prevUtterance(): Promise<void> {
    this.utteranceIndex--;
    if (this.utteranceIndex < 0) {
      this.utteranceIndex = 0;
    }
    this.saveProgress();
    await this.speakCurrent();
  }

  /** 跳到指定章节 */
  async seekChapter(index: number): Promise<void> {
    if (this.chapters.length === 0) {
      return;
    }
    let target: number = index;
    if (target < 0) {
      target = 0;
    }
    if (target >= this.chapters.length) {
      target = this.chapters.length - 1;
    }
    this.stopPlayer();
    this.chapterIndex = target;
    this.utteranceIndex = 0;
    this.saveProgress();
    await this.speakCurrent();
  }

  async nextChapter(): Promise<void> {
    await this.seekChapter(this.chapterIndex + 1);
  }

  async prevChapter(): Promise<void> {
    await this.seekChapter(this.chapterIndex - 1);
  }

  /** 在本章内跳转百分比 */
  async seekInChapter(ratio: number): Promise<void> {
    const utterances: Utterance[] = this.utterancesOf(this.chapterIndex);
    if (utterances.length === 0) {
      return;
    }
    let idx: number = Math.floor(ratio * utterances.length);
    if (idx < 0) {
      idx = 0;
    }
    if (idx >= utterances.length) {
      idx = utterances.length - 1;
    }
    this.utteranceIndex = idx;
    this.saveProgress();
    await this.speakCurrent();
  }

  // ---------------------------------------------------------------- 设置

  async setVoice(voiceId: number): Promise<void> {
    this.settings.voiceId = voiceId;
    const voice: TtsVoice = TtsVoices.byId(voiceId);
    await this.tts.setVoice(voice);
    await this.persist();
    this.emit();
  }

  async setSpeed(speed: number): Promise<void> {
    let s: number = speed;
    if (s < 0.5) {
      s = 0.5;
    }
    if (s > 2.0) {
      s = 2.0;
    }
    this.settings.speed = s;
    await this.persist();
    this.emit();
  }

  async setVolume(volume: number): Promise<void> {
    this.settings.volume = volume;
    await this.persist();
  }

  async setSettingBool(key: string, value: boolean): Promise<void> {
    if (key === 'useBreaks') {
      this.settings.useBreaks = value;
    } else if (key === 'skipBrackets') {
      this.settings.skipBrackets = value;
    } else if (key === 'skipCodeBlocks') {
      this.settings.skipCodeBlocks = value;
    } else if (key === 'expandNumbers') {
      this.settings.expandNumbers = value;
    } else if (key === 'correctPolyphone') {
      this.settings.correctPolyphone = value;
    } else if (key === 'cacheAudio') {
      this.settings.cacheAudio = value;
      this.cache.setEnabled(value);
    } else if (key === 'keepPlayingInBackground') {
      this.settings.keepPlayingInBackground = value;
    }
    await this.persist();
    this.emit();
  }

  async setPauseLevel(key: string, value: number): Promise<void> {
    if (key === 'paragraphPauseMs') {
      this.settings.paragraphPauseMs = value;
    } else if (key === 'sentencePauseMs') {
      this.settings.sentencePauseMs = value;
    } else if (key === 'commaPauseMs') {
      this.settings.commaPauseMs = value;
    }
    await this.persist();
  }

  /** 睡眠定时（分钟，0 = 取消） */
  async setSleepTimer(minutes: number): Promise<void> {
    if (this.sleepTimer >= 0) {
      clearTimeout(this.sleepTimer);
      this.sleepTimer = -1;
    }
    this.settings.sleepTimerMinutes = minutes;
    if (minutes > 0) {
      this.sleepDeadline = Date.now() + minutes * 60 * 1000;
      this.sleepTimer = setTimeout((): void => {
        this.pause();
        this.sleepTimer = -1;
        this.sleepDeadline = 0;
        this.emit();
      }, minutes * 60 * 1000);
    } else {
      this.sleepDeadline = 0;
    }
    await this.persist();
    this.emit();
  }

  sleepRemainMs(): number {
    if (this.sleepDeadline <= 0) {
      return 0;
    }
    const remain: number = this.sleepDeadline - Date.now();
    return remain > 0 ? remain : 0;
  }

  // ---------------------------------------------------------------- 内部

  private voiceProfile(): VoiceProfile {
    const p: VoiceProfile = new VoiceProfile();
    p.speed = this.settings.speed;
    p.volume = this.settings.volume;
    p.pitch = this.settings.pitch;
    p.useBreaks = this.settings.useBreaks;
    return p;
  }

  /** 取某章的语句单元（带缓存） */
  private utterancesOf(chapterIndex: number): Utterance[] {
    if (chapterIndex < 0 || chapterIndex >= this.chapters.length) {
      return [];
    }
    const cached: Utterance[] | undefined = this.utteranceCache.get(chapterIndex);
    if (cached !== undefined) {
      return cached;
    }
    const chapter: ParsedChapter = this.chapters[chapterIndex];
    const textSettings = SettingsStore.toTextSettings(this.settings);
    const list: Utterance[] = TextPipeline.prepareChapter(chapter.title, chapter.content, textSettings);
    this.utteranceCache.set(chapterIndex, list);
    // 只保留最近 6 章的语句缓存，避免长书占内存
    if (this.utteranceCache.size > 6) {
      const oldest: number[] = [];
      this.utteranceCache.forEach((v: Utterance[], k: number) => {
        oldest.push(k);
      });
      oldest.sort((a: number, b: number): number => a - b);
      for (let i = 0; i < oldest.length - 6; i++) {
        this.utteranceCache.delete(oldest[i]);
      }
    }
    return list;
  }

  /** 朗读当前语句 */
  private async speakCurrent(): Promise<void> {
    if (this.book === null || this.chapters.length === 0) {
      return;
    }
    const utterances: Utterance[] = this.utterancesOf(this.chapterIndex);
    if (utterances.length === 0) {
      await this.seekChapter(this.chapterIndex + 1);
      return;
    }
    if (this.utteranceIndex >= utterances.length) {
      if (this.chapterIndex + 1 >= this.chapters.length) {
        this.state = 'ended';
        this.emit();
        return;
      }
      await this.seekChapter(this.chapterIndex + 1);
      return;
    }
    const utterance: Utterance = utterances[this.utteranceIndex];
    this.currentText = utterance.text;
    this.errorMessage = '';
    this.state = 'loading';
    this.emit();

    const profile: VoiceProfile = this.voiceProfile();
    const ssml: string = SsmlBuilder.build(utterance, profile);
    const adjust: SpeechAdjust = SsmlBuilder.adjust(utterance, profile);
    const key: string = WavCache.key(ssml, this.settings.voiceId, adjust.speed, adjust.pitch);

    if (!this.cache.has(key)) {
      const pcm: ArrayBuffer = await this.synthesize(ssml, adjust);
      if (pcm.byteLength === 0) {
        this.errorMessage = '语音合成失败，请检查系统语音引擎';
        this.state = 'paused';
        this.emit();
        return;
      }
      this.cache.write(key, pcm);
    }

    await this.playFile(this.cache.pathOf(key));
    this.prefetch(utterances, this.utteranceIndex + 1);
  }

  /** 预合成下一句（顺序执行，避免和当前合成抢引擎） */
  private prefetch(utterances: Utterance[], nextIndex: number): void {
    if (nextIndex >= utterances.length) {
      return;
    }
    const next: Utterance = utterances[nextIndex];
    const profile: VoiceProfile = this.voiceProfile();
    const ssml: string = SsmlBuilder.build(next, profile);
    const adjust: SpeechAdjust = SsmlBuilder.adjust(next, profile);
    const key: string = WavCache.key(ssml, this.settings.voiceId, adjust.speed, adjust.pitch);
    if (this.cache.has(key)) {
      return;
    }
    this.synthesize(ssml, adjust).then((pcm: ArrayBuffer): void => {
      if (pcm.byteLength > 0) {
        this.cache.write(key, pcm);
      }
    }).catch((): void => {
      console.warn('[Player] 预合成失败');
    });
  }

  /** 合成请求串行化 */
  private synthesize(ssml: string, adjust: SpeechAdjust): Promise<ArrayBuffer> {
    const task: Promise<ArrayBuffer> = this.synthChain.then((): Promise<ArrayBuffer> => {
      return this.synthesizeInner(ssml, adjust);
    });
    this.synthChain = task.then((): void => {
    }).catch((): void => {
    });
    return task;
  }

  private synthesizeInner(ssml: string, adjust: SpeechAdjust): Promise<ArrayBuffer> {
    return new Promise<ArrayBuffer>((resolve: (pcm: ArrayBuffer) => void, reject: (msg: string) => void): void => {
      if (!this.tts.isReady()) {
        const voice: TtsVoice = TtsVoices.byId(this.settings.voiceId);
        this.tts.init(voice, (code: number, message: string): void => {
          this.errorMessage = '语音引擎错误：' + message;
          this.emit();
        }).then((ok: boolean): void => {
          if (!ok) {
            reject('engine');
            return;
          }
          this.doSpeak(ssml, adjust, resolve, reject);
        });
        return;
      }
      this.doSpeak(ssml, adjust, resolve, reject);
    });
  }

  private doSpeak(ssml: string, adjust: SpeechAdjust,
    resolve: (pcm: ArrayBuffer) => void, reject: (msg: string) => void): void {
    this.pcmChunks = [];
    this.pendingResolve = resolve;
    const reqId: string = 'utt_' + (++this.reqCounter);
    this.tts.setListeners(
      (buffer: ArrayBuffer): void => {
        this.pcmChunks.push(buffer);
      },
      (requestId: string): void => {
        const chunks: ArrayBuffer[] = this.pcmChunks;
        this.pcmChunks = [];
        const total: number = chunks.reduce((sum: number, c: ArrayBuffer): number => sum + c.byteLength, 0);
        const merged: ArrayBuffer = new ArrayBuffer(total);
        const view: Uint8Array = new Uint8Array(merged);
        let offset: number = 0;
        for (let i = 0; i < chunks.length; i++) {
          view.set(new Uint8Array(chunks[i]), offset);
          offset += chunks[i].byteLength;
        }
        if (this.pendingResolve !== null) {
          this.pendingResolve = null;
          resolve(merged);
        }
      },
      (code: number, message: string): void => {
        this.pcmChunks = [];
        this.pendingResolve = null;
        reject(message);
      }
    );
    this.tts.speak(ssml, adjust, reqId);
  }

  /** 播放一个 WAV 文件 */
  private async playFile(path: string): Promise<void> {
    this.stopPlayer();
    try {
      const avPlayer: media.AVPlayer = media.createAVPlayer();
      this.player = avPlayer;
      avPlayer.on('stateChange', (state: string): void => {
        if (state === 'ended') {
          this.onUtteranceEnded();
        } else if (state === 'playing') {
          this.state = 'playing';
          this.emit();
        }
      });
      avPlayer.on('error', (): void => {
        this.errorMessage = '音频播放失败';
        this.state = 'paused';
        this.emit();
      });
      const size: number = fileSize(path);
      const file: fileIo.File = fileIo.openSync(path, fileIo.OpenMode.READ_ONLY);
      this.playerFile = file;
      avPlayer.fdSrc = { fd: file.fd, offset: 0, length: size };
      avPlayer.prepare();
      avPlayer.play();
      this.state = 'playing';
      this.emit();
    } catch (err) {
      this.errorMessage = '音频播放失败：' + (err as Error).message;
      this.state = 'paused';
      this.emit();
    }
  }

  /** 一句播完：插入停顿后进入下一句 */
  private onUtteranceEnded(): void {
    const utterances: Utterance[] = this.utterancesOf(this.chapterIndex);
    let pause: number = 200;
    if (this.utteranceIndex < utterances.length) {
      pause = utterances[this.utteranceIndex].pauseAfterMs;
    }
    if (this.advanceTimer >= 0) {
      clearTimeout(this.advanceTimer);
    }
    this.advanceTimer = setTimeout((): void => {
      this.advanceTimer = -1;
      this.utteranceIndex++;
      this.saveProgress();
      this.speakCurrent();
    }, pause);
  }

  private stopPlayer(): void {
    if (this.advanceTimer >= 0) {
      clearTimeout(this.advanceTimer);
      this.advanceTimer = -1;
    }
    if (this.player !== null) {
      try {
        this.player.stop();
        this.player.release();
      } catch (e) {
        console.warn('[Player] 释放播放器异常');
      }
      this.player = null;
    }
    if (this.playerFile !== null) {
      try {
        fileIo.closeSync(this.playerFile);
      } catch (e) {
        console.warn('[Player] 关闭文件异常');
      }
      this.playerFile = null;
    }
    this.tts.stop();
  }

  private saveProgress(): void {
    if (this.book === null || this.library === null) {
      return;
    }
    this.library.updateProgress(this.book.id, this.chapterIndex, this.utteranceIndex);
  }

  private async persist(): Promise<void> {
    if (this.settingsStore !== null) {
      await this.settingsStore.save(this.settings);
    }
  }

  /** 推状态给 UI */
  private emit(): void {
    if (this.listener === null) {
      return;
    }
    const s: PlayerSnapshot = new PlayerSnapshot();
    s.state = this.state;
    if (this.book !== null) {
      s.bookId = this.book.id;
      s.bookTitle = this.book.title;
    }
    s.chapterTitle = this.currentChapterTitle();
    s.currentText = this.currentText;
    s.chapterIndex = this.chapterIndex;
    s.chapterCount = this.chapters.length;
    s.utteranceIndex = this.utteranceIndex;
    s.utteranceCount = this.utterancesOf(this.chapterIndex).length;
    s.progress = this.progressValue();
    s.speed = this.settings.speed;
    s.voiceName = TtsVoices.byId(this.settings.voiceId).name;
    s.errorMessage = this.errorMessage;
    s.sleepRemainMs = this.sleepRemainMs();
    this.listener.onSnapshot(s);
  }

  private progressValue(): number {
    if (this.chapters.length === 0) {
      return 0;
    }
    const utterances: Utterance[] = this.utterancesOf(this.chapterIndex);
    const inChapter: number = utterances.length > 0 ? this.utteranceIndex / utterances.length : 0;
    const ratio: number = (this.chapterIndex + inChapter) / this.chapters.length;
    return Math.min(1, Math.max(0, ratio));
  }

  /** 释放全部资源 */
  async release(): Promise<void> {
    this.stopPlayer();
    await this.tts.destroyEngine();
    if (this.sleepTimer >= 0) {
      clearTimeout(this.sleepTimer);
      this.sleepTimer = -1;
    }
  }
}
