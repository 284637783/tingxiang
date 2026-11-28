/**
 * 路径工具：EPUB 内部使用相对路径 + URI 编码，这里做解析与归一化。
 */

const HEX: string = '0123456789ABCDEF';

function percentDecode(text: string): string {
  let out: string = '';
  for (let i = 0; i < text.length; i++) {
    const ch: string = text.charAt(i);
    if (ch === '%' && i + 2 < text.length) {
      const h1: string = text.charAt(i + 1);
      const h2: string = text.charAt(i + 2);
      const v1: number = HEX.indexOf(h1.toUpperCase());
      const v2: number = HEX.indexOf(h2.toUpperCase());
      if (v1 >= 0 && v2 >= 0) {
        out += String.fromCharCode(v1 * 16 + v2);
        i += 2;
        continue;
      }
    }
    out += ch;
  }
  return out;
}

/** 去掉 #fragment 与查询串 */
export function stripFragment(href: string): string {
  const hash: number = href.indexOf('#');
  let h: string = hash >= 0 ? href.substring(0, hash) : href;
  const q: number = h.indexOf('?');
  if (q >= 0) {
    h = h.substring(0, q);
  }
  return percentDecode(h);
}

/** 取目录部分（最后一个 / 之前） */
export function dirOf(path: string): string {
  const idx: number = path.lastIndexOf('/');
  return idx < 0 ? '' : path.substring(0, idx);
}

/** 归一化路径：解析 . 与 .. */
export function normalizePath(path: string): string {
  const parts: string[] = path.split('/');
  const out: string[] = [];
  for (let i = 0; i < parts.length; i++) {
    const p: string = parts[i];
    if (p === '' && i === 0) {
      continue;
    }
    if (p === '.' || p === '') {
      continue;
    }
    if (p === '..') {
      if (out.length > 0) {
        out.pop();
      }
      continue;
    }
    out.push(p);
  }
  return out.join('/');
}

/** 相对于 baseDir 解析 href */
export function resolvePath(baseDir: string, href: string): string {
  const clean: string = stripFragment(href);
  if (clean.startsWith('/')) {
    return normalizePath(clean.substring(1));
  }
  if (baseDir.length === 0) {
    return normalizePath(clean);
  }
  return normalizePath(baseDir + '/' + clean);
}

/** 取文件扩展名（小写，不含点） */
export function extensionOf(fileName: string): string {
  const idx: number = fileName.lastIndexOf('.');
  if (idx < 0 || idx === fileName.length - 1) {
    return '';
  }
  return fileName.substring(idx + 1).toLowerCase();
}

/** 取不含扩展名的文件名 */
export function baseNameOf(fileName: string): string {
  const idx: number = fileName.lastIndexOf('.');
  return idx > 0 ? fileName.substring(0, idx) : fileName;
}
