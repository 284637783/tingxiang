package com.offlinelisten.booktts.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
 * 歌词工具区。
 *
 * 以前这里是四个平铺的按钮 + 一个开关 + 一行微调按钮，全都挤在同一个视觉层上：
 *  - 四个按钮在 FlowRow 里放不下，被拆成「3 + 1」两行，「清除」孤零零掉到下一行；
 *  - 「当前偏移 +0.0 秒」被行尾的按钮挤到换行，「秒」字单独占一行；
 *  - 按钮底色、开关、说明文字互相打架，看不出主次。
 *
 * 现在收成一张卡，**分层**，每层只干一件事：
 *  1. 拿歌词：搜（主操作）／导入／粘贴；「清除」是危险操作，挪到标题行右上角；
 *  2. 新歌自动搜歌词的开关；
 *  3. 歌词对不准时的微调：标题行（标题 + 当前偏移）+ 两个等宽按钮。
 *
 * 偏移数值单独占一行并右对齐，再也不会被挤到换行。
 */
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
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        )
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {

            // ---------------------------------------------------------- 标题行
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "歌词",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                // 「清除」放在标题行：危险操作不跟主操作抢位置，
                // 也不会把工具行挤成两排。
                if (hasLyrics) {
                    TextButton(
                        onClick = onClear,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Icon(
                            Icons.Filled.DeleteSweep,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "清除",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            // ---------------------------------------------------------- 拿歌词
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                // 主操作：实心，一眼就知道该按哪个
                Button(
                    onClick = onSearch,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(
                        Icons.Filled.Search,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("搜歌词", style = MaterialTheme.typography.labelLarge)
                }
                LyricsToolButton(Icons.Filled.UploadFile, "导入", onImport)
                LyricsToolButton(Icons.Filled.ContentPaste, "粘贴", onPaste)
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(4.dp))

            // ---------------------------------------------------------- 自动搜
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Switch(
                    checked = autoLyrics,
                    onCheckedChange = onAutoLyrics
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "新歌自动搜歌词",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    "会联网",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }

            // ---------------------------------------------------------- 微调
            if (hasLyrics) {
                Spacer(Modifier.height(4.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(4.dp))

                // 标题行：左边标题，右边当前偏移（单独一行，绝不换行）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "歌词同步",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "当前 ${formatOffset(offsetMs)} 秒",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LyricsToolButton(
                        icon = Icons.Filled.ArrowUpward,
                        text = "提前 0.5 秒",
                        onClick = { onOffset(500L) },
                        modifier = Modifier.weight(1f)
                    )
                    LyricsToolButton(
                        icon = Icons.Filled.ArrowDownward,
                        text = "延后 0.5 秒",
                        onClick = { onOffset(-500L) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

/**
 * 歌词工具区里的次级按钮：**描边 + 图标 + 文字**。
 *
 * 比主色实心按钮弱一档，所以不会跟「搜歌词」抢注意力。
 */
@Composable
private fun LyricsToolButton(
    icon: ImageVector,
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(5.dp))
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 把偏移毫秒格式化成带符号的秒数，例如 +0.5 / -1.0 */
private fun formatOffset(offsetMs: Long): String =
    String.format(java.util.Locale.US, "%+.1f", offsetMs / 1000.0)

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
