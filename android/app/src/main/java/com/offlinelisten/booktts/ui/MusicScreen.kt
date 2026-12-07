package com.offlinelisten.booktts.ui

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import com.offlinelisten.booktts.core.music.AlbumGroup
import com.offlinelisten.booktts.core.music.ArtistGroup
import com.offlinelisten.booktts.core.music.AudioItem
import com.offlinelisten.booktts.core.music.AudioScanner
import com.offlinelisten.booktts.core.music.MusicLibrary
import com.offlinelisten.booktts.core.music.MusicState

/** 歌曲「更多」菜单里的动作 */
enum class SongMenuAction { PLAY_NEXT, ADD_QUEUE, ADD_PLAYLIST, REMOVE_FROM_LIBRARY }

/**
 * 曲库界面：歌曲 / 专辑 / 艺术家 / 歌单 四个分区，底部是迷你播放条。
 *
 * 曲库里只放**用户自己挑过**的曲目 —— 扫描到的本机音频只是候选，
 * 要在「添加歌曲」面板里勾选才会进来（录音、提示音之类的就不会混进来了）。
 *
 * 曲库和书架是两个平级页面，用顶部的切换条来回切，不存在「返回上一层」。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicScreen(
    vm: MusicViewModel,
    currentTab: HomeTab,
    onTabChange: (HomeTab) -> Unit,
    playback: PlaybackUiState,
    onOpenPlayer: () -> Unit,
    onOpenQueue: () -> Unit,
    onToggleBook: () -> Unit,
    onPrevBook: () -> Unit,
    onNextBook: () -> Unit,
    onOpenBook: () -> Unit,
    onPrevMusic: () -> Unit
) {
    val state by vm.musicState.collectAsState()
    var playlistTarget by remember { mutableStateOf<AudioItem?>(null) }
    var showAdd by remember { mutableStateOf(false) }

    // 搜索是边打字边筛的，所以「这次搜索算不算数」要看用户有没有真的点结果：
    // 点了才记进历史，打了一半又放弃的词不留下来。
    val noteSearch = { if (vm.searching && vm.query.isNotBlank()) vm.rememberSearch(vm.query) }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        val detail = vm.detail
                        if (detail != null) {
                            // 二级页面：专辑 / 艺术家名就是页面主标题，用正常的大标题
                            Text(
                                when (detail) {
                                    is MusicDetail.Album -> detail.group.name
                                    is MusicDetail.Artist -> detail.group.name
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else {
                            // 主界面：下面已经有「书架 / 曲库」切换条说明位置了，
                            // 再挂一个大黑标题既重复又突兀。改成低调的小字标签。
                            Text(
                                "我的曲库",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    navigationIcon = {
                        // 只有专辑/艺术家这种二级页面才有返回
                        if (vm.detail != null) {
                            IconButton(onClick = { vm.detail = null }) {
                                Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                            }
                        }
                    },
                    actions = {
                        // 播放模式合成**一个**文字按钮：随机 / 单曲 / 列表，点一下切一种
                        PlayModeButton(
                            mode = state.playMode,
                            onClick = { vm.cyclePlayMode() }
                        )
                        if (vm.detail == null) {
                            IconButton(onClick = {
                                vm.searching = !vm.searching
                                if (!vm.searching) vm.query = ""
                            }) {
                                Icon(
                                    if (vm.searching) Icons.Filled.Close else Icons.Filled.Search,
                                    contentDescription = "搜索"
                                )
                            }
                            IconButton(onClick = { showAdd = true }) {
                                Icon(Icons.Filled.PlaylistAdd, contentDescription = "添加歌曲")
                            }
                        }
                    }
                )
                if (vm.detail == null) {
                    HomeTabRow(currentTab, onTabChange)
                }
            }
        },
        bottomBar = {
            // 和书架页共用同一个底部播放条：显示当前真正在播的那个
            HomePlaybackBar(
                playback = playback,
                onToggleBook = onToggleBook,
                onPrevBook = onPrevBook,
                onNextBook = onNextBook,
                onOpenBook = onOpenBook,
                onToggleMusic = { vm.toggle() },
                onPrevMusic = onPrevMusic,
                onNextMusic = { vm.next() },
                onOpenMusicPlayer = onOpenPlayer,
                onOpenMusicQueue = onOpenQueue
            )
        }
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (vm.searching) {
                OutlinedTextField(
                    value = vm.query,
                    onValueChange = { vm.query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    placeholder = { Text("搜索歌曲 / 专辑 / 艺术家") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    // 键盘上的「搜索」键也算一次明确的搜索，记进历史
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { vm.rememberSearch(vm.query) })
                )

                // 搜索框还空着的时候，把最近搜过的词摆出来 —— 点一下就能再搜一次，不用重打
                if (vm.query.isBlank() && vm.searchHistory.isNotEmpty()) {
                    SearchHistoryPanel(
                        items = vm.searchHistory,
                        onPick = { vm.applySearchHistory(it) },
                        onRemove = { vm.removeSearchHistory(it) },
                        onClear = { vm.clearSearchHistory() }
                    )
                }
            }

            if (vm.notice.isNotBlank()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        vm.notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { vm.clearNotice() }) {
                        Icon(Icons.Filled.Close, contentDescription = "关闭提示")
                    }
                }
            }

            if (vm.detail == null) {
                MusicTabRow(vm.tab) { vm.tab = it }
            }

            when (val d = vm.detail) {
                is MusicDetail.Album -> {
                    val group = d.group
                    SongList(
                        items = group.items,
                        onPlay = { index, _ -> vm.play(group.items, index, "专辑 · ${group.name}") },
                        onMenu = { _, item, action -> handleSongMenu(vm, item, action) { playlistTarget = it } }
                    )
                }

                is MusicDetail.Artist -> {
                    val group = d.group
                    SongList(
                        items = group.items,
                        onPlay = { index, _ -> vm.play(group.items, index, "艺术家 · ${group.name}") },
                        onMenu = { _, item, action -> handleSongMenu(vm, item, action) { playlistTarget = it } }
                    )
                }

                null -> when (vm.tab) {
                    MusicTab.SONGS -> {
                        val list = vm.filteredSongs
                        if (list.isEmpty()) {
                            EmptyLibrary { showAdd = true }
                        } else {
                            SongList(
                                items = list,
                                onPlay = { index, _ ->
                                    noteSearch()
                                    vm.play(list, index, "全部歌曲")
                                },
                                onMenu = { _, item, action -> handleSongMenu(vm, item, action) { playlistTarget = it } }
                            )
                        }
                    }

                    MusicTab.ALBUMS -> LazyColumn(
                        contentPadding = PaddingValues(bottom = 16.dp)
                    ) {
                        items(vm.filteredAlbums) { album ->
                            AlbumRow(album) {
                                noteSearch()
                                vm.detail = MusicDetail.Album(album)
                            }
                        }
                    }

                    MusicTab.ARTISTS -> LazyColumn(
                        contentPadding = PaddingValues(bottom = 16.dp)
                    ) {
                        items(vm.filteredArtists) { artist ->
                            ArtistRow(artist) {
                                noteSearch()
                                vm.detail = MusicDetail.Artist(artist)
                            }
                        }
                    }

                    MusicTab.PLAYLISTS -> PlaylistList(
                        vm = vm,
                        onPlay = { playlist ->
                            val items = vm.playlistItems(playlist)
                            if (items.isNotEmpty()) vm.play(items, 0, "歌单 · ${playlist.name}")
                        },
                        onDelete = { vm.deletePlaylist(it.id) }
                    )
                }
            }
        }
    }

    if (showAdd) {
        AddTracksDialog(
            vm = vm,
            onDismiss = { showAdd = false }
        )
    }

    playlistTarget?.let { target ->
        AddToPlaylistDialog(
            vm = vm,
            item = target,
            onDismiss = { playlistTarget = null }
        )
    }
}

/**
 * 「最近搜索」面板。
 *
 * 只在搜索框**空着**的时候出现 —— 一开始打字，下面就换成筛选结果。
 * 点词条：填进搜索框并直接筛；点词条右边的 ×：删掉这一条；右上角「清空」：全删。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchHistoryPanel(
    items: List<String>,
    onPick: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "最近搜索",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onClear) { Text("清空") }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items.forEach { item ->
                AssistChip(
                    onClick = { onPick(item) },
                    label = { Text(item, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    trailingIcon = {
                        // 点 × 只删这一条，不触发词条本身的「再搜一次」
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clickable { onRemove(item) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = "删掉这条记录",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                )
            }
        }
    }
}

/** 曲库还是空的：告诉用户怎么把歌加进来 */
@Composable
private fun EmptyLibrary(onAdd: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Filled.LibraryMusic,
                contentDescription = null,
                modifier = Modifier.size(52.dp),
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "曲库还是空的",
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "点右上角的「添加歌曲」，从本机音频里挑几首加进来。\n" +
                    "只有你自己选过的歌才会进曲库，录音、提示音不会混进来。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Spacer(Modifier.height(16.dp))
            Button(onClick = onAdd) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("添加歌曲")
            }
        }
    }
}

/**
 * 「添加歌曲」面板。
 *
 * 两个来源：
 *  - 扫描本机媒体库，勾选后加入曲库（录音之类不想听的可以不勾）
 *  - 系统文件选择器，从文件管理器里挑（这些文件会申请持久化读权限）
 */
@Composable
private fun AddTracksDialog(
    vm: MusicViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(hasMusicPermission(context)) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var candidateQuery by remember { mutableStateOf("") }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { ok -> granted = ok }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            vm.importFromUris(uris)
            onDismiss()
        }
    }

    LaunchedEffect(granted) {
        if (granted) vm.scan()
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "添加歌曲",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "关闭")
                    }
                }

                if (!granted) {
                    PermissionCard {
                        try {
                            permissionLauncher.launch(MusicViewModel.requiredPermission())
                        } catch (e: Throwable) {
                            // 忽略
                        }
                    }
                    return@Surface
                }

                OutlinedTextField(
                    value = candidateQuery,
                    onValueChange = { candidateQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    placeholder = { Text("在本机音频里搜索") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) }
                )

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AppActionButton(
                        icon = Icons.Filled.Refresh,
                        text = "重新扫描",
                        onClick = { vm.scan(force = true) }
                    )
                    AppActionButton(
                        icon = Icons.Filled.FolderOpen,
                        text = "从文件选择",
                        onClick = { filePicker.launch(arrayOf("audio/*")) }
                    )
                }

                if (vm.scanning) {
                    Text(
                        "正在扫描本机音频…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (vm.scanMessage.isNotBlank()) {
                    Text(
                        vm.scanMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                val list = MusicLibrary.filter(
                    MusicLibrary.sortByTitle(vm.candidates),
                    candidateQuery
                )
                if (list.isEmpty() && !vm.scanning) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "没找到可选的音频",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f, fill = false),
                        contentPadding = PaddingValues(vertical = 4.dp)
                    ) {
                        items(list) { item ->
                            val inLibrary = vm.isInLibrary(item.uriString)
                            val checked = inLibrary || selected.contains(item.uriString)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !inLibrary) {
                                        selected = if (selected.contains(item.uriString)) {
                                            selected - item.uriString
                                        } else {
                                            selected + item.uriString
                                        }
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = checked,
                                    // 这里必须真的处理勾选：Checkbox 会消费自己的点击事件，
                                    // 外层 Row 的 clickable 收不到，所以只靠整行点击是勾不上的
                                    onCheckedChange = { isChecked ->
                                        if (!inLibrary) {
                                            selected = if (isChecked) {
                                                selected + item.uriString
                                            } else {
                                                selected - item.uriString
                                            }
                                        }
                                    },
                                    enabled = !inLibrary
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        item.displayTitle,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "${item.displayArtist} · ${item.displayAlbum}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (inLibrary) {
                                    Text(
                                        "已在曲库",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    Text(
                                        MusicLibrary.formatDuration(item.durationMs),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider()
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Spacer(Modifier.weight(1f))
                    Button(
                        enabled = selected.isNotEmpty(),
                        onClick = {
                            val picked = vm.candidates.filter { selected.contains(it.uriString) }
                            vm.addTracks(picked)
                            selected = emptySet()
                            onDismiss()
                        }
                    ) {
                        Icon(Icons.Filled.LibraryAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("添加所选 (${selected.size})")
                    }
                }
            }
        }
    }
}

/** 歌曲「更多」菜单的统一处理 */
private fun handleSongMenu(
    vm: MusicViewModel,
    item: AudioItem,
    action: SongMenuAction,
    onAddToPlaylist: (AudioItem) -> Unit
) {
    when (action) {
        SongMenuAction.PLAY_NEXT -> vm.playNext(listOf(item))
        SongMenuAction.ADD_QUEUE -> vm.addToQueue(listOf(item))
        SongMenuAction.ADD_PLAYLIST -> onAddToPlaylist(item)
        SongMenuAction.REMOVE_FROM_LIBRARY -> vm.removeTrack(item)
    }
}

/** 曲库分区切换 */
@Composable
private fun MusicTabRow(current: MusicTab, onChange: (MusicTab) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        listOf(
            MusicTab.SONGS to "歌曲",
            MusicTab.ALBUMS to "专辑",
            MusicTab.ARTISTS to "艺术家",
            MusicTab.PLAYLISTS to "歌单"
        ).forEach { (tab, label) ->
            FilterChip(
                selected = current == tab,
                onClick = { onChange(tab) },
                label = { Text(label, maxLines = 1, softWrap = false) },
                // 默认选中色是 secondaryContainer（偏绿），和整体的蓝调不搭，
                // 统一换成 primaryContainer
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        }
    }
}

@Composable
private fun PermissionCard(onRequest: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            Icons.Filled.LibraryMusic,
            contentDescription = null,
            modifier = Modifier.size(56.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(12.dp))
        Text("需要读取本机音频", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            "应用需要读取你手机里的音乐文件才能让你挑选。所有音频都只在本机播放，不会上传。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onRequest) {
            Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("授权并扫描")
        }
    }
}

@Composable
private fun SongList(
    items: List<AudioItem>,
    onPlay: (Int, AudioItem) -> Unit,
    onMenu: (List<AudioItem>, AudioItem, SongMenuAction) -> Unit
) {
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("这里还没有内容", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
        itemsIndexed(items) { index, item ->
            SongRow(
                item = item,
                onClick = { onPlay(index, item) },
                onMenu = { action -> onMenu(items, item, action) }
            )
        }
    }
}

@Composable
private fun SongRow(item: AudioItem, onClick: () -> Unit, onMenu: (SongMenuAction) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Filled.MusicNote,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.displayTitle,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "${item.displayArtist} · ${item.displayAlbum}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            MusicLibrary.formatDuration(item.durationMs),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Box {
            IconButton(onClick = { menu = true }) {
                Icon(Icons.Filled.MoreVert, contentDescription = "更多")
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("下一首播放") },
                    onClick = { menu = false; onMenu(SongMenuAction.PLAY_NEXT) }
                )
                DropdownMenuItem(
                    text = { Text("加入播放队列") },
                    onClick = { menu = false; onMenu(SongMenuAction.ADD_QUEUE) }
                )
                DropdownMenuItem(
                    text = { Text("加入歌单") },
                    onClick = { menu = false; onMenu(SongMenuAction.ADD_PLAYLIST) }
                )
                DropdownMenuItem(
                    text = { Text("从曲库移除") },
                    onClick = { menu = false; onMenu(SongMenuAction.REMOVE_FROM_LIBRARY) }
                )
            }
        }
    }
}

@Composable
private fun AlbumRow(album: AlbumGroup, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.Album,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                album.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "${album.artist} · ${album.songCount} 首",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ArtistRow(artist: ArtistGroup, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.Person,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                artist.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "${artist.songCount} 首",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun PlaylistList(
    vm: MusicViewModel,
    onPlay: (com.offlinelisten.booktts.core.music.Playlist) -> Unit,
    onDelete: (com.offlinelisten.booktts.core.music.Playlist) -> Unit
) {
    var creating by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(onClick = { creating = true }) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("新建歌单")
            }
        }
        if (vm.playlists.isEmpty()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(30.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "还没有歌单。\n在歌曲列表里点「更多」可以把歌加进歌单。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
        vm.playlists.forEach { playlist ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPlay(playlist) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Filled.LibraryMusic,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(playlist.name, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "${playlist.trackIds.size} 首",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = { onDelete(playlist) }) {
                    Icon(Icons.Filled.Delete, contentDescription = "删除歌单")
                }
            }
        }
    }

    if (creating) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text("新建歌单") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = { Text("歌单名称") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    vm.createPlaylist(name)
                    creating = false
                }) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("创建")
                }
            },
            dismissButton = {
                TextButton(onClick = { creating = false }) { Text("取消") }
            }
        )
    }
}

/** 播放队列 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueSheet(
    state: MusicState,
    onDismiss: () -> Unit,
    onRemove: (Int) -> Unit,
    onSkip: (Int) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
            Text(
                "播放队列 · ${state.queue.size} 首",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 20.dp, bottom = 8.dp)
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                itemsIndexed(state.queue) { index, item ->
                    val current = index == state.index
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSkip(index) }
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.MusicNote,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = if (current) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                item.displayTitle,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
                                color = if (current) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                item.displayArtist,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = { onRemove(index) }) {
                            Icon(Icons.Filled.Close, contentDescription = "移出队列")
                        }
                    }
                }
            }
        }
    }
}

/** 把歌曲加入歌单 */
@Composable
private fun AddToPlaylistDialog(
    vm: MusicViewModel,
    item: AudioItem,
    onDismiss: () -> Unit
) {
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("加入歌单") },
        text = {
            Column {
                Text(
                    item.displayTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(10.dp))
                vm.playlists.forEach { playlist ->
                    val already = playlist.trackIds.contains(item.id)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !already) {
                                vm.addToPlaylist(playlist.id, item)
                                onDismiss()
                            }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            if (already) Icons.Filled.Check else Icons.Filled.LibraryMusic,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(playlist.name, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Spacer(Modifier.height(6.dp))
                HorizontalDivider()
                Spacer(Modifier.height(6.dp))
                if (creating) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        placeholder = { Text("歌单名称") },
                        singleLine = true
                    )
                    Spacer(Modifier.height(8.dp))
                    Row {
                        Button(onClick = {
                            val p = vm.createPlaylist(name)
                            vm.addToPlaylist(p.id, item)
                            onDismiss()
                        }) {
                            Icon(Icons.Filled.PlaylistAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("创建并加入")
                        }
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = { creating = false }) { Text("取消") }
                    }
                } else {
                    AppActionButton(
                        icon = Icons.Filled.Add,
                        text = "新建歌单",
                        onClick = { creating = true }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

/** 专辑封面（异步加载，失败时用占位图标） */
@Composable
fun AlbumArt(albumId: Long, size: androidx.compose.ui.unit.Dp) {
    val context = LocalContext.current
    var bitmap by remember(albumId) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(albumId) {
        bitmap = null
        if (albumId > 0) {
            bitmap = AudioScanner.loadAlbumArt(context, albumId)
        }
    }
    val bmp = bitmap
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center
    ) {
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.size(size)
            )
        } else {
            Icon(
                Icons.Filled.MusicNote,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(size * 0.4f)
            )
        }
    }
}

/** 权限检查 */
fun hasMusicPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, MusicViewModel.requiredPermission()) ==
        PackageManager.PERMISSION_GRANTED
