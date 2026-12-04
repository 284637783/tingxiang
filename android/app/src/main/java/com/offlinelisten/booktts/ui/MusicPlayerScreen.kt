package com.offlinelisten.booktts.ui

import android.content.Context
import android.media.AudioManager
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.offlinelisten.booktts.core.music.MusicLibrary
import com.offlinelisten.booktts.core.music.MusicState

/**
 * 全屏音乐播放器。
 *
 * 包含音乐播放器的常用操作：进度拖动、上一首/下一首、随机、单曲/列表循环、音量、播放队列。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicPlayerScreen(
    vm: MusicViewModel,
    onBack: () -> Unit
) {
    val state by vm.musicState.collectAsState()
    val context = LocalContext.current
    val item = state.current
    var showQueue by remember { mutableStateOf(false) }
    // 封面 ↔ 歌词 视图切换
    var showLyrics by remember { mutableStateOf(false) }
    var showPaste by remember { mutableStateOf(false) }

    // 从系统文件选择器导入 .lrc（SAF 不需要任何权限）
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.importLyrics(uri)
    }

    // 歌词自动搜到了就直接切到歌词视图 —— 既然是「自动」，就不该再让用户点一下
    LaunchedEffect(state.lyricsHint) {
        if (state.lyricsHint.startsWith("已自动获取")) {
            showLyrics = true
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.queueLabel.ifBlank { "正在播放" }, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        if (item == null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                Text("还没有在播放的内容", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(16.dp))

            // 封面 / 歌词：点封面切到歌词，点歌词切回封面
            if (showLyrics) {
                LyricsPanel(
                    lyrics = state.lyrics,
                    currentIndex = state.lyricIndex,
                    modifier = Modifier
                        .size(260.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                        .clickable { showLyrics = false }
                        .padding(10.dp)
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "点歌词区可回到封面",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Box(Modifier.clickable { showLyrics = true }) {
                    AlbumArt(item.albumId, 260.dp)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    when {
                        state.lyricsHint.isNotBlank() -> state.lyricsHint
                        state.lyrics.isEmpty -> "点封面看歌词"
                        else -> "点封面看歌词（已有）"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(20.dp))

            Text(
                item.displayTitle,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "${item.displayArtist} · ${item.displayAlbum}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            if (state.error.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    state.error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(Modifier.height(20.dp))
            SeekBar(state = state, onSeek = { vm.seekTo(it) })

            Spacer(Modifier.height(8.dp))
            LyricsActionBar(
                hasLyrics = !state.lyrics.isEmpty,
                offsetMs = state.lyrics.offsetMs,
                autoLyrics = vm.autoLyrics,
                onSearch = { vm.openLyricSearch() },
                onImport = { importLauncher.launch(arrayOf("*/*")) },
                onPaste = { showPaste = true },
                onClear = { vm.clearCurrentLyrics() },
                onOffset = { vm.adjustLyricOffset(it) },
                onAutoLyrics = { vm.setAutoLyricsEnabled(it) }
            )

            if (vm.notice.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    vm.notice,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(Modifier.height(20.dp))

            // ------------------------------------------------------- 播放区
            // 整个下半区收进一张卡：播放控制 / 次要操作 / 音量归成一组，
            // 跟上面那张歌词工具卡是同一套视觉语言，
            // 不再是几个各自为政、上下悬着的块。
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                )
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    // 播放控制：三个键等距排开，**播放键正好落在正中间**。
                    //
                    // 以前左边塞了个「随机」按钮，四个键挤在一行 ——
                    // 播放键被顶得偏右，整行看着就是歪的。
                    // 现在把次要操作挪到下面，主控制这一行只剩三个键，中轴才对得齐。
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { vm.prev() }, modifier = Modifier.size(56.dp)) {
                            Icon(
                                Icons.Filled.SkipPrevious,
                                contentDescription = "上一首",
                                modifier = Modifier.size(38.dp)
                            )
                        }
                        Button(
                            onClick = { vm.toggle() },
                            modifier = Modifier.size(72.dp),
                            shape = CircleShape,
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Icon(
                                if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (state.playing) "暂停" else "播放",
                                modifier = Modifier.size(38.dp)
                            )
                        }
                        IconButton(onClick = { vm.next() }, modifier = Modifier.size(56.dp)) {
                            Icon(
                                Icons.Filled.SkipNext,
                                contentDescription = "下一首",
                                modifier = Modifier.size(38.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(Modifier.height(8.dp))

                    // 次要操作：播放模式与播放队列是同一级别，同一套描边样式，两端对齐。
                    // 整张卡里只有中间那个播放键是实心的 —— 主次一眼分明。
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PlayerMiniButton(
                            icon = playModeIcon(state.playMode),
                            text = state.playMode.label,
                            onClick = { vm.cyclePlayMode() }
                        )
                        PlayerMiniButton(
                            icon = Icons.Filled.QueueMusic,
                            text = "播放队列",
                            onClick = { showQueue = true }
                        )
                    }

                    Spacer(Modifier.height(8.dp))

                    // 音量：喇叭图标 + 滑块，省掉一个飘在半空的文字标签
                    VolumeBar(context = context)
                }
            }

            Spacer(Modifier.height(32.dp))
        }
    }

    if (showQueue) {
        QueueSheet(
            state = state,
            onDismiss = { showQueue = false },
            onRemove = { vm.removeFromQueue(it) },
            onSkip = { vm.skipToQueueIndex(it) }
        )
    }

    if (vm.lyricSearchOpen) {
        LyricsSearchDialog(
            initialKeyword = vm.lyricKeyword,
            searching = vm.lyricSearching,
            candidates = vm.lyricCandidates,
            message = vm.lyricMessage,
            onSearch = { vm.searchLyrics(it) },
            onPick = { vm.pickLyricCandidate(it) },
            onDismiss = { vm.closeLyricSearch() }
        )
    }

    if (showPaste) {
        PasteLyricsDialog(
            onPaste = {
                vm.saveLyricsText(it)
                showPaste = false
            },
            onDismiss = { showPaste = false }
        )
    }
}

/** 进度条（拖动时不让播放器抢走滑块位置） */
@Composable
private fun SeekBar(state: MusicState, onSeek: (Long) -> Unit) {
    var dragging by remember { mutableStateOf(false) }
    var dragPos by remember { mutableFloatStateOf(0f) }
    val max = state.durationMs.toFloat().coerceAtLeast(1f)
    val current = if (dragging) dragPos else state.positionMs.toFloat().coerceIn(0f, max)

    Column(Modifier.fillMaxWidth()) {
        Slider(
            value = current,
            onValueChange = {
                dragging = true
                dragPos = it
            },
            onValueChangeFinished = {
                onSeek(dragPos.toLong())
                dragging = false
            },
            valueRange = 0f..max
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                MusicLibrary.formatDuration(current.toLong()),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                MusicLibrary.formatDuration(state.durationMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * 系统媒体音量条：**图标 + 滑块**。
 *
 * 以前上面飘着一个小小的「音量」两个字，下面才是滑块 ——
 * 那个字既不挨着谁，也没说清是什么。现在换成喇叭图标，跟滑块并排，
 * 意思自己就成立了，这一行也跟着矮下来一块。
 */
@Composable
private fun VolumeBar(context: Context) {
    val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    var volume by remember {
        mutableFloatStateOf(
            audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
        )
    }
    val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).toFloat()
        .coerceAtLeast(1f)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Filled.VolumeUp,
            contentDescription = "音量",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(12.dp))
        Slider(
            value = volume.coerceIn(0f, maxVolume),
            onValueChange = {
                volume = it
                audioManager.setStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    it.toInt().coerceIn(0, maxVolume.toInt()),
                    0
                )
            },
            valueRange = 0f..maxVolume,
            modifier = Modifier.weight(1f)
        )
    }
}
