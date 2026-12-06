package com.offlinelisten.booktts.core.player

/**
 * 听书「卡死看门狗」的判定逻辑。
 *
 * ## 要解决什么问题
 *
 * 用户反馈「听书时总是莫名其妙的暂停」。实际查下来，播放链路里有好几条路
 * 会让状态机**停在半路**，界面还显示「正在朗读」，但声音永远不来了：
 *
 *  1. `MediaPlayer` 报错时 `setOnErrorListener { _, _, _ -> true }` 把错误吞掉了，
 *     既不恢复 `speaking` 标志，也不重新调度 —— 于是 `pump()` 每次都在
 *     `if (speaking) return` 处直接返回，再也不会有新的一句被合成。
 *  2. 引擎回调回来时如果任务记录已经被清掉（换章、暂停过），代码直接 `return`，
 *     但 `speaking` 仍然是 true —— 同样的死锁。
 *  3. 引擎收下任务却既不完成也不报错（不少 ROM 引擎长时间运行后会这样），
 *     同样停在 `speaking = true`。
 *  4. 兜底路径（直接朗读）结束时算字数用错了下标，`charDone` 少算一条。
 *
 *  这些路径的共同点是：**没有任何一个环节会主动恢复**。所以除了逐条修，
 *  还要有一双眼睛盯着 —— 万一还有没发现的路，也得能自己爬出来。
 *
 * ## 看门狗怎么做
 *
 * 每隔一小段时间问一次：「按理说现在应该有事情在发生吗？如果没有，就重启它。」
 *
 * 判定完全基于「时间」而不是「状态」：
 *  - 正在合成，但很久没有回音 → 引擎吞了任务，重新合成这一句。
 *  - 该播的时候播放器却不在播 → 播放器卡住了，重新起播。
 *  - 该推进却没人推进（连 `pump()` 都没被叫起来）→ 整个调度重新拉起。
 *
 * 纯逻辑，不碰 Android 框架，可以直接写单元测试。
 */
object PlaybackWatchdog {

    /**
     * 判定结果。
     *
     * @param action 要采取的动作
     * @param reason 人话版的原因，用于日志与界面提示
     */
    data class Verdict(
        val action: Action,
        val reason: String
    )

    /** 要采取的动作 */
    enum class Action {
        /** 一切正常，不用管 */
        NONE,
        /** 合成链路卡住了：丢掉当前任务，重新合成这一句 */
        RESUME_SYNTH,
        /** 播放链路卡住了：重新起播当前这句 */
        RESUME_PLAYBACK,
        /** 整条链路都没在动：彻底重新调度 */
        RESTART_ALL
    }

    /**
     * 判定当前是否卡死。
     *
     * @param playing 界面状态是否为「正在朗读」
     * @param speaking 内部标志：是否正在合成/朗读某一条
     * @param synthPending **当前这一条**的合成任务是否还在途（合成到文件那条路）
     * @param directSpeaking 引擎是不是正在**直接朗读**当前这一条（合成到文件失败时的兜底）
     * @param playbackAlive 播放器是否确实在播放
     * @param stalledForMs 距离「上一次有实质进展」过了多久
     * @param chapterJustStarted 是否刚刚换过章（换章后要给引擎一点时间）
     * @param justStoppedPlaying 播放器是不是**刚刚**从「在播」变成「不在播」
     * @param synthStallMs 合成多久没回音才算卡死（引擎慢时要放宽）
     * @param directSpeakStallMs 直接朗读多久没结束才算卡死
     */
    fun judge(
        playing: Boolean,
        speaking: Boolean,
        synthPending: Boolean,
        playbackAlive: Boolean,
        stalledForMs: Long,
        chapterJustStarted: Boolean = false,
        justStoppedPlaying: Boolean = false,
        directSpeaking: Boolean = false,
        synthStallMs: Long = SYNTH_STALL_MS,
        directSpeakStallMs: Long = DIRECT_SPEAK_STALL_MS
    ): Verdict {
        // 没在朗读就没什么可看的
        if (!playing) return Verdict(Action.NONE, "未在朗读")

        // 刚换章时引擎队列里可能还压着旧章的任务，先给一点缓冲，别急着判定卡死
        if (chapterJustStarted && stalledForMs < CHAPTER_GRACE_MS) {
            return Verdict(Action.NONE, "刚换章，等待中")
        }

        // 播放器刚刚从「在播」变成「不在播」—— 这种不用等，立刻把这一句重新起播。
        //
        // 最常见的触发是**音频焦点被抢走**：别的应用播了一段提示音、蓝牙耳机切换、
        // 或者系统把焦点收了。MediaPlayer 会被悄悄暂停，而它的完成回调不会再来，
        // 于是「正在朗读」这个状态一直挂着，但永远没有声音。
        if (justStoppedPlaying && speaking) {
            return Verdict(Action.RESUME_PLAYBACK, "播放器刚刚停住了")
        }

        // 直接朗读这条路：声音是引擎自己放出来的，MediaPlayer 根本没参与，
        // 所以「播放器没在播」是正常的，不能当成卡死。
        // 只有长时间完全没有回音才判定为异常 —— 一句长话读起来也可能要半分钟。
        if (speaking && directSpeaking) {
            if (stalledForMs >= directSpeakStallMs) {
                return Verdict(Action.RESTART_ALL, "直接朗读已持续 ${stalledForMs}ms 没有结束")
            }
            return Verdict(Action.NONE, "引擎正在朗读")
        }

        // 正在合成，但合成一直没回音 —— 这是最典型的卡死：
        // 引擎收了任务却既不报错也不完成（很多 ROM 引擎在长时间运行后就会这样）。
        if (speaking && synthPending && !playbackAlive && stalledForMs >= synthStallMs) {
            return Verdict(Action.RESUME_SYNTH, "合成任务 ${stalledForMs}ms 没有回音")
        }

        // 正在朗读，但播放器并没有真的在放 —— 播放器卡住或已经悄悄停了
        if (speaking && !synthPending && !playbackAlive && stalledForMs >= PLAYBACK_STALL_MS) {
            return Verdict(Action.RESUME_PLAYBACK, "播放器没有在播，已停滞 ${stalledForMs}ms")
        }

        // 该响的时候一点声音都没有：既不在合成也不在播，而且连「正在处理某一条」
        // 这个状态都不是 —— 说明连 pump() 都没被叫起来，整个调度断掉了。
        if (!speaking && !synthPending && !directSpeaking && !playbackAlive &&
            stalledForMs >= IDLE_STALL_MS
        ) {
            return Verdict(Action.RESTART_ALL, "调度没有推进，已停滞 ${stalledForMs}ms")
        }

        return Verdict(Action.NONE, "正常")
    }

    /**
     * 直接朗读多久没结束才算卡死。
     *
     * 这条路只在「合成到文件」失败时才会走，声音由引擎自己放出来，
     * 进度无从得知 —— 只能靠时间兜底。取 45 秒：一句话再长也不该读这么久。
     */
    const val DIRECT_SPEAK_STALL_MS = 45_000L

    /**
     * 直接朗读多久没结束才算卡死（**慢引擎**用）。
     *
     * 内置神经语音的直接朗读是真跑一次推理再放音频，一段长话可能要一两分钟 ——
     * 用 45 秒的阈值会把它误判成卡死，然后一遍遍重来。
     */
    const val DIRECT_SPEAK_STALL_MS_SLOW = 180_000L

    /**
     * 合成任务多久没回音就算卡死。
     *
     * 取 15 秒：一句话的合成在正常手机上要 0.3~3 秒，
     * 引擎忙或者设备慢的时候可能到 5~8 秒。15 秒还没回音，基本可以断定卡住了。
     */
    const val SYNTH_STALL_MS = 15_000L

    /**
     * 合成任务多久没回音才算卡死（**慢引擎**用）。
     *
     * 内置神经语音不是「排队合成」，而是真跑一次推理：一段几百字的正文
     * 在手机上可能要二三十秒。这里给 2 分钟 —— 宁可多等一会儿，
     * 也不能把正常的推理当成卡死杀掉重来（那会让同一句话反复重播）。
     */
    const val SYNTH_STALL_MS_SLOW = 120_000L

    /**
     * 播放多久没推进就算卡死。
     *
     * 取 10 秒：合成好的音频一般只有几秒长，播完就该进下一句；
     * 10 秒还在原地不动，说明播放器出问题了。
     */
    const val PLAYBACK_STALL_MS = 10_000L

    /**
     * 「没人推进」多久就算卡死。
     *
     * 取 8 秒：段落之间的停顿最长也就几百毫秒（段落停顿 × 停顿倍率），
     * 8 秒还在原地，说明 pump() 根本没被调度上。
     */
    const val IDLE_STALL_MS = 8_000L

    /**
     * 换章后的宽限时间。
     *
     * 换章要把整章正文切分并重新起头，比平时慢，留 5 秒。
     */
    const val CHAPTER_GRACE_MS = 5_000L

    /** 看门狗的检查间隔 */
    const val CHECK_INTERVAL_MS = 2_000L
}
