/**
 * 解析器注册表：按扩展名 / 文件特征选择解析器。
 */
import { ParsedBook } from './BookTypes';
import { EpubParser } from './EpubParser';
import { TxtParser } from './TxtParser';
import { PdfParser } from './PdfParser';
import { MobiParser } from './MobiParser';
import { DocxParser } from './DocxParser';
import { Fb2Parser } from './Fb2Parser';
import { extensionOf } from './PathUtil';
import { latin1Decode } from '../util/Bytes';

export class ParserRegistry {
  /** 支持的扩展名 */
  static supportedExtensions(): string[] {
    return ['epub', 'txt', 'pdf', 'mobi', 'azw', 'azw3', 'prc', 'docx', 'fb2'];
  }

  /**
   * 解析电子书。
   * @param data 文件内容
   * @param fileName 原始文件名（用于取扩展名与兜底书名）
   */
  static parse(data: Uint8Array, fileName: string): ParsedBook {
    const format: string = ParserRegistry.detectFormat(data, fileName);
    switch (format) {
      case 'epub':
        return EpubParser.parse(data, fileName);
      case 'pdf':
        return PdfParser.parse(data, fileName);
      case 'mobi':
        return MobiParser.parse(data, fileName);
      case 'docx':
        return DocxParser.parse(data, fileName);
      case 'fb2':
        return Fb2Parser.parse(data, fileName);
      case 'txt':
      default:
        return TxtParser.parse(data, fileName);
    }
  }

  /** 识别格式：先看扩展名，再看文件特征 */
  static detectFormat(data: Uint8Array, fileName: string): string {
    const ext: string = extensionOf(fileName);
    if (ParserRegistry.supportedExtensions().indexOf(ext) >= 0) {
      // 二进制特征与扩展名冲突时以特征为准
      const sniffed: string = ParserRegistry.sniff(data);
      if (sniffed.length > 0 && sniffed !== 'txt' && sniffed !== ext && sniffed !== 'mobi' &&
        !(ext === 'azw' || ext === 'azw3' || ext === 'prc') && sniffed !== 'docx') {
        return sniffed;
      }
      return ext;
    }
    const sniffed: string = ParserRegistry.sniff(data);
    return sniffed.length > 0 ? sniffed : 'txt';
  }

  /** 文件特征嗅探 */
  static sniff(data: Uint8Array): string {
    if (data.length < 4) {
      return '';
    }
    // ZIP 容器
    if (data[0] === 0x50 && data[1] === 0x4b) {
      const head: string = latin1Decode(data.subarray(0, Math.min(data.length, 4096)));
      if (head.indexOf('META-INF/container.xml') >= 0 || head.toLowerCase().indexOf('mimetypeapplication/epub+zip') >= 0) {
        return 'epub';
      }
      if (head.indexOf('word/') >= 0) {
        return 'docx';
      }
      return 'epub';
    }
    // PDF
    if (data[0] === 0x25 && data[1] === 0x50 && data[2] === 0x44 && data[3] === 0x46) {
      return 'pdf';
    }
    // MOBI / AZW
    if (data.length > 68) {
      const creator: string = latin1Decode(data.subarray(64, 68));
      if (creator === 'MOBI') {
        return 'mobi';
      }
    }
    // FB2
    if (data.length > 32) {
      const head: string = latin1Decode(data.subarray(0, Math.min(data.length, 512))).trim();
      if (head.startsWith('<?xml') && head.indexOf('<FictionBook') >= 0) {
        return 'fb2';
      }
      if (head.startsWith('<FictionBook')) {
        return 'fb2';
      }
    }
    return '';
  }
}
