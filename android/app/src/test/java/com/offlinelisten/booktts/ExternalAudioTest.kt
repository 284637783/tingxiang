package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.music.ExternalAudio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 分享进来的音频存进应用目录时的规则。
 *
 * 这一组测试守住两件事：
 *  - 复制出来的文件名**安全**（不带路径分隔符、不覆盖别的文件）；
 *  - 只删**我们自己复制的那份**，绝不能动用户自己的文件。
 */
class ExternalAudioTest {

    private fun tmpDir(): File {
        val d = File(System.getProperty("java.io.tmpdir"), "extaudio-test-" + System.nanoTime())
        d.mkdirs()
        return d
    }

    @Test
    fun `保留原来的扩展名`() {
        // MediaPlayer 靠扩展名判断容器格式，改掉的话 flac / opus 可能就放不出来
        assertEquals("mp3", ExternalAudio.extensionOf("夜曲.mp3"))
        assertEquals("flac", ExternalAudio.extensionOf("无损.flac"))
        assertEquals("m4a", ExternalAudio.extensionOf("a.M4A"))
    }

    @Test
    fun `认不出的扩展名用兜底`() {
        assertEquals("audio", ExternalAudio.extensionOf("没有扩展名"))
        assertEquals("audio", ExternalAudio.extensionOf("名字.很长的扩展名"))
        assertEquals("audio", ExternalAudio.extensionOf("名字.a-b"))
        assertEquals("audio", ExternalAudio.extensionOf("名字."))
    }

    @Test
    fun `本地文件名安全`() {
        val name = ExternalAudio.localFileName("../../etc/passwd.mp3", "content://x/1")
        assertFalse("不该有路径分隔符，实际: $name", name.contains("/"))
        assertFalse("不该有路径分隔符，实际: $name", name.contains("\\"))
        assertFalse("不该有 ..，实际: $name", name.contains(".."))
        assertTrue("应保留扩展名，实际: $name", name.endsWith(".mp3"))
    }

    @Test
    fun `同一个Uri每次得到同一个文件名`() {
        val a = ExternalAudio.localFileName("歌.mp3", "content://media/audio/12")
        val b = ExternalAudio.localFileName("歌.mp3", "content://media/audio/12")
        assertEquals(a, b)
    }

    @Test
    fun `不同的Uri得到不同的文件名`() {
        val a = ExternalAudio.localFileName("歌.mp3", "content://media/audio/12")
        val b = ExternalAudio.localFileName("歌.mp3", "content://media/audio/13")
        assertFalse("不同文件不能撞名: $a / $b", a == b)
    }

    @Test
    fun `应用目录里的副本算我们自己的`() {
        val root = tmpDir()
        val uri = "file://" + File(ExternalAudio.dirOf(root), "shared_1.mp3").path
        assertTrue(ExternalAudio.isManagedCopy(uri, root))
    }

    @Test
    fun `别的文件不算我们自己的`() {
        val root = tmpDir()
        // 用户自己的音乐：绝对不能被当成应用目录里的副本删掉
        assertFalse(ExternalAudio.isManagedCopy("file:///sdcard/Music/歌.mp3", root))
        // content:// 的更不是
        assertFalse(ExternalAudio.isManagedCopy("content://media/audio/12", root))
        // 应用目录外面也不行
        assertFalse(ExternalAudio.isManagedCopy("file:///data/other/shared_1.mp3", root))
    }

    @Test
    fun `空路径不算副本`() {
        val root = tmpDir()
        assertFalse(ExternalAudio.isManagedCopy("file://", root))
        assertFalse(ExternalAudio.isManagedCopy("", root))
    }
}
