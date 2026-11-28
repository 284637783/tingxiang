package com.offlinelisten.booktts.core.music

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** 搜索到的一个候选（点它才会去取歌词） */
data class LyricCandidate(
    /** 数据源里的歌曲 id */
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    /** 数据源名：netease / qq */
    val source: String
) {
    /** 数据源的中文名，搜索结果里标出来，用户才知道该点哪个 */
    val sourceLabel: String
        get() = when (source) {
            "netease" -> "网易云"
            "qq" -> "QQ音乐"
            else -> source
        }
}

/**
 * 联网搜索歌词。
 *
 * 这是**整个应用里唯一一处联网**，而且完全可选：
 * 只在用户点「搜歌词」时才发请求，请求内容只有「歌名 + 歌手」，
 * 下载下来的歌词立刻存进本地 `.lrc` 文件，之后播放完全不需要网络。
 *
 * 数据源用的是两个公开的歌词接口（网易云音乐、QQ 音乐）。
 * 它们都是非官方接口，可能随时失效或被限制 —— 所以：
 *  - **两个源都会搜**，候选合并在一起（重要：有的歌版权只在其中一个源上有）；
 *  - 主源失败会自动切到备用源；
 *  - 逐个候选试，总有一个能取到歌词；
 *  - 失败时**如实报出原因**（网络不通 / 接口挂了 / 线上确实没歌词），
 *    而不是一律说「没搜到」；
 *  - 两个源都失败时提示改用「导入 .lrc / 粘贴歌词」。
 *
 * 用的是 Android 自带的 `HttpURLConnection` 和 `org.json`，不引入任何第三方库。
 */
object LyricsFetcher {

    /** 抓取结果 */
    data class Result(
        val ok: Boolean,
        val message: String = "",
        val candidates: List<LyricCandidate> = emptyList(),
        val lyrics: Lyrics = Lyrics.EMPTY,
        /** 失败是临时故障（网络不通 / 服务端 5xx），过一会儿重试可能就好了 */
        val retryable: Boolean = false,
        /** 失败原因是「线上确实没有歌词」（不是网络问题） */
        val noLyric: Boolean = false
    )

    private const val UA =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0 Mobile Safari/537.36"

    private const val TIMEOUT_MS = 10_000

    /** 一次自动搜索最多试几个候选（第一个没歌词就试下一个） */
    private const val MAX_FETCH_TRY = 4

    /** 一个数据源的搜索结果 */
    private data class SourceSearch(
        val candidates: List<LyricCandidate> = emptyList(),
        /** 这个源是不是整个没给出结果 */
        val broken: Boolean = false,
        /** 失败是不是临时性的（网络不通 / 服务端错误），值得重试 */
        val retryable: Boolean = false,
        val reason: String = ""
    )

    /** 一次 HTTP 请求的结果 */
    private class HttpReply(
        val ok: Boolean,
        val body: String = "",
        /** HTTP 状态码；-1 表示根本没连上 */
        val status: Int = -1,
        val error: String = "",
        /** 是不是临时故障 */
        val retryable: Boolean = false
    )

    // ------------------------------------------------------------------ 对外 API

    /**
     * 按「歌名 歌手」搜索候选歌词。
     *
     * **两个源都搜**，候选合并。
     *
     * 这一点很关键：像周杰伦《听妈妈的话》这种歌，网易云上**没有原版**
     * （搜出来的全是翻唱），而 QQ 音乐有。早期版本「网易云搜到了就不再搜 QQ」，
     * 于是好歌反而搜不到。
     */
    fun search(keyword: String): Result {
        val kw = keyword.trim()
        if (kw.isEmpty()) return Result(false, "请先输入歌名")
        val netease = searchNetease(kw)
        val qq = searchQq(kw)
        val all = netease.candidates + qq.candidates
        if (all.isEmpty()) {
            return when {
                netease.retryable || qq.retryable ->
                    Result(false, "连不上歌词服务，请检查网络后重试", retryable = true)

                netease.broken || qq.broken ->
                    Result(false, "歌词服务暂时不可用，稍后再试", retryable = true)

                else ->
                    Result(false, "没搜到这首歌的歌词。可以用「导入 .lrc」或「粘贴歌词」。")
            }
        }
        return Result(true, candidates = all)
    }

    /** 取回某个候选的歌词 */
    fun fetch(candidate: LyricCandidate): Result {
        return when (candidate.source) {
            "netease" -> fetchNetease(candidate.id)
            "qq" -> fetchQq(candidate.id)
            else -> Result(false, "未知的数据源")
        }
    }

    /**
     * 搜候选并自动取最匹配的一条的歌词（一键拿歌词）。
     *
     * 挑中的那个要是**线上没有歌词**，不放弃，继续按匹配度往后试几个 ——
     * 同一首歌常有原唱 / 翻唱 / 现场版好几个条目，总有一个带歌词。
     */
    fun searchAndFetch(keyword: String, title: String, artist: String): Result {
        val s = search(keyword)
        if (!s.ok) return s
        val ordered = s.candidates.sortedByDescending { score(it, title, artist) }
        var lastMsg = ""
        var sawNoLyric = false
        var retryable = false
        for (c in ordered.take(MAX_FETCH_TRY)) {
            val r = fetch(c)
            if (r.ok) {
                return Result(true, "已找到：${c.title} - ${c.artist}", s.candidates, r.lyrics)
            }
            lastMsg = r.message
            if (r.retryable) retryable = true
            if (r.noLyric) sawNoLyric = true
        }
        val msg = if (sawNoLyric) {
            "搜到了这首歌，但线上没有歌词。可以手动换个版本，或用「导入 .lrc / 粘贴歌词」。"
        } else {
            lastMsg.ifBlank { "没搜到这首歌的歌词" }
        }
        return Result(false, msg, s.candidates, retryable = retryable)
    }

    /**
     * 在候选里挑最像的一首。
     *
     * 比较歌名和歌手：完全相同得分最高，包含关系次之。
     */
    fun pickBest(candidates: List<LyricCandidate>, title: String, artist: String): LyricCandidate? {
        if (candidates.isEmpty()) return null
        var best: LyricCandidate? = null
        var bestScore = -1
        for (c in candidates) {
            val s = score(c, title, artist)
            if (s > bestScore) {
                bestScore = s
                best = c
            }
        }
        return best
    }

    /**
     * 候选与目标歌的匹配得分（越高越像）。
     *
     * 单独拎出来是为了能写单元测试，也方便 [searchAndFetch] 排序。
     *
     * 关键规则：**歌名和歌手都对上**的候选额外加分。
     * 否则网易云上的翻唱（歌名一模一样、歌手是别人）会和 QQ 上的原版打平，
     * 挑中翻唱 —— 而翻唱往往没有歌词。
     */
    fun score(candidate: LyricCandidate, title: String, artist: String): Int {
        val t = normalize(title)
        val a = normalize(artist)
        val ct = normalize(candidate.title)
        val ca = normalize(candidate.artist)
        var total = 0
        var titleExact = false
        var artistExact = false
        if (ct.isNotEmpty() && t.isNotEmpty()) {
            if (ct == t) {
                total += 4
                titleExact = true
            } else if (ct.contains(t) || t.contains(ct)) {
                total += 2
            }
        }
        if (ca.isNotEmpty() && a.isNotEmpty()) {
            if (ca == a) {
                total += 4
                artistExact = true
            } else if (ca.contains(a) || a.contains(ca)) {
                total += 1
            }
        }
        // 歌名、歌手都对上：直接锁定，别被翻唱抢走
        if (titleExact && artistExact) total += 10
        return total
    }

    /** 归一化：去掉括号内容、标点、空白，方便比较歌名 */
    private fun normalize(s: String): String {
        if (s.isBlank()) return ""
        var out = s.lowercase()
        // 去掉 ( ) 【 】 《 》 里的内容
        out = out.replace(Regex("[(（【\\[《][^)）】\\]》]*[)）】\\]》]"), "")
        out = out.replace(Regex("[\\s·・\\-_.,，。!！?？:：\"'“”‘’]"), "")
        return out
    }

    // ------------------------------------------------------------------ 网易云音乐

    private fun searchNetease(keyword: String): SourceSearch {
        val url = "https://music.163.com/api/search/get?s=" +
            URLEncoder.encode(keyword, "UTF-8") + "&type=1&limit=12&offset=0"
        val r = httpGet(url, "https://music.163.com/")
        if (!r.ok) {
            return SourceSearch(broken = true, retryable = r.retryable, reason = r.error)
        }
        return try {
            val root = JSONObject(r.body)
            val songs = root.optJSONObject("result")?.optJSONArray("songs")
                ?: return SourceSearch(broken = true, reason = "网易云返回的数据看不懂")
            val out = ArrayList<LyricCandidate>()
            for (i in 0 until songs.length()) {
                val o = songs.optJSONObject(i) ?: continue
                val id = o.optLong("id", 0L)
                if (id <= 0) continue
                val artists = o.optJSONArray("artists")
                val artistNames = ArrayList<String>()
                if (artists != null) {
                    for (j in 0 until artists.length()) {
                        artists.optJSONObject(j)?.optString("name")?.let { artistNames.add(it) }
                    }
                }
                out.add(
                    LyricCandidate(
                        id = id.toString(),
                        title = o.optString("name"),
                        artist = artistNames.joinToString(" / "),
                        album = o.optJSONObject("album")?.optString("name") ?: "",
                        durationMs = o.optLong("duration", 0L),
                        source = "netease"
                    )
                )
            }
            SourceSearch(out)
        } catch (e: Throwable) {
            SourceSearch(broken = true, reason = "网易云返回的数据解析失败")
        }
    }

    private fun fetchNetease(songId: String): Result {
        val url = "https://music.163.com/api/song/lyric?id=" + songId + "&lv=1&kv=1&tv=-1"
        val r = httpGet(url, "https://music.163.com/")
        if (!r.ok) return Result(false, "网易云：${r.error}", retryable = r.retryable)
        return try {
            val root = JSONObject(r.body)
            val code = root.optInt("code", 200)
            if (code != 200) {
                return Result(false, "网易云返回错误（$code）")
            }
            val lrc = root.optJSONObject("lrc")?.optString("lyric").orEmpty()
            val trans = root.optJSONObject("tlyric")?.optString("lyric").orEmpty()
            val text = if (lrc.isNotBlank()) lrc else trans
            if (text.isBlank()) {
                Result(false, "网易云上这首歌没有歌词", noLyric = true)
            } else {
                val parsed = LrcParser.parse(text)
                if (parsed.isEmpty) Result(false, "歌词格式无法解析") else Result(true, lyrics = parsed)
            }
        } catch (e: Throwable) {
            Result(false, "网易云返回的数据解析失败")
        }
    }

    // ------------------------------------------------------------------ QQ 音乐

    private fun searchQq(keyword: String): SourceSearch {
        val url = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?format=json&p=1&n=12&w=" +
            URLEncoder.encode(keyword, "UTF-8")
        val r = httpGet(url, "https://y.qq.com/")
        if (!r.ok) {
            return SourceSearch(broken = true, retryable = r.retryable, reason = r.error)
        }
        return try {
            val root = JSONObject(r.body)
            val list = root.optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list")
                ?: return SourceSearch(broken = true, reason = "QQ音乐返回的数据看不懂")
            val out = ArrayList<LyricCandidate>()
            for (i in 0 until list.length()) {
                val o = list.optJSONObject(i) ?: continue
                val mid = o.optString("songmid")
                if (mid.isBlank()) continue
                val singers = o.optJSONArray("singer")
                val names = ArrayList<String>()
                if (singers != null) {
                    for (j in 0 until singers.length()) {
                        singers.optJSONObject(j)?.optString("name")?.let { names.add(it) }
                    }
                }
                out.add(
                    LyricCandidate(
                        id = mid,
                        title = o.optString("songname"),
                        artist = names.joinToString(" / "),
                        album = o.optString("albumname"),
                        durationMs = o.optLong("interval", 0L) * 1000L,
                        source = "qq"
                    )
                )
            }
            SourceSearch(out)
        } catch (e: Throwable) {
            SourceSearch(broken = true, reason = "QQ音乐返回的数据解析失败")
        }
    }

    private fun fetchQq(songMid: String): Result {
        // 结尾那个 .fcg 不能少 —— 少了这个接口直接 404，备用源等于没有。
        // （踩过这个坑：早期版本写的是 .../fcgi-bin/fcg_query_lyric_new，少了 .fcg。）
        val url = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=" +
            songMid + "&format=json&nobase64=1"
        val r = httpGet(url, "https://y.qq.com/")
        if (!r.ok) return Result(false, "QQ音乐：${r.error}", retryable = r.retryable)
        return try {
            // QQ 有时返回 JS 风格的内容（可能带 callback 包装），先剥掉
            var s = r.body.trim()
            val start = s.indexOf('{')
            val end = s.lastIndexOf('}')
            if (start >= 0 && end > start) s = s.substring(start, end + 1)
            val root = JSONObject(s)
            val code = root.optInt("code", 0)
            if (code != 0) {
                return Result(false, "QQ音乐返回错误（$code）")
            }
            val lyric = root.optString("lyric").orEmpty()
            val trans = root.optString("trans").orEmpty()
            val text = if (lyric.isNotBlank()) lyric else trans
            if (text.isBlank()) {
                Result(false, "QQ音乐上这首歌没有歌词", noLyric = true)
            } else {
                val parsed = LrcParser.parse(text)
                if (parsed.isEmpty) Result(false, "歌词格式无法解析") else Result(true, lyrics = parsed)
            }
        } catch (e: Throwable) {
            Result(false, "QQ音乐返回的数据解析失败")
        }
    }

    // ------------------------------------------------------------------ HTTP

    private fun httpGet(url: String, referer: String): HttpReply {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "application/json, text/plain, */*")
                setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9")
                setRequestProperty("Referer", referer)
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return HttpReply(
                    ok = false,
                    status = code,
                    error = "歌词服务返回 HTTP $code",
                    // 5xx 是服务端的事，过会儿可能就好了；4xx 是我们自己被拒了
                    retryable = code >= 500
                )
            }
            val body = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            HttpReply(ok = true, body = body, status = code)
        } catch (e: Throwable) {
            HttpReply(
                ok = false,
                status = -1,
                error = "连不上歌词服务：${e.message ?: e.javaClass.simpleName}",
                retryable = true
            )
        } finally {
            try {
                conn?.disconnect()
            } catch (e: Throwable) {
                // 忽略
            }
        }
    }
}
