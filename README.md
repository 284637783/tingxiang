<div align="center">
  <img src="docs/images/tingxiang-192.png" width="96" alt="听享 应用图标" />
  <h1>听享</h1>
  <p><b>面向华为 Mate70 的全离线有声书阅读器 + 本地音乐播放器</b></p>
  <p>
    <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue.svg" alt="MIT License"></a>
    <img src="https://img.shields.io/badge/platform-Android%20%7C%20HarmonyOS%20NEXT-brightgreen.svg" alt="Platform">
    <img src="https://img.shields.io/badge/tests-322%20passed-success.svg" alt="322 tests passed">
    <img src="https://img.shields.io/badge/network-lyrics%20only%20%28optional%29-orange.svg" alt="Network">
  </p>
</div>

> **English summary** — Tingxiang is an offline-first audiobook reader and local music player for
> Huawei Mate70. It parses EPUB / TXT / PDF / MOBI / DOCX / FB2 into clean text and reads it aloud
> with the phone's own TTS engine: proper pauses, Chinese number reading, and polyphone correction.
> It also plays local music with synced lyrics. **Nothing is uploaded.** The only outbound request
> in the entire app is an optional lyrics lookup, and it sends nothing but a song title and artist.

---

## 这是什么

把 Kindle 那种「只能看书」的体验搬到手机上，再配一个本地音乐播放器：

- **听书**：导入电子书 → 自动解析正文与章节 → 用手机自带的语音引擎朗读。
  断句有呼吸感、数字按中文读、多音字不读错。
- **音乐**：扫描手机里的音频，勾选入库，用系统播放器内核播放，支持队列、随机/单曲/列表、歌词同步。

**全程在手机本地完成** —— 解析、合成、播放都在本机，书稿正文一个字节都不会发出去。

---

## 亮点

### 听书

| 能力 | 说明 |
|---|---|
| **六种格式** | EPUB / TXT / PDF / MOBI(AZW3) / DOCX / FB2，自动识别魔数，不需要选扩展名 |
| **中文数字读法** | 「2005 年」「3.5 公里」读成「二〇〇五年」「三点五公里」，不是「两千零五」 |
| **多音字纠偏** | 154 条多音字词典 + 拼音→IPA 转换；引擎支持 `<phoneme>` 时自动标注，判定可跨段落借上下文 |
| **句尾声调修正** | 引擎读句末标点会给最后一个字套上句末语调，听着像「句尾字声调怪」；默认去掉末尾标点，停顿交给段落换气 |
| **九种播音风格** | 标准播音 / 男播音员 / 女播音员 / 温柔女声 / 知性女士 / 可爱女童 / 率性御姐 / 清纯少女 / 阳光男生 |
| **内置神经语音** | 自带 AISHELL-3 神经语音模型（174 个说话人，含 **36 个真男声**），完全离线推理；系统引擎没有男声时自动接管 |
| **音色性别标注** | 引擎音色名看不出性别时，可以手动标「男声 / 女声」，播音风格就能挑对音色 |
| **语速与音调** | 0.5× – 2.0×，在**播放层**生效（`MediaPlayer.setPlaybackParams`），带音高保持 |
| **点哪读哪** | 阅读模式下点任意段落，立刻从那里开始朗读 |
| **睡眠定时** | 15 / 30 / 45 / 60 分钟，到点自动停 |
| **断点续播** | 关掉应用再打开，书架底部播放条原样还原：哪本书、哪一章、章内第几个字都记得 |
| **章节速览** | 目录弹窗一键跳章；语音缓存命中时瞬间开播 |
| **自动续播** | 息屏、切后台、音频焦点被抢之后自己爬回来，不再「莫名其妙暂停」 |
| **阅读进度** | 书架上直接显示「已读 N%」，正在听的那本永远排在最上面 |
| **音色选择** | 设置页第一张卡只写「现在是谁在读 + 试听 + 更换」，其余收进对话框，一眼看懂就会用 |
| **播放日志** | 记录每一个可能让声音断开的瞬间，异常时复制一份就能定位到具体是哪一条路 |

### 音乐

| 能力 | 说明 |
|---|---|
| **本机曲库** | 扫描 MediaStore，勾选入库（不自动塞满你的歌库） |
| **播放队列** | 可跳转到任意一首、移出队列；队列和位置跨重启保留 |
| **播放模式** | 随机 / 单曲 / 列表三态合一，**每个状态有自己的图标**，不用靠猜 |
| **歌词** | 点封面切歌词视图，随歌滚动高亮；可联网搜、可导入 `.lrc`、可粘贴、可手动微调同步 |
| **后台播放** | 前台服务 + MediaSession，息屏、切换应用继续播 |
| **锁屏 / 耳机控制** | 锁屏面板与耳机按键可控制上一首 / 播放 / 下一首 |
| **音频焦点** | 别的应用抢占音频时自动暂停，耳机拔出自动暂停；焦点稍后归还时**自动续播** |

---

## 两个版本，怎么选

|  | **Android / APK 版** | **HarmonyOS NEXT 版** |
|---|---|---|
| 目录 | [`android/`](android/) | 本仓库根目录（`entry/` + `AppScope/`） |
| 适配机型 | **HarmonyOS 4.x / Android 8+（你的 Mate70）** | HarmonyOS 5 / NEXT |
| 安装方式 | 侧载 APK，免开发环境 | DevEco Studio 签名后真机安装 |
| 语音引擎 | Android 系统 TTS（`TextToSpeech`） | Core Speech Kit 端侧模式 |
| 多音字 | 规则算读音 + `<phoneme>`（可选，默认关） | `[=pinyin]` 原生标注（始终生效） |
| 音乐播放器 | ✅ 完整 | ❌ 未实现 |

**你是 HarmonyOS 4.3.0，属于双框架系统，可以直接装 APK** —— 日常用请走 Android 版。
NEXT 版是给将来升级到纯血鸿蒙时准备的，工程是完整的。

---

## 安装

### 先看这里：Releases 里有什么

| 文件 | 大小 | 说明 |
|---|---|---|
| [`tingxiang-v1.10.12.apk`](releases) | ≈ 99 MB | 已签名的正式版 APK，手机上直接点开安装（内置了离线神经语音模型，所以体积比之前大） |
| `tingxiang-android-source-v1.10.12.zip` | ≈ 1.5 MB | Android 版完整源码（Kotlin + Compose），可直接用 Android Studio 打开 |
| `tingxiang-harmonyos-source-v1.10.5.zip` | ≈ 0.2 MB | HarmonyOS NEXT 版完整源码（ArkTS），用 DevEco Studio 打开。**v1.10.6–v1.10.12 只改了安卓版**，这份源码没有变化，仍是 v1.10.5 那一份（见 v1.10.5 的 Release） |

两个源码包就是本仓库对应目录的完整拷贝，**不依赖本仓库也能独立打开编译**。

> 源码包**不包含**神经语音的原生库（52 MB）和声学模型（40 MB）——
> 它们是第三方二进制，塞进来源码包就超过 90 MB 了。
> 要自己编译 APK，先跑一次 `tools/fetch-neural-assets.ps1` 把它们取回来
> （全部来自 sherpa-onnx 官方发布，可复现）。

> 文件名是纯 ASCII：GitHub 的 Release 资产名会**自动剥掉非 ASCII 字符**，
> 所以中文文件名传上去会变成 `-v1.9.0.apk` 这种残缺名字 —— 这里干脆直接用英文名，省得下载时踩坑。
> 应用本身在桌面上的名字仍然是「听享」。

### Android / APK 版（推荐给 HarmonyOS 4.x）

1. 到本仓库的 **[Releases](releases)** 页面下载 `tingxiang-v1.10.12.apk`；
2. 把 APK 传到手机（微信文件传输助手 / 数据线 / U 盘都行）；
3. 在「文件管理」里点这个 APK；
4. 首次安装会提示「未知来源应用」，按提示允许**文件管理**（或你使用的浏览器）安装；
5. 如果 HarmonyOS 提示「纯净模式」或「应用风险」，按提示选择「继续安装」。

用 adb 的话（需要先装 [Android SDK Platform-Tools](https://developer.android.com/tools/releases/platform-tools)）：

```powershell
.\adb.exe install -r "tingxiang-v1.10.12.apk"
```

**直接覆盖安装即可升级**，签名密钥没有变，手机上已有的数据和设置都会保留。

<details>
<summary>需要的权限说明</summary>

| 权限 | 用途 |
|---|---|
| `READ_MEDIA_AUDIO` | 扫描本机音频（Android 13+） |
| `READ_EXTERNAL_STORAGE` | 同上（Android 12 及以下，`maxSdkVersion=32`） |
| `TTS_TEXT_TO_SPEECH` | 调用系统语音引擎朗读 |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | 后台播放音乐与朗读 |
| `POST_NOTIFICATIONS` | 通知栏播放控制 |
| `WAKE_LOCK` / `VIBRATE` | 息屏继续播放 |
| `INTERNET` | **仅用于歌词搜索**（见下方「隐私」） |

</details>

### HarmonyOS NEXT 版

1. 安装 [DevEco Studio](https://developer.huawei.com/consumer/cn/deveco-studio/)；
2. `File > Open`，选本仓库根目录；
3. `File > Project Structure > Signing Configs`，勾选 **Automatically generate signature**；
4. `Build > Build Hap(s)/APP(s) > Build Hap(s)`，或直接连真机点 **Run**。

详细步骤见 [BUILD.md](BUILD.md)。

---

## 使用指南

### 一、导入电子书

书架页右上角有一个 **「导入」** 按钮（书架 + 加号图标），点它会打开系统文件选择器，
选中 EPUB / TXT / PDF / MOBI / DOCX / FB2 文件即可。导入后应用会：

1. 把文件复制到应用私有目录（原始文件不会被改动或删除）；
2. 解析书名、作者、章节；
3. 记下当前读到哪一章、章内第几个字。

> 微信、QQ 里收到的文件也能直接用：先用「用其他应用打开 → 听享」发送过来。

### 二、听书

- **书架页**列出所有导入的书，每本下面显示「格式 · 章节数 · 字数」和阅读进度条；
- 点书 → 进入**播放器**：大播放键、语速调节、睡眠定时、目录、阅读；
- **点封面**切换「阅读模式」：可以调字号 / 行距 / 主题，**点任意段落就从那里开始朗读**；
- 底部常驻的迷你播放条让你在书架页也能直接控制朗读和音乐，不用来回切页面。

### 三、设置音色与风格

「设置 → 播音风格」选一种播音腔调，应用会自动挑一个**性别匹配**的引擎音色。
如果引擎的音色名看不出性别（很多引擎就叫「音色1」「中文语音」），可以在「设置 → 音色」里
逐个标注「男声 / 女声」，之后风格就能挑对了。

「设置 → 语音引擎诊断」（点「展开」）可以导出当前引擎的全部音色清单，并统计出男声 / 女声 / 未识别各有多少。

### 四、音乐

1. **曲库页** → 右上角「添加歌曲」→ 扫描本机音频，或从文件选择器导入；
2. 勾选想听的歌 → 「添加所选」；
3. 点歌开始播放；点**封面**切到歌词视图。

### 五、歌词

四种来源，都可以用：

| 方式 | 说明 |
|---|---|
| **新歌自动搜**（默认开） | 换到没有歌词的歌时后台搜一次并存成本地 `.lrc`，搜到自动切歌词视图 |
| **搜歌词**（手动） | 按「歌名 歌手」搜候选，**网易云 + QQ 音乐两个源的结果会一起列出来**并标注来源 |
| **导入 .lrc** | 系统文件选择器选文件，中文歌词常见的 GBK 编码会自动识别 |
| **粘贴** | 直接把歌词粘进去 |

歌词对不准的时候，在歌词面板底部有「提前 / 延后 0.5 秒」微调，偏移会写回 `.lrc` 文件，长期有效。

> 歌词搜索只发「歌名 + 歌手」这一对字符串，不带任何其他信息。搜到的歌词立刻存成本地文件，
> 之后播放**完全不需要网络**。

### 六、断点续播

关掉应用再打开，底部播放条会原样还原上次的状态：听书显示到哪本书哪本书哪一章，
音乐显示上次那首歌和播放位置。**点播放会从上次的位置接着走。**

只还原状态，不自动出声 —— 冷启动自己播起来太打扰。

---

## 隐私与联网边界

这是本项目最要紧的一件事，所以单独列出来：

| 行为 | 是否联网 | 说明 |
|---|---|---|
| 解析电子书（EPUB/TXT/PDF/MOBI/DOCX/FB2） | **否** | 全部在本机完成 |
| 语音合成与朗读 | **否** | 用手机自带引擎 |
| 音乐播放、队列、歌词滚动 | **否** | 本机文件 |
| 导入 / 导出书架 | **否** | 只读写应用私有目录 |
| **歌词搜索** | **是（唯一一处）** | 只发「歌名 + 歌手」；下载后存成本地 `.lrc` |

- 从 v1.6.0 起，APK 声明了 `android.permission.INTERNET` —— 这是唯一一处让步，
  且**完全可选**：在播放器里把「自动搜歌词」关掉，就退回完全离线。
- 没有任何统计、埋点、账号体系或广告 SDK。
- 全部依赖只有 AndroidX / Compose / PDFBox，**没有引入任何第三方网络库**。

---

## 从源码构建

### Android 版

需要 JDK 17 和 Android SDK 34。

```powershell
# 在 android/ 目录下
.\gradlew.bat :app:assembleRelease      # 产出 app\build\outputs\apk\release\app-release.apk
.\gradlew.bat :app:testDebugUnitTest    # 跑单元测试
.\gradlew.bat :app:assembleDebug        # 调试包
```

签名密钥就在 `android/app/offlinelisten.keystore`（口令 `offlinelisten`）。
**换成你自己的密钥**才能避免别人用同一个密钥签名覆盖你的应用：

```powershell
keytool -genkeypair -v -keystore my.keystore -alias my -keyalg RSA -keysize 2048 -validity 10000
# 然后改 android/app/build.gradle.kts 里 signingConfigs 的 storeFile / storePassword / keyAlias / keyPassword
```

> 项目路径含中文时，Gradle 需要加 `android.overridePathCheck=true`。
> 跑单元测试时，测试 worker 无法从非 ASCII 路径加载类，把工程映射到一个纯 ASCII 路径再跑。

### HarmonyOS NEXT 版

见 [BUILD.md](BUILD.md)。

---

## 项目结构

```
.
├── entry/                    HarmonyOS NEXT 版主模块（ArkTS）
│   ├── core/parser/          六种格式解析器
│   ├── core/text/            文本管线：断句、多音字、SSML
│   ├── core/tts/             Core Speech Kit 封装
│   └── core/player/          播放状态机
├── AppScope/                 应用级配置与图标
├── android/                  Android / APK 版（Kotlin + Compose）
│   ├── app/src/main/java/com/offlinelisten/booktts/
│   │   ├── core/parser/      六种格式解析器
│   │   ├── core/text/        文本管线：断句、多音字、SSML
│   │   ├── core/tts/         系统 TTS 封装 + 音色匹配
│   │   ├── core/player/      听书播放状态机、进度、断点
│   │   ├── core/music/       本地音乐播放器、歌词抓取
│   │   ├── core/store/       书架 / 设置 / 会话持久化
│   │   ├── service/          前台服务 + MediaSession
│   │   └── ui/               Compose 界面
│   └── app/src/test/         322 项单元测试
├── tools/                    图标源图与生成脚本
└── docs/                     交付记录与图片
```

---

## 单元测试

```powershell
.\gradlew.bat :app:testDebugUnitTest
```

**322 项全部通过**，覆盖：

| 测试类 | 数量 | 覆盖内容 |
|---|---|---|
| `TextPipelineTest` | 52 | 断句、多音字（含跨段上下文）、数字读法、归一化、标签清理、跳过代码块 |
| `ReaderAndPresetTest` | 25 | 段落定位、播音风格、音色匹配 |
| `SessionRestoreTest` | 24 | 播放状态快照编解码、章内断点定位、续播位置、退出时是否在朗读 |
| `BookProgressTest` | 22 | 已读百分比、章节字数偏移、已读完标记的合并与清除 |
| `PlaybackWatchdogTest` | 20 | 卡死判定（合成 / 播放 / 调度三条路），慢引擎阈值 |
| `LyricsTest` | 18 | LRC 解析、候选打分与匹配 |
| `NeuralSpeakersTest` | 16 | 神经语音说话人选择与性别 |
| `PlaybackRulesTest` | 16 | 播完怎么办、上一首 / 下一首切到哪（单曲循环规则） |
| `SsmlProbeTest` | 15 | 引擎 SSML 支持探测的判定（对比式：慢引擎不误判） |
| `ParserTest` | 14 | 六种格式解析、编码嗅探 |
| `SearchHistoryTest` | 13 | 曲库「最近搜索」记录的规则（去重、排序、上限、存读） |
| `SentenceEndTest` | 13 | 句尾优化：去掉送给引擎的末尾句末标点，正文一个字不少 |
| `ExternalAudioTest` | 8 | 分享进来的音频存进应用目录：文件名安全、只删自己那份副本 |
| `ActiveSourceRuleTest` | 10 | 「最后活跃的播放来源」的判定、底部播放条该显示谁（冷启动不能误判成听书） |
| `MusicLibraryTest` | 10 | 分组、排序、搜索、去重合并 |
| `TrackCodecTest` | 10 | 曲库持久化编解码、外部音频并入曲库 |
| `PlaybackEndTest` | 7 | 「是不是已经读到全书末尾」的判定（读完重读不再闪退） |
| `ShelfOrderingTest` | 7 | 书架排序（在读的书置顶，其余不动） |
| `WavCacheTest` | 6 | 合成缓存与完整性校验 |
| `WavProbeTest` | 6 | WAV 时长读取（探测用） |
| `PlaybackEventLogTest` | 5 | 播放事件日志的环形缓冲与落盘 |
| `WavWriterTest` | 5 | WAV 写入与限幅 |

---

## 已知限制

1. **PDF**：只支持有文字层的 PDF。扫描件 / 图片型 PDF 无法离线识别（需要 OCR，离线做不到），
   应用会给出明确提示而不是输出乱码。特殊字体子集编码的 PDF 可能抽不出文字。
2. **DRM**：带 DRM 加密的 AZW / KFX 会被明确拒绝，不做破解。
3. **HUFF/CDIC 压缩的 MOBI**：暂不支持，会明确报错。
4. **男声**：系统引擎如果只有女声音色，「男播音员」就只能靠压低音调模拟。
   从 v1.10.0 起应用**自带一个离线神经语音模型**（AISHELL-3，174 个说话人，其中 36 个真男声），
   系统引擎给不出对应性别时会自动切过去；也可以在「设置 → 语音引擎」里手动选
   「内置神经语音（离线）」，再逐个试听挑音色。
   它的采样率是 8 kHz（电话音质），比手机自带引擎略糙，但换来的是**货真价实的男声**。
   系统引擎本身有没有男声，可以用「设置 → 语音引擎诊断（展开）→ 复制引擎音色清单」确认。
5. **歌词接口**：用的是网易云和 QQ 音乐的公开接口（非官方），可能随时失效或被限制。
   应用内置了双源互备和逐个候选重试；真的不行还有「导入 .lrc / 粘贴歌词」两条完全离线的路。
6. **NEXT 版的音乐播放器**尚未实现，只有听书功能。

---

## 版本记录

完整的功能演进与修复过程，见 **[docs/交付与版本记录.md](docs/交付与版本记录.md)**。

当前版本 **v1.10.12**（versionCode 40），主要变化：

| 版本 | 一句话 |
|---|---|
| v1.10.12 | 修「分享到听享的音频不会自动进播放列表」：分享过来的文件现在自动入曲库并持久化，队列与曲库一致（不再冲掉原来的队列），标题/歌手/时长从文件里读；一次性授权的文件会复制一份到应用目录，授权过期也照样能播；从曲库移除时顺手删掉副本 |
| v1.10.11 | 修「已读完的书点播放闪退」：读完再按播放改为从第 1 章重读（并清掉书架的已读完标记），章节越界有空章节都有兜底，还加了崩溃堆栈写进播放日志以便定位；修「每句话结尾那个字声调很怪」：送给引擎的文本去掉末尾句末标点（停顿交给段落停顿）、SSML 探测改成对比式（慢引擎不再被误判成不支持，多音字纠偏因此能真正生效）、多音字判定可以跨段落借上下文 |
| v1.10.10 | 曲库搜索加「最近搜索」：搜过的词留在搜索框下面，点一下就能再搜一次，不用每次重打；最多留 10 条，跨重启还在 |
| v1.10.9 | 修「上次听的是音乐，重新打开却还是听书的状态」：v1.10.8 只修了「存」的那一半，底部播放条自己的判定仍把 `preparing` 算成「听书在动」，冷启动还原断点时照样把播放条抢成听书；音乐播放也开始写播放日志，排查不再靠猜 |
| v1.10.8 | 修「上次听的是音乐，重新打开却变成听书的状态」：冷启动还原听书断点时被误判成「用户在听书」，把存的来源覆盖掉了 |
| v1.10.7 | 修「老是听到 speak 小于 / speak 大于」：应用自己加的 SSML 标签被引擎当文字念出来了，现在自动探测引擎认不认，不认就一个标签都不发；修「暂停后按播放又从第一句开始读」：续播从暂停的位置接着来 |
| v1.10.6 | 修「打开新书后暂停不了、切不了书、同一句反复重播」：神经语音的播放器能被停掉、看门狗不再把慢合成误判成卡死、整章解析挪出主线程；代码块默认不再朗读，XML 标签整块去掉 |
| v1.10.5 | 音色选择界面重做：设置页只留「现在是谁在读 + 试听 + 更换」，换音色收进对话框；诊断与日志挪到末尾并默认折叠 |
| v1.10.0 | 听书不再莫名暂停（加了看门狗自愈）；书架把在读的书置顶并显示已读百分比；内置神经语音，男播音员终于是真男声 |
| v1.9.1 | 单曲循环修好：播完会接着放，上一首 / 下一首能真正切歌 |
| v1.9.0 | 歌词搜索修好三个真 bug：QQ 取词接口 404、两个源不互搜、同名翻唱打平 |
| v1.8.1 | 导入按钮换成「书架＋号」图标，并加上「导入」二字 |
| v1.8.0 | 按钮全面重做：图标 + 文字 + 淡色底，一眼看出是按钮 |
| v1.7.1 | 导入入口收进顶栏，不再是右下角突兀的大药丸 |
| v1.7.0 | 断点续播：关掉应用再打开，书架底部播放条原样还原 |
| v1.6.1 | 「新歌自动搜歌词」改为默认开启 |
| v1.6.0 | 首次引入 `INTERNET` 权限 —— **只用于歌词搜索** |
| v1.5.x | 队列跨重启保留、播放模式三态合并、引擎诊断 |

---

## 参考

- [Android TextToSpeech 文档](https://developer.android.com/reference/android/speech/tts/TextToSpeech)
- [HarmonyOS Core Speech Kit](https://developer.huawei.com/consumer/cn/doc/harmonyos-references/core-speech-kit)
- [EPUB 3.3 规范](https://www.w3.org/TR/epub-33/)
- [PDFBox — PDF 文本抽取](https://pdfbox.apache.org/)

## License

[MIT](LICENSE) © 2026 Wei Liu
