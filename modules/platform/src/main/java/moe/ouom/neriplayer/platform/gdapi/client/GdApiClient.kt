package moe.ouom.neriplayer.platform.gdapi.client

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * GD 音乐 API 客户端（music-api.gdstudio.xyz）。
 *
 * 用途：网易云官方接口在未登录/无版权时取不到播放地址，这里作为一个免登录的备用源。
 * 实测返回 320kbps 完整音频（11MB / 289 秒），不是试听片段。
 *
 * 注意：接口有频率限制，命中 429 会返回 HTML，调用方需要处理失败并回退。
 */
class GdApiClient {

    private val ua = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36"
    private val base = "https://music-api.gdstudio.xyz/api.php"

    data class Track(
        val id: String,
        val name: String,
        val artist: String,
        val album: String
    )

    data class Stream(
        val url: String,
        val sizeBytes: Long,
        val bitrate: Int
    ) {
        /** 用文件大小和码率估算时长（毫秒） */
        fun estimatedDurationMs(): Long? {
            if (sizeBytes <= 0 || bitrate <= 0) return null
            return (sizeBytes * 8.0 / (bitrate * 1000.0) * 1000).toLong()
        }
    }

    /** 按关键词搜，返回候选列表 */
    suspend fun search(keyword: String, limit: Int = 5): List<Track> = withContext(Dispatchers.IO) {
        val q = URLEncoder.encode(keyword, "UTF-8")
        val raw = httpGet("$base?types=search&source=netease&name=$q&count=$limit&pages=1")
            ?: return@withContext emptyList()
        try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("url_id", o.optString("id", ""))
                if (id.isEmpty()) return@mapNotNull null
                val artistArr = o.optJSONArray("artist")
                val artist = if (artistArr != null) {
                    (0 until artistArr.length()).joinToString(" / ") { artistArr.optString(it) }
                } else o.optString("artist", "")
                Track(
                    id = id,
                    name = o.optString("name", ""),
                    artist = artist,
                    album = o.optString("album", "")
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** 取播放地址 */
    suspend fun stream(songId: String, bitrate: Int = 320): Stream? = withContext(Dispatchers.IO) {
        val raw = httpGet("$base?types=url&source=netease&id=${URLEncoder.encode(songId, "UTF-8")}&br=$bitrate")
            ?: return@withContext null
        // 429 风控会返回 HTML
        if (raw.trimStart().startsWith("<")) return@withContext null
        try {
            val o = JSONObject(raw)
            val url = o.optString("url", "")
            if (url.isEmpty()) return@withContext null
            Stream(
                url = url,
                sizeBytes = o.optLong("size", 0),
                bitrate = o.optInt("br", bitrate)
            )
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 一步到位：按「歌名 歌手」搜到并取流。
     * 匹配时优先同歌手，避免搜到别的版本。
     */
    suspend fun resolveByQuery(title: String, artist: String): Stream? {
        val keyword = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ")
        if (keyword.isBlank()) return null
        val candidates = search(keyword)
        if (candidates.isEmpty()) return null

        // 优先选歌手匹配的
        val best = candidates.firstOrNull { c ->
            artist.isNotBlank() && c.artist.contains(artist.take(6), ignoreCase = true)
        } ?: candidates.first()

        return stream(best.id)
    }

    private fun httpGet(url: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 20000
                requestMethod = "GET"
                setRequestProperty("User-Agent", ua)
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader().use { it.readText() }
        } catch (e: IOException) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
