/**
 * 播放器页：封面、当前朗读句、进度、播放控制、快捷设置。
 */
import { router, promptAction } from '@kit.ArkUI';
import { PlayerController, PlayerListener, PlayerSnapshot } from '../core/player/PlayerController';
import { TtsVoice, TtsVoices } from '../core/tts/TtsEngine';

@Entry
@Component
struct Player {
  @State private state: string = 'idle';
  @State private bookTitle: string = '';
  @State private chapterTitle: string = '';
  @State private currentText: string = '';
  @State private chapterIndex: number = 0;
  @State private chapterCount: number = 0;
  @State private utteranceIndex: number = 0;
  @State private utteranceCount: number = 0;
  @State private progress: number = 0;
  @State private speed: number = 1.0;
  @State private voiceName: string = '';
  @State private errorMessage: string = '';
  @State private coverPath: string = '';
  @State private sleepMinutes: number = 0;
  @State private chapterRatio: number = 0;

  private controller: PlayerController = PlayerController.getInstance();

  private listener: PlayerListener = {
    onSnapshot: (s: PlayerSnapshot): void => {
      this.state = s.state;
      this.bookTitle = s.bookTitle;
      this.chapterTitle = s.chapterTitle;
      this.currentText = s.currentText;
      this.chapterIndex = s.chapterIndex;
      this.chapterCount = s.chapterCount;
      this.utteranceIndex = s.utteranceIndex;
      this.utteranceCount = s.utteranceCount;
      this.progress = s.progress;
      this.speed = s.speed;
      this.voiceName = s.voiceName;
      this.errorMessage = s.errorMessage;
      if (s.utteranceCount > 0) {
        this.chapterRatio = s.utteranceIndex / s.utteranceCount;
      }
    }
  };

  aboutToAppear(): void {
    this.controller.setListener(this.listener);
    const book = this.controller.currentBook();
    if (book !== null) {
      this.coverPath = book.coverPath;
      this.bookTitle = book.title;
    }
  }

  aboutToDisappear(): void {
    this.controller.setListener(null);
  }

  private speedLabel(): string {
    return this.speed.toFixed(2).replace(/0$/, '') + '×';
  }

  private cycleSpeed(): void {
    const steps: number[] = [0.75, 1.0, 1.25, 1.5, 2.0];
    let next: number = 0.75;
    for (let i = 0; i < steps.length; i++) {
      if (this.speed < steps[i] - 0.01) {
        next = steps[i];
        break;
      }
    }
    this.controller.setSpeed(next);
  }

  private cycleVoice(): void {
    const voices: TtsVoice[] = TtsVoices.list();
    let index: number = 0;
    for (let i = 0; i < voices.length; i++) {
      if (voices[i].name === this.voiceName) {
        index = i;
        break;
      }
    }
    const next: TtsVoice = voices[(index + 1) % voices.length];
    this.controller.setVoice(next.id);
  }

  private cycleSleep(): void {
    const options: number[] = [0, 15, 30, 60, 90];
    let next: number = 0;
    for (let i = 0; i < options.length; i++) {
      if (options[i] > this.sleepMinutes) {
        next = options[i];
        break;
      }
    }
    this.sleepMinutes = next;
    this.controller.setSleepTimer(next);
    promptAction.showToast({ message: next === 0 ? '已取消睡眠定时' : (next + ' 分钟后停止播报') });
  }

  build() {
    Column() {
      // 顶栏
      Row({ space: 12 }) {
        Text('←')
          .fontSize(24)
          .fontColor('#1A1C1E')
          .onClick((): void => {
            router.back();
          })
        Text(this.bookTitle.length > 0 ? this.bookTitle : '播放器')
          .fontSize(16)
          .fontWeight(FontWeight.Medium)
          .fontColor('#1A1C1E')
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .layoutWeight(1)
        Text('目录')
          .fontSize(14)
          .fontColor('#2656A8')
          .onClick((): void => {
            router.pushUrl({ url: 'pages/Chapters' });
          })
        Text('设置')
          .fontSize(14)
          .fontColor('#2656A8')
          .onClick((): void => {
            router.pushUrl({ url: 'pages/SettingsPage' });
          })
      }
      .width('100%')
      .padding({ left: 18, right: 18, top: 14, bottom: 8 })

      Scroll() {
        Column({ space: 18 }) {
          // 封面
          if (this.coverPath.length > 0) {
            Image('file://' + this.coverPath)
              .width(150)
              .height(200)
              .objectFit(ImageFit.Cover)
              .borderRadius(8)
              .backgroundColor('#E6E8EB')
          }

          Text(this.chapterTitle)
            .fontSize(15)
            .fontColor('#2656A8')
            .textAlign(TextAlign.Center)

          // 当前朗读的句子
          Column({ space: 8 }) {
            Text('正在朗读')
              .fontSize(11)
              .fontColor('#9AA0A6')
            Text(this.currentText.length > 0 ? this.currentText : '点击播放开始')
              .fontSize(19)
              .fontWeight(FontWeight.Medium)
              .fontColor('#1A1C1E')
              .lineHeight(30)
              .textAlign(TextAlign.Center)
          }
          .width('100%')
          .padding(18)
          .backgroundColor('#FFF3CD')
          .borderRadius(12)

          if (this.errorMessage.length > 0) {
            Text(this.errorMessage)
              .fontSize(13)
              .fontColor('#C0392B')
              .textAlign(TextAlign.Center)
          }

          // 总进度
          Column({ space: 6 }) {
            Row() {
              Text('全书进度 ' + Math.round(this.progress * 100) + '%')
                .fontSize(12)
                .fontColor('#6B7280')
              Blank()
              Text('第 ' + (this.chapterIndex + 1) + '/' + this.chapterCount + ' 章')
                .fontSize(12)
                .fontColor('#6B7280')
            }
            .width('100%')
            Progress({ value: this.progress * 100, total: 100, type: ProgressType.Linear })
              .width('100%')
              .height(5)
              .color('#2656A8')
              .backgroundColor('#E6E8EB')
          }
          .width('100%')

          // 章内进度
          Column({ space: 2 }) {
            Slider({ value: this.chapterRatio, min: 0, max: 1, step: 0.001 })
              .width('100%')
              .selectedColor('#2656A8')
              .onChange((value: number): void => {
                this.chapterRatio = value;
              })
              .onChangeEnd((value: number): void => {
                this.controller.seekInChapter(value);
              })
            Text('本句 ' + (this.utteranceIndex + 1) + ' / ' + this.utteranceCount)
              .fontSize(11)
              .fontColor('#9AA0A6')
          }
          .width('100%')

          // 主控制
          Row({ space: 26 }) {
            Text('⏮').fontSize(24).fontColor('#1A1C1E')
              .onClick((): void => { this.controller.prevChapter(); })
            Text('⏪').fontSize(22).fontColor('#6B7280')
              .onClick((): void => { this.controller.prevUtterance(); })
            Text(this.state === 'playing' ? '⏸' : '▶')
              .fontSize(40)
              .fontColor('#2656A8')
              .onClick((): void => { this.controller.toggle(); })
            Text('⏩').fontSize(22).fontColor('#6B7280')
              .onClick((): void => { this.controller.nextUtterance(); })
            Text('⏭').fontSize(24).fontColor('#1A1C1E')
              .onClick((): void => { this.controller.nextChapter(); })
          }
          .width('100%')
          .justifyContent(FlexAlign.Center)

          // 快捷设置
          Row({ space: 10 }) {
            this.chip('语速 ' + this.speedLabel(), (): void => { this.cycleSpeed(); })
            this.chip('音色 ' + this.voiceName, (): void => { this.cycleVoice(); })
            this.chip(this.sleepMinutes > 0 ? ('睡眠 ' + this.sleepMinutes + '分') : '睡眠定时',
              (): void => { this.cycleSleep(); })
          }
          .width('100%')
          .flexWrap(FlexWrap.Wrap)
          .justifyContent(FlexAlign.Center)

          Text('全部语音在本机合成，不上传任何文字内容')
            .fontSize(11)
            .fontColor('#9AA0A6')
            .margin({ top: 10 })
        }
        .width('100%')
        .padding({ left: 22, right: 22, bottom: 30 })
      }
      .layoutWeight(1)
      .scrollBar(BarState.Off)
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#F5F6F8')
  }

  @Builder
  chip(label: string, action: () => void) {
    Text(label)
      .fontSize(13)
      .fontColor('#2656A8')
      .padding({ left: 14, right: 14, top: 8, bottom: 8 })
      .backgroundColor('#EAF0FA')
      .borderRadius(16)
      .onClick(action)
  }
}
