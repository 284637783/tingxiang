package com.offlinelisten.booktts.core.text

/**
 * 文本管线通用类型定义。
 *
 * 逐行对应 ArkTS：entry/src/main/ets/core/text/Types.ets
 */

/** 文本处理设置 */
data class TextSettings(
    /** 跳过圆括号/方括号内的补充说明 */
    val skipBrackets: Boolean = false,
    /** 跳过代码块与等宽缩进内容 */
    val skipCodeBlocks: Boolean = false,
    /** 跳过 EPUB 的注释（annotation）与脚注 */
    val skipAnnotations: Boolean = true,
    /** 把阿拉伯数字转成中文读法 */
    val expandNumbers: Boolean = true,
    /** 多音字纠偏 */
    val correctPolyphone: Boolean = true,
    /** 英文缩写逐字母读出 */
    val spellOutAcronyms: Boolean = false,
    /** 段落之间的静默时长（毫秒） */
    val paragraphPauseMs: Int = 300,
    /**
     * 停顿倍率（0.5 ~ 2.0），统一缩放段落停顿。
     *
     * 句内停顿不再由本层控制 —— 整段文本交给引擎一次合成后，
     * 引擎会依据标点自行决定句间停顿，比在音频文件之间插静音自然得多。
     */
    val pauseScale: Float = 1.0f,
    /** 长段落被切开后的块间接缝（毫秒），纯技术性，用来盖住音频文件边界 */
    val chunkSeamMs: Int = 100,
    /** 单个朗读块的最大字数，超出的段落会被切开 */
    val maxChunkChars: Int = 240,
)

/** 语句类型，决定韵律处理 */
object UtteranceKind {
    /** 普通正文 */
    const val BODY = "body"
    /** 对话（引号内内容） */
    const val DIALOGUE = "dialogue"
    /** 列表项 */
    const val LIST = "list"
    /** 标题 */
    const val TITLE = "title"
    /** 引用/诗词 */
    const val QUOTE = "quote"
}

/** 一条可朗读的语句单元 */
data class Utterance(
    /** 朗读文本（已归一化、已做多音字标注） */
    val text: String = "",
    /** 语句类型，决定韵律处理 */
    val kind: String = UtteranceKind.BODY,
    /** 本句结束后的额外静默（毫秒） */
    val pauseAfterMs: Int = 0,
    /** 是否为章节标题 */
    val isTitle: Boolean = false,
    /** 在原文中的字符偏移（用于高亮定位） */
    val offset: Int = 0,
    /** 来自原文章落的第几段（-1 表示章节标题本身）。阅读模式靠它做「点哪读哪」 */
    val paragraphIndex: Int = -1,
)
