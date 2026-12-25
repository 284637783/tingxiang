package com.offlinelisten.booktts

import android.app.Application
import com.offlinelisten.booktts.core.player.PlaybackEventLog

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this
        // 日志文件先绑上：崩溃可能发生在任何时候，
        // 绑晚了就会丢掉最关键的那一段。
        PlaybackEventLog.init(this)
        installCrashLogger()
        // PDF 解析库需要先注入 Context 才能加载字体与资源
        try {
            com.offlinelisten.booktts.core.parser.PdfBoxInit.ensure(this)
        } catch (e: Throwable) {
            // PDF 解析会在真正用到时给出明确提示
        }
    }

    /**
     * 崩溃捕获：把闪退的堆栈写进播放日志。
     *
     * 「点播放就闪退」这种问题，光读代码是猜不准的 ——
     * 崩在哪个方法、哪一行，只有堆栈说了算。
     * 写进日志之后，用户下次把「设置 → 播放日志」发回来就能直接定位。
     */
    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                PlaybackEventLog.log(
                    "崩溃",
                    "${error.javaClass.name}：${error.message ?: "无消息"}（线程 ${thread.name}）"
                )
                error.stackTrace.take(18).forEach {
                    PlaybackEventLog.log("崩溃", "  at $it")
                }
                error.cause?.let { cause ->
                    PlaybackEventLog.log("崩溃", "原因：${cause.javaClass.name}：${cause.message ?: "无消息"}")
                    cause.stackTrace.take(8).forEach {
                        PlaybackEventLog.log("崩溃", "  at $it")
                    }
                }
                // 进程马上就要死了，必须同步写盘
                PlaybackEventLog.flushBlocking()
            } catch (t: Throwable) {
                // 记日志失败也不能再崩一次
            }
            // 交回系统默认处理器：照常弹出「应用已停止运行」并结束进程
            previous?.uncaughtException(thread, error)
        }
    }

    companion object {
        lateinit var instance: App
            private set
    }
}
