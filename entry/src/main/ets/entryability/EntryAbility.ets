import { UIAbility, common } from '@kit.AbilityKit';
import { window } from '@kit.ArkUI';
import { LibraryStore } from '../core/store/LibraryStore';
import { SettingsStore } from '../core/store/SettingsStore';
import { PlayerController } from '../core/player/PlayerController';

export default class EntryAbility extends UIAbility {
  async onCreate(): Promise<void> {
    const ctx: common.UIAbilityContext = this.context as common.UIAbilityContext;

    // 书目库
    const library: LibraryStore = LibraryStore.getInstance();
    await library.init(ctx);

    // 用户设置
    const settings: SettingsStore = SettingsStore.getInstance();
    await settings.init(ctx);

    // 播放器（离线语音引擎在首次播放时懒加载，避免拖慢启动）
    const player: PlayerController = PlayerController.getInstance();
    await player.init(ctx, library, settings);

    console.info('[EntryAbility] 初始化完成（离线模式，未申请网络权限）');
  }

  onWindowStageCreate(windowStage: window.WindowStage): void {
    windowStage.loadContent('pages/Index', (err): void => {
      if (err.code) {
        console.error('[EntryAbility] 页面加载失败：' + err.message);
        return;
      }
      console.info('[EntryAbility] 首页加载完成');
    });
  }

  onDestroy(): void {
    PlayerController.getInstance().release();
  }

  onForeground(): void {
    console.info('[EntryAbility] 进入前台');
  }

  onBackground(): void {
    console.info('[EntryAbility] 进入后台（播放在 AVPlayer 中继续）');
  }
}
