/**
 * 设置页：发音人、语速音调、停顿节奏、文本处理选项。
 */
import { router, promptAction } from '@kit.ArkUI';
import { PlayerController } from '../core/player/PlayerController';
import { TtsVoice, TtsVoices } from '../core/tts/TtsEngine';
import { AppSettings, SettingsStore } from '../core/store/SettingsStore';

@Entry
@Component
struct SettingsPage {
  @State private voiceId: number = 0;
  @State private speed: number = 1.0;
  @State private pitch: number = 1.0;
  @State private volume: number = 1.0;
  @State private useBreaks: boolean = true;
  @State private skipBrackets: boolean = false;
  @State private skipCodeBlocks: boolean = false;
  @State private expandNumbers: boolean = true;
  @State private correctPolyphone: boolean = true;
  @State private cacheAudio: boolean = true;
  @State private paragraphPauseMs: number = 520;
  @State private sentencePauseMs: number = 220;
  @State private commaPauseMs: number = 110;

  private controller: PlayerController = PlayerController.getInstance();
  private settingsStore: SettingsStore = SettingsStore.getInstance();

  async aboutToAppear(): Promise<void> {
    const s: AppSettings = await this.settingsStore.load();
    this.voiceId = s.voiceId;
    this.speed = s.speed;
    this.pitch = s.pitch;
    this.volume = s.volume;
    this.useBreaks = s.useBreaks;
    this.skipBrackets = s.skipBrackets;
    this.skipCodeBlocks = s.skipCodeBlocks;
    this.expandNumbers = s.expandNumbers;
    this.correctPolyphone = s.correctPolyphone;
    this.cacheAudio = s.cacheAudio;
    this.paragraphPauseMs = s.paragraphPauseMs;
    this.sentencePauseMs = s.sentencePauseMs;
    this.commaPauseMs = s.commaPauseMs;
  }

  @Builder
  sectionTitle(text: string) {
    Text(text)
      .fontSize(13)
      .fontColor('#9AA0A6')
      .margin({ left: 4, top: 18, bottom: 8 })
  }

  @Builder
  sliderRow(label: string, value: number, min: number, max: number, step: number,
    onChange: (v: number) => void) {
    Row() {
      Text(label)
        .fontSize(14)
        .fontColor('#1A1C1E')
        .width(96)
      Slider({ value: value, min: min, max: max, step: step })
        .layoutWeight(1)
        .selectedColor('#2656A8')
        .onChange((v: number): void => { onChange(v); })
      Text(this.fmt(value))
        .fontSize(13)
        .fontColor('#6B7280')
        .width(56)
        .textAlign(TextAlign.End)
    }
    .width('100%')
    .padding({ left: 16, right: 16, top: 6, bottom: 6 })
  }

  @Builder
  switchRow(label: string, desc: string, isOn: boolean, onChange: (v: boolean) => void) {
    Row() {
      Column({ space: 3 }) {
        Text(label).fontSize(14).fontColor('#1A1C1E')
        if (desc.length > 0) {
          Text(desc).fontSize(11).fontColor('#9AA0A6')
        }
      }
      .alignItems(HorizontalAlign.Start)
      .layoutWeight(1)
      Toggle({ type: ToggleType.Switch, isOn: isOn })
        .selectedColor('#2656A8')
        .onChange((v: boolean): void => { onChange(v); })
    }
    .width('100%')
    .padding({ left: 16, right: 16, top: 10, bottom: 10 })
  }

  private fmt(value: number): string {
    if (value >= 100) {
      return Math.round(value) + ' ms';
    }
    return value.toFixed(2);
  }

  build() {
    Scroll() {
      Column({ space: 2 }) {
        Row() {
          Text('←').fontSize(24).fontColor('#1A1C1E')
            .onClick((): void => { router.back(); })
          Text('设置').fontSize(17).fontWeight(FontWeight.Medium).fontColor('#1A1C1E').margin({ left: 12 })
        }
        .width('100%')
        .padding({ left: 18, right: 18, top: 14, bottom: 4 })

        this.sectionTitle('发音人')
        Column({ space: 10 }) {
          Row({ space: 10 }) {
            ForEach(TtsVoices.list(), (voice: TtsVoice) => {
              Text(voice.name + '（' + voice.gender + '）')
                .fontSize(13)
                .fontColor(this.voiceId === voice.id ? '#FFFFFF' : '#2656A8')
                .padding({ left: 12, right: 12, top: 8, bottom: 8 })
                .backgroundColor(this.voiceId === voice.id ? '#2656A8' : '#EAF0FA')
                .borderRadius(16)
                .onClick((): void => {
                  this.voiceId = voice.id;
                  this.controller.setVoice(voice.id);
                })
            })
          }
          .width('100%')
          .flexWrap(FlexWrap.Wrap)
          Text('切换发音人后，已缓存的音频会按新音色重新合成')
            .fontSize(11)
            .fontColor('#9AA0A6')
            .margin({ top: 4 })
        }
        .width('100%')
        .padding(14)
        .backgroundColor('#FFFFFF')
        .borderRadius(12)
        .margin({ left: 16, right: 16 })

        this.sectionTitle('声音参数')
        Column() {
          this.sliderRow('语速', this.speed, 0.5, 2.0, 0.05, (v: number): void => {
            this.speed = v;
            this.controller.setSpeed(v);
          })
          this.sliderRow('音调', this.pitch, 0.5, 2.0, 0.05, (v: number): void => {
            this.pitch = v;
            this.controller.setVolume(this.volume);
          })
          this.sliderRow('音量', this.volume, 0.0, 1.0, 0.05, (v: number): void => {
            this.volume = v;
            this.controller.setVolume(v);
          })
        }
        .width('100%')
        .backgroundColor('#FFFFFF')
        .borderRadius(12)
        .margin({ left: 16, right: 16 })

        this.sectionTitle('朗读节奏（越大越有呼吸感）')
        Column() {
          this.sliderRow('段落停顿', this.paragraphPauseMs, 100, 1500, 20, (v: number): void => {
            this.paragraphPauseMs = v;
            this.controller.setPauseLevel('paragraphPauseMs', v);
          })
          this.sliderRow('句末停顿', this.sentencePauseMs, 50, 800, 10, (v: number): void => {
            this.sentencePauseMs = v;
            this.controller.setPauseLevel('sentencePauseMs', v);
          })
          this.sliderRow('逗号停顿', this.commaPauseMs, 0, 500, 10, (v: number): void => {
            this.commaPauseMs = v;
            this.controller.setPauseLevel('commaPauseMs', v);
          })
        }
        .width('100%')
        .backgroundColor('#FFFFFF')
        .borderRadius(12)
        .margin({ left: 16, right: 16 })

        this.sectionTitle('文本处理')
        Column() {
          this.switchRow('显式停顿标签', '用 <break> 精确控制句中停顿', this.useBreaks, (v: boolean): void => {
            this.useBreaks = v;
            this.controller.setSettingBool('useBreaks', v);
          })
          this.switchRow('数字中文化', '2024年 → 二零二四年，12.5% → 百分之十二点五', this.expandNumbers, (v: boolean): void => {
            this.expandNumbers = v;
            this.controller.setSettingBool('expandNumbers', v);
          })
          this.switchRow('多音字纠偏', '重庆 → chóng庆，银行 → yín行', this.correctPolyphone, (v: boolean): void => {
            this.correctPolyphone = v;
            this.controller.setSettingBool('correctPolyphone', v);
          })
          this.switchRow('跳过括号补充', '不朗读（）【】中的内容', this.skipBrackets, (v: boolean): void => {
            this.skipBrackets = v;
            this.controller.setSettingBool('skipBrackets', v);
          })
          this.switchRow('跳过代码块', '不朗读代码与等宽缩进内容', this.skipCodeBlocks, (v: boolean): void => {
            this.skipCodeBlocks = v;
            this.controller.setSettingBool('skipCodeBlocks', v);
          })
          this.switchRow('缓存合成音频', '同一句只合成一次，之后秒开', this.cacheAudio, (v: boolean): void => {
            this.cacheAudio = v;
            this.controller.setSettingBool('cacheAudio', v);
          })
        }
        .width('100%')
        .backgroundColor('#FFFFFF')
        .borderRadius(12)
        .margin({ left: 16, right: 16 })

        this.sectionTitle('关于')
        Column({ space: 8 }) {
          Text('离线听书 1.0.0')
            .fontSize(14)
            .fontColor('#1A1C1E')
          Text('· 语音在手机本地合成，不联网、不上传文字\n' +
            '· 应用未申请网络权限，离线可用由系统层面保证\n' +
            '· 支持 EPUB / TXT / PDF / MOBI·AZW3 / DOCX / FB2\n' +
            '· 带 DRM 的电子书无法解析，需要无 DRM 版本')
            .fontSize(12)
            .fontColor('#6B7280')
            .lineHeight(20)
          Button('返回书架')
            .fontSize(14)
            .backgroundColor('#2656A8')
            .margin({ top: 8 })
            .onClick((): void => {
              router.back();
            })
        }
        .width('100%')
        .alignItems(HorizontalAlign.Start)
        .padding(16)
        .backgroundColor('#FFFFFF')
        .borderRadius(12)
        .margin({ left: 16, right: 16, bottom: 30 })
      }
      .width('100%')
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#F5F6F8')
  }
}
