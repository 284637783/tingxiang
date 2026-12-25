package com.offlinelisten.booktts.core.player

/**
 * 音频焦点策略（纯逻辑，不碰 Android API，方便写单元测试）。
 *
 * ## 为什么要有这个模块
 *
 * 车机倒车时，车机会抢音频焦点（倒车影像音、雷达提示音），
 * 手机上所有播放器都会因此暂停 —— 这是正常行为。
 *
 * 但以前听享这条链路在收到「**永久**失去焦点」时直接 `pause()`：
 * 那一次 `pause()` 不只是停声音，还把「用户还想听」这个意图一起丢掉了，
 * 同时放弃了焦点请求。于是：
 *
 *  - 退出倒车档后，系统把焦点判给了别的播放器；
 *  - 听享这边既没有意图、也没有焦点请求，**再也回不来** ——
 *    表现出来就是「退出倒车档，音频自动切到别的音乐播放器」。
 *
 * 现在改成：失去焦点只「挂起」，不放弃意图；
 * 过一会儿主动重新申请一次焦点（带**延迟增益** —— 别人放手就自动接回来）；
 * 实在拿不回来（超过时限）才彻底让位，不跟别的应用打焦点战。
 *
 * ## 焦点常量的来历
 *
 * 这里的取值与 `AudioManager` 里的常量一一对应。自己定义一份是因为
 * 纯 JVM 单元测试里 `android.jar` 是桩类，引用平台常量会炸。
 * [PlayerController] 负责把平台常量映射过来。
 */
object AudioFocusPolicy {

    /** 永久失去焦点（别的应用要长期占着声音） */
    const val LOSS = -1

    /** 临时失去焦点（来电、导航播报、倒车提示音） */
    const val LOSS_TRANSIENT = -2

    /** 可以压低音量继续播 */
    const val LOSS_TRANSIENT_CAN_DUCK = -3

    /** 焦点回来了 */
    const val GAIN = 1

    /** 第一次尝试重新申请焦点的延迟（毫秒） */
    const val REACQUIRE_FIRST_DELAY_MS = 2500L

    /** 最多尝试重新申请几次 */
    const val MAX_REACQUIRE = 3

    /** 彻底让位之前，最多等多久（毫秒） */
    const val GIVE_UP_AFTER_MS = 30_000L

    /**
     * 第 [attempt] 次重新申请焦点的等待时间。
     *
     * 越往后等得越久 —— 别把别的应用逼太紧，不然就变成互抢焦点。
     */
    fun reacquireDelayMs(attempt: Int): Long =
        REACQUIRE_FIRST_DELAY_MS * (1L shl attempt.coerceIn(0, 3))

    /** 焦点变化之后该做什么 */
    enum class Action {
        /** 忽略：本来就没在播，或者不需要管 */
        IGNORE,

        /** 压低音量继续播（系统自己会处理） */
        DUCK,

        /** 挂起：声音让出来，但**保留用户想听的意图** */
        SUSPEND,

        /** 焦点回来了：续播 */
        RESUME,

        /** 彻底让位：暂停并放弃焦点 */
        RELEASE
    }

    /**
     * 焦点变化时应该采取的动作。
     *
     * @param change 焦点变化类型（[LOSS] / [LOSS_TRANSIENT] / [LOSS_TRANSIENT_CAN_DUCK] / [GAIN]）
     * @param playing 当前是不是「用户想听」的状态
     * @param engineSpeaking 引擎是不是正在**直接朗读**（这条路上播放器没参与）
     */
    fun onFocusChange(change: Int, playing: Boolean, engineSpeaking: Boolean): Action = when (change) {
        LOSS -> if (playing) Action.SUSPEND else Action.IGNORE

        LOSS_TRANSIENT -> when {
            !playing -> Action.IGNORE
            // 引擎正在直接朗读这一句 —— 这时候打断它等于把话说到一半掐掉。
            // 而且系统 TTS 引擎自己也会去申请焦点，别把自己绕进去。
            engineSpeaking -> Action.IGNORE
            else -> Action.SUSPEND
        }

        LOSS_TRANSIENT_CAN_DUCK -> Action.DUCK

        GAIN -> Action.RESUME

        else -> Action.IGNORE
    }

    /**
     * 失去焦点这么久还没拿回来，就别再跟别的应用抢了 —— 彻底让位。
     *
     * 没有这个兜底的话，「重新申请焦点」会变成一场焦点战：
     * 听享和另一个播放器互相把对方掐掉，用户听着是「声音一顿一顿」。
     */
    fun shouldGiveUp(elapsedMs: Long): Boolean = elapsedMs >= GIVE_UP_AFTER_MS

    /** 还能不能再申请一次 */
    fun canReacquire(attempt: Int): Boolean = attempt < MAX_REACQUIRE
}
