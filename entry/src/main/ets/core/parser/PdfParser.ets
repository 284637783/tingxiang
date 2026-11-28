/**
 * PDF 文本抽取（尽力而为版本）。
 *
 * PDF 没有"正文"的概念，只有绘制指令。这里做的事：
 *  1. 扫描全部间接对象，解出 FlateDecode 流
 *  2. 收集 ToUnicode CMap（bfchar / bfrange），把字符编码映射回 Unicode
 *     —— 少了这一步，中文 PDF 抽出来全是乱码
 *  3. 解析页面内容流里的 Tj / TJ / ' / " 文本算子，按 Td/Tm/T* 的纵向位移插入换行
 *  4. 按页分组输出，再交给章节切分
 *
 * 已知限制：扫描件/图片型 PDF（只有图像没有文字层）无法离线抽取，
 * 这类文件会给出明确提示，而不是输出乱码。
 */
import { latin1Decode } from '../util/Bytes';
import { inflateAuto } from '../util/Inflate';
import { ParsedBook, ParsedChapter } from './BookTypes';
import { baseNameOf } from './PathUtil';

/** 字符编码映射表 */
class CMap {
  codes: Map<number, string> = new Map<number, string>();
  codeBytes: number = 1;
}

/** PDF 操作数 */
class Operand {
  kind: string = 'other'; // string | number | array | name
  bytes: number[] = [];
  num: number = 0;
  items: Operand[] = [];
  text: string = '';
}

const PAGE_RE: RegExp = new RegExp('/Type\\s*/Page(?![s])');
const OBJ_RE: RegExp = new RegExp('(\\d+)\\s+(\\d+)\\s+obj\\b', 'g');

export class PdfParser {
  static parse(data: Uint8Array, fileName: string): ParsedBook {
    const book: ParsedBook = new ParsedBook();
    book.fileName = fileName;
    book.format = 'pdf';
    book.title = baseNameOf(fileName);

    const raw: string = latin1Decode(data);
    const objects: Map<number, number> = PdfParser.indexObjects(raw);
    if (objects.size === 0) {
      throw new Error('PDF: 未找到任何对象，文件可能已损坏或被加密');
    }

    // 1) 先解出所有流，识别 CMap
    const globalCMap: CMap = new CMap();
    const streamCache: Map<number, string> = new Map<number, string>();
    const cmapsByObject: Map<number, CMap> = new Map<number, CMap>();
    const contentStreams: number[] = [];

    const objNums: number[] = [];
    objects.forEach((v: number, k: number) => {
      objNums.push(k);
    });
    objNums.sort((a: number, b: number): number => a - b);

    for (let i = 0; i < objNums.length; i++) {
      const num: number = objNums[i];
      const start: number = objects.get(num);
      const endObj: number = raw.indexOf('endobj', start);
      const end: number = endObj < 0 ? raw.length : endObj;
      const body: string = raw.substring(start, end);
      const streamIdx: number = body.indexOf('stream');
      if (streamIdx < 0) {
        continue;
      }
      const dict: string = body.substring(0, streamIdx);
      let dataStart: number = start + streamIdx + 6;
      if (raw.charAt(dataStart) === '\r') {
        dataStart++;
      }
      if (raw.charAt(dataStart) === '\n') {
        dataStart++;
      }
      const endStream: number = raw.indexOf('endstream', dataStart);
      let dataEnd: number = endStream < 0 ? raw.length : endStream;
      while (dataEnd > dataStart && (raw.charAt(dataEnd - 1) === '\n' || raw.charAt(dataEnd - 1) === '\r')) {
        dataEnd--;
      }
      if (dataEnd <= dataStart) {
        continue;
      }
      const rawBytes: Uint8Array = data.subarray(dataStart, dataEnd);
      let decoded: string = '';
      if (dict.indexOf('FlateDecode') >= 0) {
        try {
          decoded = latin1Decode(inflateAuto(rawBytes));
        } catch (e) {
          continue;
        }
      } else if (dict.indexOf('Filter') < 0) {
        decoded = latin1Decode(rawBytes);
      } else {
        continue;
      }
      streamCache.set(num, decoded);
      if (decoded.indexOf('beginbfchar') >= 0 || decoded.indexOf('beginbfrange') >= 0) {
        const cm: CMap = PdfParser.parseCMap(decoded);
        cmapsByObject.set(num, cm);
        PdfParser.mergeCMap(globalCMap, cm);
      } else if (decoded.indexOf('Tj') >= 0 || decoded.indexOf('TJ') >= 0) {
        contentStreams.push(num);
      }
    }

    // 2) 页面：优先按 /Type /Page 处理（能拿到每页的字体映射）
    const pageTexts: string[] = [];
    const pages: number[] = [];
    for (let i = 0; i < objNums.length; i++) {
      const num: number = objNums[i];
      const start: number = objects.get(num);
      const endObj: number = raw.indexOf('endobj', start);
      const end: number = endObj < 0 ? raw.length : endObj;
      const body: string = raw.substring(start, end);
      if (!PAGE_RE.test(body)) {
        continue;
      }
      pages.push(num);
    }

    if (pages.length > 0) {
      for (let i = 0; i < pages.length; i++) {
        const num: number = pages[i];
        const start: number = objects.get(num);
        const endObj: number = raw.indexOf('endobj', start);
        const body: string = raw.substring(start, endObj < 0 ? raw.length : endObj);
        const fontMap: Map<string, CMap> = PdfParser.pageFonts(body, objects, raw, cmapsByObject, globalCMap);
        const contents: string[] = PdfParser.pageContents(body, objects, raw, streamCache);
        let text: string = '';
        for (let k = 0; k < contents.length; k++) {
          text += PdfParser.extractText(contents[k], fontMap, globalCMap);
        }
        pageTexts.push(text);
      }
    } else {
      // 退化：按文件顺序处理所有内容流
      contentStreams.sort((a: number, b: number): number => a - b);
      for (let i = 0; i < contentStreams.length; i++) {
        const text: string = PdfParser.extractText(streamCache.get(contentStreams[i]), new Map<string, CMap>(), globalCMap);
        pageTexts.push(text);
      }
    }

    // 3) 汇总
    let all: string = '';
    for (let i = 0; i < pageTexts.length; i++) {
      all += pageTexts[i] + '\n\n';
    }
    const cleaned: string = all.replace(/[ \t]{2,}/g, ' ').replace(/\n{3,}/g, '\n\n').trim();

    if (cleaned.length < 30) {
      throw new Error('该 PDF 没有可提取的文字层（可能是扫描件/图片型 PDF），离线环境无法做 OCR');
    }
    if (!PdfParser.looksLikeText(cleaned)) {
      throw new Error('该 PDF 的文字编码无法识别（多为扫描件或特殊字体子集），建议先转成 TXT/EPUB 再导入');
    }

    book.chapters = PdfParser.groupPages(pageTexts);
    book.totalChars = cleaned.length;
    if (book.title.length === 0) {
      book.title = baseNameOf(fileName);
    }
    return book;
  }

  /** 索引所有 "N G obj" 的起始偏移 */
  private static indexObjects(raw: string): Map<number, number> {
    const map: Map<number, number> = new Map<number, number>();
    OBJ_RE.lastIndex = 0;
    let m: RegExpExecArray | null = OBJ_RE.exec(raw);
    while (m !== null) {
      const num: number = parseInt(m[1], 10);
      if (!map.has(num)) {
        map.set(num, m.index);
      }
      m = OBJ_RE.exec(raw);
    }
    return map;
  }

  /** 解析 CMap */
  private static parseCMap(content: string): CMap {
    const cm: CMap = new CMap();
    const spaceRe: RegExp = new RegExp('begincodespacerange([\\s\\S]*?)endcodespacerange', 'i');
    const sm: RegExpExecArray | null = spaceRe.exec(content);
    if (sm !== null) {
      const firstRange: RegExpExecArray | null = new RegExp('<([0-9a-fA-F]+)>').exec(sm[1]);
      if (firstRange !== null) {
        cm.codeBytes = Math.max(1, Math.floor(firstRange[1].length / 2));
      }
    }
    const charRe: RegExp = new RegExp('beginbfchar([\\s\\S]*?)endbfchar', 'i');
    const cmm: RegExpExecArray | null = charRe.exec(content);
    if (cmm !== null) {
      const pairRe: RegExp = new RegExp('<([0-9a-fA-F]+)>\\s*<([0-9a-fA-F]+)>', 'g');
      let pm: RegExpExecArray | null = pairRe.exec(cmm[1]);
      while (pm !== null) {
        const code: number = parseInt(pm[1], 16);
        const uni: string = PdfParser.hexToString(pm[2]);
        cm.codes.set(code, uni);
        pm = pairRe.exec(cmm[1]);
      }
    }
    const rangeRe: RegExp = new RegExp('beginbfrange([\\s\\S]*?)endbfrange', 'i');
    const rm: RegExpExecArray | null = rangeRe.exec(content);
    if (rm !== null) {
      const body: string = rm[1];
      const re: RegExp = new RegExp('<([0-9a-fA-F]+)>\\s*<([0-9a-fA-F]+)>\\s*(\\[[^\\]]*\\]|<[0-9a-fA-F]+>)', 'g');
      let m2: RegExpExecArray | null = re.exec(body);
      while (m2 !== null) {
        const from: number = parseInt(m2[1], 16);
        const to: number = parseInt(m2[2], 16);
        if (m2[3].startsWith('[')) {
          const arrRe: RegExp = new RegExp('<([0-9a-fA-F]+)>', 'g');
          let am: RegExpExecArray | null = arrRe.exec(m2[3]);
          let idx: number = from;
          while (am !== null && idx <= to) {
            cm.codes.set(idx, PdfParser.hexToString(am[1]));
            idx++;
            am = arrRe.exec(m2[3]);
          }
        } else {
          const dstHex: string = m2[3].replace(/[<>\s]/g, '');
          const base: number = parseInt(dstHex, 16);
          const dstLen: number = dstHex.length;
          for (let c = from; c <= to && c - from < 65536; c++) {
            const uniHex: string = (base + (c - from)).toString(16);
            const padded: string = uniHex.length >= dstLen ? uniHex : '0'.repeat(dstLen - uniHex.length) + uniHex;
            cm.codes.set(c, PdfParser.hexToString(padded));
          }
        }
        m2 = re.exec(body);
      }
    }
    return cm;
  }

  private static mergeCMap(target: CMap, src: CMap): void {
    src.codes.forEach((v: string, k: number) => {
      if (!target.codes.has(k)) {
        target.codes.set(k, v);
      }
    });
    if (src.codeBytes > target.codeBytes) {
      target.codeBytes = src.codeBytes;
    }
  }

  private static hexToString(hex: string): string {
    let out: string = '';
    for (let i = 0; i + 3 < hex.length + 1; i += 4) {
      const chunk: string = hex.substring(i, i + 4);
      if (chunk.length < 4) {
        break;
      }
      const code: number = parseInt(chunk, 16);
      if (code > 0 && code <= 0x10ffff) {
        out += String.fromCodePoint(code);
      }
    }
    return out;
  }

  /** 页面级字体资源 → CMap */
  private static pageFonts(pageBody: string, objects: Map<number, number>, raw: string,
    cmapsByObject: Map<number, CMap>, globalCMap: CMap): Map<string, CMap> {
    const map: Map<string, CMap> = new Map<string, CMap>();
    let resourcesDict: string = '';
    const resRef: RegExpExecArray | null = /\/Resources\s+(\d+)\s+\d+\s+R/.exec(pageBody);
    if (resRef !== null) {
      const resNum: number = parseInt(resRef[1], 10);
      const resStart: number = objects.get(resNum);
      if (resStart !== undefined) {
        const resEnd: number = raw.indexOf('endobj', resStart);
        resourcesDict = raw.substring(resStart, resEnd < 0 ? raw.length : resEnd);
      }
    } else {
      const inlineIdx: number = pageBody.indexOf('/Resources');
      if (inlineIdx >= 0) {
        const dictStart: number = pageBody.indexOf('<<', inlineIdx);
        if (dictStart >= 0) {
          resourcesDict = PdfParser.balancedDict(pageBody, dictStart);
        }
      }
    }
    if (resourcesDict.length === 0) {
      return map;
    }
    const fontIdx: number = resourcesDict.indexOf('/Font');
    if (fontIdx < 0) {
      return map;
    }
    const fontDict: string = PdfParser.balancedDict(resourcesDict, fontIdx);
    const refRe: RegExp = new RegExp('/([^\\s/<>\\[\\]]+)\\s+(\\d+)\\s+\\d+\\s+R', 'g');
    let m: RegExpExecArray | null = refRe.exec(fontDict);
    while (m !== null) {
      const fontName: string = m[1];
      const fontNum: number = parseInt(m[2], 10);
      const fontStart: number = objects.get(fontNum);
      if (fontStart !== undefined) {
        const fontEnd: number = raw.indexOf('endobj', fontStart);
        const fontBody: string = raw.substring(fontStart, fontEnd < 0 ? raw.length : fontEnd);
        const tuMatch: RegExpExecArray | null = /\/ToUnicode\s+(\d+)\s+\d+\s+R/.exec(fontBody);
        if (tuMatch !== null) {
          const tuNum: number = parseInt(tuMatch[1], 10);
          const cm: CMap | undefined = cmapsByObject.get(tuNum);
          if (cm !== undefined) {
            map.set(fontName, cm);
          }
        }
      }
      m = refRe.exec(fontDict);
    }
    return map;
  }

  /** 取指定起点处的平衡字典 */
  private static balancedDict(source: string, from: number): string {
    const start: number = source.indexOf('<<', from);
    if (start < 0) {
      return '';
    }
    let depth: number = 0;
    for (let i = start; i < source.length - 1; i++) {
      if (source.charAt(i) === '<' && source.charAt(i + 1) === '<') {
        depth++;
        i++;
      } else if (source.charAt(i) === '>' && source.charAt(i + 1) === '>') {
        depth--;
        i++;
        if (depth === 0) {
          return source.substring(start, i + 1);
        }
      }
    }
    return source.substring(start);
  }

  /** 页面的内容流 */
  private static pageContents(pageBody: string, objects: Map<number, number>, raw: string,
    streamCache: Map<number, string>): string[] {
    const out: string[] = [];
    const single: RegExpExecArray | null = /\/Contents\s+(\d+)\s+\d+\s+R/.exec(pageBody);
    if (single !== null) {
      const num: number = parseInt(single[1], 10);
      const content: string | undefined = streamCache.get(num);
      if (content !== undefined) {
        out.push(content);
        return out;
      }
    }
    const arrMatch: RegExpExecArray | null = /\/Contents\s*\[([\s\S]*?)\]/.exec(pageBody);
    if (arrMatch !== null) {
      const refRe: RegExp = new RegExp('(\\d+)\\s+\\d+\\s+R', 'g');
      let m: RegExpExecArray | null = refRe.exec(arrMatch[1]);
      while (m !== null) {
        const content: string | undefined = streamCache.get(parseInt(m[1], 10));
        if (content !== undefined) {
          out.push(content);
        }
        m = refRe.exec(arrMatch[1]);
      }
    }
    return out;
  }

  /** 从内容流抽取文本 */
  private static extractText(content: string, fontMap: Map<string, CMap>, globalCMap: CMap): string {
    if (content.length === 0) {
      return '';
    }
    let out: string = '';
    const stack: Operand[] = [];
    let currentFont: string = '';
    let i: number = 0;
    const n: number = content.length;

    const popNumber: () => number = (): number => {
      for (let k = stack.length - 1; k >= 0; k--) {
        if (stack[k].kind === 'number') {
          const v: number = stack[k].num;
          stack.splice(k, 1);
          return v;
        }
      }
      return 0;
    };
    const popString: () => Operand | undefined = (): Operand | undefined => {
      for (let k = stack.length - 1; k >= 0; k--) {
        if (stack[k].kind === 'string') {
          const v: Operand = stack[k];
          stack.splice(k, 1);
          return v;
        }
      }
      return undefined;
    };
    const popArray: () => Operand | undefined = (): Operand | undefined => {
      for (let k = stack.length - 1; k >= 0; k--) {
        if (stack[k].kind === 'array') {
          const v: Operand = stack[k];
          stack.splice(k, 1);
          return v;
        }
      }
      return undefined;
    };

    while (i < n) {
      const ch: string = content.charAt(i);
      if (ch === '(') {
        const r: number[] = [];
        let depth: number = 1;
        i++;
        while (i < n && depth > 0) {
          const c: string = content.charAt(i);
          if (c === '\\') {
            i++;
            if (i >= n) {
              break;
            }
            const e: string = content.charAt(i);
            if (e === 'n') {
              r.push(10);
            } else if (e === 'r') {
              r.push(13);
            } else if (e === 't') {
              r.push(9);
            } else if (e === 'b') {
              r.push(8);
            } else if (e === 'f') {
              r.push(12);
            } else if (e === '\n') {
              // 续行
            } else if (e >= '0' && e <= '7') {
              let oct: string = e;
              while (oct.length < 3 && i + 1 < n && content.charAt(i + 1) >= '0' && content.charAt(i + 1) <= '7') {
                i++;
                oct += content.charAt(i);
              }
              r.push(parseInt(oct, 8) & 0xff);
            } else {
              r.push(e.charCodeAt(0));
            }
            i++;
            continue;
          }
          if (c === '(') {
            depth++;
          } else if (c === ')') {
            depth--;
            if (depth === 0) {
              i++;
              break;
            }
          }
          r.push(c.charCodeAt(0) & 0xff);
          i++;
        }
        const op: Operand = new Operand();
        op.kind = 'string';
        op.bytes = r;
        stack.push(op);
        continue;
      }
      if (ch === '<' && content.charAt(i + 1) !== '<') {
        i++;
        let hex: string = '';
        while (i < n && content.charAt(i) !== '>') {
          hex += content.charAt(i);
          i++;
        }
        i++;
        if (hex.length % 2 === 1) {
          hex += '0';
        }
        const bytes: number[] = [];
        for (let k = 0; k + 1 < hex.length; k += 2) {
          bytes.push(parseInt(hex.substring(k, k + 2), 16));
        }
        const op: Operand = new Operand();
        op.kind = 'string';
        op.bytes = bytes;
        stack.push(op);
        continue;
      }
      if (ch === '<' && content.charAt(i + 1) === '<') {
        const end: number = content.indexOf('>>', i);
        i = end < 0 ? n : end + 2;
        continue;
      }
      if (ch === '[') {
        const arr: Operand = new Operand();
        arr.kind = 'array';
        i++;
        let depth: number = 1;
        while (i < n && depth > 0) {
          const c: string = content.charAt(i);
          if (c === '[') {
            depth++;
            i++;
            continue;
          }
          if (c === ']') {
            depth--;
            i++;
            continue;
          }
          if (c === '(') {
            const bytes: number[] = [];
            let d2: number = 1;
            i++;
            while (i < n && d2 > 0) {
              const c2: string = content.charAt(i);
              if (c2 === '\\') {
                i += 2;
                continue;
              }
              if (c2 === '(') {
                d2++;
              } else if (c2 === ')') {
                d2--;
                if (d2 === 0) {
                  i++;
                  break;
                }
              }
              bytes.push(c2.charCodeAt(0) & 0xff);
              i++;
            }
            const sop: Operand = new Operand();
            sop.kind = 'string';
            sop.bytes = bytes;
            arr.items.push(sop);
            continue;
          }
          if (c === '<' && content.charAt(i + 1) !== '<') {
            i++;
            let hex: string = '';
            while (i < n && content.charAt(i) !== '>') {
              hex += content.charAt(i);
              i++;
            }
            i++;
            if (hex.length % 2 === 1) {
              hex += '0';
            }
            const bytes: number[] = [];
            for (let k = 0; k + 1 < hex.length; k += 2) {
              bytes.push(parseInt(hex.substring(k, k + 2), 16));
            }
            const sop: Operand = new Operand();
            sop.kind = 'string';
            sop.bytes = bytes;
            arr.items.push(sop);
            continue;
          }
          if ((c >= '0' && c <= '9') || c === '-' || c === '+' || c === '.') {
            let numStr: string = '';
            while (i < n) {
              const c2: string = content.charAt(i);
              if ((c2 >= '0' && c2 <= '9') || c2 === '.' || c2 === '-' || c2 === '+') {
                numStr += c2;
                i++;
              } else {
                break;
              }
            }
            const nop: Operand = new Operand();
            nop.kind = 'number';
            nop.num = parseFloat(numStr);
            arr.items.push(nop);
            continue;
          }
          i++;
        }
        stack.push(arr);
        continue;
      }
      if (ch === ']') {
        i++;
        continue;
      }
      if (ch === '/') {
        i++;
        let name: string = '';
        while (i < n && !PdfParser.isDelim(content.charAt(i))) {
          name += content.charAt(i);
          i++;
        }
        const op: Operand = new Operand();
        op.kind = 'name';
        op.num = 0;
        op.bytes = [];
        op.items = [];
        op.text = name;
        stack.push(op);
        continue;
      }
      if ((ch >= '0' && ch <= '9') || ch === '-' || ch === '+' || ch === '.') {
        let numStr: string = '';
        while (i < n) {
          const c: string = content.charAt(i);
          if ((c >= '0' && c <= '9') || c === '.' || c === '-' || c === '+') {
            numStr += c;
            i++;
          } else {
            break;
          }
        }
        const op: Operand = new Operand();
        op.kind = 'number';
        op.num = parseFloat(numStr);
        stack.push(op);
        continue;
      }
      if (PdfParser.isOperatorChar(ch)) {
        let op: string = '';
        while (i < n && PdfParser.isOperatorChar(content.charAt(i))) {
          op += content.charAt(i);
          i++;
        }
        switch (op) {
          case 'Tf': {
            const nameOp: Operand | undefined = PdfParser.popName(stack);
            if (nameOp !== undefined) {
              currentFont = nameOp.text;
            }
            popNumber();
            break;
          }
          case 'Tj': {
            const s: Operand | undefined = popString(stack);
            if (s !== undefined) {
              out += PdfParser.mapBytes(s.bytes, currentFont, fontMap, globalCMap);
            }
            break;
          }
          case 'TJ': {
            const arr: Operand | undefined = popArray(stack);
            if (arr !== undefined) {
              for (let k = 0; k < arr.items.length; k++) {
                const item: Operand = arr.items[k];
                if (item.kind === 'string') {
                  out += PdfParser.mapBytes(item.bytes, currentFont, fontMap, globalCMap);
                } else if (item.kind === 'number' && item.num < -120) {
                  out += ' ';
                }
              }
            }
            break;
          }
          case '\'': {
            out += '\n';
            const s: Operand | undefined = popString(stack);
            if (s !== undefined) {
              out += PdfParser.mapBytes(s.bytes, currentFont, fontMap, globalCMap);
            }
            break;
          }
          case '"': {
            popNumber();
            popNumber();
            out += '\n';
            const s: Operand | undefined = popString(stack);
            if (s !== undefined) {
              out += PdfParser.mapBytes(s.bytes, currentFont, fontMap, globalCMap);
            }
            break;
          }
          case 'Td':
          case 'TD': {
            const ty: number = popNumber();
            popNumber();
            if (Math.abs(ty) > 0.01) {
              out += '\n';
            }
            break;
          }
          case 'Tm': {
            popNumber();
            popNumber();
            popNumber();
            popNumber();
            const fy: number = popNumber();
            const fx: number = popNumber();
            if (Math.abs(fx) > 0.01 || Math.abs(fy) > 0.01) {
              out += '\n';
            }
            break;
          }
          case 'T*': {
            out += '\n';
            break;
          }
          case 'ET': {
            out += '\n';
            break;
          }
          case 'BT': {
            break;
          }
          default:
            break;
        }
        continue;
      }
      i++;
    }
    return out;
  }

  private static popName(stack: Operand[]): Operand | undefined {
    for (let k = stack.length - 1; k >= 0; k--) {
      if (stack[k].kind === 'name') {
        const v: Operand = stack[k];
        stack.splice(k, 1);
        return v;
      }
    }
    return undefined;
  }

  /** 字节 → Unicode */
  private static mapBytes(bytes: number[], fontName: string, fontMap: Map<string, CMap>, globalCMap: CMap): string {
    if (bytes.length === 0) {
      return '';
    }
    let cm: CMap | undefined = fontMap.get(fontName);
    if (cm === undefined) {
      cm = globalCMap;
    }
    if (cm.codes.size === 0) {
      // 无映射时按 Latin-1 处理（西文 PDF 常见）
      let out: string = '';
      for (let i = 0; i < bytes.length; i++) {
        out += String.fromCharCode(bytes[i]);
      }
      return out;
    }
    const step: number = cm.codeBytes >= 2 ? 2 : 1;
    let out: string = '';
    for (let i = 0; i + step <= bytes.length; i += step) {
      let code: number = bytes[i];
      if (step === 2) {
        code = (bytes[i] << 8) | bytes[i + 1];
      }
      const mapped: string | undefined = cm.codes.get(code);
      if (mapped !== undefined) {
        out += mapped;
      } else if (code >= 32 && code < 127) {
        out += String.fromCharCode(code);
      }
    }
    return out;
  }

  private static isDelim(ch: string): boolean {
    return ch === ' ' || ch === '\n' || ch === '\r' || ch === '\t' || ch === '/' || ch === '(' ||
      ch === ')' || ch === '<' || ch === '>' || ch === '[' || ch === ']' || ch === '{' || ch === '}';
  }

  private static isOperatorChar(ch: string): boolean {
    return (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || ch === '\'' || ch === '"';
  }

  /** 简单判断抽出来的文本是不是像人话 */
  private static looksLikeText(text: string): boolean {
    const sample: string = text.substring(0, Math.min(text.length, 2000));
    let printable: number = 0;
    for (let i = 0; i < sample.length; i++) {
      const c: number = sample.charCodeAt(i);
      if (c === 9 || c === 10 || c === 13 || (c >= 32 && c < 127) || (c >= 0x4e00 && c <= 0x9fff)) {
        printable++;
      }
    }
    return printable / Math.max(1, sample.length) > 0.85;
  }

  /** 每 4 页合成一章 */
  private static groupPages(pageTexts: string[]): ParsedChapter[] {
    const chapters: ParsedChapter[] = [];
    const perChapter: number = 4;
    let i: number = 0;
    while (i < pageTexts.length) {
      const end: number = Math.min(pageTexts.length, i + perChapter);
      let body: string = '';
      for (let k = i; k < end; k++) {
        body += pageTexts[k] + '\n\n';
      }
      const chapter: ParsedChapter = new ParsedChapter();
      chapter.index = chapters.length;
      chapter.title = '第 ' + (i + 1) + '-' + end + ' 页';
      chapter.content = body.trim();
      chapter.charCount = chapter.content.length;
      chapters.push(chapter);
      i = end;
    }
    if (chapters.length === 0) {
      const chapter: ParsedChapter = new ParsedChapter();
      chapter.index = 0;
      chapter.title = '正文';
      chapter.content = '';
      chapters.push(chapter);
    }
    return chapters;
  }
}
