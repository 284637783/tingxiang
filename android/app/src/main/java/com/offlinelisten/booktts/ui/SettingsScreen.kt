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
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.offlinelisten.booktts.core.player.PlayerController
import com.offlinelisten.booktts.core.tts.VoiceGender
import com.offlinelisten.booktts.core.tts.VoiceInfo
import com.offlinelisten.booktts.core.tts.VoiceMatcher
import com.offlinelisten.booktts.core.tts.VoicePresets
import com.offlinelisten.booktts.core.tts.VoiceQuality
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: MainViewModel, onBack: () -> Unit) {
    val settings = vm.settings()
    val state by vm.playerState.collectAsState()
    var copied by remember { mutableStateOf(false) }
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
            SectionCard("语音引擎") {
                Text(
                    if (state.ttsReady) "引擎：${state.ttsMessage.ifBlank { "系统默认" }}" else "不可用",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (state.ttsReady) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.error
                )
                if (!state.ttsReady && state.ttsMessage.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        state.ttsMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(10.dp))
                EnginePicker(vm)
                Spacer(Modifier.height(10.dp))
                VoicePicker(vm)
            }

            SectionCard("引擎诊断") {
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

            SectionCard("播音风格") {
                Text(
                    "真正的声线来自系统 TTS 引擎（不同机型可选音色不同）。" +
                        "选择风格后，会自动在引擎音色里挑一个性别相符、音质最好的，" +
                        "再叠加轻微的音调与语速微调。",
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
                Spacer(Modifier.height(6.dp))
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
                    "重庆 / 银行 / 银行行长 等按上下文发音。依赖引擎支持 <phoneme>，效果因引擎而异",
                    settings.usePhoneme
                ) {
                    settings.usePhoneme = it
                    vm.setUsePhoneme(it)
                }
                SwitchRow(
                    "使用 SSML 标签",
                    "让引擎处理 <prosody> 语速与 <break> 停顿。" +
                        "开启后还会用 <voice gender> 向引擎请求对应性别的音色 —— " +
                        "认这个标签的引擎能直接给出真正的男声。仅部分引擎支持",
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
                Text("听享 v1.9.0", style = MaterialTheme.typography.bodyMedium)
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
}

@Composable
private fun EnginePicker(vm: MainViewModel) {
    val engines = vm.ttsEngines()
    val saved = vm.settings().enginePackage
    var expanded by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val label = if (saved == PlayerController.NEURAL_ENGINE) {
        "内置神经语音（离线）"
    } else {
        engines.firstOrNull { it.packageName == saved }?.label
            ?: engines.firstOrNull { it.isDefault }?.label
            ?: "系统默认"
    }

    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = true },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("语音引擎", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.width(8.dp))
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "${engines.size} 个可用",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("系统默认") },
                onClick = {
                    vm.switchEngine("") { ok ->
                        message = if (ok) "已切回系统默认引擎" else "切换失败"
                    }
                    expanded = false
                }
            )
            // 内置神经语音：手机系统引擎里没有男声时，这是唯一能给出真正男声的办法
            DropdownMenuItem(
                text = {
                    Text(
                        "内置神经语音（离线）\n" +
                            if (vm.neuralReady()) "174 个说话人，含真正的男声" else vm.neuralStatus()
                    )
                },
                onClick = {
                    vm.switchEngine(PlayerController.NEURAL_ENGINE) { ok ->
                        message = if (ok) {
                            "已切换到内置神经语音，音色已按播音风格重新挑选"
                        } else {
                            "切换失败：${vm.neuralStatus()}"
                        }
                    }
                    expanded = false
                }
            )
            engines.forEach { e ->
                DropdownMenuItem(
                    text = {
                        Text(
                            e.label + if (e.isDefault) "（系统默认）" else "" +
                                "\n${e.packageName}"
                        )
                    },
                    onClick = {
                        vm.switchEngine(e.packageName) { ok ->
                            message = if (ok) {
                                "已切换到「${e.label}」，音色已按播音风格重新挑选"
                            } else {
                                "切换失败：系统还没启用这个引擎。若是第三方引擎，请到系统「文字转语音输出」里允许本应用使用它"
                            }
                        }
                        expanded = false
                    }
                )
            }
        }
        Text(
            "手机里装了讯飞语记、讯飞有声等第三方语音引擎时，可以在这里直接选用它们的音色 —— " +
                "京东读书的离线朗读走的也是同一条路。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "内置神经语音：${vm.neuralStatus()}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (message.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
            Spacer(Modifier.height(4.dp))
            OutlinedButton(onClick = { vm.openTtsSettings() }) {
                Icon(Icons.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("去系统「文字转语音输出」授权")
            }
        }
    }
}

@Composable
private fun VoicePicker(vm: MainViewModel) {
    val all = vm.allVoices()
    val current = vm.settings().voiceId
    var expanded by remember { mutableStateOf(false) }
    val matched = all.firstOrNull { it.name == current }
    val label = matched?.name ?: "自动选择（按播音风格挑选）"
    val count = vm.chineseVoiceCount()
    val diag = vm.engineDiagnostics()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = true },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("音色", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.width(8.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "$count 个中文音色",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        DropdownMenuItem(
            text = { Text("自动选择（按播音风格挑选）") },
            onClick = {
                vm.selectVoice("")
                expanded = false
            }
        )
        all.forEach { v ->
            val net = if (v.isNetworkConnectionRequired) " · 需联网" else ""
            val zh = if (v.locale.language == "zh" || v.locale.language == "cmn") "" else " · ${v.locale.displayName}"
            val g = VoiceMatcher.guessGender(v)
            val q = VoiceQuality.label(VoiceQuality.normalize(v.quality))
            DropdownMenuItem(
                text = { Text("${v.name}（${VoiceGender.label(g)}）· $q$zh$net") },
                onClick = {
                    vm.selectVoice(v.name)
                    expanded = false
                }
            )
        }
    }

    // 引擎实际在用的音色和「我们记录的当前音色」不一致 —— 必须如实告诉用户
    if (diag.actualVoice.isNotEmpty() && diag.selectedVoice.isNotEmpty() &&
        diag.actualVoice != diag.selectedVoice
    ) {
        Spacer(Modifier.height(6.dp))
        Text(
            "注意：引擎实际仍在使用「${diag.actualVoice}」，没能切换到「${diag.selectedVoice}」。" +
                "这个引擎可能不支持切换音色，可以换一个引擎或下载更多语音包。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
    }

    Spacer(Modifier.height(10.dp))
    OutlinedButton(onClick = { vm.previewVoice() }) {
        Icon(Icons.Filled.VolumeUp, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("试听当前音色")
    }

    Spacer(Modifier.height(12.dp))
    Text(
        "引擎提供的音色",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold
    )
    Text(
        "音色好不好听，名字是看不出来的 —— 逐个「试听」一下。试听不会改变你当前的选择。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(6.dp))

    val zhVoices = vm.voiceList().filter { it.isChinese }
    // 按性别筛选：一眼看出引擎里到底有没有男声
    var genderFilter by remember { mutableStateOf("all") }
    val filteredVoices = zhVoices.filter { v ->
        when (genderFilter) {
            "male" -> v.gender == VoiceGender.MALE
            "female" -> v.gender == VoiceGender.FEMALE
            "unknown" -> v.gender == VoiceGender.NEUTRAL
            else -> true
        }
    }
    if (zhVoices.isEmpty()) {
        Text(
            "这个引擎没有提供中文音色。可以在系统里下载中文语音包，" +
                "或安装讯飞语记 / 讯飞有声后在上面的「语音引擎」里切换。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
    } else {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(bottom = 6.dp)
        ) {
            listOf(
                "all" to "全部 ${zhVoices.size}",
                "male" to "男声 ${zhVoices.count { it.gender == VoiceGender.MALE }}",
                "female" to "女声 ${zhVoices.count { it.gender == VoiceGender.FEMALE }}",
                "unknown" to "未识别 ${zhVoices.count { it.gender == VoiceGender.NEUTRAL }}"
            ).forEach { (k, t) ->
                FilterChip(
                    selected = genderFilter == k,
                    onClick = { genderFilter = k },
                    label = { Text(t, maxLines = 1, softWrap = false) }
                )
                Spacer(Modifier.width(4.dp))
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 340.dp)
                .verticalScroll(rememberScrollState())
        ) {
            filteredVoices.forEach { info ->
                VoiceRow(vm, info)
            }
            if (filteredVoices.isEmpty()) {
                Text(
                    "这个筛选下没有音色。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "「性别」是给引擎名字看不出性别的音色用的。标完之后，" +
                "「男播音员」这类风格就能挑到真正的男声。标一次长期有效。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 一条音色：名字 + 音质 + 试听 + 性别标注 */
@Composable
private fun VoiceRow(vm: MainViewModel, info: VoiceInfo) {
    val mark = vm.voiceGenderMark(info.name)
    val q = VoiceQuality.label(info.quality)
    val net = if (info.requiresNetwork) " · 需联网" else ""
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                info.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                "$q$net",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(6.dp))
            AppActionButton(
                icon = Icons.Filled.VolumeUp,
                text = "试听",
                onClick = { vm.previewVoice(info.name) },
                compact = true
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "性别",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(6.dp))
            listOf("auto" to "自动", "male" to "男声", "female" to "女声").forEach { (k, t) ->
                FilterChip(
                    selected = mark == k,
                    onClick = { vm.setVoiceGenderFor(info.name, k) },
                    label = { Text(t, maxLines = 1, softWrap = false) }
                )
                Spacer(Modifier.width(4.dp))
            }
            Spacer(Modifier.width(4.dp))
            Text(
                "当前判定：${VoiceGender.label(info.gender)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            content()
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
