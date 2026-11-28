/**
 * 字节流与字符编码基础工具（纯 TypeScript 实现，不依赖任何平台特有 API，
 * 保证 HarmonyOS 4.x / 5 / 6 / 7 上行为一致）。
 */

/** 可增长的输出缓冲区 */
export class ByteSink {
  private buf: Uint8Array;
  private len: number;

  constructor(initial: number = 4096) {
    this.buf = new Uint8Array(initial < 16 ? 16 : initial);
    this.len = 0;
  }

  private ensure(extra: number): void {
    if (this.len + extra <= this.buf.length) {
      return;
    }
    let cap: number = this.buf.length * 2;
    while (cap < this.len + extra) {
      cap *= 2;
    }
    const nb: Uint8Array = new Uint8Array(cap);
    nb.set(this.buf.subarray(0, this.len));
    this.buf = nb;
  }

  push(b: number): void {
    this.ensure(1);
    this.buf[this.len++] = b & 0xff;
  }

  pushBytes(src: Uint8Array, start: number, count: number): void {
    if (count <= 0) {
      return;
    }
    this.ensure(count);
    this.buf.set(src.subarray(start, start + count), this.len);
    this.len += count;
  }

  /** LZ77 回溯拷贝（允许重叠） */
  copyBack(dist: number, count: number): void {
    if (dist <= 0 || dist > this.len) {
      return;
    }
    this.ensure(count);
    let src: number = this.len - dist;
    for (let i = 0; i < count; i++) {
      this.buf[this.len++] = this.buf[src++];
    }
  }

  get length(): number {
    return this.len;
  }

  toUint8Array(): Uint8Array {
    return this.buf.slice(0, this.len);
  }
}

/** 顺序读取器 */
export class ByteReader {
  private data: Uint8Array;
  private pos: number;

  constructor(data: Uint8Array, start: number = 0) {
    this.data = data;
    this.pos = start;
  }

  get position(): number {
    return this.pos;
  }

  get length(): number {
    return this.data.length;
  }

  get remaining(): number {
    return this.data.length - this.pos;
  }

  seek(p: number): void {
    this.pos = p;
  }

  skip(n: number): void {
    this.pos += n;
  }

  readU8(): number {
    if (this.pos >= this.data.length) {
      throw new Error('ByteReader: 越界');
    }
    return this.data[this.pos++];
  }

  readU16LE(): number {
    return this.readU8() | (this.readU8() << 8);
  }

  readU16BE(): number {
    return (this.readU8() << 8) | this.readU8();
  }

  readU32LE(): number {
    return (this.readU8() | (this.readU8() << 8) | (this.readU8() << 16) | (this.readU8() << 24)) >>> 0;
  }

  readU32BE(): number {
    return ((this.readU8() << 24) | (this.readU8() << 16) | (this.readU8() << 8) | this.readU8()) >>> 0;
  }

  readBytes(n: number): Uint8Array {
    const end: number = Math.min(this.data.length, this.pos + n);
    const out: Uint8Array = this.data.slice(this.pos, end);
    this.pos = end;
    return out;
  }

  /** 从当前位置在 data 中查找 ASCII 关键字，返回索引或 -1 */
  indexOf(key: string, from: number = this.pos): number {
    const target: string = key;
    const n: number = this.data.length;
    const klen: number = target.length;
    for (let i = from; i <= n - klen; i++) {
      let hit: boolean = true;
      for (let j = 0; j < klen; j++) {
        if (this.data[i + j] !== target.charCodeAt(j)) {
          hit = false;
          break;
        }
      }
      if (hit) {
        return i;
      }
    }
    return -1;
  }
}

/** 把字节数组按 latin1 映射为字符串（每个字节对应一个字符，索引与字节一一对应） */
export function latin1Decode(data: Uint8Array): string {
  let out: string = '';
  const chunk: number = 8192;
  for (let i = 0; i < data.length; i += chunk) {
    let piece: string = '';
    const end: number = Math.min(data.length, i + chunk);
    for (let j = i; j < end; j++) {
      piece += String.fromCharCode(data[j]);
    }
    out += piece;
  }
  return out;
}

/** UTF-8 解码（非法字节以 U+FFFD 替换） */
export function utf8Decode(data: Uint8Array): string {
  let out: string = '';
  let i: number = 0;
  const n: number = data.length;
  while (i < n) {
    const c: number = data[i];
    if (c < 0x80) {
      out += String.fromCharCode(c);
      i++;
      continue;
    }
    let cp: number = 0;
    let extra: number = 0;
    if ((c & 0xe0) === 0xc0) {
      cp = c & 0x1f;
      extra = 1;
    } else if ((c & 0xf0) === 0xe0) {
      cp = c & 0x0f;
      extra = 2;
    } else if ((c & 0xf8) === 0xf0) {
      cp = c & 0x07;
      extra = 3;
    } else {
      out += '\uFFFD';
      i++;
      continue;
    }
    if (i + extra >= n) {
      out += '\uFFFD';
      break;
    }
    let valid: boolean = true;
    for (let k = 1; k <= extra; k++) {
      const cc: number = data[i + k];
      if ((cc & 0xc0) !== 0x80) {
        valid = false;
        break;
      }
      cp = (cp << 6) | (cc & 0x3f);
    }
    if (!valid) {
      out += '\uFFFD';
      i++;
      continue;
    }
    if (cp >= 0x10000) {
      const v: number = cp - 0x10000;
      out += String.fromCharCode(0xd800 + (v >> 10), 0xdc00 + (v & 0x3ff));
    } else {
      out += String.fromCharCode(cp);
    }
    i += extra + 1;
  }
  return out;
}

/** UTF-8 编码 */
export function utf8Encode(text: string): Uint8Array {
  const bytes: number[] = [];
  for (let i = 0; i < text.length; i++) {
    let cp: number = text.charCodeAt(i);
    if (cp >= 0xd800 && cp <= 0xdbff && i + 1 < text.length) {
      const next: number = text.charCodeAt(i + 1);
      if (next >= 0xdc00 && next <= 0xdfff) {
        cp = 0x10000 + ((cp - 0xd800) << 10) + (next - 0xdc00);
        i++;
      }
    }
    if (cp < 0x80) {
      bytes.push(cp);
    } else if (cp < 0x800) {
      bytes.push(0xc0 | (cp >> 6));
      bytes.push(0x80 | (cp & 0x3f));
    } else if (cp < 0x10000) {
      bytes.push(0xe0 | (cp >> 12));
      bytes.push(0x80 | ((cp >> 6) & 0x3f));
      bytes.push(0x80 | (cp & 0x3f));
    } else {
      bytes.push(0xf0 | (cp >> 18));
      bytes.push(0x80 | ((cp >> 12) & 0x3f));
      bytes.push(0x80 | ((cp >> 6) & 0x3f));
      bytes.push(0x80 | (cp & 0x3f));
    }
  }
  return new Uint8Array(bytes);
}

/** UTF-16LE 解码 */
export function utf16leDecode(data: Uint8Array): string {
  let out: string = '';
  for (let i = 0; i + 1 < data.length; i += 2) {
    out += String.fromCharCode(data[i] | (data[i + 1] << 8));
  }
  return out;
}

/** UTF-16BE 解码 */
export function utf16beDecode(data: Uint8Array): string {
  let out: string = '';
  for (let i = 0; i + 1 < data.length; i += 2) {
    out += String.fromCharCode((data[i] << 8) | data[i + 1]);
  }
  return out;
}

/** 严格校验是否为合法 UTF-8（用于编码探测） */
export function isValidUtf8(data: Uint8Array): boolean {
  let i: number = 0;
  const n: number = data.length;
  while (i < n) {
    const c: number = data[i];
    if (c < 0x80) {
      i++;
      continue;
    }
    let extra: number = 0;
    if ((c & 0xe0) === 0xc0) {
      extra = 1;
      if (c < 0xc2) {
        return false;
      }
    } else if ((c & 0xf0) === 0xe0) {
      extra = 2;
    } else if ((c & 0xf8) === 0xf0) {
      extra = 3;
      if (c > 0xf4) {
        return false;
      }
    } else {
      return false;
    }
    if (i + extra >= n) {
      return false;
    }
    for (let k = 1; k <= extra; k++) {
      if ((data[i + k] & 0xc0) !== 0x80) {
        return false;
      }
    }
    // 代理区与过长编码检查
    if (extra === 2 && c === 0xe0 && data[i + 1] < 0xa0) {
      return false;
    }
    if (extra === 3 && c === 0xf0 && data[i + 1] < 0x90) {
      return false;
    }
    i += extra + 1;
  }
  return true;
}

/** 十六进制字符串（调试用） */
export function toHex(data: Uint8Array, max: number = 64): string {
  let out: string = '';
  const n: number = Math.min(data.length, max);
  for (let i = 0; i < n; i++) {
    const h: string = data[i].toString(16);
    out += h.length === 1 ? '0' + h : h;
  }
  return out;
}
