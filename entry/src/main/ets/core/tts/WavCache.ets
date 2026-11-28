/**
 * 合成音频缓存（WAV）。
 *
 * 同一句文本 + 同一发音人 + 同一语速音调，只合成一次；
 * 之后直接读文件播放：秒开、不占 NPU、彻底不碰网络。
 */
import { crc32String, hex32 } from '../util/Crc32';
import { ensureDir, fileExists, joinPath, readFileBytes, writeFileBytes } from '../util/FileUtil';

export class WavCache {
  private dir: string = '';
  private enabled: boolean = true;

  /** 初始化缓存目录 */
  init(cacheRoot: string): void {
    this.dir = joinPath(cacheRoot, 'tts');
    ensureDir(this.dir);
  }

  setEnabled(enabled: boolean): void {
    this.enabled = enabled;
  }

  /** 计算缓存键 */
  static key(text: string, voiceId: number, speed: number, pitch: number): string {
    const raw: string = voiceId + '|' + speed.toFixed(2) + '|' + pitch.toFixed(2) + '|' + text;
    return hex32(crc32String(raw)) + '_' + text.length.toString(36);
  }

  /** 缓存文件路径 */
  pathOf(key: string): string {
    return joinPath(this.dir, key + '.wav');
  }

  has(key: string): boolean {
    return this.enabled && fileExists(this.pathOf(key));
  }

  /** 读取缓存的 PCM 数据（跳过 44 字节 WAV 头） */
  read(key: string): ArrayBuffer | null {
    if (!this.has(key)) {
      return null;
    }
    try {
      const bytes: Uint8Array = readFileBytes(this.pathOf(key));
      if (bytes.length <= 44) {
        return null;
      }
      return bytes.slice(44).buffer as ArrayBuffer;
    } catch (e) {
      console.warn('[WavCache] 读取缓存失败');
      return null;
  }

  /** 写入缓存 */
  write(key: string, pcm: ArrayBuffer): void {
    if (!this.enabled || pcm.byteLength === 0) {
      return;
    }
    try {
      const wav: Uint8Array = WavCache.buildWav(pcm);
      writeFileBytes(this.pathOf(key), wav);
    } catch (e) {
      console.warn('[WavCache] 写入缓存失败');
    }
  }

  /** PCM → WAV（44 字节标准头，16bit 单声道 24kHz） */
  static buildWav(pcm: ArrayBuffer): Uint8Array {
    const dataSize: number = pcm.byteLength;
    const out: Uint8Array = new Uint8Array(44 + dataSize);
    const view: DataView = new DataView(out.buffer);
    const writeStr: (offset: number, s: string) => void = (offset: number, s: string): void => {
      for (let i = 0; i < s.length; i++) {
        out[offset + i] = s.charCodeAt(i);
      }
    };
    writeStr(0, 'RIFF');
    view.setUint32(4, 36 + dataSize, true);
    writeStr(8, 'WAVE');
    writeStr(12, 'fmt ');
    view.setUint32(16, 16, true);          // fmt chunk size
    view.setUint16(20, 1, true);           // PCM
    view.setUint16(22, 1, true);           // 单声道
    view.setUint32(24, 24000, true);       // 采样率
    view.setUint32(28, 24000 * 2, true);   // 字节率
    view.setUint16(32, 2, true);           // 块对齐
    view.setUint16(34, 16, true);          // 位深
    writeStr(36, 'data');
    view.setUint32(40, dataSize, true);
    out.set(new Uint8Array(pcm), 44);
    return out;
  }

  /** 清理缓存目录 */
  clear(): void {
    // 由 FileUtil 的目录遍历实现，这里留空以便后续扩展
  }
}
