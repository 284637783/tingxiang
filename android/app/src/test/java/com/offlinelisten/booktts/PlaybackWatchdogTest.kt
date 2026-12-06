package com.offlinelisten.booktts

import com.offlinelisten.booktts.core.player.PlaybackWatchdog
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 听书「卡死看门狗」的判定测试。
 *
 * 这些场景在真机上极难复现（要看引擎心情、看系统什么时候抢焦点），
 * 所以把判定逻辑抽成纯函数，在这里一条条钉死。
 *
 * 对应用户反馈：「听书时总是莫名其妙的暂停」。
 */
class PlaybackWatchdogTest {

    private fun judge(
        playing: Boolean = true,
        speaking: Boolean = true,
        synthPending: Boolean = false,
        playbackAlive: Boolean = true,
        stalledForMs: Long = 0L,
        chapterJustStarted: Boolean = false,
        justStoppedPlaying: Boolean = false,
        directSpeaking: Boolean = false,
        synthStallMs: Long = PlaybackWatchdog.SYNTH_STALL_MS,
        directSpeakStallMs: Long = PlaybackWatchdog.DIRECT_SPEAK_STALL_MS
    ) = PlaybackWatchdog.judge(
        playing = playing,
        speaking = speaking,
        synthPending = synthPending,
        playbackAlive = playbackAlive,
        stalledForMs = stalledForMs,
        chapterJustStarted = chapterJustStarted,
        justStoppedPlaying = justStoppedPlaying,
        directSpeaking = directSpeaking,
        synthStallMs = synthStallMs,
        directSpeakStallMs = directSpeakStallMs
    )

    // ------------------------------------------------------------ 正常情况

    @Test
    fun `没在朗读时不做任何处置`() {
        val v = judge(playing = false, speaking = false, playbackAlive = false, stalledForMs = 999_999L)
        assertEquals(PlaybackWatchdog.Action.NONE, v.action)
    }

    @Test
    fun `一切正常时不管停滞多久都不管`() {
        val v = judge(speaking = true, playbackAlive = true, stalledForMs = 600_000L)
        assertEquals(PlaybackWatchdog.Action.NONE, v.action)
    }

    @Test
    fun `合成在途但播放器正在放时不判定为卡死`() {
        // 预合成任务在飞，同时当前这句正在播 —— 这是最常见的正常状态
        val v = judge(speaking = true, synthPending = true, playbackAlive = true, stalledForMs = 30_000L)
        assertEquals(PlaybackWatchdog.Action.NONE, v.action)
    }

    // ------------------------------------------------------------ 换章宽限

    @Test
    fun `刚换章的宽限期内不判定为卡死`() {
        val v = judge(
            speaking = true,
            synthPending = true,
            playbackAlive = false,
            stalledForMs = 1_000L,
            chapterJustStarted = true
        )
        assertEquals(PlaybackWatchdog.Action.NONE, v.action)
    }

    @Test
    fun `换章之后照样能判定为卡死`() {
        val v = judge(
            speaking = true,
            synthPending = true,
            playbackAlive = false,
            stalledForMs = PlaybackWatchdog.SYNTH_STALL_MS,
            chapterJustStarted = true
        )
        assertEquals(PlaybackWatchdog.Action.RESUME_SYNTH, v.action)
    }

    @Test
    fun `换章宽限期过了但还没到合成阈值不算卡死`() {
        val v = judge(
            speaking = true,
            synthPending = true,
            playbackAlive = false,
            stalledForMs = PlaybackWatchdog.CHAPTER_GRACE_MS + 1L,
            chapterJustStarted = true
        )
        assertEquals(PlaybackWatchdog.Action.NONE, v.action)
    }

    // ------------------------------------------------------------ 合成卡死

    @Test
    fun `合成长时间没有回音判定为重新合成`() {
        val v = judge(
            speaking = true,
            synthPending = true,
            playbackAlive = false,
            stalledForMs = PlaybackWatchdog.SYNTH_STALL_MS
        )
        assertEquals(PlaybackWatchdog.Action.RESUME_SYNTH, v.action)
    }

    @Test
    fun `合成还没到阈值不算卡死`() {
        val v = judge(
            speaking = true,
            synthPending = true,
            playbackAlive = false,
            stalledForMs = PlaybackWatchdog.SYNTH_STALL_MS - 1L
        )
        assertEquals(PlaybackWatchdog.Action.NONE, v.action)
    }

    // ------------------------------------------------------------ 播放卡死

    @Test
    fun `该播没播判定为重新起播`() {
        val v = judge(
            speaking = true,
            synthPending = false,
            playbackAlive = false,
            stalledForMs = PlaybackWatchdog.PLAYBACK_STALL_MS
        )
        assertEquals(PlaybackWatchdog.Action.RESUME_PLAYBACK, v.action)
    }

    @Test
    fun `播放器刚停住就立刻判定为重新起播`() {
        // 音频焦点被抢走时就是这个症状：MediaPlayer 被悄悄暂停，完成回调不再来
        val v = judge(
            speaking = true,
            synthPending = false,
            playbackAlive = false,
            stalledForMs = 0L,
            justStoppedPlaying = true
        )
        assertEquals(PlaybackWatchdog.Action.RESUME_PLAYBACK, v.action)
    }

    @Test
    fun `播放器刚停住但当前并没有在处理任何一句时不处置`() {
        val v = judge(
            speaking = false,
            synthPending = false,
            playbackAlive = false,
            stalledForMs = 0L,
            justStoppedPlaying = true
        )
        assertEquals(PlaybackWatchdog.Action.NONE, v.action)
    }

    // ------------------------------------------------------------ 调度断掉

    @Test
    fun `什么都没在动判定为重新调度`() {
        val v = judge(
            speaking = false,
            synthPending = false,
            playbackAlive = false,
            stalledForMs = PlaybackWatchdog.IDLE_STALL_MS
        )
        assertEquals(PlaybackWatchdog.Action.RESTART_ALL, v.action)
    }

    @Test
    fun `调度还没停滞到阈值不处置`() {
        val v = judge(
            speaking = false,
            synthPending = false,
            playbackAlive = false,
            stalledForMs = PlaybackWatchdog.IDLE_STALL_MS - 1L
        )
        assertEquals(PlaybackWatchdog.Action.NONE, v.action)
    }

    // ------------------------------------------------------------ 直接朗读

    @Test
    fun `引擎正在直接朗读时不判定为卡死`() {
        // 这条路播放器没有参与，「没在播」是正常的
        val v = judge(
            speaking = true,
            synthPending = false,
            playbackAlive = false,
            stalledForMs = 20_000L,
            directSpeaking = true
        )
        assertEquals(PlaybackWatchdog.Action.NONE, v.action)
    }

    @Test
    fun `直接朗读长时间不结束判定为重新调度`() {
        val v = judge(
            speaking = true,
            synthPending = false,
            playbackAlive = false,
            stalledForMs = PlaybackWatchdog.DIRECT_SPEAK_STALL_MS,
            directSpeaking = true
        )
        assertEquals(PlaybackWatchdog.Action.RESTART_ALL, v.action)
    }

    // ------------------------------------------------------------ 慢引擎（内置神经语音）

    @Test
    fun `慢引擎的合成超时不被判成卡死`() {
        // 内置神经语音是真跑一次推理，一段话要二三十秒很正常。
        // 用系统引擎的 15 秒阈值会把它当成卡死杀掉重来 ——
        // 表现出来就是同一句话一遍一遍地重播。
        val v = judge(
            speaking = true,
            synthPending = true,
            playbackAlive = false,
            stalledForMs = 40_000L,
            synthStallMs = PlaybackWatchdog.SYNTH_STALL_MS_SLOW
        )
        assertEquals(PlaybackWatchdog.Action.NONE, v.action)
    }

    @Test
    fun `慢引擎合成超过慢阈值仍然判定为卡死`() {
        val v = judge(
            speaking = true,
            synthPending = true,
            playbackAlive = false,
            stalledForMs = PlaybackWatchdog.SYNTH_STALL_MS_SLOW,
            synthStallMs = PlaybackWatchdog.SYNTH_STALL_MS_SLOW
        )
        assertEquals(PlaybackWatchdog.Action.RESUME_SYNTH, v.action)
    }

    @Test
    fun `慢引擎的直接朗读超时不被判成卡死`() {
        val v = judge(
            speaking = true,
            synthPending = false,
            playbackAlive = false,
            stalledForMs = 60_000L,
            directSpeaking = true,
            directSpeakStallMs = PlaybackWatchdog.DIRECT_SPEAK_STALL_MS_SLOW
        )
        assertEquals(PlaybackWatchdog.Action.NONE, v.action)
    }

    @Test
    fun `系统引擎的合成卡死判定不受慢引擎阈值影响`() {
        // 传了慢阈值但实际是快引擎时，仍然按 15 秒判
        val v = judge(
            speaking = true,
            synthPending = true,
            playbackAlive = false,
            stalledForMs = PlaybackWatchdog.SYNTH_STALL_MS,
            synthStallMs = PlaybackWatchdog.SYNTH_STALL_MS_SLOW
        )
        assertEquals(PlaybackWatchdog.Action.NONE, v.action)
    }

    // ------------------------------------------------------------ 阈值本身

    @Test
    fun `阈值取值符合预期`() {
        assertEquals(15_000L, PlaybackWatchdog.SYNTH_STALL_MS)
        assertEquals(120_000L, PlaybackWatchdog.SYNTH_STALL_MS_SLOW)
        assertEquals(180_000L, PlaybackWatchdog.DIRECT_SPEAK_STALL_MS_SLOW)
        assertEquals(10_000L, PlaybackWatchdog.PLAYBACK_STALL_MS)
        assertEquals(8_000L, PlaybackWatchdog.IDLE_STALL_MS)
        assertEquals(5_000L, PlaybackWatchdog.CHAPTER_GRACE_MS)
        assertEquals(2_000L, PlaybackWatchdog.CHECK_INTERVAL_MS)
    }
}
