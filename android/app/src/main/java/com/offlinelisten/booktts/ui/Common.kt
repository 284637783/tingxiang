package com.offlinelisten.booktts.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.offlinelisten.booktts.core.music.MusicState
import com.offlinelisten.booktts.core.music.PlayMode
import com.offlinelisten.booktts.core.player.PlayerState

/**
 * 应用的两个平级主页：书架（听书）和曲库（音乐）。
 *
 * 它们是并列关系，点哪个显示哪个，不存在「从曲库返回书架」这种层级。
 */
enum class HomeTab { SHELF, MUSIC }

/**
 * 当前活跃的播放来源。
 *
 * 音乐和听书会互相暂停（一方开始播，另一方自动停），所以同一时刻只有一个在响。
 * 这个标记记的是「最后动起来的是谁」，用来在两边都暂停时决定底部显示谁。
 */
enum class AudioSource { MUSIC, BOOK }

/**
 * 「最后活跃的播放来源」该不该因为这次状态变化而改写。
 *
 * **只有用户真的在用才算**：`playing`（按了播放）或者 `loading`（刚点开一本书/一首歌）。
 *
 * 听书那边的 `preparing`（章节正文还在算 / 正在合成）**不能算**：
 * 应用冷启动时会自动还原「上次读到哪一章」，那条路会把 `preparing` 置成 true，
 * 但用户并没有在听书 —— 把它算进去的话，每次冷启动都会把
 * 「上次听的是音乐」覆盖成「听书」，底部播放条就永远显示成听书的状态。
 *
 * 纯函数，不碰 Android 框架，可以直接写单元测试。
 */
object ActiveSourceRule {

    /** 这一次的状态变化，算不算「这个来源动起来了」 */
    fun claims(playing: Boolean, loading: Boolean): Boolean = playing || loading

    /**
     * 底部播放条该把谁放在前面。
     *
     * 判定顺序：
     *  1. 正在播 / 正在加载的那个优先；
     *  2. 两边都停着时，看「最后活跃的是谁」；
     *
     * 注意传进来的 `bookActive` **必须**是用 [claims] 算出来的
     * （只看 playing / loading）。以前这里把 `preparing` 也算成
     * 「听书在动」，于是冷启动还原断点时，底部条永远显示成听书 ——
     * 就算「最后活跃来源」存的是音乐，也根本轮不到第 2 条兜底。
     */
    fun preferMusic(musicActive: Boolean, bookActive: Boolean, lastIsMusic: Boolean): Boolean =
        when {
            musicActive && bookActive -> lastIsMusic
            musicActive -> true
            bookActive -> false
            else -> lastIsMusic
        }
}

/**
 * 底部播放条需要的全部状态，打包成一个对象传下去。
 */
data class PlaybackUiState(
    val playerState: PlayerState,
    val musicState: MusicState,
    /** 最后活跃的播放来源 */
    val activeSource: AudioSource
)

/**
 * 书架 / 曲库 的切换条。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeTabRow(current: HomeTab, onChange: (HomeTab) -> Unit) {
    TabRow(selectedTabIndex = if (current == HomeTab.SHELF) 0 else 1) {
        Tab(
            selected = current == HomeTab.SHELF,
            onClick = { onChange(HomeTab.SHELF) },
            text = { Text("书架") },
            icon = { Icon(Icons.Filled.AutoStories, contentDescription = null) }
        )
        Tab(
            selected = current == HomeTab.MUSIC,
            onClick = { onChange(HomeTab.MUSIC) },
            text = { Text("曲库") },
            icon = { Icon(Icons.Filled.LibraryMusic, contentDescription = null) }
        )
    }
}

/**
 * 语速显示文本：去掉多余的小数位。
 * 1.10 -> "1.1"，1.0 -> "1.0"，0.75 -> "0.75"，2.0 -> "2.0"
 */
fun formatSpeed(v: Float): String = (Math.round(v * 100f) / 100f).toString()

/**
 * 封面缩略图。没有封面时画一个占位图标。
 */
@Composable
fun BookCover(
    path: String?,
    size: Dp,
    modifier: Modifier = Modifier
) {
    var bitmap by remember(path) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(path) {
        bitmap = null
        if (!path.isNullOrEmpty()) {
            val bmp = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    BitmapFactory.decodeFile(path)
                }
            }.getOrNull()
            if (bmp != null) bitmap = bmp.asImageBitmap()
        }
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center
    ) {
        val img = bitmap
        if (img != null) {
            Image(bitmap = img, contentDescription = null, modifier = Modifier.size(size))
        } else {
            Icon(
                imageVector = Icons.Filled.AutoStories,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                modifier = Modifier.size(size * 0.55f)
            )
        }
    }
}

/**
 * 播放模式按钮（随机 / 循环）。
 *
 * 开启时给一个淡色圆形底 + 蓝色图标，关闭时是灰图标无底 ——
 * 一眼就能看出当前是不是开着的，不用靠颜色变化去猜。
 */
@Composable
fun ModeIconButton(
    on: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    icon: ImageVector
) {
    IconButton(onClick = onClick) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .background(
                    if (on) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                    } else {
                        Color.Transparent
                    },
                    CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription = contentDescription,
                tint = if (on) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

/**
 * 小工具按钮：**图标 + 文字 + 淡色底**。
 *
 * 以前这类入口清一色是纯文字（TextButton），一眼看过去就是几行字 ——
 * 既看不出这是个能点的东西，也不知道点了会发生什么。
 *
 * 现在三样齐全：
 *  - **底色** → 看得出这是个按钮
 *  - **图标** → 扫一眼就知道干什么
 *  - **文字** → 说明到底是什么
 *
 * @param compact 紧凑模式：用在本来就有一行说明文字的行尾（如图旁的「试听」）
 */
@Composable
fun AppActionButton(
    icon: ImageVector,
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = false,
    danger: Boolean = false
) {
    val container = if (danger) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    }
    val content = if (danger) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = RoundedCornerShape(9.dp),
        contentPadding = if (compact) {
            PaddingValues(horizontal = 8.dp, vertical = 2.dp)
        } else {
            PaddingValues(horizontal = 12.dp, vertical = 6.dp)
        },
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = container,
            contentColor = content
        )
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(if (compact) 14.dp else 16.dp)
        )
        Spacer(Modifier.width(if (compact) 4.dp else 6.dp))
        Text(
            text,
            style = if (compact) {
                MaterialTheme.typography.labelSmall
            } else {
                MaterialTheme.typography.labelLarge
            },
            maxLines = 1
        )
    }
}

/**
 * 播放模式按钮：**随机 / 单曲 / 列表**三态合一，点一下切到下一种。
 *
 * 文字保留 —— 「随机 / 单曲 / 列表」这三个词用户一看就懂，
 * 比图标直观（早期版本用图标轮换，用户只能靠猜）。
 * 但光有文字看不出是个按钮，所以配了底色；
 * 另外每个状态还有**自己的固定图标**（不是同一个图标在三种状态间轮换），
 * 扫一眼就知道现在是什么模式。
 */
@Composable
fun PlayModeButton(
    mode: PlayMode,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val icon = when (mode) {
        PlayMode.SHUFFLE -> Icons.Filled.Shuffle
        PlayMode.ONE -> Icons.Filled.RepeatOne
        PlayMode.ALL -> Icons.Filled.Repeat
    }
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(9.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
            contentColor = MaterialTheme.colorScheme.primary
        )
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(mode.label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** 播放模式对应的图标（供需要拆开用的地方，比如和别的按钮并排时） */
@Composable
fun playModeIcon(mode: PlayMode): ImageVector = when (mode) {
    PlayMode.SHUFFLE -> Icons.Filled.Shuffle
    PlayMode.ONE -> Icons.Filled.RepeatOne
    PlayMode.ALL -> Icons.Filled.Repeat
}

/**
 * 播放器里的**次要操作**按钮：描边 + 图标 + 文字。
 *
 * 播放模式和「播放队列」是同一级别的次要操作，必须长得一样 ——
 * 一个是实心胶囊、另一个是纯文字，一眼看过去就是乱的。
 *
 * 统一成描边样式还有个好处：整个播放器里**只有中间那个播放键是实心的**，
 * 主次一眼分明，不会抢焦点。
 */
@Composable
fun PlayerMiniButton(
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
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = MaterialTheme.colorScheme.primary
        )
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * 底部迷你播放条（音乐）。
 *
 * 曲库页和书架页共用，样式完全一致。
 */
@Composable
fun MiniPlayer(
    state: MusicState,
    onToggle: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onOpen: () -> Unit,
    onOpenQueue: () -> Unit
) {
    val item = state.current ?: return
    Surface(shadowElevation = 8.dp) {
        Column {
            HorizontalDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpen)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.MusicNote,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        item.displayTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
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
                IconButton(onClick = onPrev, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = "上一首")
                }
                IconButton(onClick = onToggle, modifier = Modifier.size(44.dp)) {
                    Icon(
                        if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (state.playing) "暂停" else "播放"
                    )
                }
                IconButton(onClick = onNext, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "下一首")
                }
                IconButton(onClick = onOpenQueue, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Filled.QueueMusic, contentDescription = "播放队列")
                }
            }
        }
    }
}

/**
 * 底部迷你播放条（听书）。
 *
 * 让书架页不用点进电子书文件就能直接控制朗读：显示书名、当前章节和进度。
 */
@Composable
fun BookMiniPlayer(
    state: PlayerState,
    onToggle: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onOpen: () -> Unit
) {
    if (state.bookId.isBlank()) return
    val progress = if (state.charTotal > 0) {
        (state.charDone.toFloat() / state.charTotal).coerceIn(0f, 1f)
    } else {
        0f
    }
    Surface(shadowElevation = 8.dp) {
        Column {
            HorizontalDivider()
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpen)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.MenuBook,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        state.bookTitle.ifBlank { "正在朗读" },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        state.chapterTitle.ifBlank { "点击查看播放器" },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onPrev, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = "上一章")
                }
                IconButton(onClick = onToggle, modifier = Modifier.size(44.dp)) {
                    Icon(
                        if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (state.playing) "暂停朗读" else "继续朗读"
                    )
                }
                IconButton(onClick = onNext, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "下一章")
                }
            }
        }
    }
}

/**
 * 首页底部的播放条。
 *
 * 显示的是**当前真正在播的那个**，而不是「有曲目就显示」——
 * 音乐暂停后队列还留着，如果只看 hasTrack，听书的时候底部会一直显示音乐（v1.4.4 的 bug）。
 *
 * 判定顺序：
 *  1. 正在播/正在缓冲的那个优先；
 *  2. 两边都暂停时，显示最后动起来的那一个；
 *  3. 兜底：谁有内容就显示谁。
 */
@Composable
fun HomePlaybackBar(
    playback: PlaybackUiState,
    onToggleBook: () -> Unit,
    onPrevBook: () -> Unit,
    onNextBook: () -> Unit,
    onOpenBook: () -> Unit,
    onToggleMusic: () -> Unit,
    onPrevMusic: () -> Unit,
    onNextMusic: () -> Unit,
    onOpenMusicPlayer: () -> Unit,
    onOpenMusicQueue: () -> Unit
) {
    val playerState = playback.playerState
    val musicState = playback.musicState

    // 两边都停着时，看「最后活跃的是谁」；谁在播 / 正在加载，谁就优先。
    //
    // **听书的 preparing 不算「在动」**：冷启动时会自动还原上次读到哪一章，
    // 那条路会把 preparing 置成 true，但用户并没有在听书。
    // 把它算进去，底部条就永远显示成听书（v1.10.8 修了一半留下的坑）。
    val musicActive = ActiveSourceRule.claims(musicState.playing, musicState.loading)
    val bookActive = ActiveSourceRule.claims(playerState.playing, playerState.loading)

    val preferMusic = ActiveSourceRule.preferMusic(
        musicActive = musicActive,
        bookActive = bookActive,
        lastIsMusic = playback.activeSource == AudioSource.MUSIC
    )

    val hasBook = playerState.bookId.isNotBlank()
    val hasMusic = musicState.hasTrack

    when {
        preferMusic && hasMusic -> MiniPlayer(
            state = musicState,
            onToggle = onToggleMusic,
            onPrev = onPrevMusic,
            onNext = onNextMusic,
            onOpen = onOpenMusicPlayer,
            onOpenQueue = onOpenMusicQueue
        )

        !preferMusic && hasBook -> BookMiniPlayer(
            state = playerState,
            onToggle = onToggleBook,
            onPrev = onPrevBook,
            onNext = onNextBook,
            onOpen = onOpenBook
        )

        hasMusic -> MiniPlayer(
            state = musicState,
            onToggle = onToggleMusic,
            onPrev = onPrevMusic,
            onNext = onNextMusic,
            onOpen = onOpenMusicPlayer,
            onOpenQueue = onOpenMusicQueue
        )

        hasBook -> BookMiniPlayer(
            state = playerState,
            onToggle = onToggleBook,
            onPrev = onPrevBook,
            onNext = onNextBook,
            onOpen = onOpenBook
        )
    }
}
