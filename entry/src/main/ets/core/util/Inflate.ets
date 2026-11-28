/**
 * 纯 TypeScript 实现的 DEFLATE 解压器（RFC 1951）。
 *
 * 为什么自己写：EPUB / DOCX（ZIP 容器）与 PDF（FlateDecode）都需要解压。
 * 平台自带的 zlib 接口在不同系统版本上签名差异较大（文件路径式 vs 内存式），
 * 这里用纯算法实现，换来跨版本 100% 一致的行为，也不必往包里塞 native 依赖。
 *
 * 算法参考 zlib "puff" 的规范化霍夫曼解码写法，可靠且易于验证。
 */
import { ByteSink } from './Bytes';

const LENGTH_BASE: number[] = [
  3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131,
  163, 195, 227, 258
];
const LENGTH_EXTRA: number[] = [
  0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0
];
const DIST_BASE: number[] = [
  1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537, 2049,
  3073, 4097, 6145, 8193, 12289, 16385, 24577
];
const DIST_EXTRA: number[] = [
  0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13
];
const CODE_LENGTH_ORDER: number[] = [
  16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15
];

class BitReader {
  private data: Uint8Array;
  private pos: number = 0;
  private bitbuf: number = 0;
  private bitcnt: number = 0;

  constructor(data: Uint8Array) {
    this.data = data;
  }

  readBits(n: number): number {
    while (this.bitcnt < n) {
      if (this.pos >= this.data.length) {
        throw new Error('Inflate: 数据不足');
      }
      this.bitbuf = (this.bitbuf | (this.data[this.pos++] << this.bitcnt)) >>> 0;
      this.bitcnt += 8;
    }
    const v: number = this.bitbuf & ((1 << n) - 1);
    this.bitbuf = this.bitbuf >>> n;
    this.bitcnt -= n;
    return v;
  }

  readBit(): number {
    return this.readBits(1);
  }

  alignToByte(): void {
    this.bitbuf = 0;
    this.bitcnt = 0;
  }

  readByte(): number {
    if (this.pos >= this.data.length) {
      throw new Error('Inflate: 数据不足');
    }
    return this.data[this.pos++];
  }
}

class Huffman {
  counts: number[];
  symbols: number[];

  constructor(counts: number[], symbols: number[]) {
    this.counts = counts;
    this.symbols = symbols;
  }
}

function buildHuffman(lengths: number[], n: number): Huffman {
  const counts: number[] = new Array(16);
  counts.fill(0);
  for (let i = 0; i < n; i++) {
    counts[lengths[i]]++;
  }
  counts[0] = 0;
  const offs: number[] = new Array(16);
  offs.fill(0);
  for (let i = 1; i < 16; i++) {
    offs[i] = offs[i - 1] + counts[i - 1];
  }
  const symbols: number[] = new Array(n);
  symbols.fill(0);
  for (let i = 0; i < n; i++) {
    if (lengths[i] !== 0) {
      symbols[offs[lengths[i]]++] = i;
    }
  }
  return new Huffman(counts, symbols);
}

function decodeSymbol(br: BitReader, huff: Huffman): number {
  let code: number = 0;
  let first: number = 0;
  let index: number = 0;
  for (let len = 1; len <= 15; len++) {
    code |= br.readBit();
    const count: number = huff.counts[len];
    if (code - first < count) {
      return huff.symbols[index + (code - first)];
    }
    index += count;
    first = (first + count) << 1;
    code = code << 1;
  }
  throw new Error('Inflate: 非法编码');
}

let fixedLit: Huffman | null = null;
let fixedDist: Huffman | null = null;

function getFixedTrees(): Huffman[] {
  if (fixedLit === null || fixedDist === null) {
    const lit: number[] = new Array(288);
    for (let i = 0; i < 144; i++) {
      lit[i] = 8;
    }
    for (let i = 144; i < 256; i++) {
      lit[i] = 9;
    }
    for (let i = 256; i < 280; i++) {
      lit[i] = 7;
    }
    for (let i = 280; i < 288; i++) {
      lit[i] = 8;
    }
    const dist: number[] = new Array(30);
    dist.fill(5);
    fixedLit = buildHuffman(lit, 288);
    fixedDist = buildHuffman(dist, 30);
  }
  return [fixedLit, fixedDist];
}

function inflateBlock(br: BitReader, sink: ByteSink, lit: Huffman, dist: Huffman): void {
  for (;;) {
    const sym: number = decodeSymbol(br, lit);
    if (sym < 256) {
      sink.push(sym);
      continue;
    }
    if (sym === 256) {
      return;
    }
    const li: number = sym - 257;
    if (li >= LENGTH_BASE.length) {
      throw new Error('Inflate: 长度码越界');
    }
    const length: number = LENGTH_BASE[li] + br.readBits(LENGTH_EXTRA[li]);
    const dsym: number = decodeSymbol(br, dist);
    if (dsym >= DIST_BASE.length) {
      throw new Error('Inflate: 距离码越界');
    }
    const distance: number = DIST_BASE[dsym] + br.readBits(DIST_EXTRA[dsym]);
    sink.copyBack(distance, length);
  }
}

function inflateStored(br: BitReader, sink: ByteSink): void {
  br.alignToByte();
  const len: number = br.readByte() | (br.readByte() << 8);
  br.readByte();
  br.readByte();
  for (let i = 0; i < len; i++) {
    sink.push(br.readByte());
  }
}

function inflateDynamic(br: BitReader, sink: ByteSink): void {
  const hlit: number = br.readBits(5) + 257;
  const hdist: number = br.readBits(5) + 1;
  const hclen: number = br.readBits(4) + 4;

  const codeLengths: number[] = new Array(19);
  codeLengths.fill(0);
  for (let i = 0; i < hclen; i++) {
    codeLengths[CODE_LENGTH_ORDER[i]] = br.readBits(3);
  }
  const codeHuff: Huffman = buildHuffman(codeLengths, 19);

  const total: number = hlit + hdist;
  const lengths: number[] = new Array(total);
  lengths.fill(0);
  let i: number = 0;
  while (i < total) {
    const sym: number = decodeSymbol(br, codeHuff);
    if (sym < 16) {
      lengths[i++] = sym;
    } else if (sym === 16) {
      if (i === 0) {
        throw new Error('Inflate: 重复码无前值');
      }
      const prev: number = lengths[i - 1];
      let rep: number = 3 + br.readBits(2);
      while (rep-- > 0 && i < total) {
        lengths[i++] = prev;
      }
    } else if (sym === 17) {
      let rep: number = 3 + br.readBits(3);
      while (rep-- > 0 && i < total) {
        lengths[i++] = 0;
      }
    } else {
      let rep: number = 11 + br.readBits(7);
      while (rep-- > 0 && i < total) {
        lengths[i++] = 0;
      }
    }
  }

  const litLengths: number[] = lengths.slice(0, hlit);
  const distLengths: number[] = lengths.slice(hlit);
  const lit: Huffman = buildHuffman(litLengths, hlit);
  const dist: Huffman = buildHuffman(distLengths, hdist);
  inflateBlock(br, sink, lit, dist);
}

/** 原始 DEFLATE 数据（无 zlib 头）解压 */
export function inflateRaw(data: Uint8Array): Uint8Array {
  const br: BitReader = new BitReader(data);
  const sink: ByteSink = new ByteSink(Math.max(4096, data.length * 3));
  let last: number = 0;
  do {
    last = br.readBits(1);
    const type: number = br.readBits(2);
    if (type === 0) {
      inflateStored(br, sink);
    } else if (type === 1) {
      const trees: Huffman[] = getFixedTrees();
      inflateBlock(br, sink, trees[0], trees[1]);
    } else if (type === 2) {
      inflateDynamic(br, sink);
    } else {
      throw new Error('Inflate: 非法块类型');
    }
  } while (last === 0);
  return sink.toUint8Array();
}

/**
 * zlib 容器（RFC 1950，含 2 字节头 + Adler32 尾）解压。
 * 容错策略：识别到 0x78 头则剥离头部；若头部不符合预期则直接按 raw 处理。
 */
export function inflateZlib(data: Uint8Array): Uint8Array {
  if (data.length >= 2) {
    const cmf: number = data[0];
    const flg: number = data[1];
    const checkValid: boolean = (cmf & 0x0f) === 8 && ((cmf << 8) + flg) % 31 === 0;
    if (checkValid) {
      return inflateRaw(data.subarray(2));
    }
  }
  return inflateRaw(data);
}

/**
 * 智能解压：自动判断是 raw 还是 zlib 包装。
 * EPUB 的 ZIP 条目使用 raw deflate；PDF 的 FlateDecode 使用 zlib 包装。
 */
export function inflateAuto(data: Uint8Array): Uint8Array {
  if (data.length >= 2) {
    const cmf: number = data[0];
    const flg: number = data[1];
    if ((cmf & 0x0f) === 8 && ((cmf << 8) + flg) % 31 === 0) {
      return inflateRaw(data.subarray(2));
    }
  }
  return inflateRaw(data);
}
