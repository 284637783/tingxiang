/**
 * 目录页：章节列表，点击跳转。
 */
import { router } from '@kit.ArkUI';
import { PlayerController, PlayerListener, PlayerSnapshot } from '../core/player/PlayerController';
import { ParsedChapter } from '../core/parser/BookTypes';

@Entry
@Component
struct Chapters {
  @State private chapters: ParsedChapter[] = [];
  @State private currentIndex: number = 0;

  private controller: PlayerController = PlayerController.getInstance();

  private listener: PlayerListener = {
    onSnapshot: (s: PlayerSnapshot): void => {
      this.currentIndex = s.chapterIndex;
    }
  };

  aboutToAppear(): void {
    this.controller.setListener(this.listener);
    this.chapters = this.controller.chapterList().slice();
    this.currentIndex = this.controller.chapterList().length > 0 ? this.currentIndex : 0;
  }

  aboutToDisappear(): void {
    this.controller.setListener(null);
  }

  async jump(index: number): Promise<void> {
    await this.controller.seekChapter(index);
    router.back();
  }

  build() {
    Column() {
      Row() {
        Text('←').fontSize(24).fontColor('#1A1C1E')
          .onClick((): void => { router.back(); })
        Text('目录')
          .fontSize(17)
          .fontWeight(FontWeight.Medium)
          .fontColor('#1A1C1E')
          .margin({ left: 12 })
        Blank()
        Text(this.chapters.length + ' 章')
          .fontSize(13)
          .fontColor('#6B7280')
      }
      .width('100%')
      .padding({ left: 18, right: 18, top: 14, bottom: 10 })

      if (this.chapters.length === 0) {
        Column({ space: 10 }) {
          Text('还没有加载章节').fontSize(14).fontColor('#6B7280')
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else {
        List() {
          ForEach(this.chapters, (chapter: ParsedChapter, index: number) => {
            ListItem() {
              Row({ space: 12 }) {
                Text((index + 1).toString())
                  .fontSize(13)
                  .fontColor(index === this.currentIndex ? '#2656A8' : '#9AA0A6')
                  .width(34)
                Text(chapter.title.length > 0 ? chapter.title : '第 ' + (index + 1) + ' 章')
                  .fontSize(15)
                  .fontWeight(index === this.currentIndex ? FontWeight.Bold : FontWeight.Normal)
                  .fontColor(index === this.currentIndex ? '#2656A8' : '#1A1C1E')
                  .maxLines(2)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
                  .layoutWeight(1)
                Text(Math.round(chapter.charCount / 100) / 10 + ' 千字')
                  .fontSize(11)
                  .fontColor('#9AA0A6')
              }
              .width('100%')
              .padding({ left: 18, right: 18, top: 13, bottom: 13 })
              .backgroundColor(index === this.currentIndex ? '#EAF0FA' : '#FFFFFF')
              .onClick((): void => {
                this.jump(index);
              })
            }
          }, (chapter: ParsedChapter, index: number) => index.toString())
        }
        .width('100%')
        .layoutWeight(1)
        .scrollBar(BarState.Off)
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#F5F6F8')
  }
}
