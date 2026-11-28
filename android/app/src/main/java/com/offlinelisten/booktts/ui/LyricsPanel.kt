package com.offlinelisten.booktts.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.offlinelisten.booktts.core.music.LyricCandidate
import com.offlinelisten.booktts.core.music.Lyrics

/**
 * 歌词面板：随播放滚动，当前行高亮。
 *
 * 歌词可以是带时间戳的 LRC（跟着歌滚动），
 * 也可以是没有时间戳的纯文本（只显示，不滚动高亮）。
 */
@Composable
fun LyricsPanel(
    lyrics: Lyrics,
    currentIndex: Int,
    modifier: Modifier = Modifier
) {
    val lines = remember(lyrics) { lyrics.displayLines() }
    val listState = rememberLazyListState()

    // 当前行变化时把它滚到中间
    LaunchedEffect(currentIndex, lines) {
        if (currentIndex >= 0 && currentIndex < lines.size) {
            runCatching { listState.animateScrollToItem(currentIndex) }
        }
    }

    if (lines.isEmpty()) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(
                "暂无歌词",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    LazyColumn(
        state = listState,
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        itemsIndexed(lines) { index, line ->
            val active = index == currentIndex
            Text(
                line.text,
                style = if (active) {
                    MaterialTheme.typography.titleMedium
                } else {
                    MaterialTheme.typography.bodyMedium
                },
                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                color = if (active) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                },
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 7.dp)
            )
        }
    }
}

/**
 * 歌词操作按钮条。
 *
 * 四个入口：联网搜 / 导入 .lrc / 粘贴 / 清除，
 * 再加上「提前 / 延后」两个微调按钮（歌词对不准的时候用）。
 *
 * 以前这里全是纯文字，一眼看过去就是几行字 —— 既看不出是按钮，
 * 也说不清点了会发生什么。现在统一成「图标 + 文字 + 淡色底」。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LyricsActionBar(
    hasLyrics: Boolean,
    offsetMs: Long,
    autoLyrics: Boolean,
    onSearch: () -> Unit,
    onImport: () -> Unit,
    onPaste: () -> Unit,
    onClear: () -> Unit,
    onOffset: (Long) -> Unit,
    onAutoLyrics: (Boolean) -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        // 用 FlowRow：按钮多了自动换行，不会被挤到屏幕外面
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)
        ) {
            AppActionButton(Icons.Filled.Search, "搜歌词", onSearch)
            AppActionButton(Icons.Filled.UploadFile, "导入 .lrc", onImport)
            AppActionButton(Icons.Filled.ContentPaste, "粘贴", onPaste)
            if (hasLyrics) {
                AppActionButton(Icons.Filled.DeleteSweep, "清除", onClear, danger = true)
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Switch(
                checked = autoLyrics,
                onCheckedChange = onAutoLyrics
            )
            Text(
                "新歌自动搜歌词（默认开，会联网）",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (hasLyrics) {
            Spacer(Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    "歌词同步",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                AppActionButton(
                    Icons.Filled.ArrowUpward, "提前 0.5 秒",
                    onClick = { onOffset(500L) }, compact = true
                )
                AppActionButton(
                    Icons.Filled.ArrowDownward, "延后 0.5 秒",
                    onClick = { onOffset(-500L) }, compact = true
                )
                Text(
                    "当前偏移 ${if (offsetMs >= 0) "+" else ""}${(offsetMs / 1000.0)} 秒",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * 联网搜歌词的弹窗。
 *
 * 流程：输入关键词 → 搜出候选 → 点一个 → 下载并保存。
 */
@Composable
fun LyricsSearchDialog(
    initialKeyword: String,
    searching: Boolean,
    candidates: List<LyricCandidate>,
    message: String,
    onSearch: (String) -> Unit,
    onPick: (LyricCandidate) -> Unit,
    onDismiss: () -> Unit
) {
    var keyword by remember { mutableStateOf(initialKeyword) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("搜索歌词") },
        text = {
            Column {
                OutlinedTextField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    label = { Text("歌名 歌手") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "只会把「歌名 歌手」发给歌词服务，下载后存到本地，之后播放不再联网。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                if (searching) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.width(18.dp).height(18.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("正在搜索…", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (message.isNotBlank()) {
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (candidates.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Column(
                        Modifier
                            .heightIn(max = 240.dp)
                            .clip(RoundedCornerShape(8.dp))
                    ) {
                        LazyColumn {
                            itemsIndexed(candidates) { _, c ->
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable { onPick(c) }
                                        .padding(vertical = 8.dp)
                                ) {
                                    Text(c.title, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        "${c.artist}" +
                                            if (c.album.isNotBlank()) " · ${c.album}" else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    // 标一下数据源：两个源搜出来的条目可能长得一样，
                                    // 用户想换版本时得知道点的是哪个
                                    Text(
                                        c.sourceLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)
                                    )
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            // 主操作做成实心按钮，一眼就知道该按哪个
            Button(
                onClick = { onSearch(keyword) },
                enabled = !searching && keyword.isNotBlank()
            ) {
                Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("搜索")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

/** 手动粘贴歌词的弹窗 */
@Composable
fun PasteLyricsDialog(
    onPaste: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("粘贴歌词") },
        text = {
            Column {
                Text(
                    "可以粘 LRC（带时间戳，例如 [00:12.34]歌词）也可以是纯文本。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("歌词内容") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onPaste(text) },
                enabled = text.isNotBlank()
            ) {
                Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
