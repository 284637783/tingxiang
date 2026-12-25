package com.offlinelisten.booktts.ui

import android.app.Application
import android.net.Uri
import android.speech.tts.Voice
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.offlinelisten.booktts.core.player.EngineDiagnostics
import com.offlinelisten.booktts.core.player.PlayerController
import com.offlinelisten.booktts.core.player.PlayerState
import com.offlinelisten.booktts.core.player.PlaybackEventLog
import com.offlinelisten.booktts.core.store.Book
import com.offlinelisten.booktts.core.tts.TtsEngineInfo
import com.offlinelisten.booktts.core.tts.VoiceInfo
import com.offlinelisten.booktts.core.tts.VoiceQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val controller = PlayerController.get(app)

    val playerState: StateFlow<PlayerState> = controller.state
    val books: StateFlow<List<Book>> = controller.library().books

    var importBusy by mutableStateOf(false)
        private set
    var importMessage by mutableStateOf<String?>(null)
        private set

    /** 选中的书（当前正在播放/预览的那本） */
    var currentBookId by mutableStateOf("")
        private set

    init {
        // 应用启动时会还原上次在读的那本书，这里同步一下「选中的书」。
        // 少了这一步，点底部的听书播放条会进到一个空白的播放器 ——
        // 因为界面上是按 currentBookId 去找书的。
        viewModelScope.launch {
            controller.state.collect { st ->
                if (st.bookId.isNotBlank() && st.bookId != currentBookId) {
                    // 书可能已经从书架删掉了，那就别再选中它
                    if (controller.library().find(st.bookId) != null) {
                        currentBookId = st.bookId
                    }
                }
            }
        }
    }

    val ttsVoices: List<Voice>
        get() = controller.tts().availableVoices.filter { it.locale.language == "zh" || it.locale.language == "cmn" }

    /**
     * 引擎提供的全部音色。
     *
     * 中文排在前面，并且按「本地优先 → 音质分高优先」排序：
     * 引擎返回的顺序里第一个往往是音质最平庸的那个，
     * 让用户自己往下翻找并不友好。
     */
    fun allVoices(): List<Voice> {
        val all = controller.tts().availableVoices
        val zh = all
            .filter { it.locale.language == "zh" || it.locale.language == "cmn" }
            .sortedWith(
                compareByDescending<Voice> { !it.isNetworkConnectionRequired }
                    .thenByDescending { VoiceQuality.normalize(it.quality) }
                    .thenBy { it.name }
            )
        val rest = all.filter { it.locale.language != "zh" && it.locale.language != "cmn" }
        return zh + rest
    }

    fun chineseVoiceCount(): Int = ttsVoices.size

    /** 系统里可用的语音引擎（含讯飞语记等第三方引擎） */
    fun ttsEngines(): List<TtsEngineInfo> = controller.availableEngines()

    /** 内置神经语音（离线）的状态文案 */
    fun neuralStatus(): String = controller.neuralStatus()

    /** 内置神经语音是否已经就绪 */
    fun neuralReady(): Boolean = controller.neuralReady()

    /** 切换语音引擎；空字符串表示回到系统默认引擎。引擎重建是异步的，结果走回调 */
    fun switchEngine(packageName: String, onDone: (Boolean) -> Unit) {
        controller.switchEngine(packageName, onDone)
    }

    /** 打开系统「文字转语音输出」设置页（授权第三方引擎用） */
    fun openTtsSettings() {
        controller.openTtsSettings()
    }

    fun import(uri: Uri) {
        importBusy = true
        importMessage = null
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { controller.library().importFromUri(uri) }
            importBusy = false
            result.onSuccess { book ->
                currentBookId = book.id
                controller.openBook(book)
                importMessage = null
            }.onFailure { e ->
                importMessage = e.message ?: "导入失败"
            }
        }
    }

    fun open(book: Book) {
        currentBookId = book.id
        controller.openBook(book)
    }

    fun remove(book: Book) {
        controller.library().remove(book)
        if (currentBookId == book.id) currentBookId = ""
        // 书没了，播放状态里的书信息也得清掉，
        // 否则底部播放条还显示着一本已经删掉的书
        if (controller.state.value.bookId == book.id) controller.closeBook()
    }

    fun clearImportMessage() {
        importMessage = null
    }

    // ------------------------------------------------------------------ 播放控制

    fun play() = controller.play()
    fun pause() = controller.pause()
    fun toggle() = controller.toggle()
    fun nextChapter() = controller.nextChapter()
    fun prevChapter() = controller.prevChapter()
    fun selectChapter(index: Int) = controller.selectChapter(index)
    fun setSpeed(v: Float) = controller.setSpeed(v)
    fun setPitch(v: Float) = controller.setPitch(v)
    fun setPlaybackPitch(v: Boolean) = controller.setPlaybackPitch(v)
    fun setVolume(v: Float) = controller.setVolume(v)
    fun setBoostMode(v: Int) = controller.setBoostMode(v)
    fun setUseSsml(v: Boolean) = controller.setUseSsml(v)
    fun setUsePhoneme(v: Boolean) = controller.setUsePhoneme(v)
    fun setStripSentenceEnd(v: Boolean) = controller.setStripSentenceEnd(v)
    fun setSleepTimer(minutes: Int) = controller.setSleepTimer(minutes)

    fun clearAudioCache() = controller.clearCache()

    fun selectVoice(name: String) {
        // 空名字 = 回到「自动选择（按播音风格挑选）」；否则固定用用户挑的音色
        controller.setManualVoice(name)
    }

    /** 为当前音色标注性别：auto / male / female */
    fun setVoiceGender(key: String) = controller.setVoiceGender(key)

    /** 给指定音色标注性别（按音色名长期保存，换音色不会丢） */
    fun setVoiceGenderFor(name: String, key: String) = controller.setVoiceGenderFor(name, key)

    /** 引擎音色列表（含用户标注的性别） */
    fun voiceList(): List<VoiceInfo> = controller.voiceList()

    /** 某个音色的性别标注 */
    fun voiceGenderMark(name: String): String = controller.voiceGenderMark(name)

    /** 引擎诊断信息 */
    fun engineDiagnostics(): EngineDiagnostics = controller.engineDiagnostics()

    /** 引擎诊断报告（纯文本，可复制） */
    fun engineReport(): String = controller.engineReport()

    /** 播放事件日志（纯文本，可复制） */
    fun playbackEventLog(): String = PlaybackEventLog.asText()

    /** 清空播放事件日志 */
    fun clearPlaybackEventLog() = PlaybackEventLog.clear()

    /** 试听指定音色（不会改动当前选择） */
    fun previewVoice(name: String) = controller.previewVoice(name)

    /** 试听当前选中的音色 */
    fun previewVoice() = controller.previewVoice()

    fun chapterTitles(): List<String> = controller.chapterTitles()

    fun chapterParagraphs(): List<String> = controller.chapterParagraphs()

    fun seekToParagraph(index: Int, andPlay: Boolean) = controller.seekToParagraph(index, andPlay)

    fun setPreset(presetId: String) = controller.setPreset(presetId)

    fun cacheSizeBytes(): Long = controller.cacheSizeBytes()

    fun settings() = controller.settings()
}
