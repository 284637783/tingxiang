package com.offlinelisten.booktts.core.tts

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.tts.TextToSpeech

/**
 * 系统里可用的语音合成引擎。
 *
 * @param packageName 引擎所在应用的包名
 * @param label 引擎名（界面上显示用）
 * @param isDefault 是否是系统默认引擎
 */
data class TtsEngineInfo(
    val packageName: String,
    val label: String,
    val isDefault: Boolean,
)

/**
 * 语音引擎相关的辅助逻辑。
 *
 * 任何实现了 `android.speech.tts.TextToSpeechService` 的应用都可以被本应用直接调用。
 * 这条路正好能复用**京东读书离线朗读的那批音色**：
 * 京东读书早期版本的离线朗读就是外接「讯飞语记」的离线声音包
 * （用户装好讯飞语记、下载离线语音包，京东读书就能用），
 * 本应用走同一条路，装了讯飞语记就等于装了同款音色。
 *
 * 另外华为 / 小米 / OPPO 等 ROM 也各自预装了自研引擎，质量通常好于系统默认的那一个。
 */
object TtsEngines {

    private const val ACTION_TTS_SERVICE = "android.speech.tts.TextToSpeechService"

    /**
     * 引擎自己报出来的可用引擎列表。
     *
     * 这是最权威的一份 —— 系统只会把**已启用**的引擎列在这里。
     */
    fun listFromTts(tts: TextToSpeech): List<TtsEngineInfo> {
        val defaultPkg: String? = try {
            tts.defaultEngine
        } catch (e: Throwable) {
            null
        }
        val list = try {
            tts.engines ?: emptyList()
        } catch (e: Throwable) {
            emptyList()
        }
        return list.mapNotNull { ei ->
            val pkg = ei.name ?: ""
            if (pkg.isEmpty()) return@mapNotNull null
            TtsEngineInfo(
                packageName = pkg,
                label = ei.label ?: pkg,
                isDefault = pkg == defaultPkg
            )
        }
    }

    /**
     * 从已安装的应用里补充查找 TTS 引擎。
     *
     * 有些引擎注册得比较晚或者没有在系统里启用，引擎自己不会报出来，
     * 但服务确实存在 —— 这份列表能把它们捞出来，让用户至少能看到并去系统里授权。
     */
    fun listFromPackages(context: Context): List<TtsEngineInfo> {
        val pm: PackageManager = context.applicationContext.packageManager
        val services = try {
            pm.queryIntentServices(
                Intent(ACTION_TTS_SERVICE),
                PackageManager.GET_META_DATA
            )
        } catch (e: Throwable) {
            emptyList()
        }
        return services.mapNotNull { info ->
            val pkg = info.serviceInfo.packageName ?: return@mapNotNull null
            val label = try {
                pm.getApplicationLabel(info.serviceInfo.applicationInfo).toString()
            } catch (e: Throwable) {
                pkg
            }
            TtsEngineInfo(pkg, label, isDefault = false)
        }
    }

    /** 合并两份列表，去重并排序 */
    fun merge(a: List<TtsEngineInfo>, b: List<TtsEngineInfo>): List<TtsEngineInfo> {
        val map = LinkedHashMap<String, TtsEngineInfo>()
        for (e in a) map[e.packageName] = e
        for (e in b) if (!map.containsKey(e.packageName)) map[e.packageName] = e
        return map.values.sortedWith(
            compareByDescending<TtsEngineInfo> { it.isDefault }.thenBy { it.label }
        )
    }

    /**
     * 跳到系统「文字转语音输出」设置页。
     *
     * Android 11 起，调用第三方引擎前需要用户在这里给本应用授权，
     * 没有授权时 setEngineByPackageName 会直接失败，只能靠用户手动开。
     */
    fun openTtsSettings(context: Context): Boolean {
        return try {
            val intent = Intent("com.android.settings.TTS_SETTINGS")
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.applicationContext.startActivity(intent)
            true
        } catch (e: Throwable) {
            false
        }
    }
}
