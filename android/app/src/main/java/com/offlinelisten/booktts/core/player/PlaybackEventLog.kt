package com.offlinelisten.booktts.core.player

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 播放事件日志。
 *
 * 「听书听着听着突然没声了」这种问题，光读代码是猜不准的：
 * 可能是音频焦点被导航/来电抢走，可能是播放器报错，
 * 可能是引擎吞了合成任务，也可能是前台服务被系统杀了 ——
 * 每一种的修法都不一样，方向猜错就得白改一轮。
 *
 * 所以这里把播放链路上每一个「可能让声音断掉」的瞬间都记下来，
 * 落到文件里。下次再遇到，把这段文字发回来就能定位到具体是哪条路。
 *
 * 格式是纯文本（一行一条，`时间|类型|详情`），不依赖任何 JSON 库，
 * 单元测试里也能直接跑。
 */
object PlaybackEventLog {

    /** 一条事件 */
    data class Entry(val time: Long, val kind: String, val detail: String)

    /** 最多保留多少条 */
    const val MAX_ENTRIES = 600

    /** 日志文件名（放在 filesDir，不进缓存，随时可读） */
    private const val FILE_NAME = "playback-events.log"

    private val entries = ArrayDeque<Entry>()
    private val lock = Any()
    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "playback-log").apply { isDaemon = true }
    }

    private var file: File? = null
    private var flushScheduled = false

    /**
     * 绑定 Context，并把上次留下的日志读回来。
     * 应用启动时调一次即可。
     */
    fun init(ctx: Context) {
        synchronized(lock) {
            if (file != null) return
            val f = File(ctx.applicationContext.filesDir, FILE_NAME)
            file = f
            if (!f.exists()) return
            runCatching {
                f.readLines().forEach { line ->
                    if (line.isBlank()) return@forEach
                    val parts = line.split('|', limit = 3)
                    if (parts.size < 3) return@forEach
                    val t = parts[0].toLongOrNull() ?: return@forEach
                    entries.addLast(Entry(t, parts[1], parts[2]))
                }
                while (entries.size > MAX_ENTRIES) entries.removeFirst()
            }
        }
    }

    /**
     * 立刻把日志写盘（同步）。
     *
     * 崩溃的时候进程马上就要死了 —— 异步的写盘很可能来不及，
     * 所以崩溃处理器必须用这个同步版本，否则最关键的那条记录会丢。
     */
    fun flushBlocking() {
        synchronized(lock) {
            flushScheduled = false
            val f = file ?: return
            val text = entries.joinToString("\n") { e ->
                "${e.time}|${sanitize(e.kind)}|${sanitize(e.detail)}"
            }
            runCatching { f.writeText(text) }
        }
    }

    /**
     * 记一条事件。
     *
     * 写盘放到后台线程，而且做了合并：短时间内连着记好几条时只写一次。
     */
    fun log(kind: String, detail: String) {
        val e = Entry(System.currentTimeMillis(), kind, detail)
        synchronized(lock) {
            entries.addLast(e)
            while (entries.size > MAX_ENTRIES) entries.removeFirst()
            if (!flushScheduled) {
                flushScheduled = true
                io.execute { flush() }
            }
        }
    }

    private fun flush() {
        val text = synchronized(lock) {
            flushScheduled = false
            entries.joinToString("\n") { e ->
                "${e.time}|${sanitize(e.kind)}|${sanitize(e.detail)}"
            }
        }
        val f = file ?: return
        runCatching { f.writeText(text) }
    }

    /**
     * 把详情里的换行和竖线压平。
     *
     * 一条事件必须占**一行**：竖线是字段分隔符，换行是记录分隔符，
     * 留着就会把一条记录拆成两半，复制出来就没法看了。
     */
    private fun sanitize(s: String): String =
        s.replace("\r", " ").replace("\n", " ").replace("|", "／")

    /** 最近的事件，新的在后 */
    fun recent(limit: Int = 200): List<Entry> = synchronized(lock) {
        entries.toList().takeLast(limit)
    }

    /** 纯文本，可直接复制 */
    fun asText(): String {
        val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())
        val list = synchronized(lock) { entries.toList() }
        if (list.isEmpty()) return "（最近没有记录到播放事件）"
        return list.joinToString("\n") { e ->
            "[${fmt.format(Date(e.time))}] ${sanitize(e.kind)} ｜ ${sanitize(e.detail)}"
        }
    }

    /** 清空 */
    fun clear() {
        synchronized(lock) {
            entries.clear()
            if (!flushScheduled) {
                flushScheduled = true
                io.execute { flush() }
            }
        }
    }
}
