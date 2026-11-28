/**
 * ZIP 读取器（EPUB / DOCX 都是 ZIP 容器）。
 * 只做读取，依赖纯 TS 的 Inflate 解压器，不引入任何 native 依赖。
 */
import { inflateRaw } from '../util/Inflate';
import { ByteReader } from '../util/Bytes';

export class ZipEntry {
  name: string = '';
  method: number = 0;
  compressedSize: number = 0;
  size: number = 0;
  localHeaderOffset: number = 0;
  isDirectory: boolean = false;
}

const SIG_EOCD: number = 0x06054b50;
const SIG_CENTRAL: number = 0x02014b50;
const SIG_LOCAL: number = 0x04034b50;

export class ZipReader {
  private data: Uint8Array;
  private entries: ZipEntry[] = [];

  constructor(data: Uint8Array) {
    this.data = data;
  }

  /** 列出全部条目 */
  list(): ZipEntry[] {
    if (this.entries.length > 0) {
      return this.entries;
    }
    const eocd: number = this.findEocd();
    if (eocd < 0) {
      return this.entries;
    }
    const reader: ByteReader = new ByteReader(this.data);
    reader.seek(eocd + 10);
    const total: number = reader.readU16LE();
    reader.skip(4); // central dir size
    const cdOffset: number = reader.readU32LE();
    if (cdOffset <= 0 || cdOffset >= this.data.length) {
      return this.entries;
    }
    reader.seek(cdOffset);
    for (let i = 0; i < total; i++) {
      if (reader.position + 46 > this.data.length) {
        break;
      }
      const sig: number = reader.readU32LE();
      if (sig !== SIG_CENTRAL) {
        break;
      }
      reader.skip(2); // version made by
      reader.skip(2); // version needed
      reader.skip(2); // flags
      const method: number = reader.readU16LE();
      reader.skip(4); // time + date
      reader.skip(4); // crc
      const compSize: number = reader.readU32LE();
      const size: number = reader.readU32LE();
      const nameLen: number = reader.readU16LE();
      const extraLen: number = reader.readU16LE();
      reader.skip(2); // comment len
      reader.skip(2); // disk start
      reader.skip(2); // internal attrs
      reader.skip(4); // external attrs
      const localOffset: number = reader.readU32LE();
      const nameBytes: number[] = [];
      for (let k = 0; k < nameLen; k++) {
        nameBytes.push(reader.readU8());
      }
      reader.skip(extraLen);
      const name: string = decodeUtf8Bytes(nameBytes);
      const entry: ZipEntry = new ZipEntry();
      entry.name = name;
      entry.method = method;
      entry.compressedSize = compSize;
      entry.size = size;
      entry.localHeaderOffset = localOffset;
      entry.isDirectory = name.endsWith('/');
      this.entries.push(entry);
    }
    return this.entries;
  }

  /** 按名称查找条目（大小写不敏感） */
  find(name: string): ZipEntry | undefined {
    const all: ZipEntry[] = this.list();
    const lower: string = name.toLowerCase();
    for (let i = 0; i < all.length; i++) {
      if (all[i].name.toLowerCase() === lower) {
        return all[i];
      }
    }
    return undefined;
  }

  /** 按后缀查找第一个条目 */
  findBySuffix(suffix: string): ZipEntry | undefined {
    const all: ZipEntry[] = this.list();
    const lower: string = suffix.toLowerCase();
    for (let i = 0; i < all.length; i++) {
      if (all[i].name.toLowerCase().endsWith(lower)) {
        return all[i];
      }
    }
    return undefined;
  }

  /** 读取条目内容 */
  read(entry: ZipEntry): Uint8Array {
    const reader: ByteReader = new ByteReader(this.data);
    reader.seek(entry.localHeaderOffset);
    const sig: number = reader.readU32LE();
    if (sig !== SIG_LOCAL) {
      throw new Error('ZIP: 本地文件头损坏');
    }
    reader.skip(22); // version, flags, method, time, date, crc, compSize, size
    const nameLen: number = reader.readU16LE();
    const extraLen: number = reader.readU16LE();
    reader.skip(nameLen + extraLen);
    const dataStart: number = reader.position;
    if (entry.method === 0) {
      return this.data.slice(dataStart, dataStart + entry.size);
    }
    const compressed: Uint8Array = this.data.slice(dataStart, dataStart + entry.compressedSize);
    return inflateRaw(compressed);
  }

  /** 查找 EOCD 位置 */
  private findEocd(): number {
    const maxBack: number = Math.min(this.data.length, 66000);
    for (let i = this.data.length - 22; i >= this.data.length - maxBack; i--) {
      if (i < 0) {
        break;
      }
      const sig: number = (this.data[i] | (this.data[i + 1] << 8) | (this.data[i + 2] << 16) | (this.data[i + 3] << 24)) >>> 0;
      if (sig === SIG_EOCD) {
        return i;
      }
    }
    return -1;
  }
}

function decodeUtf8Bytes(bytes: number[]): string {
  const arr: Uint8Array = new Uint8Array(bytes.length);
  for (let i = 0; i < bytes.length; i++) {
    arr[i] = bytes[i];
  }
  // ZIP 文件名标记位在 flags 的第 11 位，这里直接按 UTF-8 解（EPUB/DOCX 规范要求 UTF-8）
  return utf8DecodeSafe(arr);
}

function utf8DecodeSafe(data: Uint8Array): string {
  let out: string = '';
  let i: number = 0;
  while (i < data.length) {
    const c: number = data[i];
    if (c < 0x80) {
      out += String.fromCharCode(c);
      i++;
      continue;
    }
    let extra: number = 0;
    let cp: number = 0;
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
    if (i + extra >= data.length) {
      out += '\uFFFD';
      break;
    }
    for (let k = 1; k <= extra; k++) {
      cp = (cp << 6) | (data[i + k] & 0x3f);
    }
    out += String.fromCodePoint(cp);
    i += extra + 1;
  }
  return out;
}
