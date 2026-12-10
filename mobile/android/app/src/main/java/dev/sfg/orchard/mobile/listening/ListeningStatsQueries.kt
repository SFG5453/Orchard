package dev.sfg.orchard.mobile.listening

import android.database.sqlite.SQLiteDatabase
import dev.sfg.orchard.mobile.model.CatalogJson
import org.json.JSONObject

internal class ListeningStatsQueries(private val database: () -> SQLiteDatabase) {
    fun read(range: ListeningRange, buckets: List<ListeningBucket>): ListeningStats {
        val db = database()
        val args = arrayOf(range.from.toString(), range.until.toString())
        val filter = "started_at >= ? AND started_at < ? AND listened_ms > 0"
        val totals = db.rawQuery("SELECT COALESCE(SUM(listened_ms),0), COUNT(*), COALESCE(SUM(completed),0), COUNT(DISTINCT track_id) FROM sessions WHERE $filter", args).use {
            it.moveToFirst()
            ListeningStats(ListeningSummary(it.getLong(0), it.getInt(1), it.getInt(2)), it.getInt(3))
        }
        val songs = db.rawQuery("SELECT track, SUM(listened_ms) AS total, COUNT(*) FROM sessions WHERE $filter GROUP BY track_id ORDER BY total DESC, track_id LIMIT 10", args).use { cursor ->
            buildList { while (cursor.moveToNext()) add(ListeningTopSong(CatalogJson.track(JSONObject(cursor.getString(0))), cursor.getLong(1), cursor.getInt(2))) }
        }
        val artists = db.rawQuery("SELECT track, SUM(listened_ms) AS total, COUNT(*) FROM sessions WHERE $filter AND artist != '' GROUP BY artist ORDER BY total DESC, artist LIMIT 5", args).use { cursor ->
            buildList { while (cursor.moveToNext()) add(ListeningArtist(CatalogJson.track(JSONObject(cursor.getString(0))).artist, cursor.getLong(1), cursor.getInt(2))) }
        }
        val chart = LongArray(buckets.size)
        if (buckets.isNotEmpty()) {
            val cases = buckets.indices.joinToString(" ") { "WHEN started_at >= ? AND started_at < ? THEN $it" }
            val parameters = buckets.flatMap { listOf(it.range.from.toString(), it.range.until.toString()) } + args
            db.rawQuery("SELECT CASE $cases ELSE -1 END AS bucket, SUM(listened_ms) FROM sessions WHERE $filter GROUP BY bucket", parameters.toTypedArray()).use { cursor ->
                while (cursor.moveToNext()) if (cursor.getInt(0) in chart.indices) chart[cursor.getInt(0)] = cursor.getLong(1)
            }
        }
        return totals.copy(topSongs = songs, artists = artists, chart = buckets.mapIndexed { i, bucket -> ListeningChartPoint(bucket.label, chart[i]) })
    }
}
