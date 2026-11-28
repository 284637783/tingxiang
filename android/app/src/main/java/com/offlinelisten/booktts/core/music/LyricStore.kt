package com.offlinelisten.booktts.core.music

import android.content.Context
import java.io.File

/**
 * 歌词的本地存储。
 *
 * 一首歌一个文件：`filesDir/lyrics/<曲目id>.lrc`。
 *
 * 不用 SharedPreferences：一首歌的歌词几 KB，几百首就是几 MB，
 * 全塞进一个 SharedPreferences 字符串里既慢又容易出岔子。
 * 一曲一文件最简单，也方便用户在文件管理器里直接查看/替换。
 */
class LyricStore(context: Context) {

    private val dir = File(context.applicationContext.filesDir, "lyrics")

    private fun fileFor(trackId: Long): File = File(dir, "$trackId.lrc")

    /** 读这首歌的歌词；没有就返回 null */
    fun load(trackId: Long): Lyrics? {
        val f = fileFor(trackId)
        if (!f.exists()) return null
        return try {
            val parsed = LrcParser.parse(f.readText(Charsets.UTF_8))
            if (parsed.isEmpty) null else parsed
        } catch (e: Throwable) {
            null
        }
    }

    /** 保存这首歌的歌词；返回是否成功 */
    fun save(trackId: Long, lyrics: Lyrics): Boolean {
        return try {
            if (!dir.exists() && !dir.mkdirs()) return false
            fileFor(trackId).writeText(LrcParser.toLrc(lyrics), Charsets.UTF_8)
            true
        } catch (e: Throwable) {
            false
        }
    }

    /** 直接保存一段原始文本（导入 .lrc 或粘贴歌词时用） */
    fun saveText(trackId: Long, text: String): Boolean {
        val parsed = LrcParser.parse(text)
        if (parsed.isEmpty) return false
        return save(trackId, parsed)
    }

    fun delete(trackId: Long): Boolean {
        return try {
            fileFor(trackId).delete()
        } catch (e: Throwable) {
            false
        }
    }

    fun hasLyrics(trackId: Long): Boolean = fileFor(trackId).exists()
}
