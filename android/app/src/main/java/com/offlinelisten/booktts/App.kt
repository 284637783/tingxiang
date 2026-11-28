package com.offlinelisten.booktts

import android.app.Application

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this
        // PDF 解析库需要先注入 Context 才能加载字体与资源
        try {
            com.offlinelisten.booktts.core.parser.PdfBoxInit.ensure(this)
        } catch (e: Throwable) {
            // PDF 解析会在真正用到时给出明确提示
        }
    }

    companion object {
        lateinit var instance: App
            private set
    }
}
