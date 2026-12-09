package moe.ouom.neriplayer.platform.kuwo.api.client

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.ouom.neriplayer.data.model.SongItem
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 酷我音源（走 oiapi 公开接口，免登录）。
 *
 * 实测返回：
 *   data.song / data.singer / data.album / data.rid / data.picture / data.time
 *   音频地址在 message 文本的「音乐链接：」后面，是 ogg 容器（bitrate$100）。
 *
 * 说明：这个接口一次只返回一首（不支持分页列表），够做「搜索并播放」，
 * 但做不了长列表。后续如果要列表，需要另找接口。
 */
class KuwoClient {

    private val ua = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36"

    data class Result(
        val title: String,
        val artist: String,
        val album: String,
        val rid: String,
        val cover: String,
        val durationSec: Int,
        val audioUrl: String
    )

    /** 搜索一首。返回 null 表示没找到 */
    suspend fun searchOne(keyword: String): Result? = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(keyword, "UTF-8")
        val raw = httpGet("https://oiapi.net/api/Kuwo?msg=$encoded&n=1") ?: return@withContext null
        try {
            val root = JSONObject(raw)
            val data = root.optJSONObject("data") ?: return@withContext null
            val msg = root.optString("message", "")

            val title = data.optString("song", "").ifEmpty { return@withContext null }
            val artist = data.optString("singer", "")
            val album = data.optString("album", "")
            val rid = data.optString("rid", "")
            val cover = data.optString("picture", "")
            val time = data.optString("time", "0").toIntOrNull() ?: 0

            // 音频地址在 message 文本里
            val audio = Regex("""音乐链接[:：]\s*(https?://\S+)""")
                .find(msg)?.groupValues?.get(1)?.trim() ?: return@withContext null

            Result(title, artist, album, rid, cover, time, audio)
        } catch (e: Exception) {
            null
        }
    }

    /** 转换成播放器认识的 SongItem */
    fun toSongItem(r: Result, idSeed: Long): SongItem = SongItem(
        id = idSeed,
        name = r.title,
        artist = r.artist,
        album = r.album,
        albumId = 0L,
        durationMs = r.durationSec * 1000L,
        coverUrl = r.cover.ifEmpty { null },
        streamUrl = r.audioUrl,
        sourceStableKey = "kw:${r.rid}",
        logicalCreatedAtMs = System.currentTimeMillis()
    )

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
