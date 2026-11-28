package com.offlinelisten.booktts.core.parser

/**
 * 解析结果的数据模型。
 */

/** 一个章节 */
data class ParsedChapter(
    /** 章节标题 */
    val title: String = "",
    /** 章节正文（纯文本，段落用 \n 分隔） */
    val content: String = "",
    /** 章节序号 */
    val index: Int = 0,
    /** 字数（用于进度百分比估算） */
    val charCount: Int = 0,
    /** 正文的原始偏移（用于定位） */
    val startOffset: Int = 0,
)

/** 一本书 */
data class ParsedBook(
    /** 书名 */
    val title: String = "",
    /** 作者 */
    val author: String = "",
    /** 章节列表 */
    val chapters: List<ParsedChapter> = emptyList(),
    /** 封面图片的二进制数据（为空表示无封面） */
    val cover: ByteArray? = null,
    /** 封面扩展名（jpeg/png） */
    val coverExt: String = "jpeg",
    /** 原始文件名 */
    val fileName: String = "",
    /** 格式标识 */
    val format: String = "",
    /** 全文总字数 */
    val totalChars: Int = 0,
    /** 解析过程中的提示信息 */
    val notes: List<String> = emptyList(),
)
