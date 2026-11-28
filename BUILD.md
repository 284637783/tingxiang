# 构建与上机指南（Mate70 / HarmonyOS）

本文档假设你要把这个工程编译成 HAP，装到自己的 Mate70 上侧载使用。

---

## 一、环境准备

| 项目 | 要求 |
|---|---|
| DevEco Studio | **6.1.0 Release 或更高**（本工程用 `modelVersion 5.0.0` 的工程结构） |
| HarmonyOS SDK | **5.0.0(12) API** 及以上（工程里 `compatibleSdkVersion` 设为 `5.0.0(12)`） |
| 真机 | 华为 Mate70（HarmonyOS 5 / 6 / 7 均可） |
| 华为开发者账号 | 自用侧载不需要；上架或用 HMS 能力时才需要 |

安装 DevEco Studio 时勾选 **HarmonyOS SDK（API 12+）**、**ArkTS/Style**、**HUAWEI DevEco Device Manager**。

---

## 二、导入工程

1. DevEco Studio → **File > Open**，选择本工程根目录（含 `build-profile.json5` 的那一层）。
2. 等待 hvigor 同步完成（右下角有进度条）。若提示缺少 SDK，按提示安装。
3. 若工程结构因 DevEco 版本不同而报错，用 **File > Sync and Refresh Project** 或
   **Tools > Sync Project** 重新同步；实在不行可新建一个 Empty Ability 工程，
   把 `entry/src/main/ets` 与资源目录覆盖进去。

---

## 三、签名配置

自用侧载用 **自动签名** 最省事：

1. **File > Project Structure > Signing Configs**
2. 勾选 **Automatically generate signature**
3. 登录华为开发者账号（不是必须，只在勾选自动签名时需要）
4. 选中 **entry** 模块，确认 **Bundle Name** 与 `AppScope/app.json5` 一致
   （`com.offlinelisten.booktts`）。包名冲突时改成你自己的。

> 自动签名生成的证书有效期一年，到期后重新勾选即可。
> 证书文件（.p12/.cer/.p7b）不要提交到代码仓库；根目录 `build-profile.json5`
> 里的 `signingConfigs` 模板故意留空。

---

## 四、编译与运行

1. 设备连上电脑，在 DevEco 的设备列表里选中你的 Mate70（**必须用真机**，
   语音合成与文件选择依赖真机环境）。
2. 点 **Run**（Shift+F10）。DevEco 会编译 HAP、装到手机并启动。
3. 手机上首次运行需要确认安装（调试签名会弹窗，允许即可）。

### 产物位置

编译产物在：

```
entry/build/default/outputs/default/entry-default-signed.hap
```

也可以直接把这个 `.hap` 拷到手机，用 **HiSuite** 或华为手机助手安装到 Mate70。

---

## 五、运行时检查清单

应用装好后按这个顺序验证：

| 步骤 | 预期结果 |
|---|---|
| 打开应用 | 书架为空，显示"导入书"按钮 |
| 点"导入书"，选一个 EPUB | 提示"已导入 1 本书"，书架出现条目、封面、章节数 |
| 点"收听" | 进入播放器，出现封面、章节标题、进度条 |
| 点播放 | 先短暂"加载"，随后**开始朗读**（首次会有一次合成耗时） |
| 听 3～5 句 | 句间停顿自然、章节切换有呼吸感 |
| 关掉手机网络（开飞行模式） | **播放完全正常** —— 这是本应用的核心验收点 |
| 杀掉应用重进 | 书架还在，进度还在上次的位置 |

---

## 六、常见问题

### Q1：装不上 / 提示"应用与设备不兼容"

- 确认手机是 HarmonyOS 5/6/7。纯血鸿蒙（NEXT）**只认 HAP**，本工程产出的是 HAP，没问题。
- 确认 `compatibleSdkVersion` 不高于手机系统版本。工程默认 `5.0.0(12)`，
  HarmonyOS 4.x 的机器需要把它降到 `4.2.0(11)` 并同步 SDK。

### Q2：编译报 Core Speech Kit 相关类型错误

HarmonyOS 5 → 6 → 7 之间 `textToSpeech` 的接口签名有小幅变化。
**所有 SDK 直接调用都集中在 `entry/src/main/ets/core/tts/TtsEngine.ets` 一个文件里**，
按需改这三处即可：

1. `createEngine` 的参数结构（`CreateEngineParams`）
2. `speak` 的参数结构（`SpeakParams`，`requestId` / `sessionId` 字段名在不同版本不同）
3. `CallbackListener` 的回调签名

改完重新 `Sync Project` 即可，其余文件不受影响。

### Q3：能导入，但朗读没声音

- 确认手机系统语音引擎可用：**设置 > 智慧助手 > 智慧语音 > 语音引擎**，把华为语音引擎设为默认。
- 首次播放会有一段合成耗时，属正常（端侧模型首次加载）。
- 看日志：`hdc shell hilog | grep TtsEngine`，会有明确的错误码。

### Q4：PDF 导入后提示"没有可提取的文字层"

这是扫描件/图片型 PDF。离线环境没有 OCR，无法处理。
请先用其他工具转成 TXT/EPUB 再导入。

### Q5：导入时提示"无法读取所选文件"

少数手机的文档提供方返回的是 `content://` URI 而不是 `file://`。
这种情况在 `core/store/ImportService.ets` 的 `importUri` 里处理：
`fileIo.copyFileSync(uri, dest)` 失败会回退到"读字节再写盘"。
如果你的设备仍失败，可改用 `@kit.CoreFileKit` 的 `fs.open(uri)` 读取，
其余逻辑不用动。

### Q6：想上架应用市场

按华为审核要求，语音合成属于"自定义朗读服务"，需要：

1. 接入华为账号登录并做**真实身份核验**（实名）
2. 补齐隐私政策与《用户协议》，声明"文字内容不出设备"
3. 在 `module.json5` 里补齐需要申请的权限
4. 通过 AppGallery Connect 创建应用并提交审核

当前代码按"自用侧载"实现，隐私相关的结构留在了 `core/store/SettingsStore.ets`，
便于扩展。

---

## 七、工程结构小贴士

- **改文本管线**：`core/text/` 下的 5 个文件，改完记得同步 `tools/preview/core.js`
  （浏览器调试台），否则调试台和手机表现会不一致。
- **加格式支持**：在 `core/parser/` 新建解析器，实现成 `ParsedBook`，
  然后在 `ParserRegistry.detectFormat` 里登记扩展名即可，UI 层无需改动。
- **换语音方案**：`core/tts/TtsEngine.ets` 是唯一的 SDK 接触点。
  若要换成本地打包的神经 TTS 模型（如 Piper），在这里替换实现即可，
  缓存与播放链路不用动。
