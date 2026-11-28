/**
 * 文件读写工具（沙箱内）。
 */
import { fileIo } from '@kit.CoreFileKit';

/** 读取整个文件为字节数组 */
export function readFileBytes(path: string): Uint8Array {
  const file: fileIo.File = fileIo.openSync(path, fileIo.OpenMode.READ_ONLY);
  try {
    const stat: fileIo.Stat = fileIo.statSync(file.fd);
    const size: number = stat.size;
    if (size <= 0) {
      return new Uint8Array(0);
    }
    const buffer: ArrayBuffer = new ArrayBuffer(size);
    const view: Uint8Array = new Uint8Array(buffer);
    let offset: number = 0;
    while (offset < size) {
      const read: number = fileIo.readSync(file.fd, buffer, { offset: offset, length: size - offset });
      if (read <= 0) {
        break;
      }
      offset += read;
    }
    return offset === size ? view : view.subarray(0, offset);
  } finally {
    fileIo.closeSync(file);
  }
}

/** 写入字节数组 */
export function writeFileBytes(path: string, data: Uint8Array): void {
  const file: fileIo.File = fileIo.openSync(path,
    fileIo.OpenMode.READ_WRITE | fileIo.OpenMode.CREATE | fileIo.OpenMode.TRUNC);
  try {
    if (data.length > 0) {
      fileIo.writeSync(file.fd, data.buffer as ArrayBuffer);
    }
  } finally {
    fileIo.closeSync(file);
  }
}

/** 写入文本（UTF-8） */
export function writeTextFile(path: string, text: string): void {
  const bytes: Uint8Array = new Uint8Array(text.length * 3);
  let len: number = 0;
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
      bytes[len++] = cp;
    } else if (cp < 0x800) {
      bytes[len++] = 0xc0 | (cp >> 6);
      bytes[len++] = 0x80 | (cp & 0x3f);
    } else if (cp < 0x10000) {
      bytes[len++] = 0xe0 | (cp >> 12);
      bytes[len++] = 0x80 | ((cp >> 6) & 0x3f);
      bytes[len++] = 0x80 | (cp & 0x3f);
    } else {
      bytes[len++] = 0xf0 | (cp >> 18);
      bytes[len++] = 0x80 | ((cp >> 12) & 0x3f);
      bytes[len++] = 0x80 | ((cp >> 6) & 0x3f);
      bytes[len++] = 0x80 | (cp & 0x3f);
    }
  }
  writeFileBytes(path, bytes.subarray(0, len));
}

/** 读取文本文件 */
export function readTextFile(path: string): string {
  const bytes: Uint8Array = readFileBytes(path);
  let out: string = '';
  for (let i = 0; i < bytes.length; i++) {
    out += String.fromCharCode(bytes[i]);
  }
  return out;
}

/** 文件是否存在 */
export function fileExists(path: string): boolean {
  try {
    fileIo.accessSync(path);
    return true;
  } catch (e) {
    return false;
  }
}

/** 文件大小 */
export function fileSize(path: string): number {
  try {
    const stat: fileIo.Stat = fileIo.statSync(path);
    return stat.size;
  } catch (e) {
    return 0;
  }
}

/** 确保目录存在（逐级创建） */
export function ensureDir(path: string): void {
  if (path.length === 0 || fileExists(path)) {
    return;
  }
  const parts: string[] = path.split('/');
  let current: string = '';
  for (let i = 0; i < parts.length; i++) {
    if (parts[i].length === 0) {
      continue;
    }
    current = current.length === 0 ? '/' + parts[i] : current + '/' + parts[i];
    try {
      fileIo.mkdirSync(current);
    } catch (e) {
      // 已存在则忽略
    }
  }
}

/** 复制文件 */
export function copyFile(src: string, dest: string): void {
  const dir: string = dest.substring(0, dest.lastIndexOf('/'));
  ensureDir(dir);
  fileIo.copyFileSync(src, dest);
}

/** 删除文件（失败不抛异常） */
export function deleteFile(path: string): void {
  try {
    fileIo.unlinkSync(path);
  } catch (e) {
    console.warn('[FileUtil] 删除失败：' + path);
  }
}

/** 列出目录下所有文件名 */
export function listFiles(dir: string): string[] {
  const out: string[] = [];
  try {
    const names: string[] = fileIo.listFile(dir);
    for (let i = 0; i < names.length; i++) {
      out.push(names[i]);
    }
  } catch (e) {
    console.warn('[FileUtil] 列目录失败：' + dir);
  }
  return out;
}

/** 路径拼接 */
export function joinPath(dir: string, name: string): string {
  if (dir.endsWith('/')) {
    return dir + name;
  }
  return dir + '/' + name;
}

/** 取文件名（不含目录） */
export function fileNameOf(path: string): string {
  const idx: number = path.lastIndexOf('/');
  return idx < 0 ? path : path.substring(idx + 1);
}

/** 取目录名 */
export function dirNameOf(path: string): string {
  const idx: number = path.lastIndexOf('/');
  return idx <= 0 ? '/' : path.substring(0, idx);
}
