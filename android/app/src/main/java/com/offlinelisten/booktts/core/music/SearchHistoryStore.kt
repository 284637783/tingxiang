package com.offlinelisten.booktts.core.music

import android.content.Context

/**
 * 「最近搜索」的落盘存储。
 *
 * 搜索记录要跨重启留着 —— 用户关掉应用再打开，上次搜过的词还得在。
 *
 * 写入用 `apply()`（异步）而不是 `commit()`：搜索记录是锦上添花的东西，
 * 不像「最后活跃的播放来源」那样丢了会导致界面错乱，没必要为它卡主线程。
 */
class SearchHistoryStore(context: Context) {

    private val prefs: android.content.SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(): List<String> = SearchHistory.decode(prefs.getString(KEY, "") ?: "")

    fun save(list: List<String>) {
        prefs.edit().putString(KEY, SearchHistory.encode(list)).apply()
    }

    fun clear() {
        prefs.edit().remove(KEY).apply()
    }

    companion object {
        private const val PREFS = "offlinelisten_search_history"
        private const val KEY = "queries"
    }
}
