/*
 * Copyright (C) 2026 SFG545
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package dev.sfg.orchard.mobile.lyrics

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal data class LyricsMetadata(
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val videoId: String,
)

internal object LyricsMatching {
    private const val NOISE_TAGS = "(?:official|video|visualizer|lyrics?|audio|remaster|hd|4k|mv|live)"
    private val asciiParenNoise = Regex("\\([^\\)]*$NOISE_TAGS[^\\)]*\\)", RegexOption.IGNORE_CASE)
    private val asciiBracketNoise = Regex("\\[[^\\]]*$NOISE_TAGS[^\\]]*\\]", RegexOption.IGNORE_CASE)
    private val featInline = Regex("\\((?:feat|ft|with)\\.?[^\\)]*\\)|\\[(?:feat|ft|with)\\.?[^\\]]*\\]", RegexOption.IGNORE_CASE)
    private val cjkBrackets = Regex("[（【〈《][^）】〉》]*[）】〉》]")
    private val featSuffix = Regex("\\s+(?:feat|ft|with)\\.?\\s+.*$", RegexOption.IGNORE_CASE)
    private val topicSuffix = Regex("\\s+-\\s+Topic$", RegexOption.IGNORE_CASE)
    private val allBrackets = Regex("\\([^\\)]*\\)|\\[[^\\]]*\\]|\\{[^\\}]*\\}|（[^）]*）|【[^】]*】|〈[^〉]*〉|《[^》]*》")
    private val featTokens = Regex("\\b(?:feat|ft|with|vs)\\.?\\b")
    private val nonWord = Regex("[^a-z0-9\\u4e00-\\u9fff\\u3040-\\u30ff\\uac00-\\ud7af]+")
    private val bracketChars = Regex("[\\(\\)\\[\\]\\{\\}（）【】〈〉《》]")
    private val controlWhitespace = Regex("[\\r\\n\\t]+")
    private val whitespace = Regex("\\s+")

    fun cleanLookupText(value: String): String {
        val raw = value.replace(controlWhitespace, " ").replace(whitespace, " ").trim()
        if (raw.isEmpty()) return ""
        val cleaned = raw
            .replace(asciiParenNoise, " ")
            .replace(asciiBracketNoise, " ")
            .replace(featInline, " ")
            .replace(cjkBrackets, " ")
            .replace(featSuffix, " ")
            .replace(topicSuffix, "")
            .replace(whitespace, " ")
            .trim()
        if (cleaned.isNotEmpty()) return cleaned
        return raw.replace(bracketChars, " ").replace(whitespace, " ").trim()
    }

    fun normalizeMatchText(value: String): String = value
        .replace(controlWhitespace, " ")
        .lowercase()
        .replace(allBrackets, " ")
        .replace(featTokens, " ")
        .replace(nonWord, " ")
        .replace(whitespace, " ")
        .trim()

    private fun countTokenOverlap(left: String, right: String): Int {
        if (left.isEmpty() || right.isEmpty()) return 0
        val rightTokens = right.split(' ').filter(String::isNotEmpty).toHashSet()
        return left.split(' ').count { it.isNotEmpty() && it in rightTokens }
    }

    private fun isCjkChar(ch: Char): Boolean =
        ch in '\u4e00'..'\u9fff' || ch in '\u3040'..'\u30ff' || ch in '\uac00'..'\ud7af'

    private fun cjkOverlapScore(left: String, right: String, partialScore: Int): Int {
        val leftChars = left.filter(::isCjkChar).toHashSet()
        val rightChars = right.filter(::isCjkChar).toHashSet()
        if (leftChars.isEmpty() || rightChars.isEmpty()) return 0
        val shared = leftChars.count { it in rightChars }
        val minLen = min(leftChars.size, rightChars.size)
        if (shared == 0 || (minLen >= 2 && shared * 2 < minLen)) return 0
        val maxLen = max(leftChars.size, rightChars.size)
        return ((partialScore.toDouble() * shared) / maxLen).roundToInt()
    }

    private fun scoreTextMatch(target: String, candidate: String, exactScore: Int, partialScore: Int): Int {
        if (target.isEmpty() || candidate.isEmpty()) return 0
        if (target == candidate) return exactScore
        if (target.contains(candidate) || candidate.contains(target)) return partialScore
        val tokenScore = countTokenOverlap(target, candidate) * 5
        if (tokenScore > 0) return tokenScore
        return cjkOverlapScore(target, candidate, partialScore)
    }

    private fun scoreDurationSeconds(targetSeconds: Double, candidateSeconds: Double): Int {
        if (!targetSeconds.isFinite() || !candidateSeconds.isFinite() || targetSeconds <= 0.0 || candidateSeconds <= 0.0) {
            return 0
        }
        val diff = abs(targetSeconds.roundToInt() - candidateSeconds.roundToInt())
        return max(0, 35 - min(35, diff))
    }

    fun scoreTrackCandidate(
        metadata: LyricsMetadata,
        title: String,
        artists: List<String>,
        album: String,
        durationMs: Long,
    ): Int {
        val targetTitle = normalizeMatchText(metadata.title)
        val targetArtist = normalizeMatchText(metadata.artist)
        val targetAlbum = normalizeMatchText(metadata.album)

        val titleScore = scoreTextMatch(targetTitle, normalizeMatchText(title), 100, 55)
        if (targetTitle.isNotEmpty() && titleScore == 0) return 0

        var bestArtistScore = 0
        for (artist in artists) {
            val artistScore = scoreTextMatch(targetArtist, normalizeMatchText(artist), 70, 35)
            if (artistScore > bestArtistScore) bestArtistScore = artistScore
        }
        if (targetArtist.isNotEmpty() && artists.isNotEmpty() && bestArtistScore == 0) return 0

        var score = titleScore + bestArtistScore
        score += scoreTextMatch(targetAlbum, normalizeMatchText(album), 20, 10)
        if (metadata.durationMs > 0L && durationMs > 0L && abs(metadata.durationMs - durationMs) < 5_000L) {
            score += 35
        }
        return score
    }

    fun selectBestLrclibRecord(metadata: LyricsMetadata, records: JSONArray): JSONObject? {
        val targetTitle = normalizeMatchText(metadata.title)
        val targetArtist = normalizeMatchText(metadata.artist)
        val targetAlbum = normalizeMatchText(metadata.album)
        val targetDurationSeconds = if (metadata.durationMs > 0L) metadata.durationMs / 1000.0 else 0.0

        var bestRecord: JSONObject? = null
        var bestScore = Int.MIN_VALUE

        for (index in 0 until records.length()) {
            val record = records.optJSONObject(index) ?: continue
            val hasSynced = record.optString("syncedLyrics").isNotBlank()
            val hasPlain = record.optString("plainLyrics").isNotBlank()
            val isInstrumental = record.optBoolean("instrumental")
            if (!hasSynced && !hasPlain && !isInstrumental) continue

            val candidateTitle = normalizeMatchText(record.optString("trackName").ifBlank { record.optString("name") })
            val candidateArtist = normalizeMatchText(record.optString("artistName").ifBlank { record.optString("artist") })
            val titleScore = scoreTextMatch(targetTitle, candidateTitle, 100, 55)
            val artistScore = scoreTextMatch(targetArtist, candidateArtist, 70, 35)
            if (targetTitle.isNotEmpty() && candidateTitle.isNotEmpty() && titleScore == 0) continue
            if (targetArtist.isNotEmpty() && candidateArtist.isNotEmpty() && artistScore == 0) continue

            var score = when {
                hasSynced -> 120
                hasPlain -> 40
                else -> 10
            }
            val album = record.optString("albumName").ifBlank { record.optString("album") }
            score += titleScore
            score += artistScore
            score += scoreTextMatch(targetAlbum, normalizeMatchText(album), 20, 10)
            score += scoreDurationSeconds(targetDurationSeconds, record.optDouble("duration", 0.0))

            if (score > bestScore) {
                bestScore = score
                bestRecord = record
            }
        }
        return bestRecord
    }
}
