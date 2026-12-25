package com.offlinelisten.booktts

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.offlinelisten.booktts.core.music.AudioScanner
import com.offlinelisten.booktts.core.store.Book
import com.offlinelisten.booktts.core.store.SessionStore
import com.offlinelisten.booktts.ui.ActiveSourceRule
import com.offlinelisten.booktts.ui.AudioSource
import com.offlinelisten.booktts.ui.BookshelfScreen
import com.offlinelisten.booktts.ui.HomeTab
import com.offlinelisten.booktts.ui.MainViewModel
import com.offlinelisten.booktts.ui.MusicPlayerScreen
import com.offlinelisten.booktts.ui.MusicScreen
import com.offlinelisten.booktts.ui.MusicViewModel
import com.offlinelisten.booktts.ui.OfflineListenTheme
import com.offlinelisten.booktts.ui.PlaybackUiState
import com.offlinelisten.booktts.ui.PlayerScreen
import com.offlinelisten.booktts.ui.QueueSheet
import com.offlinelisten.booktts.ui.ReaderScreen
import com.offlinelisten.booktts.ui.SettingsScreen

private enum class Screen { HOME, PLAYER, READER, SETTINGS, MUSIC_PLAYER }

class MainActivity : ComponentActivity() {

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /**
     * 待导入的文件 Uri。
     *
     * 必须放在 Activity 上并用 State 持有：Manifest 里声明了 singleTask，
     * 微信等外部应用再次「用本应用打开」时走的是 onNewIntent，
     * 只调用 setIntent 不会触发 Compose 重组，导入逻辑就永远不会执行。
     */
    private val incomingUri = mutableStateOf<Uri?>(null)
    private val incomingToken = mutableStateOf(0)

    /** 外部应用直接打开的音频文件（mp3 等），不进书架，直接播放 */
    private val incomingAudio = mutableStateOf<Uri?>(null)
    private val audioToken = mutableStateOf(0)

    /** 通知栏点「音乐」时要求直接打开音乐界面 */
    private val openMusicFlag = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        handleIncoming(intent)
        openMusicFlag.value = intent?.getBooleanExtra(EXTRA_OPEN_MUSIC, false) == true

        setContent {
            OfflineListenTheme {
                AppRoot(incomingUri, incomingToken, incomingAudio, audioToken, openMusicFlag)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncoming(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_MUSIC, false)) {
            openMusicFlag.value = true
        }
    }

    /** 从 Intent 里取出要打开的文件：兼容 ACTION_VIEW 与 ACTION_SEND 两种方式 */
    private fun handleIncoming(intent: Intent?) {
        if (intent == null) return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val streamed = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                streamed ?: intent.data
            }
            else -> null
        }
        if (uri == null) return
        // 音频文件交给音乐播放器，其余当作电子书导入
        if (isAudioUri(uri, intent)) {
            incomingAudio.value = uri
            audioToken.value = audioToken.value + 1
        } else {
            incomingUri.value = uri
            incomingToken.value = incomingToken.value + 1
        }
    }

    /**
     * 判断这个 Uri 是不是音频文件。
     *
     * 分享过来的音频要能被认出来、送到音乐播放器去，
     * 认错了就变成「把 mp3 当电子书导进书架」。
     *
     * 三个依据，从可靠到不可靠依次用：
     *  1. 内容提供方给的 MIME 类型（最准）；
     *  2. Intent 里的类型 —— 但分享方经常偷懒只给通配类型，这时不能作为依据；
     *  3. 文件名的扩展名（最兜底）。
     */
    private fun isAudioUri(uri: Uri, intent: Intent?): Boolean {
        val resolverType: String =
            runCatching { contentResolver.getType(uri) }.getOrNull().orEmpty()
        if (resolverType.startsWith("audio/")) return true

        val intentType: String = intent?.type.orEmpty()
        if (intentType.startsWith("audio/")) return true

        // 类型说不清就看扩展名：Uri 的最后一段有时是纯数字（微信就是这样），
        // 所以还要查一次真实文件名。
        val name: String = queryDisplayName(uri)
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext in AudioScanner.SUPPORTED_EXTENSIONS) return true
        val seg = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase() ?: ""
        return seg in AudioScanner.SUPPORTED_EXTENSIONS
    }

    /** 查内容提供方给的显示名 */
    private fun queryDisplayName(uri: Uri): String {
        return try {
            contentResolver
                .query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c ->
                    val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
                }
                ?: uri.lastPathSegment
                ?: ""
        } catch (e: Throwable) {
            uri.lastPathSegment ?: ""
        }
    }

    companion object {
        /** 通知栏点「离线听书」时带上这个标记，直接进音乐界面 */
        const val EXTRA_OPEN_MUSIC = "com.offlinelisten.booktts.OPEN_MUSIC"
    }
}

@Composable
private fun AppRoot(
    incomingUri: androidx.compose.runtime.State<Uri?>,
    incomingToken: androidx.compose.runtime.State<Int>,
    incomingAudio: androidx.compose.runtime.State<Uri?>,
    audioToken: androidx.compose.runtime.State<Int>,
    openMusicFlag: androidx.compose.runtime.MutableState<Boolean>
) {
    val vm: MainViewModel = viewModel()
    val musicVm: MusicViewModel = viewModel()
    var screen by remember { mutableStateOf(Screen.HOME) }

    // 书架和曲库是平级的两个页面，用顶部的切换条来回切
    var homeTab by remember { mutableStateOf(HomeTab.SHELF) }
    var showQueue by remember { mutableStateOf(false) }
    val books by vm.books.collectAsState()
    val musicState by musicVm.musicState.collectAsState()
    val playerState by vm.playerState.collectAsState()

    // 记录「最后动起来的是谁」：音乐和听书会互相暂停，
    // 两边都暂停时，底部播放条要显示最后活跃的那一个，而不是永远显示音乐。
    //
    // 这个标记以前只存在内存里，应用一关就没了 —— 重开后底部条只能靠猜，
    // 用户上次听的是听书，出来的却是音乐的空条。现在把它存下来。
    //
    // **判定只用 playing / loading，不用 preparing**：
    // 冷启动时听书会自动还原上次读到哪里，那条路会把 preparing 置成 true。
    // 把它算进去的话，每次冷启动都会把「上次听的是音乐」覆盖成「听书」。
    val context = LocalContext.current
    val session = remember { SessionStore(context) }
    var activeSource by remember {
        mutableStateOf(
            if (session.lastSourceIsBook) AudioSource.BOOK else AudioSource.MUSIC
        )
    }
    LaunchedEffect(activeSource) {
        session.lastSourceIsBook = (activeSource == AudioSource.BOOK)
    }
    LaunchedEffect(musicState.playing, musicState.loading) {
        if (ActiveSourceRule.claims(musicState.playing, musicState.loading)) {
            activeSource = AudioSource.MUSIC
        }
    }
    LaunchedEffect(playerState.playing, playerState.loading) {
        if (ActiveSourceRule.claims(playerState.playing, playerState.loading)) {
            activeSource = AudioSource.BOOK
        }
    }

    val playback = PlaybackUiState(
        playerState = playerState,
        musicState = musicState,
        activeSource = activeSource
    )

    val uri = incomingUri.value
    val token = incomingToken.value
    LaunchedEffect(token) {
        if (uri != null) {
            vm.import(uri)
        }
    }

    // 外部应用直接打开的音频：进曲库直接播
    val audioUri = incomingAudio.value
    val atoken = audioToken.value
    LaunchedEffect(atoken) {
        if (audioUri != null) {
            homeTab = HomeTab.MUSIC
            screen = Screen.HOME
            musicVm.playExternalUri(audioUri)
        }
    }

    // 通知栏点进来时直接落到曲库
    val wantMusic = openMusicFlag.value
    LaunchedEffect(wantMusic) {
        if (wantMusic) {
            homeTab = HomeTab.MUSIC
            screen = Screen.HOME
            openMusicFlag.value = false
        }
    }

    // 在曲库按返回键：回到书架这个平级页面，而不是退出应用
    BackHandler(enabled = screen == Screen.HOME && homeTab == HomeTab.MUSIC) {
        homeTab = HomeTab.SHELF
    }
    // 全屏音乐播放器返回：回到曲库
    BackHandler(enabled = screen == Screen.MUSIC_PLAYER) {
        screen = Screen.HOME
        homeTab = HomeTab.MUSIC
    }

    val currentBook: Book? = books.firstOrNull { it.id == vm.currentBookId }

    when (screen) {
        Screen.HOME -> when (homeTab) {
            HomeTab.SHELF -> BookshelfScreen(
                vm = vm,
                currentTab = homeTab,
                onTabChange = { homeTab = it },
                onOpenBook = { book ->
                    vm.open(book)
                    screen = Screen.PLAYER
                },
                onOpenSettings = { screen = Screen.SETTINGS },
                playback = playback,
                onOpenPlayer = {
                    screen = Screen.PLAYER
                },
                onToggleMusic = { musicVm.toggle() },
                onPrevMusic = { musicVm.prev() },
                onNextMusic = { musicVm.next() },
                onOpenMusicPlayer = { screen = Screen.MUSIC_PLAYER },
                onOpenMusicQueue = { showQueue = true }
            )

            HomeTab.MUSIC -> MusicScreen(
                vm = musicVm,
                currentTab = homeTab,
                onTabChange = { homeTab = it },
                playback = playback,
                onOpenPlayer = { screen = Screen.MUSIC_PLAYER },
                onOpenQueue = { showQueue = true },
                onToggleBook = { vm.toggle() },
                onPrevBook = { vm.prevChapter() },
                onNextBook = { vm.nextChapter() },
                onOpenBook = {
                    books.firstOrNull { it.id == vm.currentBookId }?.let { vm.open(it) }
                    screen = Screen.PLAYER
                },
                onPrevMusic = { musicVm.prev() }
            )
        }

        Screen.PLAYER -> PlayerScreen(
            vm = vm,
            book = currentBook,
            onBack = {
                screen = Screen.HOME
                homeTab = HomeTab.SHELF
            },
            onOpenSettings = { screen = Screen.SETTINGS },
            onOpenReader = { screen = Screen.READER }
        )

        Screen.READER -> ReaderScreen(
            vm = vm,
            book = currentBook,
            onBack = { screen = Screen.PLAYER }
        )

        Screen.SETTINGS -> SettingsScreen(
            vm = vm,
            onBack = {
                if (currentBook != null) {
                    screen = Screen.PLAYER
                } else {
                    screen = Screen.HOME
                    homeTab = HomeTab.SHELF
                }
            }
        )

        Screen.MUSIC_PLAYER -> MusicPlayerScreen(
            vm = musicVm,
            onBack = {
                screen = Screen.HOME
                homeTab = HomeTab.MUSIC
            }
        )
    }

    // 播放队列在全局统一管理：书架和曲库两边的迷你播放条都能唤起它
    if (showQueue) {
        QueueSheet(
            state = musicState,
            onDismiss = { showQueue = false },
            onRemove = { musicVm.removeFromQueue(it) },
            onSkip = { musicVm.skipToQueueIndex(it) }
        )
    }
}
