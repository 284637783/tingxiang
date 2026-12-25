package com.offlinelisten.booktts.core.store

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.offlinelisten.booktts.core.parser.ParsedBook
import com.offlinelisten.booktts.core.parser.ParserRegistry
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** 书架里的一本书 */
data class Book(
    val id: String,
    val title: String,
    val author: String,
    val fileName: String,
    val format: String,
    val filePath: String,
    val coverPath: String?,
    val chapterCount: Int,
    val totalChars: Int,
    val addedAt: Long,
    val lastReadChapter: Int = 0,
    val lastReadChar: Int = 0,
    val finished: Boolean = false,
    /**
     * 每章开始之前全书已累计的字数，下标 i 对应第 i 章。
     *
     * 有了它才能算出整本书的已读百分比（不然只能按章节数粗估）。
     * 导入时就会算好；导入之前的老书可能是空的，等第一次被打开时再补。
     */
    val chapterCharOffsets: List<Int> = emptyList()
)

/**
 * 书架持久化：把导入的电子书复制到应用私有目录，解析出书名/作者/章节，
 * 并保存一份轻量元数据（正文不重复存储，播放时按需从原文件解析）。
 */
class LibraryStore(context: Context) {

    private val appContext = context.applicationContext
    private val booksDir = File(appContext.filesDir, "books")
    private val coverDir = File(appContext.filesDir, "covers")
    private val jsonFile = File(appContext.filesDir, "library.json")

    private val _books = kotlinx.coroutines.flow.MutableStateFlow<List<Book>>(emptyList())
    val books: kotlinx.coroutines.flow.StateFlow<List<Book>> = _books

    init {
        if (!booksDir.exists()) booksDir.mkdirs()
        if (!coverDir.exists()) coverDir.mkdirs()
        load()
    }

    // ---------------------------------------------------------------- 持久化

    private fun load() {
        val list = ArrayList<Book>()
        try {
            if (jsonFile.exists()) {
                val arr = JSONArray(jsonFile.readText(Charsets.UTF_8))
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val f = File(o.optString("filePath"))
                    if (!f.exists()) continue
                    list.add(
                        Book(
                            id = o.optString("id"),
                            title = o.optString("title"),
                            author = o.optString("author"),
                            fileName = o.optString("fileName"),
                            format = o.optString("format"),
                            filePath = o.optString("filePath"),
                            coverPath = o.optString("coverPath").takeIf { it.isNotEmpty() },
                            chapterCount = o.optInt("chapterCount"),
                            totalChars = o.optInt("totalChars"),
                            addedAt = o.optLong("addedAt"),
                            lastReadChapter = o.optInt("lastReadChapter"),
                            lastReadChar = o.optInt("lastReadChar"),
                            finished = o.optBoolean("finished"),
                            chapterCharOffsets = readChapterOffsets(o)
                        )
                    )
                }
            }
        } catch (e: Throwable) {
            // 书架损坏时不要让 App 起不来
        }
        _books.value = list
    }

    /**
     * 读取每章起始偏移。
     *
     * 这个字段是后加的，老数据里根本没有；就算有也可能被写坏了。
     * 两种情况都按「没有偏移」处理 —— 少个百分比，总比书架整个打不开强。
     */
    private fun readChapterOffsets(o: JSONObject): List<Int> {
        return try {
            val arr = o.optJSONArray("chapterCharOffsets") ?: return emptyList()
            val out = ArrayList<Int>(arr.length())
            for (i in 0 until arr.length()) out.add(arr.optInt(i))
            out
        } catch (e: Throwable) {
            emptyList()
        }
    }

    private fun save() {
        try {
            val arr = JSONArray()
            for (b in _books.value) {
                val o = JSONObject()
                o.put("id", b.id)
                o.put("title", b.title)
                o.put("author", b.author)
                o.put("fileName", b.fileName)
                o.put("format", b.format)
                o.put("filePath", b.filePath)
                o.put("coverPath", b.coverPath ?: "")
                o.put("chapterCount", b.chapterCount)
                o.put("totalChars", b.totalChars)
                o.put("addedAt", b.addedAt)
                o.put("lastReadChapter", b.lastReadChapter)
                o.put("lastReadChar", b.lastReadChar)
                o.put("finished", b.finished)
                // 章节偏移存成 JSON 数组：[0, 3000, 5200, ...]
                val offs = JSONArray()
                for (v in b.chapterCharOffsets) offs.put(v)
                o.put("chapterCharOffsets", offs)
                arr.put(o)
            }
            jsonFile.writeText(arr.toString(), Charsets.UTF_8)
        } catch (e: Throwable) {
            // 忽略
        }
    }

    // ---------------------------------------------------------------- 导入

    /** 从内容 Uri 导入一本书（会复制文件 + 解析元数据）。必须在后台线程调用。 */
    fun importFromUri(uri: Uri): Result<Book> {
        return try {
        // 外部应用（微信、文件管理器）传过来的 content:// Uri 只带临时读权限，
        // 这里尽量转成长期有效的权限，失败也不影响本次导入。
        try {
            appContext.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (e: Throwable) {
            // 多数应用给的 Uri 不可持久化，忽略即可
        }

        val displayName = queryDisplayName(uri)
        val ext = displayName.substringAfterLast('.', displayName).lowercase()
        val id = UUID.randomUUID().toString().replace("-", "").substring(0, 16)
        val target = File(booksDir, "$id.$ext")

        val copied = try {
            appContext.contentResolver.openInputStream(uri).use { input ->
                if (input == null) throw IllegalStateException("无法读取所选文件")
                target.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
            }
            true
        } catch (e: SecurityException) {
            throw IllegalStateException(
                "没有权限读取这个文件。请改用应用内的「导入电子书」按钮选择，或先用其他应用把文件保存到本地再打开。"
            )
        } catch (e: Throwable) {
            target.delete()
            throw IllegalStateException("读取文件失败：${e.message ?: e.javaClass.simpleName}")
        }
        if (!copied) throw IllegalStateException("读取文件失败")

        // 同一个文件重复打开时不重复入库
        val existing = _books.value.firstOrNull {
            it.fileName.equals(displayName, ignoreCase = true) &&
                File(it.filePath).length() == target.length()
        }
        if (existing != null) {
            target.delete()
            return Result.success(existing)
        }

        val data = target.readBytes()
        val parsed: ParsedBook = ParserRegistry.parse(data, displayName)

        if (parsed.chapters.isEmpty()) {
            val reason = parsed.notes.firstOrNull() ?: "未能解析出正文"
            target.delete()
            Result.failure(IllegalStateException(reason))
        } else {
            var coverPath: String? = null
            val cover = parsed.cover
            if (cover != null && cover.isNotEmpty()) {
                val cf = File(coverDir, "$id.${parsed.coverExt}")
                try {
                    cf.writeBytes(cover)
                    coverPath = cf.absolutePath
                } catch (e: Throwable) {
                    coverPath = null
                }
            }
            // 记下每章开始之前的累计字数：算整本书的已读百分比要用
            val offsets = ArrayList<Int>(parsed.chapters.size)
            var acc = 0
            for (ch in parsed.chapters) {
                offsets.add(acc)
                acc += ch.charCount
            }
            val book = Book(
                id = id,
                title = parsed.title.ifBlank { displayName.substringBeforeLast('.', displayName) },
                author = parsed.author,
                fileName = displayName,
                format = parsed.format,
                filePath = target.absolutePath,
                coverPath = coverPath,
                chapterCount = parsed.chapters.size,
                totalChars = parsed.totalChars,
                addedAt = System.currentTimeMillis(),
                chapterCharOffsets = offsets
            )
            _books.value = listOf(book) + _books.value
            save()
            Result.success(book)
        }
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    private fun queryDisplayName(uri: Uri): String {
        try {
            appContext.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) {
                    val n = c.getString(idx)
                    if (!n.isNullOrEmpty()) return n
                }
            }
        } catch (e: Throwable) {
            // 忽略
        }
        return uri.lastPathSegment ?: "book.txt"
    }

    // ---------------------------------------------------------------- 操作

    fun find(id: String): Book? = _books.value.firstOrNull { it.id == id }

    fun remove(book: Book) {
        try {
            File(book.filePath).delete()
            book.coverPath?.let { File(it).delete() }
        } catch (e: Throwable) {
            // 忽略
        }
        _books.value = _books.value.filter { it.id != book.id }
        save()
    }

    fun updateProgress(bookId: String, chapterIndex: Int, charProgress: Int, finished: Boolean = false) {
        val old = _books.value
        var changed = false
        val next = old.map { b ->
            if (b.id == bookId) {
                changed = true
                b.copy(
                    lastReadChapter = chapterIndex,
                    lastReadChar = charProgress,
                    finished = BookProgress.mergeFinished(b.finished, finished)
                )
            } else {
                b
            }
        }
        if (changed) {
            _books.value = next
            save()
        }
    }

    /**
     * 清掉「已读完」标记，并把进度归零。
     *
     * [updateProgress] 里「已读完」是**只加不减**的 ——
     * 正常推进进度时不该把「读完」抹掉。但「读完重读」这条路正好要反着来：
     * 用户已经点播放了，书架上那个「已读完」就该消失，
     * 不然进度条还是满的，看着像没生效。
     */
    fun clearFinished(bookId: String) {
        val target = BookProgress.restartedProgress()
        var changed = false
        val next = _books.value.map { b ->
            if (b.id == bookId) {
                changed = true
                b.copy(
                    lastReadChapter = target.chapterIndex,
                    lastReadChar = target.charProgress,
                    finished = target.finished
                )
            } else {
                b
            }
        }
        if (changed) {
            _books.value = next
            save()
        }
    }

    /**
     * 补写每章起始偏移。
     *
     * 导入之前就已经在用的老书没有这个数据，第一次被打开时由播放控制器
     * 用解析结果补上；补上之后书架上的已读百分比才算得准。
     */
    fun updateChapterOffsets(bookId: String, offsets: List<Int>) {
        var changed = false
        val next = _books.value.map { b ->
            if (b.id == bookId) {
                changed = true
                b.copy(chapterCharOffsets = offsets)
            } else {
                b
            }
        }
        if (changed) {
            _books.value = next
            save()
        }
    }

    /** 读取一本书的原始字节（播放时按需解析章节） */
    fun readBytes(book: Book): ByteArray = File(book.filePath).readBytes()
}
