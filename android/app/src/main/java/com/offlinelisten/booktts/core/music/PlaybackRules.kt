package com.offlinelisten.booktts.core.music

/**
 * 播放决策规则。
 *
 * 这里只放**纯逻辑**，不碰 MediaPlayer —— 这样「单曲循环到底怎么走」
 * 这类规则可以直接写单元测试，不用真机播一遍才能确认。
 *
 * ## 核心约定
 *
 * **「这一首播完了怎么办」和「用户手动点上一首 / 下一首」是两件事。**
 *
 * - 播完（[endAction]）：单曲循环 → 重播这一首；其它模式 → 下一首。
 * - 手动切歌（[nextAction] / [prevAction]）：**一律切到另一首歌**，
 *   单曲循环也不例外。
 *
 * 以前这两件事在 `MusicController.next()` 里被搅在了一起：
 * 单曲模式下 `next()` 被写死成「重播当前这首」，于是
 *
 *  - 一首播完了 → 走 `next()` → 想重播，结果重播的逻辑和
 *    「用户点了下一首」共用一条路，播完就停；
 *  - 用户点「下一首」→ 也走同一条路 → 怎么点都是当前这首。
 *
 * 现在把两者拆开，各走各的规则。
 *
 * 另外，**单曲循环只管「这一首播完」，不管队列两端**：
 * 走到队尾 / 队首时的行为和「列表循环」一致 —— 绕回另一头。
 */
object PlaybackRules {

    /**
     * 播过这么多秒之后，按「上一首」先回到本曲开头而不是切歌。
     *
     * 这是播放器的常见习惯（播超过 3 秒时按「上一首」先回到开头，
     * 再按一次才切上一首）。但**单曲循环下不这么干** ——
     * 用户在单曲模式下按「上一首」就是想换歌，先回到开头会被当成「没反应」。
     */
    const val PREV_RESTART_AFTER_MS = 3_000L

    /**
     * 一首播完之后该干什么。
     *
     * @param mode 当前播放模式
     */
    fun endAction(mode: PlayMode): EndAction = when (mode.repeat) {
        RepeatMode.ONE -> EndAction.REPEAT_CURRENT
        RepeatMode.OFF, RepeatMode.ALL -> EndAction.ADVANCE
    }

    /**
     * 手动点「下一首」切到哪一首。
     *
     * 单曲循环同样会切到下一首 —— 单曲循环约束的是「播完自动重播」，
     * 不是「用户主动切歌要不要生效」。
     *
     * @param index 当前曲目在队列里的下标
     * @param size 队列长度
     * @param mode 当前播放模式
     */
    fun nextAction(index: Int, size: Int, mode: PlayMode): NextAction {
        if (size <= 0) return NextAction.Stop
        val nextIdx = index + 1
        if (nextIdx in 0 until size) return NextAction.Switch(nextIdx)
        // 已经在队尾
        return when (mode.repeat) {
            // 列表循环 / 单曲循环：绕回队首，队列能一直放下去
            RepeatMode.ALL, RepeatMode.ONE -> NextAction.Switch(0)
            // 随机：放完就停（保持原样）
            RepeatMode.OFF -> NextAction.Stop
        }
    }

    /**
     * 手动点「上一首」该怎么走。
     *
     * @param index 当前曲目在队列里的下标
     * @param size 队列长度
     * @param mode 当前播放模式
     * @param positionMs 当前播放位置，用来判断要不要「先回到本曲开头」
     */
    fun prevAction(index: Int, size: Int, mode: PlayMode, positionMs: Long): PrevAction {
        if (size <= 0) return PrevAction.Restart
        // 队列里只有一首歌，切过去还是它，回到开头就行
        if (size == 1) return PrevAction.Restart
        // 单曲循环下用户明确是要「切歌」，
        // 不按「播超过 3 秒先回到开头」那套习惯走
        if (mode.repeat != RepeatMode.ONE && positionMs > PREV_RESTART_AFTER_MS) {
            return PrevAction.Restart
        }
        val prevIdx = index - 1
        if (prevIdx >= 0) return PrevAction.Switch(prevIdx)
        // 已经在队首
        return when (mode.repeat) {
            // 列表循环 / 单曲循环：绕到队尾
            RepeatMode.ALL, RepeatMode.ONE -> PrevAction.Switch(size - 1)
            // 随机：停在队首
            RepeatMode.OFF -> PrevAction.Switch(0)
        }
    }
}

/** 一首播完之后该干什么 */
enum class EndAction {
    /** 重播当前这首（单曲循环） */
    REPEAT_CURRENT,

    /** 播下一首 */
    ADVANCE
}

/** 手动点「下一首」的结果 */
sealed class NextAction {
    /** 切到队列里的第 [index] 首 */
    data class Switch(val index: Int) : NextAction()

    /** 队列放完了，停在这一首的结尾 */
    object Stop : NextAction()
}

/** 手动点「上一首」的结果 */
sealed class PrevAction {
    /** 回到本曲开头 */
    object Restart : PrevAction()

    /** 切到队列里的第 [index] 首 */
    data class Switch(val index: Int) : PrevAction()
}
