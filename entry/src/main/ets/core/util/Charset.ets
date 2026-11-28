/**
 * 文本编码探测与解码。
 *
 * 中文 TXT / MOBI 常见 GBK、GB18030、UTF-8、UTF-16。
 * UTF-8 / UTF-16 走本文件内的纯 TS 实现；GBK 系列优先调用系统 util.TextDecoder
 * （系统内置 GBK 表，无需往应用包里塞几 MB 的码表）。
 */
import { util } from '@kit.ArkTS';
import { isValidUtf8, latin1Decode, utf16beDecode, utf16leDecode, utf8Decode } from './Bytes';

export const CHARSET_UTF8: string = 'utf-8';
export const CHARSET_UTF16LE: string = 'utf-16le';
export const CHARSET_UTF16BE: string = 'utf-16be';
export const CHARSET_GBK: string = 'gbk';
export const CHARSET_GB18030: string = 'gb18030';
export const CHARSET_BIG5: string = 'big5';

function tryDecodeWithSystem(data: Uint8Array, encoding: string): string {
  try {
    const decoder: util.TextDecoder = new util.TextDecoder(encoding);
    const text: string = decoder.decodeToString(data);
    return text;
  } catch (e) {
    return '';
  }
}

/** 判断是否为 UTF-8（含 BOM） */
function hasUtf8Bom(data: Uint8Array): boolean {
  return data.length >= 3 && data[0] === 0xef && data[1] === 0xbb && data[2] === 0xbf;
}

function hasUtf16LeBom(data: Uint8Array): boolean {
  return data.length >= 2 && data[0] === 0xff && data[1] === 0xfe;
}

function hasUtf16BeBom(data: Uint8Array): boolean {
  return data.length >= 2 && data[0] === 0xfe && data[1] === 0xff;
}

/**
 * 探测并解码文本，返回解码后的字符串。
 * 探测顺序：BOM → 严格 UTF-8 校验 → GBK → GB18030 → Big5。
 */
export function decodeTextAuto(data: Uint8Array): string {
  if (data.length === 0) {
    return '';
  }
  if (hasUtf8Bom(data)) {
    return utf8Decode(data.subarray(3));
  }
  if (hasUtf16LeBom(data)) {
    return utf16leDecode(data.subarray(2));
  }
  if (hasUtf16BeBom(data)) {
    return utf16beDecode(data.subarray(2));
  }
  // 采样前 64KB 做 UTF-8 严格校验（整文件可能很大）
  const sampleLen: number = Math.min(data.length, 65536);
  const sample: Uint8Array = data.subarray(0, sampleLen);
  if (isValidUtf8(sample)) {
    return utf8Decode(data);
  }
  let text: string = tryDecodeWithSystem(data, CHARSET_GBK);
  if (text.length > 0) {
    return text;
  }
  text = tryDecodeWithSystem(data, CHARSET_GB18030);
  if (text.length > 0) {
    return text;
  }
  text = tryDecodeWithSystem(data, CHARSET_BIG5);
  if (text.length > 0) {
    return text;
  }
  // 兜底：用 UTF-8 解码，非法字节替换
  return utf8Decode(data);
}

/** 按指定编码解码（供 MOBI 等已知编码的格式使用） */
export function decodeTextWith(data: Uint8Array, encoding: string): string {
  const enc: string = encoding.toLowerCase();
  if (enc === CHARSET_UTF8 || enc === 'utf8') {
    return hasUtf8Bom(data) ? utf8Decode(data.subarray(3)) : utf8Decode(data);
  }
  if (enc === CHARSET_UTF16LE || enc === 'utf-16') {
    return hasUtf16LeBom(data) ? utf16leDecode(data.subarray(2)) : utf16leDecode(data);
  }
  if (enc === CHARSET_UTF16BE) {
    return hasUtf16BeBom(data) ? utf16beDecode(data.subarray(2)) : utf16beDecode(data);
  }
  if (enc === 'latin1' || enc === 'cp1252' || enc === 'windows-1252' || enc === 'iso-8859-1') {
    return latin1Decode(data);
  }
  const text: string = tryDecodeWithSystem(data, enc);
  return text.length > 0 ? text : utf8Decode(data);
}
