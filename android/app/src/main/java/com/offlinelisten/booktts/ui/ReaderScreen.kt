package com.offlinelisten.booktts.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.offlinelisten.booktts.core.store.Book

/** 阅读主题 */
private data class ReaderTheme(
    val bg: Color,
    val text: Color,
    val highlight: Color,
    val sub: Color
)

private fun themeOf(name: String): ReaderTheme = when (name) {
    "green" -> ReaderTheme(
        bg = Color(0xFFE3EDE1),
        text = Color(0xFF232A22),
        highlight = Color(0xFFCFE0C9),
        sub = Color(0xFF6E7A6C)
    )
    "gray" -> ReaderTheme(
        bg = Color(0xFFE9EAEC),
        text = Color(0xFF23252A),
        highlight = Color(0xFFD3D6DB),
        sub = Color(0xFF6E7278)
    )
    "dark" -> ReaderTheme(
        bg = Color(0xFF121316),
        text = Color(0xFFC9CBCE),
        highlight = Color(0xFF2A2D33),
        sub = Color(0xFF7A7F87)
    )
    else -> ReaderTheme(
        bg = Color(0xFFF6F2E9),
        text = Color(0xFF2B2723),
        highlight = Color(0xFFEDE4CF),
        sub = Color(0xFF7A7268)
    )
}

/**
 * 阅读模式。
 *
 * 与朗读联动：
 *  - 正在朗读的段落会高亮并自动滚动到可见位置
 *  - 点任意段落即可从那里开始朗读（「点哪读哪」）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    vm: MainViewModel,
    book: Book?,
    onBack: () -> Unit
) {
    val state by vm.playerState.collectAsState()
    val settings = vm.settings()
    val paragraphs = vm.chapterParagraphs()
    val listState = rememberLazyListState()
    val theme = themeOf(settings.readerTheme)

    var showFontPanel by remember { mutableStateOf(false) }
    var clickToPlay by remember { mutableStateOf(true) }

    // 朗读到哪一段，就把哪一段滚到可见位置
    LaunchedEffect(state.currentParagraph, state.chapterIndex) {
        val p = state.currentParagraph
        if (p >= 0 && p < paragraphs.size && state.playing) {
            val target = (p - 1).coerceAtLeast(0)
            listState.scrollToItem(target)
        }
    }

    Surface(color = theme.bg, modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = theme.bg,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = theme.bg,
                        titleContentColor = theme.text
                    ),
                    title = {
                        Column {
                            Text(
                                state.chapterTitle.ifBlank { book?.title ?: "阅读" },
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (state.chapterCount > 0) {
                                Text(
                                    "第 ${state.chapterIndex + 1} / ${state.chapterCount} 章",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = theme.sub
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = theme.text)
                        }
                    },
                    actions = {
                        IconButton(onClick = { showFontPanel = !showFontPanel }) {
                            Icon(Icons.Filled.FormatSize, contentDescription = "阅读设置", tint = theme.text)
                        }
                    }
                )
            },
            bottomBar = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(theme.bg)
                        .padding(horizontal = 24.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    IconButton(onClick = { vm.prevChapter() }, modifier = Modifier.size(42.dp)) {
                        Icon(Icons.Filled.SkipPrevious, contentDescription = "上一章", tint = theme.text)
                    }
                    Button(
                        onClick = { vm.toggle() },
                        modifier = Modifier.size(62.dp),
                        shape = androidx.compose.foundation.shape.CircleShape
                    ) {
                        Icon(
                            if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (state.playing) "暂停" else "播放",
                            modifier = Modifier.size(32.dp)
                        )
                    }
                    IconButton(onClick = { vm.nextChapter() }, modifier = Modifier.size(42.dp)) {
                        Icon(Icons.Filled.SkipNext, contentDescription = "下一章", tint = theme.text)
                    }
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (showFontPanel) {
                    FontPanel(
                        theme = theme,
                        fontSize = settings.readerFontSize,
                        lineSpacing = settings.readerLineSpacing,
                        themeName = settings.readerTheme,
                        onFontSize = { settings.readerFontSize = it },
                        onLineSpacing = { settings.readerLineSpacing = it },
                        onTheme = { settings.readerTheme = it },
                        onToggleClickToPlay = { clickToPlay = !clickToPlay },
                        clickToPlay = clickToPlay
                    )
                }

                if (paragraphs.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("本章没有可显示的内容", color = theme.sub)
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            start = 20.dp, end = 20.dp, top = 6.dp, bottom = 24.dp
                        )
                    ) {
                        itemsIndexed(paragraphs) { index, text ->
                            val active = index == state.currentParagraph
                            Text(
                                text = text,
                                color = theme.text,
                                fontSize = settings.readerFontSize.sp,
                                lineHeight = (settings.readerFontSize * settings.readerLineSpacing).sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(if (active) theme.highlight else Color.Transparent)
                                    .clickable {
                                        vm.seekToParagraph(index, clickToPlay)
                                    }
                                    .padding(vertical = 8.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FontPanel(
    theme: ReaderTheme,
    fontSize: Int,
    lineSpacing: Float,
    themeName: String,
    clickToPlay: Boolean,
    onFontSize: (Int) -> Unit,
    onLineSpacing: (Float) -> Unit,
    onTheme: (String) -> Unit,
    onToggleClickToPlay: () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(theme.bg)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("字号", style = MaterialTheme.typography.bodyMedium, color = theme.text)
            Spacer(Modifier.width(10.dp))
            // A－/A＋ 也是按钮：给个圆形底，免得看着像普通文字
            IconButton(onClick = { onFontSize(fontSize - 1) }) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(theme.sub.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("A－", color = theme.text, fontWeight = FontWeight.Bold)
                }
            }
            Text("$fontSize", color = theme.sub, style = MaterialTheme.typography.bodySmall)
            IconButton(onClick = { onFontSize(fontSize + 1) }) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(theme.sub.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("A＋", color = theme.text, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                if (clickToPlay) "点击段落即朗读" else "点击段落只定位",
                style = MaterialTheme.typography.labelSmall,
                color = theme.sub,
                modifier = Modifier.clickable { onToggleClickToPlay() }
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("行距", style = MaterialTheme.typography.bodyMedium, color = theme.text)
            Spacer(Modifier.width(10.dp))
            androidx.compose.material3.Slider(
                value = lineSpacing,
                onValueChange = onLineSpacing,
                valueRange = 1.2f..2.4f,
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("paper" to "米白", "green" to "护眼", "gray" to "灰", "dark" to "夜间").forEach { (id, label) ->
                androidx.compose.material3.FilterChip(
                    selected = themeName == id,
                    onClick = { onTheme(id) },
                    label = { Text(label) }
                )
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}
