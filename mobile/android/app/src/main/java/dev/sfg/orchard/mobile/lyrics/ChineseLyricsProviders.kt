/*
 * Copyright (C) 2026 SFG545
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package dev.sfg.orchard.mobile.lyrics

import dev.sfg.orchard.mobile.model.LyricLine
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.math.BigInteger
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

internal object ChineseLyricsProviders {
    private const val BASE62 = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    private const val BASE64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private const val WEAPI_PRESET_KEY = "0CoJUm6Qyw8W8jud"
    private const val WEAPI_IV = "0102030405060708"
    private const val MATCH_SCORE_THRESHOLD = 100
    private val weapiModulus = BigInteger(
        "e0b509f6259df8642dbc35662901477df22677ec152b5ff68ace615bb7b72515" +
            "2b3ab17a876aea8a5aa76d2e417629ec4ee341f56135fccf695280104e0312ec" +
            "bda92557c93870114af6c9d05c4f7f0c3685b7a46bee255932575cce10b424d8" +
            "13cfe4875d3e82047b97ddef52741d546b8e289dc6935b3ece0462db0a22b8e7",
        16,
    )
    private val weapiExponent = BigInteger.valueOf(0x10001L)
    private val random = SecureRandom()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private const val NETEASE_UA =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 11_1_0) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/88.0.4324.87 Safari/537.36"
    private const val QQ_UA = "Mozilla/5.0 (compatible; MSIE 9.0; Windows NT 6.1; WOW64; Trident/5.0)"

    private fun encodeBase64(bytes: ByteArray): String {
        val out = StringBuilder(((bytes.size + 2) / 3) * 4)
        var i = 0
        while (i < bytes.size) {
            val a = bytes[i].toInt() and 0xff
            val b = if (i + 1 < bytes.size) bytes[i + 1].toInt() and 0xff else 0
            val c = if (i + 2 < bytes.size) bytes[i + 2].toInt() and 0xff else 0
            val n = (a shl 16) or (b shl 8) or c
            out.append(BASE64[(n ushr 18) and 63])
            out.append(BASE64[(n ushr 12) and 63])
            out.append(if (i + 1 < bytes.size) BASE64[(n ushr 6) and 63] else '=')
            out.append(if (i + 2 < bytes.size) BASE64[n and 63] else '=')
            i += 3
        }
        return out.toString()
    }

    private fun aesCbcBase64(input: ByteArray, key: String): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key.toByteArray(Charsets.US_ASCII), "AES"),
            IvParameterSpec(WEAPI_IV.toByteArray(Charsets.US_ASCII)),
        )
        return encodeBase64(cipher.doFinal(input))
    }

    private fun randomSecret(): String = buildString(16) {
        repeat(16) { append(BASE62[random.nextInt(BASE62.length)]) }
    }

    internal fun encryptWeApi(payload: JSONObject, secret: String = randomSecret()): Pair<String, String> {
        val first = aesCbcBase64(payload.toString().toByteArray(Charsets.UTF_8), WEAPI_PRESET_KEY)
        val params = aesCbcBase64(first.toByteArray(Charsets.US_ASCII), secret)
        val reversed = secret.reversed().toByteArray(Charsets.US_ASCII)
        val encSecKey = BigInteger(1, reversed).modPow(weapiExponent, weapiModulus).toString(16).padStart(256, '0')
        return params to encSecKey
    }

    private fun postWeApi(http: OkHttpClient, url: String, payload: JSONObject): JSONObject? {
        val (params, encSecKey) = encryptWeApi(payload)
        val body = FormBody.Builder()
            .add("params", params)
            .add("encSecKey", encSecKey)
            .build()
        val request = Request.Builder()
            .url(url)
            .post(body)
            .header("Accept", "application/json")
            .header("Referer", "https://music.163.com/")
            .header("User-Agent", NETEASE_UA)
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val text = response.body.string()
            if (text.isBlank()) return null
            return JSONObject(text)
        }
    }

    fun fetchNetease(http: OkHttpClient, metadata: LyricsMetadata): List<LyricLine> {
        val keyword = when {
            metadata.title.isNotBlank() && metadata.artist.isNotBlank() -> "${metadata.title} ${metadata.artist}"
            else -> metadata.title.ifBlank { metadata.artist }
        }
        if (keyword.isBlank()) return emptyList()

        val searchPayload = JSONObject()
            .put("s", keyword)
            .put("type", 1)
            .put("offset", 0)
            .put("total", true)
            .put("limit", 50)
        val search = postWeApi(http, "https://music.163.com/weapi/cloudsearch/pc", searchPayload) ?: return emptyList()
        if (search.optInt("code", 200) != 200) return emptyList()

        val songs = search.optJSONObject("result")?.optJSONArray("songs") ?: return emptyList()
        var bestId = ""
        var bestScore = -1
        for (index in 0 until songs.length()) {
            val song = songs.optJSONObject(index) ?: continue
            val ar = song.optJSONArray("ar")
            val artists = buildList {
                if (ar != null) {
                    for (i in 0 until ar.length()) {
                        ar.optJSONObject(i)?.optString("name")?.takeIf(String::isNotBlank)?.let(::add)
                    }
                }
            }
            val score = LyricsMatching.scoreTrackCandidate(
                metadata = metadata,
                title = song.optString("name"),
                artists = artists,
                album = song.optJSONObject("al")?.optString("name").orEmpty(),
                durationMs = song.optLong("dt", 0L),
            )
            if (score > bestScore) {
                bestScore = score
                bestId = song.optString("id")
            }
        }
        if (bestId.isBlank() || bestScore < MATCH_SCORE_THRESHOLD) return emptyList()

        val lyricPayload = JSONObject()
            .put("id", bestId)
            .put("lv", -1)
            .put("kv", -1)
            .put("tv", -1)
            .put("os", "osx")
        val lyricData = postWeApi(http, "https://music.163.com/weapi/song/lyric", lyricPayload) ?: return emptyList()
        if (lyricData.optInt("code", 200) != 200) return emptyList()

        val lrc = lyricData.optJSONObject("lrc")?.optString("lyric").orEmpty()
        if (lrc.isBlank()) return emptyList()
        return LyricsParser.lrc(lrc)
    }

    fun fetchQQMusic(http: OkHttpClient, metadata: LyricsMetadata): List<LyricLine> {
        val keyword = when {
            metadata.artist.isNotBlank() && metadata.title.isNotBlank() -> "${metadata.artist} ${metadata.title}"
            else -> metadata.title.ifBlank { metadata.artist }
        }
        if (keyword.isBlank()) return emptyList()

        val searchBody = JSONObject()
            .put(
                "comm",
                JSONObject()
                    .put("ct", 19)
                    .put("cv", "1845")
                    .put("v", "1003006")
                    .put("os_ver", "12")
                    .put("phonetype", "0")
                    .put("devicelevel", "31")
                    .put("tmeAppID", "qqmusiclight")
                    .put("nettype", "NETWORK_WIFI"),
            )
            .put(
                "req",
                JSONObject()
                    .put("module", "music.search.SearchCgiService")
                    .put("method", "DoSearchForQQMusicLite")
                    .put(
                        "param",
                        JSONObject()
                            .put("query", keyword)
                            .put("search_type", 0)
                            .put("num_per_page", 50)
                            .put("page_num", 0)
                            .put("nqc_flag", 0)
                            .put("grp", 0),
                    ),
            )
        val searchRequest = Request.Builder()
            .url("https://u.y.qq.com/cgi-bin/musicu.fcg")
            .post(searchBody.toString().toRequestBody(jsonMediaType))
            .header("Accept", "application/json")
            .header("User-Agent", QQ_UA)
            .build()
        val search = http.newCall(searchRequest).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            val text = response.body.string()
            if (text.isBlank()) return emptyList()
            JSONObject(text)
        }
        if (search.optInt("code", 0) != 0 || search.optJSONObject("req")?.optInt("code", 0) != 0) {
            return emptyList()
        }

        val songs = search.optJSONObject("req")
            ?.optJSONObject("data")
            ?.optJSONObject("body")
            ?.optJSONArray("item_song")
            ?: return emptyList()
        var bestMid = ""
        var bestScore = -1
        for (index in 0 until songs.length()) {
            val song = songs.optJSONObject(index) ?: continue
            val singer = song.optJSONArray("singer")
            val artists = buildList {
                if (singer != null) {
                    for (i in 0 until singer.length()) {
                        singer.optJSONObject(i)?.optString("name")?.takeIf(String::isNotBlank)?.let(::add)
                    }
                }
            }
            val title = song.optString("songname")
                .ifBlank { song.optString("name") }
                .ifBlank { song.optString("title") }
            val album = song.optString("albumname")
                .ifBlank { song.optJSONObject("album")?.optString("name").orEmpty() }
                .ifBlank { song.optJSONObject("album")?.optString("title").orEmpty() }
            val score = LyricsMatching.scoreTrackCandidate(
                metadata = metadata,
                title = title,
                artists = artists,
                album = album,
                durationMs = song.optLong("interval", 0L) * 1000L,
            )
            if (score > bestScore) {
                bestScore = score
                bestMid = song.optString("mid")
            }
        }
        if (bestMid.isBlank() || bestScore < MATCH_SCORE_THRESHOLD) return emptyList()

        val lyricUrl = "https://i.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg".toHttpUrl().newBuilder()
            .addQueryParameter("songmid", bestMid)
            .addQueryParameter("g_tk", "5381")
            .addQueryParameter("format", "json")
            .addQueryParameter("inCharset", "utf8")
            .addQueryParameter("outCharset", "utf-8")
            .addQueryParameter("nobase64", "1")
            .build()
        val lyricRequest = Request.Builder()
            .url(lyricUrl)
            .header("Accept", "application/json")
            .header("Referer", "https://y.qq.com")
            .build()
        val lyricData = http.newCall(lyricRequest).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            val text = response.body.string()
            if (text.isBlank()) return emptyList()
            JSONObject(text)
        }
        if (
            lyricData.optInt("code", 0) != 0 ||
            lyricData.optInt("retcode", 0) != 0 ||
            lyricData.optInt("subcode", 0) != 0
        ) {
            return emptyList()
        }

        val lrc = lyricData.optString("lyric")
        if (lrc.isBlank()) return emptyList()
        return LyricsParser.lrc(lrc)
    }
}
