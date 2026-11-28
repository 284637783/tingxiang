/**
 * EPUB 解析器。
 *
 * 完整支持 EPUB2（NCX 目录）与 EPUB3（nav 目录），流程：
 *   META-INF/container.xml → OPF → metadata / manifest / spine → 目录 → 正文
 * 正文按 spine 阅读顺序切分成章节，章节标题优先取目录（NCX/nav），没有就取正文首个标题。
 */
import { decodeTextAuto } from '../util/Charset';
import { XmlLite, XmlNode } from '../xml/XmlLite';
import { ZipReader, ZipEntry } from '../zip/ZipReader';
import { HtmlText } from './HtmlText';
import { ParsedBook, ParsedChapter } from './BookTypes';
import { dirOf, resolvePath } from './PathUtil';

/** manifest 条目 */
class ManifestItem {
  id: string = '';
  href: string = '';
  mediaType: string = '';
  properties: string = '';
  path: string = '';
}

export class EpubParser {
  static parse(data: Uint8Array, fileName: string): ParsedBook {
    const book: ParsedBook = new ParsedBook();
    book.fileName = fileName;
    book.format = 'epub';

    const zip: ZipReader = new ZipReader(data);

    // 1) 找到 OPF
    let opfPath: string = '';
    const container: ZipEntry | undefined = zip.find('META-INF/container.xml');
    if (container !== undefined) {
      const xml: string = decodeTextAuto(zip.read(container));
      const root: XmlNode = XmlLite.parse(xml);
      const rootfile: XmlNode | undefined = root.find('rootfile');
      if (rootfile !== undefined) {
        opfPath = rootfile.attribute('full-path');
      }
    }
    if (opfPath.length === 0) {
      const guess: ZipEntry | undefined = zip.findBySuffix('.opf');
      if (guess !== undefined) {
        opfPath = guess.name;
      }
    }
    if (opfPath.length === 0) {
      throw new Error('EPUB: 找不到 OPF 文件，可能不是有效的 EPUB');
    }

    const opfEntry: ZipEntry | undefined = zip.find(opfPath);
    if (opfEntry === undefined) {
      throw new Error('EPUB: OPF 不在压缩包内');
    }
    const opfXml: string = decodeTextAuto(zip.read(opfEntry));
    const opfRoot: XmlNode = XmlLite.parse(opfXml);
    const pkg: XmlNode | undefined = opfRoot.find('package');
    if (pkg === undefined) {
      throw new Error('EPUB: OPF 格式异常');
    }
    const opfDir: string = dirOf(opfPath);

    // 2) 元数据
    const metadata: XmlNode | undefined = pkg.child('metadata');
    if (metadata !== undefined) {
      const titleNode: XmlNode | undefined = metadata.find('title');
      if (titleNode !== undefined) {
        book.title = titleNode.textContent().trim();
      }
      const creatorNode: XmlNode | undefined = metadata.find('creator');
      if (creatorNode !== undefined) {
        book.author = creatorNode.textContent().trim();
      }
    }

    // 3) manifest
    const manifest: ManifestItem[] = [];
    const manifestNode: XmlNode | undefined = pkg.child('manifest');
    if (manifestNode !== undefined) {
      const items: XmlNode[] = manifestNode.childrenNamed('item');
      for (let i = 0; i < items.length; i++) {
        const it: XmlNode = items[i];
        const m: ManifestItem = new ManifestItem();
        m.id = it.attribute('id');
        m.href = it.attribute('href');
        m.mediaType = it.attribute('media-type');
        m.properties = it.attribute('properties');
        m.path = resolvePath(opfDir, m.href);
        manifest.push(m);
      }
    }

    // 4) spine 阅读顺序
    const spineNode: XmlNode | undefined = pkg.child('spine');
    const order: ManifestItem[] = [];
    let tocId: string = '';
    if (spineNode !== undefined) {
      tocId = spineNode.attribute('toc');
      const refs: XmlNode[] = spineNode.childrenNamed('itemref');
      for (let i = 0; i < refs.length; i++) {
        const idref: string = refs[i].attribute('idref');
        const linear: string = refs[i].attribute('linear');
        if (linear === 'no') {
          continue;
        }
        const item: ManifestItem | undefined = EpubParser.findById(manifest, idref);
        if (item !== undefined) {
          order.push(item);
        }
      }
    }
    if (order.length === 0) {
      // spine 缺失时退化为按 manifest 顺序
      for (let i = 0; i < manifest.length; i++) {
        if (manifest[i].mediaType.indexOf('xhtml') >= 0 || manifest[i].mediaType.indexOf('html') >= 0) {
          order.push(manifest[i]);
        }
      }
    }

    // 5) 目录
    const tocMap: Map<string, string> = EpubParser.readToc(zip, manifest, order, tocId);

    // 6) 正文
    const chapters: ParsedChapter[] = [];
    let index: number = 0;
    for (let i = 0; i < order.length; i++) {
      const item: ManifestItem = order[i];
      const entry: ZipEntry | undefined = zip.find(item.path);
      if (entry === undefined) {
        continue;
      }
      let html: string = '';
      try {
        html = decodeTextAuto(zip.read(entry));
      } catch (e) {
        book.notes.push('章节读取失败：' + item.path);
        continue;
      }
      const content: string = HtmlText.toPlainText(html);
      const title: string = EpubParser.chapterTitle(item, tocMap, html, index);
      const chapter: ParsedChapter = new ParsedChapter();
      chapter.index = index++;
      chapter.title = title;
      chapter.content = content;
      chapter.charCount = content.length;
      chapters.push(chapter);
    }
    book.chapters = chapters;

    // 7) 封面
    const coverItem: ManifestItem | undefined = EpubParser.findCover(manifest, metadata);
    if (coverItem !== undefined) {
      const coverEntry: ZipEntry | undefined = zip.find(coverItem.path);
      if (coverEntry !== undefined) {
        try {
          book.cover = zip.read(coverEntry);
          book.coverExt = EpubParser.extFromMediaType(coverItem.mediaType);
        } catch (e) {
          book.notes.push('封面读取失败');
        }
      }
    }

    let total: number = 0;
    for (let i = 0; i < chapters.length; i++) {
      total += chapters[i].charCount;
    }
    book.totalChars = total;
    if (book.title.length === 0) {
      book.title = '未命名电子书';
    }
    return book;
  }

  private static findById(items: ManifestItem[], id: string): ManifestItem | undefined {
    for (let i = 0; i < items.length; i++) {
      if (items[i].id === id) {
        return items[i];
      }
    }
    return undefined;
  }

  /** 目录：文件路径 → 章节标题 */
  private static readToc(zip: ZipReader, manifest: ManifestItem[], order: ManifestItem[],
    tocId: string): Map<string, string> {
    const map: Map<string, string> = new Map<string, string>();

    // EPUB3: properties 含 nav
    for (let i = 0; i < manifest.length; i++) {
      if (manifest[i].properties.indexOf('nav') >= 0) {
        const entry: ZipEntry | undefined = zip.find(manifest[i].path);
        if (entry !== undefined) {
          const navXml: string = decodeTextAuto(zip.read(entry));
          EpubParser.parseNavDocument(navXml, manifest[i].path, map);
        }
      }
    }
    if (map.size > 0) {
      return map;
    }

    // EPUB2: NCX
    let ncxItem: ManifestItem | undefined = tocId.length > 0 ? EpubParser.findById(manifest, tocId) : undefined;
    if (ncxItem === undefined) {
      ncxItem = EpubParser.findBySuffix(manifest, '.ncx');
    }
    if (ncxItem !== undefined) {
      const entry: ZipEntry | undefined = zip.find(ncxItem.path);
      if (entry !== undefined) {
        const ncxXml: string = decodeTextAuto(zip.read(entry));
        EpubParser.parseNcx(ncxXml, ncxItem.path, map);
      }
    }
    return map;
  }

  private static findBySuffix(manifest: ManifestItem[], suffix: string): ManifestItem | undefined {
    for (let i = 0; i < manifest.length; i++) {
      if (manifest[i].path.toLowerCase().endsWith(suffix)) {
        return manifest[i];
      }
    }
    return undefined;
  }

  /** EPUB3 nav.xhtml：nav[epub:type=toc] 下的 a 标签 */
  private static parseNavDocument(navXml: string, basePath: string, map: Map<string, string>): void {
    const root: XmlNode = XmlLite.parse(navXml);
    const navs: XmlNode[] = root.findAll('nav');
    for (let i = 0; i < navs.length; i++) {
      const type: string = navs[i].attribute('epub:type');
      const role: string = navs[i].attribute('role');
      if (type !== 'toc' && role !== 'doc-toc') {
        continue;
      }
      const links: XmlNode[] = navs[i].findAll('a');
      for (let k = 0; k < links.length; k++) {
        const href: string = links[k].attribute('href');
        const label: string = links[k].textContent().trim();
        if (href.length > 0 && label.length > 0) {
          const path: string = resolvePath(dirOf(basePath), href);
          if (!map.has(path)) {
            map.set(path, label);
          }
        }
      }
    }
  }

  /** EPUB2 NCX：navMap/navPoint */
  private static parseNcx(ncxXml: string, basePath: string, map: Map<string, string>): void {
    const root: XmlNode = XmlLite.parse(ncxXml);
    const navMap: XmlNode | undefined = root.find('navMap');
    if (navMap === undefined) {
      return;
    }
    const points: XmlNode[] = navMap.findAll('navPoint');
    for (let i = 0; i < points.length; i++) {
      const label: XmlNode | undefined = points[i].child('navLabel');
      const content: XmlNode | undefined = points[i].child('content');
      if (label === undefined || content === undefined) {
        continue;
      }
      const textNode: XmlNode | undefined = label.child('text');
      const title: string = textNode !== undefined ? textNode.textContent().trim() : '';
      const src: string = content.attribute('src');
      if (src.length > 0 && title.length > 0) {
        const path: string = resolvePath(dirOf(basePath), src);
        if (!map.has(path)) {
          map.set(path, title);
        }
      }
    }
  }

  private static chapterTitle(item: ManifestItem, tocMap: Map<string, string>, html: string, index: number): string {
    const fromToc: string | undefined = tocMap.get(item.path);
    if (fromToc !== undefined && fromToc.length > 0) {
      return fromToc;
    }
    const heading: string = HtmlText.firstHeading(html);
    if (heading.length > 0) {
      return heading;
    }
    return '第 ' + (index + 1) + ' 章';
  }

  private static findCover(manifest: ManifestItem[], metadata: XmlNode | undefined): ManifestItem | undefined {
    for (let i = 0; i < manifest.length; i++) {
      if (manifest[i].properties.indexOf('cover-image') >= 0) {
        return manifest[i];
      }
    }
    if (metadata !== undefined) {
      const metas: XmlNode[] = metadata.childrenNamed('meta');
      for (let i = 0; i < metas.length; i++) {
        if (metas[i].attribute('name').toLowerCase() === 'cover') {
          const id: string = metas[i].attribute('content');
          const item: ManifestItem | undefined = EpubParser.findById(manifest, id);
          if (item !== undefined) {
            return item;
          }
        }
      }
    }
    // 兜底：取 manifest 里第一张图片
    for (let i = 0; i < manifest.length; i++) {
      if (manifest[i].mediaType.indexOf('image') === 0) {
        return manifest[i];
      }
    }
    return undefined;
  }

  private static extFromMediaType(mediaType: string): string {
    if (mediaType.indexOf('png') >= 0) {
      return 'png';
    }
    if (mediaType.indexOf('gif') >= 0) {
      return 'gif';
    }
    if (mediaType.indexOf('webp') >= 0) {
      return 'webp';
    }
    return 'jpeg';
  }
}
