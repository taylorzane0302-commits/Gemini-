package com.misuperisland.app.core

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Collections
import java.util.regex.Pattern

/**
 * 轻量级同步歌词引擎（v13）：
 * - 当播放器未开启蓝牙歌词或系统屏蔽蓝牙歌词时，后台低功耗向公开开源曲库 LRCLIB 拉取带时间轴的 .lrc 歌词；
 * - 零第三方依赖、4s 超时、内存 LRU 缓存 24 首，自动按当前 playbackPosition 精确匹配句首与句长。
 */
object LrcFetcher {

    data class LyricCue(val timeMs: Long, val text: String)

    data class ActiveCue(val text: String, val durationMs: Long)

    private val lrcPattern = Pattern.compile("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?]\\s*(.*)")

    private val cache: MutableMap<String, List<LyricCue>> = Collections.synchronizedMap(
        object : LinkedHashMap<String, List<LyricCue>>(24, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<LyricCue>>?): Boolean {
                return size > 24
            }
        }
    )

    private val inFlight: MutableSet<String> = Collections.synchronizedSet(HashSet())

    fun makeKey(title: String, artist: String, album: String = ""): String {
        return "${title.trim().lowercase()}|${artist.trim().lowercase()}|${album.trim().lowercase()}"
    }

    fun getCached(key: String): List<LyricCue>? = cache[key]

    fun findActiveCue(cues: List<LyricCue>, positionMs: Long): ActiveCue? {
        if (cues.isEmpty()) return null
        var idx = -1
        for (i in cues.indices) {
            if (cues[i].timeMs <= positionMs + 180L) {
                idx = i
            } else {
                break
            }
        }
        if (idx < 0) return null
        val cur = cues[idx]
        val nextTime = if (idx + 1 < cues.size) cues[idx + 1].timeMs else cur.timeMs + 4200L
        val dur = (nextTime - cur.timeMs).coerceIn(1400L, 12000L)
        return ActiveCue(cur.text, dur)
    }

    /**
     * 必须在后台线程调用（Dispatchers.IO）。
     */
    fun fetchSyncedLyricsBlocking(
        title: String,
        artist: String,
        album: String,
        durationMs: Long
    ): List<LyricCue> {
        val cleanTitle = title.trim()
        val cleanArtist = artist.trim()
        if (cleanTitle.isEmpty()) return emptyList()

        val key = makeKey(cleanTitle, cleanArtist, album)
        cache[key]?.let { return it }
        if (!inFlight.add(key)) return emptyList()

        return try {
            val durSec = if (durationMs > 1000L) (durationMs / 1000L).toInt() else 0
            val exactLrc = requestExact(cleanTitle, cleanArtist, album.trim(), durSec)
            val parsed = if (!exactLrc.isNullOrBlank()) {
                parseLrc(exactLrc)
            } else {
                val searchLrc = requestSearch(cleanTitle, cleanArtist)
                if (!searchLrc.isNullOrBlank()) parseLrc(searchLrc) else emptyList()
            }
            cache[key] = parsed
            parsed
        } catch (_: Throwable) {
            emptyList()
        } finally {
            inFlight.remove(key)
        }
    }

    private fun requestExact(title: String, artist: String, album: String, durSec: Int): String? {
        val params = StringBuilder()
        params.append("track_name=").append(enc(title))
        if (artist.isNotEmpty()) params.append("&artist_name=").append(enc(artist))
        if (album.isNotEmpty()) params.append("&album_name=").append(enc(album))
        if (durSec > 0) params.append("&duration=").append(durSec)

        val body = httpGet("https://lrclib.net/api/get?$params") ?: return null
        val obj = JSONObject(body)
        return obj.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }
    }

    private fun requestSearch(title: String, artist: String): String? {
        val q = if (artist.isNotEmpty()) "$title $artist" else title
        val body = httpGet("https://lrclib.net/api/search?q=${enc(q)}") ?: return null
        val arr = JSONArray(body)
        for (i in 0 until arr.length().coerceAtMost(5)) {
            val obj = arr.optJSONObject(i) ?: continue
            val synced = obj.optString("syncedLyrics")
            if (synced.isNotBlank() && synced != "null") return synced
        }
        return null
    }

    private fun httpGet(urlStr: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4000
                readTimeout = 4000
                setRequestProperty("User-Agent", "MiSuperIsland-HyperOS/13.0 (Xiaomi10S)")
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else null
        } catch (_: Throwable) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    fun parseLrc(lrc: String): List<LyricCue> {
        val result = ArrayList<LyricCue>()
        lrc.lineSequence().forEach { line ->
            val m = lrcPattern.matcher(line.trim())
            if (m.find()) {
                val min = m.group(1)?.toLongOrNull() ?: return@forEach
                val sec = m.group(2)?.toLongOrNull() ?: return@forEach
                val fracStr = m.group(3).orEmpty()
                val fracMs = when (fracStr.length) {
                    1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                    3 -> fracStr.toLongOrNull() ?: 0L
                    else -> 0L
                }
                val txt = m.group(4)?.trim().orEmpty()
                if (txt.isNotEmpty() && txt != "//") {
                    result.add(LyricCue(min * 60_000L + sec * 1000L + fracMs, txt))
                }
            }
        }
        result.sortBy { it.timeMs }
        return result
    }
}
