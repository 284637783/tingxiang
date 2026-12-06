package com.offlinelisten.booktts.core.tts

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.getOfflineTtsConfig
import java.io.File
import java.util.concurrent.Executors

/**
 * 内置的神经语音引擎（完全离线）。
 *
 * ## 为什么要有它
 *
 * 用户反馈「播放声音没有男声」。实际查下来，手机自带的系统 TTS 引擎
 * （华为的引擎就是典型）只带一两个女声音色，而且 `setPitch` / `setSpeechRate`
 * 这类设置要么被忽略、要么把声音压得发闷 —— 听着仍然是女声。
 *
 * 想给出**真正的男声**，只能自己带一个多说话人的神经语音模型。
 * 这里用的是 AISHELL-3 的 VITS 模型：174 个说话人，男女都有，
 * 说话人的性别见 [NeuralSpeakers]。
 *
 * ## 跑在什么上面
 *
 * sherpa-onnx 的 Android 运行时（onnxruntime + JNI），完全离线推理，
 * 不联网、不需要系统引擎配合。
 *
 * ## 模型放在哪
 *
 * 模型随 APK 一起打包在 assets 里，但**推理时必须用真实文件路径** ——
 * kaldifst 读 FST 规则文件只认文件路径，而且路径里不能有非 ASCII 字符。
 * 所以第一次用的时候把 assets 里的模型复制到应用私有目录再加载。
 */
class NeuralTts(private val context: Context) {

    companion object {
        /** 模型在 assets 里的目录 */
        private const val ASSET_DIR = "tts"

        /** 复制到私有目录后的目录名 */
        private const val MODEL_DIR_NAME = "neural-tts"

        /** VITS 模型文件名 */
        private const val MODEL_NAME = "vits-aishell3.int8.onnx"

        /** 词典（中文 -> 音素） */
        private const val LEXICON_NAME = "lexicon.txt"

        /**
         * 需要一起复制的文件。
         *
         * 前两个是模型本体和词典；后面四个是规则 FST，
         * 负责把「2024年」「3.5个」「13800138000」这类内容正确念出来。
         */
        private val MODEL_FILES = listOf(
            MODEL_NAME,
            LEXICON_NAME,
            "tokens.txt",
            "number.fst",
            "date.fst",
            "phone.fst",
            "new_heteronym.fst"
        )

        /** 规则 FST 的文件名（顺序不影响效果） */
        private val RULE_FST_NAMES = listOf(
            "number.fst",
            "date.fst",
            "phone.fst",
            "new_heteronym.fst"
        )

        /** 复制完成的标记文件 */
        private const val READY_MARKER = ".model-ready"
    }

    /** 模型是否已经就绪 */
    @Volatile
    var ready: Boolean = false
        private set

    /** 加载状态（给界面显示用） */
    @Volatile
    var status: String = "未加载"
        private set

    private var engine: OfflineTts? = null
    private val main = Handler(Looper.getMainLooper())

    /**
     * 合成专用线程。
     *
     * 神经合成是真正的 CPU 推理，必须放到后台；而且要**串行** ——
     * 一次只跑一个任务，不然多段预合成会同时抢 CPU，反而更慢。
     */
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "neural-tts").apply { isDaemon = true }
    }

    /** 试听用的播放器 */
    private var speakPlayer: MediaPlayer? = null

    /**
     * 准备模型（后台线程）。
     *
     * 第一次调用要把 assets 里的几十兆模型复制到私有目录，再初始化推理引擎，
     * 所以要几秒。调用方通过 [onReady] 拿结果。
     */
    fun prepare(onReady: (Boolean) -> Unit) {
        if (ready) {
            onReady(true)
            return
        }
        worker.execute {
            try {
                status = "正在准备模型…"
                val dir = ensureModelFiles()
                status = "正在加载语音模型…"
                val fsts = RULE_FST_NAMES.joinToString(",") { File(dir, it).absolutePath }
                val config = getOfflineTtsConfig(
                    modelDir = dir.absolutePath,
                    modelName = MODEL_NAME,
                    lexicon = LEXICON_NAME,
                    ruleFsts = fsts,
                    numThreads = 2
                )
                val e = OfflineTts(config = config)
                engine = e
                ready = true
                status = "已就绪（${e.numSpeakers()} 个说话人，${e.sampleRate()}Hz）"
                onReady(true)
            } catch (t: Throwable) {
                ready = false
                status = "内置语音模型加载失败：${t.message ?: t.javaClass.simpleName}"
                onReady(false)
            }
        }
    }

    /**
     * 把模型从 assets 复制到应用私有目录。
     *
     * 已经有了就直接复用 —— 复制一次要几秒，不能每次启动都重来。
     */
    private fun ensureModelFiles(): File {
        val dir = File(context.filesDir, MODEL_DIR_NAME)
        val marker = File(dir, READY_MARKER)
        if (marker.exists()) return dir
        dir.mkdirs()
        for (name in MODEL_FILES) {
            val target = File(dir, name)
            if (target.exists() && target.length() > 0L) continue
            copyAsset("$ASSET_DIR/$name", target)
        }
        try {
            marker.writeText("v1")
        } catch (e: Throwable) {
            // 标记写不进去也不影响：下次会重复制一遍而已
        }
        return dir
    }

    private fun copyAsset(assetPath: String, target: File) {
        context.assets.open(assetPath).use { input ->
            target.outputStream().use { output ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    output.write(buf, 0, n)
                }
                output.flush()
            }
        }
    }

    /** 模型里的说话人总数 */
    fun numSpeakers(): Int {
        val e = engine ?: return 0
        return try {
            e.numSpeakers()
        } catch (t: Throwable) {
            0
        }
    }

    /** 输出采样率 */
    fun sampleRate(): Int {
        val e = engine ?: return NeuralSpeakers.SAMPLE_RATE
        return try {
            e.sampleRate()
        } catch (t: Throwable) {
            NeuralSpeakers.SAMPLE_RATE
        }
    }

    /**
     * 合成一段话并落成 WAV 文件。
     *
     * @param onDone 合成成功后的回调（在后台线程）
     * @param onError 合成失败后的回调（在后台线程）
     * @return 是否已经排进队列
     */
    fun synthesizeToFile(
        text: String,
        sid: Int,
        speed: Float,
        file: File,
        onDone: () -> Unit,
        onError: () -> Unit
    ): Boolean {
        val e = engine ?: return false
        worker.execute {
            try {
                val audio = e.generate(text, sid, speed)
                if (file.exists()) file.delete()
                WavWriter.write(audio.samples, audio.sampleRate, file)
                onDone()
            } catch (t: Throwable) {
                onError()
            }
        }
        return true
    }

    /**
     * 直接朗读一段话（试听用）。
     *
     * 神经引擎没有「直接出声」的接口，所以照样先合成落盘，再用播放器放。
     */
    fun speak(text: String, sid: Int, speed: Float, onDone: () -> Unit): Boolean {
        val e = engine ?: return false
        worker.execute {
            try {
                val audio = e.generate(text, sid, speed)
                val tmp = File(context.cacheDir, "neural-preview.wav")
                WavWriter.write(audio.samples, audio.sampleRate, tmp)
                main.post { playPreview(tmp, onDone) }
            } catch (t: Throwable) {
                main.post { onDone() }
            }
        }
        return true
    }

    private fun playPreview(file: File, onDone: () -> Unit) {
        try {
            speakPlayer?.release()
        } catch (e: Throwable) {
            // 忽略
        }
        speakPlayer = null
        try {
            val mp = MediaPlayer()
            speakPlayer = mp
            mp.setDataSource(file.absolutePath)
            mp.setOnCompletionListener {
                try {
                    it.release()
                } catch (e: Throwable) {
                    // 忽略
                }
                if (speakPlayer === it) speakPlayer = null
                onDone()
            }
            mp.setOnErrorListener { p, _, _ ->
                try {
                    p.release()
                } catch (e: Throwable) {
                    // 忽略
                }
                if (speakPlayer === p) speakPlayer = null
                onDone()
                true
            }
            mp.prepare()
            mp.start()
        } catch (t: Throwable) {
            onDone()
        }
    }

    /**
     * 停掉正在播的音频。
     *
     * 神经语音的「直接朗读」这条路用的是**自己的** MediaPlayer（[speakPlayer]），
     * 不归系统 TTS 引擎管 —— `TtsEngine.stop()` 只停系统引擎，管不到它。
     *
     * 后果很直接：按了暂停，声音还在放；切了书，旧书的声音还在放。
     * 这条路是「合成到文件失败时的兜底」，一旦走到就会暴露出来。
     */
    fun stopSpeaking() {
        try {
            speakPlayer?.stop()
        } catch (e: Throwable) {
            // 忽略
        }
        try {
            speakPlayer?.release()
        } catch (e: Throwable) {
            // 忽略
        }
        speakPlayer = null
    }

    /** 释放资源 */
    fun release() {
        try {
            speakPlayer?.release()
        } catch (e: Throwable) {
            // 忽略
        }
        speakPlayer = null
        try {
            engine?.free()
        } catch (e: Throwable) {
            // 忽略
        }
        engine = null
        ready = false
    }
}
