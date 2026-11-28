/**
 * 极简 XML 解析器（纯 TypeScript）。
 *
 * 用于解析 EPUB 的 OPF/NCX/XHTML、FB2、FB2 元数据等。
 * 不依赖平台 XML 接口，避免不同系统版本接口差异带来的编译/行为风险。
 * 支持：标签、属性、文本、CDATA、注释、自闭合标签、实体转义、命名空间本地名匹配。
 */

export class XmlNode {
  /** 标签本地名（不含命名空间前缀） */
  name: string = '';
  /** 完整标签名（含前缀） */
  fullName: string = '';
  attributes: Map<string, string> = new Map<string, string>();
  children: XmlNode[] = [];
  /** 直接文本内容 */
  text: string = '';
  parent: XmlNode | null = null;

  /** 递归取所有文本 */
  textContent(): string {
    let out: string = this.text;
    for (let i = 0; i < this.children.length; i++) {
      out += this.children[i].textContent();
    }
    return out;
  }

  /** 直接子节点中的指定标签 */
  child(name: string): XmlNode | undefined {
    for (let i = 0; i < this.children.length; i++) {
      if (this.children[i].name === name) {
        return this.children[i];
      }
    }
    return undefined;
  }

  /** 全部直接子节点中的指定标签 */
  childrenNamed(name: string): XmlNode[] {
    const out: XmlNode[] = [];
    for (let i = 0; i < this.children.length; i++) {
      if (this.children[i].name === name) {
        out.push(this.children[i]);
      }
    }
    return out;
  }

  /** 深度优先查找第一个同名后代 */
  find(name: string): XmlNode | undefined {
    for (let i = 0; i < this.children.length; i++) {
      const c: XmlNode = this.children[i];
      if (c.name === name) {
        return c;
      }
      const deeper: XmlNode | undefined = c.find(name);
      if (deeper !== undefined) {
        return deeper;
      }
    }
    return undefined;
  }

  /** 深度优先查找全部同名后代 */
  findAll(name: string): XmlNode[] {
    const out: XmlNode[] = [];
    this.collect(name, out);
    return out;
  }

  private collect(name: string, out: XmlNode[]): void {
    for (let i = 0; i < this.children.length; i++) {
      const c: XmlNode = this.children[i];
      if (c.name === name) {
        out.push(c);
      }
      c.collect(name, out);
    }
  }

  attribute(name: string): string {
    const v: string | undefined = this.attributes.get(name);
    return v === undefined ? '' : v;
  }
}

export class XmlLite {
  /** 解析 XML 文本，返回根节点（根节点名字通常是 package / metadata / FictionBook） */
  static parse(source: string): XmlNode {
    const root: XmlNode = new XmlNode();
    root.name = '#root';
    root.fullName = '#root';
    let current: XmlNode = root;
    let i: number = 0;
    const n: number = source.length;

    while (i < n) {
      const lt: number = source.indexOf('<', i);
      if (lt < 0) {
        current.text += XmlLite.decodeEntities(source.substring(i));
        break;
      }
      if (lt > i) {
        current.text += XmlLite.decodeEntities(source.substring(i, lt));
      }
      // 注释
      if (source.startsWith('<!--', lt)) {
        const end: number = source.indexOf('-->', lt + 4);
        i = end < 0 ? n : end + 3;
        continue;
      }
      // CDATA
      if (source.startsWith('<![CDATA[', lt)) {
        const end: number = source.indexOf(']]>', lt + 9);
        if (end < 0) {
          current.text += source.substring(lt + 9);
          break;
        }
        current.text += source.substring(lt + 9, end);
        i = end + 3;
        continue;
      }
      // 声明 / 处理指令
      if (source.startsWith('<?', lt) || source.startsWith('<!', lt)) {
        const end: number = source.indexOf('>', lt);
        i = end < 0 ? n : end + 1;
        continue;
      }
      // 闭合标签
      if (source.startsWith('</', lt)) {
        const end: number = source.indexOf('>', lt);
        if (end < 0) {
          break;
        }
        const closeName: string = source.substring(lt + 2, end).trim();
        // 回退到匹配的祖先节点（容错：文件里常有未闭合标签）
        let target: XmlNode = current;
        while (target.parent !== null && target.fullName !== closeName) {
          target = target.parent;
        }
        if (target.parent !== null) {
          current = target.parent;
        }
        i = end + 1;
        continue;
      }
      // 开始标签
      const end: number = XmlLite.findTagEnd(source, lt);
      if (end < 0) {
        break;
      }
      const inner: string = source.substring(lt + 1, end);
      const selfClosing: boolean = inner.endsWith('/');
      const body: string = selfClosing ? inner.substring(0, inner.length - 1) : inner;
      const node: XmlNode = XmlLite.parseTag(body);
      node.parent = current;
      current.children.push(node);
      if (!selfClosing) {
        current = node;
      }
      i = end + 1;
    }
    return root;
  }

  /** 找到标签结束位置（跳过引号内的 '>'） */
  private static findTagEnd(source: string, start: number): number {
    let quote: string = '';
    for (let i = start + 1; i < source.length; i++) {
      const ch: string = source.charAt(i);
      if (quote.length > 0) {
        if (ch === quote) {
          quote = '';
        }
        continue;
      }
      if (ch === '"' || ch === '\'') {
        quote = ch;
        continue;
      }
      if (ch === '>') {
        return i;
      }
    }
    return -1;
  }

  /** 解析标签内部：名字 + 属性 */
  private static parseTag(body: string): XmlNode {
    const node: XmlNode = new XmlNode();
    let i: number = 0;
    while (i < body.length && !XmlLite.isSpace(body.charAt(i))) {
      i++;
    }
    node.fullName = body.substring(0, i).trim();
    const colon: number = node.fullName.indexOf(':');
    node.name = colon >= 0 ? node.fullName.substring(colon + 1) : node.fullName;

    while (i < body.length) {
      while (i < body.length && XmlLite.isSpace(body.charAt(i))) {
        i++;
      }
      if (i >= body.length) {
        break;
      }
      let nameStart: number = i;
      while (i < body.length && !XmlLite.isSpace(body.charAt(i)) && body.charAt(i) !== '=') {
        i++;
      }
      const attrName: string = body.substring(nameStart, i).trim();
      while (i < body.length && XmlLite.isSpace(body.charAt(i))) {
        i++;
      }
      if (i < body.length && body.charAt(i) === '=') {
        i++;
        while (i < body.length && XmlLite.isSpace(body.charAt(i))) {
          i++;
        }
        if (i < body.length && (body.charAt(i) === '"' || body.charAt(i) === '\'')) {
          const quote: string = body.charAt(i);
          i++;
          const valueStart: number = i;
          while (i < body.length && body.charAt(i) !== quote) {
            i++;
          }
          const value: string = body.substring(valueStart, i);
          i++;
          node.attributes.set(attrName.toLowerCase(), XmlLite.decodeEntities(value));
        } else {
          const valueStart: number = i;
          while (i < body.length && !XmlLite.isSpace(body.charAt(i))) {
            i++;
          }
          node.attributes.set(attrName.toLowerCase(), XmlLite.decodeEntities(body.substring(valueStart, i)));
        }
      } else if (attrName.length > 0) {
        node.attributes.set(attrName.toLowerCase(), '');
      }
    }
    return node;
  }

  private static isSpace(ch: string): boolean {
    return ch === ' ' || ch === '\t' || ch === '\n' || ch === '\r';
  }

  /** 实体反转义 */
  static decodeEntities(text: string): string {
    if (text.indexOf('&') < 0) {
      return text;
    }
    return text.replace(/&(#x?[0-9a-fA-F]+|[a-zA-Z]+);/g, (match: string, entity: string): string => {
      switch (entity) {
        case 'amp':
          return '&';
        case 'lt':
          return '<';
        case 'gt':
          return '>';
        case 'quot':
          return '"';
        case 'apos':
          return '\'';
        case 'nbsp':
          return ' ';
        default:
          break;
      }
      if (entity.charAt(0) === '#') {
        const isHex: boolean = entity.charAt(1) === 'x' || entity.charAt(1) === 'X';
        const hex: string = isHex ? entity.substring(2) : entity.substring(1);
        const code: number = parseInt(hex, isHex ? 16 : 10);
        if (code > 0 && code <= 0x10ffff) {
          return String.fromCodePoint(code);
        }
      }
      return match;
    });
  }
}
