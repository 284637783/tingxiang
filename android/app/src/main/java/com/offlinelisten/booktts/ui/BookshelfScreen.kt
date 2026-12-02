package com.offlinelisten.booktts.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.offlinelisten.booktts.core.music.MusicState
import com.offlinelisten.booktts.core.store.Book
import com.offlinelisten.booktts.core.store.orderShelf
import com.offlinelisten.booktts.core.store.readPercent

/**
 * 书架界面。
 *
 * 和曲库是两个平级页面，顶部的切换条负责来回切，
 * 曲库不是书架的下级页面，不需要「返回」才能回去。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookshelfScreen(
    vm: MainViewModel,
    currentTab: HomeTab,
    onTabChange: (HomeTab) -> Unit,
    onOpenBook: (Book) -> Unit,
    onOpenSettings: () -> Unit,
    playback: PlaybackUiState,
    onOpenPlayer: () -> Unit,
    onToggleMusic: () -> Unit,
    onPrevMusic: () -> Unit,
    onNextMusic: () -> Unit,
    onOpenMusicPlayer: () -> Unit,
    onOpenMusicQueue: () -> Unit
) {
    val books by vm.books.collectAsState()
    val state by vm.playerState.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var pendingDelete by remember { mutableStateOf<Book?>(null) }

    // 正在听的那本排在最上面：用户回到书架第一眼要看到的是它，
    // 而不是碰巧最近导入的那本。
    val shelf = orderShelf(books, state.bookId)

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.import(uri)
    }

    /** 打开系统文件选择器挑电子书 */
    val launchPicker = {
        picker.launch(
            arrayOf(
                "application/epub+zip",
                "application/pdf",
                "application/x-mobipocket-ebook",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "application/x-fictionbook+xml",
                "text/plain",
                "*/*"
            )
        )
    }

    LaunchedEffect(vm.importMessage) {
        val msg = vm.importMessage
        if (!msg.isNullOrEmpty()) {
            snackbar.showSnackbar(msg)
        }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        // 和曲库页保持一致：低调的小字标签，
                        // 下面已经有「书架 / 曲库」切换条了，不用再顶一个大标题
                        Text(
                            "我的书架",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    actions = {
                        // 「导入电子书」收在顶栏：以前是右下角一个悬浮的大药丸，
                        // 又挡列表又跟底部的播放条抢地方，看着突兀。
                        //
                        // 图标用「书架+加号」而不是「箭头怼进托盘」——
                        // 那个上传图标既不好看，也看不出是干什么的。
                        // 「加到书架上」正是这个动作的意思，一眼就懂。
                        // 再配上「导入」两个字，就完全不用猜了。
                        FilledTonalButton(
                            onClick = launchPicker,
                            modifier = Modifier.height(32.dp),
                            shape = RoundedCornerShape(9.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                contentColor = MaterialTheme.colorScheme.primary
                            )
                        ) {
                            Icon(
                                Icons.Filled.LibraryAdd,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text("导入", style = MaterialTheme.typography.labelLarge)
                        }
                        IconButton(onClick = onOpenSettings) {
                            Icon(Icons.Filled.Settings, contentDescription = "设置")
                        }
                    }
                )
                HomeTabRow(currentTab, onTabChange)
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            // 底部常驻播放条：在书架上就能直接控制音乐 / 朗读，
            // 不用非得进音乐界面或点开电子书文件
            HomePlaybackBar(
                playback = playback,
                onToggleBook = { vm.toggle() },
                onPrevBook = { vm.prevChapter() },
                onNextBook = { vm.nextChapter() },
                onOpenBook = {
                    books.firstOrNull { it.id == vm.currentBookId }?.let { vm.open(it) }
                    onOpenPlayer()
                },
                onToggleMusic = onToggleMusic,
                onPrevMusic = onPrevMusic,
                onNextMusic = onNextMusic,
                onOpenMusicPlayer = onOpenMusicPlayer,
                onOpenMusicQueue = onOpenMusicQueue
            )
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.fillMaxSize()) {
                // 导入失败提示常驻显示（snackbar 一闪而过，用户往往看不到）
                vm.importMessage?.let { msg ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth().padding(12.dp)
                    ) {
                        Row(
                            Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f)
                            )
                            AppActionButton(
                                icon = Icons.Filled.Check,
                                text = "知道了",
                                onClick = { vm.clearImportMessage() },
                                compact = true
                            )
                        }
                    }
                }

                if (books.isEmpty()) {
                    EmptyShelf(vm.importBusy, onImport = launchPicker)
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            start = 12.dp, end = 12.dp, top = 8.dp, bottom = 16.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(shelf, key = { it.id }) { book ->
                            BookRow(
                                book = book,
                                current = state.bookId == book.id,
                                onClick = { onOpenBook(book) },
                                onDelete = { pendingDelete = book }
                            )
                        }
                    }
                }
            }
        }
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除这本书？") },
            text = { Text("将从设备上移除《${target.title}》及其缓存文件。") },
            confirmButton = {
                Button(
                    onClick = {
                        vm.remove(target)
                        pendingDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            }
        )
    }
}

/**
 * 空书架。
 *
 * 以前这里只是一行字「点击右下角导入电子书」—— 但右下角那个按钮被去掉了，
 * 文字就指了个不存在的地方。现在正中间给一个真正的按钮，
 * 第一次用的人一眼就知道该点哪儿。
 */
@Composable
private fun EmptyShelf(busy: Boolean, onImport: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (busy) {
            CircularProgressIndicator()
            Spacer(Modifier.height(16.dp))
            Text("正在解析电子书…", style = MaterialTheme.typography.bodyMedium)
        } else {
            Icon(
                Icons.Filled.AutoStories,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.32f)
            )
            Spacer(Modifier.height(14.dp))
            Text("书架还是空的", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                "支持 TXT / EPUB / PDF / MOBI / DOCX / FB2，导入后全程离线朗读",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(20.dp))
            FilledTonalButton(onClick = onImport) {
                Icon(
                    Icons.Filled.LibraryAdd,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text("导入电子书")
            }
        }
    }
}

@Composable
private fun BookRow(
    book: Book,
    current: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val percent = book.readPercent()
    Surface(
        shape = RoundedCornerShape(12.dp),
        tonalElevation = if (current) 3.dp else 1.dp,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BookCover(book.coverPath, 56.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        book.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        // fill = false：标题短的时候别占满整行，
                        // 否则「正在听」标签会被挤到最右边，跟书名分了家
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (current) {
                        Spacer(Modifier.width(6.dp))
                        CurrentBadge()
                    }
                }
                if (book.author.isNotBlank()) {
                    Text(
                        book.author,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "${book.format.uppercase()} · ${book.chapterCount} 章 · ${book.totalChars} 字",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (book.lastReadChapter > 0 || book.finished) {
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        // 按真实字数算，而不是按章节数粗估
                        progress = { percent / 100f },
                        modifier = Modifier.fillMaxWidth().height(3.dp)
                    )
                    // 「已读 0%」没什么信息量，书架上一排这种反而成了噪音
                    if (percent > 0 || book.finished) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            if (book.finished) "已读完" else "已读 $percent%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = "删除",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * 「正在听」的小标签。
 *
 * 用主题色的淡底而不是实色：书架上一眼要认出的是书名，
 * 标签只要点一下视线就行。
 */
@Composable
private fun CurrentBadge() {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
        contentColor = MaterialTheme.colorScheme.primary
    ) {
        Text(
            "正在听",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}
