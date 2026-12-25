package com.offlinelisten.booktts.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ListAlt
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.offlinelisten.booktts.core.tts.VoicePresets
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: MainViewModel, onBack: () -> Unit) {
    val settings = vm.settings()
    val state by vm.playerState.collectAsState()
    var copied by remember { mutableStateOf(false) }
    var showEventLog by remember { mutableStateOf(false) }
    var logCopied by remember { mutableStateOf(false) }
    var showVoicePicker by remember { mutableStateOf(false) }
    var showEnginePicker by remember { mutableStateOf(false) }
    var showDiag by remember { mutableStateOf(false) }
    val ctx = LocalContext.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            SectionCard("朗读音色") {
                if (!state.ttsReady && state.ttsMessage.isNotBlank()) {
                    Text(
                        state.ttsMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.height(8.dp))
                }
                VoiceSection(
                    vm = vm,
                    onPickVoice = { showVoicePicker = true },
                    onPickEngine = { showEnginePicker = true }
                )
            }

            SectionCard("播音风格") {
                Text(
                    "选一种风格，听享会自动挑一个性别相符、音质最好的音色，" +
                        "再叠加轻微的音调与语速微调。想自己指定声音，去上面「更换音色」。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                PresetPicker(vm, state.presetId)
                if (state.voiceHint.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        state.voiceHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            SectionCard("朗读参数") {
                SliderRow("语速", "${formatSpeed(settings.speed)}×", settings.speed, 0.5f, 2.0f) {
                    settings.speed = it
                    vm.setSpeed(it)
                }
                SliderRow("音调", "${formatSpeed(settings.pitch)}×", settings.pitch, 0.5f, 2.0f) {
                    settings.pitch = it
                    vm.setPitch(it)
                }
                SliderRow("音量", "${(settings.volume * 100).toInt()}%", settings.volume, 0f, 1f) {
                    settings.volume = it
                    vm.setVolume(it)
                }
                Text(
                    "这个音量是系统音量之外再乘一层：100% 表示不额外衰减。" +
                        "如果这里被调低了，听享就会比别的播放器更小声。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "音量增强",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "语音引擎的音量本来就比音乐小，同一个手机音量下听享会比别的" +
                        "音乐播放器小声一截。下面选一档，把语音拉到该有的响度。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                BoostPicker(settings.boostMode) { vm.setBoostMode(it) }
                Spacer(Modifier.height(8.dp))
                SwitchRow(
                    "播放层变调",
                    "由系统音频层做变调（与语音引擎无关，改音调立刻生效）。" +
                        "若这台机器播放层变调无效，可关掉它改用引擎变调。",
                    settings.playbackPitch
                ) { vm.setPlaybackPitch(it) }
            }

            SectionCard("拟人化朗读") {
                SwitchRow(
                    "阿拉伯数字转中文读法",
                    "2024 年读成「二零二四年」，3 点 05 分读成「三点零五分」",
                    settings.expandNumbers
                ) { settings.expandNumbers = it }
                SwitchRow(
                    "多音字纠偏",
                    "重庆 / 银行 / 银行行长 等按上下文发音。" +
                        "需要引擎支持 <phoneme> 标签（当前引擎：${state.ssmlSupport.label()}）",
                    settings.usePhoneme
                ) {
                    settings.usePhoneme = it
                    vm.setUsePhoneme(it)
                }
                SwitchRow(
                    "句尾优化",
                    "去掉送给引擎的文本末尾的句末标点。" +
                        "引擎读到句末标点会给最后一个字套上句末语调，汉字的声调轮廓被改动，" +
                        "听着就是「每句话结尾那个字声调很怪」；去掉后由段落停顿补上换气。" +
                        "关掉的话句末会拖一点腔，但语气更饱满。",
                    settings.stripSentenceEnd
                ) {
                    settings.stripSentenceEnd = it
                    vm.setStripSentenceEnd(it)
                }
                SwitchRow(
                    "使用 SSML 标签",
                    "开启后引擎会处理 <break> 停顿，并用 <voice gender> 请求对应性别的音色。" +
                        "应用会自动检测引擎认不认这些标签 —— 不认就自动按纯文本朗读，" +
                        "免得听到「speak 小于」「speak 大于」（当前引擎：${state.ssmlSupport.label()}）",
                    settings.useSsml
                ) {
                    settings.useSsml = it
                    vm.setUseSsml(it)
                }
                SwitchRow(
                    "跳过 EPUB 注释与脚注",
                    "避免把编者按、脚注一起念出来",
                    settings.skipAnnotations
                ) { settings.skipAnnotations = it }
                SwitchRow(
                    "跳过代码块",
                    "技术书听书必备：代码围栏（```）和缩进代码都不念。" +
                        "不然 if (speak < 100) 这种会被一个字一个字念出来，" +
                        "< 还会被念成「小于」。小说不受影响。",
                    settings.skipCodeBlocks
                ) { settings.skipCodeBlocks = it }
                SwitchRow(
                    "跳过括号补充说明",
                    "朗读时略去（……）这类补充内容",
                    settings.skipBrackets
                ) { settings.skipBrackets = it }
                SwitchRow(
                    "自动播放下一章",
                    "本章结束后自动接着读下一章",
                    settings.autoNextChapter
                ) { settings.autoNextChapter = it }
            }

            SectionCard("停顿节奏") {
                Text(
                    "现在整段文字是一次性交给引擎合成的，句间的停顿由引擎按标点自己决定，" +
                        "所以这里只需要调段落之间的换气长短。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                SliderRow(
                    "段落之间",
                    "${settings.paragraphPauseMs} ms",
                    settings.paragraphPauseMs.toFloat(),
                    0f, 1500f
                ) { settings.paragraphPauseMs = (it / 10f).toInt() * 10 }
                SliderRow(
                    "停顿倍率",
                    "${formatSpeed(settings.pauseScale)}×",
                    settings.pauseScale,
                    0.5f, 2.0f
                ) { settings.pauseScale = it }
            }

            val diagNow = vm.engineDiagnostics()
            CollapsibleSectionCard(
                title = "语音引擎诊断",
                summary = "${diagNow.engineName.ifBlank { "系统默认" }} · " +
                    "中文音色 ${diagNow.chineseVoices} 个 · 展开看引擎细节",
                expanded = showDiag,
                onToggle = { showDiag = !showDiag }
            ) {
                val diag = vm.engineDiagnostics()
                Text(
                    "引擎包名：${diag.enginePackage.ifBlank { "未知" }}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "引擎名称：${diag.engineName.ifBlank { "未知" }}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "音色总数：${diag.totalVoices}（中文 ${diag.chineseVoices}，" +
                        "本地中文 ${diag.localChineseVoices}）",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "当前生效音色：${diag.actualVoice.ifBlank { "未知" }}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "最近下发语速：${formatSpeed(diag.lastRate)}×" +
                        if (diag.rateAccepted) "（引擎已接受）" else "（引擎拒绝了语速设置）",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "变速方式：" + if (diag.playbackSpeed) {
                        "播放层变速（与引擎无关，音高保持，改速即时生效）"
                    } else {
                        "引擎语速（这台机器不支持播放层变速，已改为让引擎按新语速重新合成）"
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "变调方式：" + if (diag.playbackPitch) {
                        "播放层变调（与引擎无关，改音调即时生效）"
                    } else {
                        "引擎变调（这台机器不支持播放层变调，已改为让引擎按新音调重新合成）"
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "当前音调：${formatSpeed(diag.lastPitch)}×",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "中文音色性别：男 ${diag.maleVoices} · 女 ${diag.femaleVoices} · 未识别 ${diag.unknownVoices}",
                    style = MaterialTheme.typography.bodySmall
                )
                if (diag.maleVoices == 0 && diag.chineseVoices > 0) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "这个引擎里没有男声音色。所谓「男播音员」只能是把女声压低来模拟 —— " +
                            "听起来仍然是女声。真正的男声只能来自：换一个多音色的引擎" +
                            "（讯飞语记 / 讯飞有声），或者用内置的神经语音。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "内置神经语音：${diag.neuralStatus.ifBlank { "未加载" }}" +
                        "（含 ${diag.neuralMaleVoices} 个男声）",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = {
                    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as? android.content.ClipboardManager
                    cm?.setPrimaryClip(
                        android.content.ClipData.newPlainText("听享引擎诊断", vm.engineReport())
                    )
                    copied = true
                }) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("复制引擎音色清单")
                }
                if (copied) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "已复制到剪贴板。把这段文字发回来，就能准确判断这台手机的引擎到底有哪些音色。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "如果这里显示的音色和上面选的不一样，说明这个引擎不支持切换音色 —— " +
                        "在系统里下载更多语音包，或安装讯飞语记 / 讯飞有声后切换引擎。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            SectionCard("播放日志") {
                Text(
                    "记录播放链路上每一个「可能让声音断掉」的瞬间：音频焦点被抢、播放器报错、" +
                        "引擎吞了合成任务、前台服务被系统杀掉……" +
                        "下次再遇到莫名暂停，把这里的文字发回来就能定位到具体是哪一条路。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { showEventLog = true }) {
                        Icon(
                            Icons.Filled.ListAlt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("查看")
                    }
                    OutlinedButton(onClick = {
                        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                            as? android.content.ClipboardManager
                        cm?.setPrimaryClip(
                            android.content.ClipData.newPlainText("听享播放日志", vm.playbackEventLog())
                        )
                        logCopied = true
                    }) {
                        Icon(
                            Icons.Filled.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("复制")
                    }
                }
                if (logCopied) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "已复制到剪贴板，直接粘给我就行。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = {
                    vm.clearPlaybackEventLog()
                    logCopied = false
                }) {
                    Icon(
                        Icons.Filled.DeleteSweep,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("清空日志")
                }
            }

            SectionCard("后台运行（开车听书必看）") {
                Text(
                    "开车听书时手机全程息屏，系统为了省电会「冻结」后台应用，" +
                        "播放随时可能被掐断 —— 这一条代码改不了，只能在系统里放开：",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "① 设置 → 应用 → 应用启动管理 → 听享 → 手动管理 → 三个开关全开\n" +
                        "② 设置 → 电池 → 更多设置 → 关闭「优化电池使用」，或把听享加进白名单\n" +
                        "③ 设置 → 电池 → 后台活动 → 听享 → 允许后台运行 / 允许自动启动",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { openAppDetail(ctx) }) {
                    Icon(
                        Icons.Filled.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("打开「听享」的系统设置页")
                }
            }

            SectionCard("存储") {
                Text(
                    "语音缓存：${formatSize(vm.cacheSizeBytes())}",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { vm.clearAudioCache() }) {
                    Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("清空语音缓存")
                }
            }

            SectionCard("关于") {
                Text("听享 v1.10.5", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    "书稿解析与朗读全部在本机完成，语音使用手机系统自带的 TTS 引擎，同样无需联网。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "唯一的联网行为：音乐播放器里的「搜歌词」。" +
                        "它只会把「歌名 + 歌手」发给歌词服务，下载到的歌词立刻存成本地文件，" +
                        "之后播放不再需要网络。不联网时应用照常工作，" +
                        "歌词可以用「导入 .lrc」或「粘贴歌词」代替。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(32.dp))
        }
    }

    if (showEventLog) {
        AlertDialog(
            onDismissRequest = { showEventLog = false },
            title = { Text("播放日志") },
            text = {
                Column(
                    Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        vm.playbackEventLog(),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as? android.content.ClipboardManager
                    cm?.setPrimaryClip(
                        android.content.ClipData.newPlainText("听享播放日志", vm.playbackEventLog())
                    )
                    showEventLog = false
                }) {
                    Icon(
                        Icons.Filled.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("复制")
                }
            },
            dismissButton = {
                TextButton(onClick = { showEventLog = false }) { Text("关闭") }
            }
        )
    }

    if (showVoicePicker) {
        VoicePickerDialog(vm = vm, onDismiss = { showVoicePicker = false })
    }

    if (showEnginePicker) {
        EnginePickerDialog(vm = vm, onDismiss = { showEnginePicker = false })
    }
}

/**
 * 打开应用在系统设置里的详情页。
 *
 * 权限、耗电、后台活动这几项都收在同一个页面里 ——
 * 「开车听书被系统掐断」这件事有一半要靠在这里手动放行。
 */
private fun openAppDetail(ctx: android.content.Context) {
    try {
        val i = android.content.Intent(
            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            android.net.Uri.parse("package:${ctx.packageName}")
        )
        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    } catch (e: Throwable) {
        // 打不开就算了
    }
}


@Composable
private fun PresetPicker(vm: MainViewModel, currentId: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        VoicePresets.ALL.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { preset ->
                    val selected = preset.id == currentId
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { vm.setPreset(preset.id) },
                        colors = androidx.compose.material3.CardDefaults.cardColors(
                            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surface
                        )
                    ) {
                        Column(Modifier.padding(10.dp)) {
                            Text(
                                preset.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                preset.desc,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun BoostPicker(current: Int, onChange: (Int) -> Unit) {
    val modes = listOf(
        Triple(0, "关闭", "保持引擎原始电平"),
        Triple(1, "标准", "拉到与一般音乐相当的响度"),
        Triple(2, "增强", "比一般音乐还响一些")
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        modes.forEach { (id, name, desc) ->
            val selected = id == current
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onChange(id) },
                colors = androidx.compose.material3.CardDefaults.cardColors(
                    containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surface
                )
            ) {
                Column(Modifier.padding(10.dp)) {
                    Text(
                        name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                    )
                    Text(
                        desc,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

/**
 * 默认收起的卡片。
 *
 * 排障用的内容（引擎诊断、播放日志这类）一行也不该占在设置页正中间，
 * 平时折起来只留一句摘要，需要时点「展开」才铺开。
 */
@Composable
private fun CollapsibleSectionCard(
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    if (!expanded) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            summary,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                TextButton(onClick = onToggle) {
                    Text(if (expanded) "收起" else "展开")
                }
            }
            if (expanded) {
                Spacer(Modifier.height(8.dp))
                content()
            }
        }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(2.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(10.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SliderRow(
    title: String,
    valueText: String,
    value: Float,
    min: Float,
    max: Float,
    onChange: (Float) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(
                valueText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = value.coerceIn(min, max),
            onValueChange = onChange,
            valueRange = min..max
        )
    }
}

private fun formatSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}
