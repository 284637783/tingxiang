/**
 * 书架页：导入与管理电子书。
 */
import { router, promptAction } from '@kit.ArkUI';
import { common } from '@kit.AbilityKit';
import { BookEntry, LibraryStore } from '../core/store/LibraryStore';
import { ImportService } from '../core/store/ImportService';
import { PlayerController } from '../core/player/PlayerController';

@Entry
@Component
struct Index {
  @State private books: BookEntry[] = [];
  @State private importing: boolean = false;
  @State private emptyTip: string = '';

  aboutToAppear(): void {
    this.refresh();
  }

  refresh(): void {
    const list: BookEntry[] = LibraryStore.getInstance().list();
    this.books = list.slice();
  }

  async doImport(): Promise<void> {
    if (this.importing) {
      return;
    }
    this.importing = true;
    try {
      const ctx: common.UIAbilityContext = getContext(this) as common.UIAbilityContext;
      const service: ImportService = new ImportService(ctx, LibraryStore.getInstance());
      const uris: string[] = await service.pickFiles();
      if (uris.length === 0) {
        this.importing = false;
        return;
      }
      let okCount: number = 0;
      for (let i = 0; i < uris.length; i++) {
        const result = await service.importUri(uris[i]);
        if (result.ok) {
          okCount++;
        } else {
          promptAction.showToast({ message: result.message });
        }
      }
      this.refresh();
      if (okCount > 0) {
        promptAction.showToast({ message: '已导入 ' + okCount + ' 本书' });
      }
    } catch (err) {
      promptAction.showToast({ message: '导入失败：' + (err as Error).message });
    }
    this.importing = false;
  }

  async openBook(entry: BookEntry): Promise<void> {
    const player: PlayerController = PlayerController.getInstance();
    await player.loadBook(entry);
    router.pushUrl({ url: 'pages/Player' });
  }

  async deleteBook(entry: BookEntry): Promise<void> {
    await LibraryStore.getInstance().remove(entry.id);
    this.refresh();
    promptAction.showToast({ message: '已删除《' + entry.title + '》' });
  }

  private progressOf(entry: BookEntry): number {
    if (entry.chapterCount <= 0) {
      return 0;
    }
    return Math.min(100, Math.round((entry.lastChapter / entry.chapterCount) * 100));
  }

  build() {
    Column() {
      // 顶部标题
      Row() {
        Column({ space: 4 }) {
          Text('离线听书')
            .fontSize(26)
            .fontWeight(FontWeight.Bold)
            .fontColor('#1A1C1E')
          Text('全部本地解析 · 端侧语音合成 · 无需联网')
            .fontSize(12)
            .fontColor('#6B7280')
        }
        .alignItems(HorizontalAlign.Start)
        .layoutWeight(1)

        Button(this.importing ? '导入中…' : '导入书')
          .fontSize(14)
          .backgroundColor('#2656A8')
          .onClick((): void => {
            this.doImport();
          })
      }
      .width('100%')
      .padding({ left: 20, right: 20, top: 18, bottom: 12 })

      if (this.books.length === 0) {
        // 空状态
        Column({ space: 14 }) {
          Text('📚').fontSize(56)
          Text('书架还是空的')
            .fontSize(17)
            .fontColor('#1A1C1E')
          Text('点击右上角「导入书」，从手机存储里选择 EPUB / TXT / PDF / MOBI / DOCX / FB2 文件\n' +
            '书会复制到应用私有目录，之后即使原文件移动也不影响')
            .fontSize(13)
            .fontColor('#6B7280')
            .textAlign(TextAlign.Center)
            .lineHeight(20)
          Button('选择文件')
            .fontSize(15)
            .backgroundColor('#2656A8')
            .onClick((): void => {
              this.doImport();
            })
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
        .padding({ left: 30, right: 30 })
      } else {
        List({ space: 12 }) {
          ForEach(this.books, (entry: BookEntry) => {
            ListItem() {
              Row({ space: 14 }) {
                // 封面
                if (entry.coverPath.length > 0) {
                  Image('file://' + entry.coverPath)
                    .width(58)
                    .height(78)
                    .objectFit(ImageFit.Cover)
                    .borderRadius(4)
                    .backgroundColor('#E6E8EB')
                } else {
                  Column() {
                    Text(entry.format.toUpperCase())
                      .fontSize(12)
                      .fontColor('#2656A8')
                      .fontWeight(FontWeight.Bold)
                  }
                  .width(58)
                  .height(78)
                  .justifyContent(FlexAlign.Center)
                  .backgroundColor('#EAF0FA')
                  .borderRadius(4)
                }

                Column({ space: 6 }) {
                  Text(entry.title)
                    .fontSize(16)
                    .fontWeight(FontWeight.Medium)
                    .fontColor('#1A1C1E')
                    .maxLines(2)
                    .textOverflow({ overflow: TextOverflow.Ellipsis })
                  if (entry.author.length > 0) {
                    Text(entry.author)
                      .fontSize(12)
                      .fontColor('#6B7280')
                      .maxLines(1)
                      .textOverflow({ overflow: TextOverflow.Ellipsis })
                  }
                  Text(entry.chapterCount + ' 章 · ' + Math.round(entry.totalChars / 1000) + ' 千字')
                    .fontSize(12)
                    .fontColor('#9AA0A6')
                  Row({ space: 8 }) {
                    Progress({ value: this.progressOf(entry), total: 100, type: ProgressType.Linear })
                      .width(110)
                      .height(4)
                      .color('#2656A8')
                      .backgroundColor('#E6E8EB')
                    Text(this.progressOf(entry) + '%')
                      .fontSize(11)
                      .fontColor('#6B7280')
                  }
                }
                .alignItems(HorizontalAlign.Start)
                .layoutWeight(1)

                Column({ space: 10 }) {
                  Button('收听')
                    .fontSize(13)
                    .height(30)
                    .backgroundColor('#2656A8')
                    .onClick((): void => {
                      this.openBook(entry);
                    })
                  Button('删除')
                    .fontSize(12)
                    .height(28)
                    .backgroundColor('#F2F3F5')
                    .fontColor('#6B7280')
                    .onClick((): void => {
                      this.deleteBook(entry);
                    })
                }
              }
              .width('100%')
              .padding(14)
              .backgroundColor('#FFFFFF')
              .borderRadius(12)
            }
          }, (entry: BookEntry) => entry.id)
        }
        .width('100%')
        .layoutWeight(1)
        .padding({ left: 16, right: 16 })
        .scrollBar(BarState.Off)
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#F5F6F8')
  }
}
