package com.offlinelisten.booktts.core.music

import java.io.File

/**
 * 外部应用分享进来的音频：存到应用自己的目录里。
 *
 * ## 为什么必须复制一份
 *
 * 从微信、网盘、文件管理器分享一个 mp3 过来时，对方给的往往是一次性的读授权 ——
 * 应用**这次**能读，进程一死或授权过期就读不到了。
 *
 * 只把这种 Uri 记进曲库的话，曲库里会留下一首「点开就报文件不可用」的歌，
 * 比不记还糟。所以这里把文件**复制到应用的私有目录**，
 * 复制出来的是本地文件，永远可读，曲库里这一首才算真的「留下来」。
 *
 * 纯逻辑，不碰 Android 框架，可以直接写单元测试。
 */
object ExternalAudio {

    /** 复制过来的文件放在应用的 filesDir 下的这个子目录里 */
    const val DIR_NAME: String = "music"

    /** 复制过来的文件名前缀，方便一眼认出 */
    private const val PREFIX: String = "shared_"

    /** 扩展名认不出来时用的兜底 */
    private const val FALLBACK_EXT: String = "audio"

    /** 复制过来的文件放在哪 */
    fun dirOf(filesDir: File): File = File(filesDir, DIR_NAME)

    /**
     * 给复制过来的文件起一个安全的名字。
     *
     * 不能直接用分享方给的文件名 —— 可能带路径分隔符、奇怪字符，也可能和别的重名。
     * 扩展名要**保留**：MediaPlayer 靠扩展名判断容器格式，
     * 改掉扩展名的话 flac / opus 这类可能就放不出来了。
     */
    fun localFileName(displayName: String, uriString: String): String {
        val stamp = (uriString.hashCode().toLong() and 0x7FFFFFFFL).toString(16)
        return PREFIX + stamp + "." + extensionOf(displayName)
    }

    /**
     * 从文件名里取出扩展名（不含点，小写）。
     *
     * 不合法（没有扩展名、太长、含非字母数字）就用 [FALLBACK_EXT] 兜底。
     */
    fun extensionOf(displayName: String): String {
        val ext = displayName.substringAfterLast('.', "").lowercase()
        if (ext.isEmpty() || ext.length > 5) return FALLBACK_EXT
        if (!ext.all { it.isLetterOrDigit() }) return FALLBACK_EXT
        return ext
    }

    /**
     * 这个 Uri 是不是我们复制进来的本地副本。
     *
     * 只有确认是应用自己目录里的文件才允许删 ——
     * 删别的文件就是删用户的数据了。
     */
    fun isManagedCopy(uriString: String, filesDir: File): Boolean {
        if (!uriString.startsWith("file://")) return false
        val path = uriString.removePrefix("file://")
        if (path.isBlank()) return false
        val dir = safeCanonical(dirOf(filesDir).path) ?: return false
        val file = safeCanonical(path) ?: return false
        return file.startsWith(dir + File.separator)
    }

    /** 取规范路径；拿不到就返回 null，不抛异常 */
    private fun safeCanonical(path: String): String? = try {
        File(path).canonicalPath
    } catch (e: Throwable) {
        null
    }
}
