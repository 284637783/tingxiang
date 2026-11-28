package com.offlinelisten.booktts.core.parser

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

/**
 * PdfBox-Android 的初始化入口。
 *
 * PdfBox-Android 需要一个 Context 来加载内置资源（BidiMirroring.txt 等），
 * 而解析器的 `parse(data, fileName)` 签名里没有 Context，
 * 因此由宿主（Application / Activity）先调用 [ensure] 完成初始化，
 * 之后 [PdfParser] 才能正常工作。
 */
object PdfBoxInit {

    @Volatile
    private var initialized = false

    /** 初始化 PdfBox 资源加载器（可重复调用，只生效一次） */
    fun ensure(context: Context) {
        if (!initialized) {
            PDFBoxResourceLoader.init(context.applicationContext)
            initialized = true
        }
    }

    /** 是否已经初始化 */
    fun isInitialized(): Boolean {
        return initialized
    }
}
