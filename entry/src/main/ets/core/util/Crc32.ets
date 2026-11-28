/**
 * CRC32（IEEE 多项式），用于生成 TTS 音频缓存文件名等场景。
 */
const TABLE: number[] = (() => {
  const table: number[] = new Array(256);
  for (let n = 0; n < 256; n++) {
    let c: number = n;
    for (let k = 0; k < 8; k++) {
      c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1);
    }
    table[n] = c >>> 0;
  }
  return table;
})();

export function crc32(data: Uint8Array): number {
  let crc: number = 0xffffffff;
  for (let i = 0; i < data.length; i++) {
    crc = TABLE[(crc ^ data[i]) & 0xff] ^ (crc >>> 8);
  }
  return (crc ^ 0xffffffff) >>> 0;
}

export function crc32String(text: string): number {
  let crc: number = 0xffffffff;
  for (let i = 0; i < text.length; i++) {
    const c: number = text.charCodeAt(i) & 0xff;
    crc = TABLE[(crc ^ c) & 0xff] ^ (crc >>> 8);
  }
  return (crc ^ 0xffffffff) >>> 0;
}

/** 32 位十六进制字符串 */
export function hex32(value: number): string {
  const s: string = (value >>> 0).toString(16);
  return s.length >= 8 ? s : '0000000'.substring(0, 8 - s.length) + s;
}
