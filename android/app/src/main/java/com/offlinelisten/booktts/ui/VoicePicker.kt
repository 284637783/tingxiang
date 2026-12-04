package com.offlinelisten.booktts.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.offlinelisten.booktts.core.player.PlayerController
import com.offlinelisten.booktts.core.tts.VoiceGender
import com.offlinelisten.booktts.core.tts.VoiceInfo
import com.offlinelisten.booktts.core.tts.VoiceQuality

/**
 * 「朗读音色」卡片的内容。
 *
 * 这一块以前是整个设置里最难懂的地方：引擎下拉、音色下拉、性别筛选条、
 * 一个三百多 dp 高的音色长列表，每行还挂着三个性别标注按钮……
 * 一屏塞不下，也看不出主线在哪。
 *
 * 现在卡片上只回答三件事：
 *  1. 现在是谁在读
 *  2. 怎么听一下
 *  3. 怎么换
 *
 * 其余全部收进对话框（[VoicePickerDialog] / [EnginePickerDialog]），需要时才打开。
 */
@Composable
fun VoiceSection(vm: MainViewModel, onPickVoice: () -> Unit, onPickEngine: () -> Unit) {
    val settings = vm.settings()
    val diag = vm.engineDiagnostics()
    val auto = !settings.voicePinned
    val effective = diag.actualVoice.ifBlank { diag.selectedVoice }.ifBlank { settings.voiceId }
    val info = vm.voiceList().firstOrNull { it.name == effective }

    Column(Modifier.fillMaxWidth()) {
        Text(
            if (auto) "自动挑选（跟随下面的「播音风格」）" else "手动指定",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(2.dp))
        Text(
            effective.ifBlank { "尚未选择" },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            voiceSubtitle(info),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.previewVoice() }) {
                Icon(
                    Icons.Filled.VolumeUp,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("试听")
            }
            OutlinedButton(onClick = onPickVoice) {
                Icon(
                    Icons.Filled.RecordVoiceOver,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("更换音色")
            }
        }

        // 引擎实际在用的音色和「我们记录的当前音色」不一致 —— 必须如实告诉用户
        if (diag.actualVoice.isNotEmpty() && diag.selectedVoice.isNotEmpty() &&
            diag.actualVoice != diag.selectedVoice
        ) {
            Spacer(Modifier.height(8.dp))
            Text(
                "引擎实际仍在使用「${diag.actualVoice}」，没能切换到「${diag.selectedVoice}」。" +
                    "这个引擎可能不支持切换音色，可以换一个引擎或下载更多语音包。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }

        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("语音引擎", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.width(8.dp))
            Text(
                engineLabel(vm),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onPickEngine) { Text("更换") }
        }
    }
}

/**
 * 音色选择对话框。
 *
 * 旧版是一张塞满下拉菜单和长列表的卡片，现在收到一个对话框里：
 *  - 顶部一行说明，直接讲清楚怎么用；
 *  - 搜索框（引擎的音色名往往又长又怪）；
 *  - 「自动选择」永远是第一项；
 *  - 每行只有「名字 + 一行小字 + 试听喇叭」，点名字就切；
 *  - 性别标注这种高级操作藏在底部的开关后面，默认看不见。
 */
@Composable
fun VoicePickerDialog(vm: MainViewModel, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var showMark by remember { mutableStateOf(false) }
    val settings = vm.settings()
    val auto = !settings.voicePinned
    val all = vm.voiceList()
    val trimmed = query.trim()
    val filtered = if (trimmed.isEmpty()) all else all.filter {
        it.name.contains(trimmed, ignoreCase = true)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 620.dp)
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "选择音色",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "关闭")
                    }
                }
                Text(
                    "点名字直接切换；想先听就点右边的喇叭，不会改变当前选择。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("搜索音色名") },
                    leadingIcon = {
                        Icon(Icons.Filled.Search, contentDescription = null)
                    },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Filled.Close, contentDescription = "清空")
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            vm.selectVoice("")
                            onDismiss()
                        }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "自动选择（跟随播音风格）",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    if (auto) {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = "当前使用",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                ) {
                    filtered.forEach { info ->
                        VoicePickerRow(
                            vm = vm,
                            info = info,
                            selected = settings.voicePinned && info.name == settings.voiceId,
                            showMark = showMark
                        ) {
                            vm.selectVoice(info.name)
                            onDismiss()
                        }
                    }
                    if (filtered.isEmpty()) {
                        Text(
                            if (all.isEmpty()) {
                                "这个引擎没有提供音色。可以到系统里下载中文语音包，" +
                                    "或换一个语音引擎。"
                            } else {
                                "没有找到叫「$trimmed」的音色。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 12.dp)
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("标注音色性别", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "引擎的音色名常常看不出男女。标一下，播音风格才能挑到真正的男声。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = showMark, onCheckedChange = { showMark = it })
                }
            }
        }
    }
}

/** 对话框里的一行音色：名字 + 一行小字 + 试听喇叭（+ 选中标记） */
@Composable
private fun VoicePickerRow(
    vm: MainViewModel,
    info: VoiceInfo,
    selected: Boolean,
    showMark: Boolean,
    onPick: () -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier
                    .weight(1f)
                    .clickable { onPick() }
                    .padding(vertical = 8.dp)
            ) {
                Text(
                    info.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    voiceSubtitle(info),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = { vm.previewVoice(info.name) }) {
                Icon(
                    Icons.Filled.VolumeUp,
                    contentDescription = "试听 ${info.name}",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            if (selected) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = "当前使用",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        if (showMark) {
            GenderMarkChips(vm, info)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** 高级区：手动给一个音色标注性别 */
@Composable
private fun GenderMarkChips(vm: MainViewModel, info: VoiceInfo) {
    val mark = vm.voiceGenderMark(info.name)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = 2.dp, bottom = 8.dp)
    ) {
        Text(
            "判定为",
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
            Spacer(Modifier.width(6.dp))
        }
        Spacer(Modifier.weight(1f))
        Text(
            VoiceGender.label(info.gender),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * 语音引擎选择对话框。
 *
 * 旧版是一个下拉菜单，每项还带两行小字（包名），点完只能看到一句红色报错。
 * 现在是一张正常的列表：名字 + 一句话说明，谁在用一目了然。
 */
@Composable
fun EnginePickerDialog(vm: MainViewModel, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val engines = vm.ttsEngines()
    val saved = vm.settings().enginePackage

    fun switchTo(pkg: String, okText: String) {
        onDismiss()
        vm.switchEngine(pkg) { ok ->
            Toast.makeText(
                ctx,
                if (ok) okText else "切换失败：引擎没换成功，可能还没在系统里启用",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 560.dp)
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "选择语音引擎",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "关闭")
                    }
                }
                Text(
                    "换个引擎等于换一整套音色。换完会按「播音风格」重新挑一个最合适的。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                ) {
                    EngineOption(
                        title = "内置神经语音（离线）",
                        subtitle = if (vm.neuralReady()) {
                            "174 个说话人，含真正的男声"
                        } else {
                            vm.neuralStatus()
                        },
                        current = saved == PlayerController.NEURAL_ENGINE
                    ) {
                        switchTo(PlayerController.NEURAL_ENGINE, "已切到内置神经语音，音色已重新挑选")
                    }
                    engines.forEach { e ->
                        EngineOption(
                            title = e.label + if (e.isDefault) "（系统默认）" else "",
                            subtitle = e.packageName,
                            current = saved == e.packageName
                        ) {
                            switchTo(e.packageName, "已切到「${e.label}」，音色已重新挑选")
                        }
                    }
                }
            }
        }
    }
}

/** 引擎列表里的一项 */
@Composable
private fun EngineOption(
    title: String,
    subtitle: String,
    current: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (current) FontWeight.Bold else FontWeight.Normal
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (current) {
            Icon(
                Icons.Filled.Check,
                contentDescription = "当前使用",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/** 音色的副标题：音质 + 性别 + 是否要联网 */
private fun voiceSubtitle(info: VoiceInfo?): String {
    if (info == null) return "引擎暂时没有提供这个音色的信息"
    val parts = mutableListOf<String>()
    parts += VoiceQuality.label(info.quality)
    if (info.gender != VoiceGender.NEUTRAL) {
        parts += if (info.gender == VoiceGender.MALE) "男声" else "女声"
    }
    if (info.requiresNetwork) parts += "需联网"
    return parts.joinToString(" · ")
}

/** 当前选中的引擎名字 */
private fun engineLabel(vm: MainViewModel): String {
    val saved = vm.settings().enginePackage
    if (saved == PlayerController.NEURAL_ENGINE) return "内置神经语音（离线）"
    val engines = vm.ttsEngines()
    return engines.firstOrNull { it.packageName == saved }?.label
        ?: engines.firstOrNull { it.isDefault }?.label
        ?: "系统默认"
}
