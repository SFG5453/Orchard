package dev.sfg.orchard.mobile.listening

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import dev.sfg.orchard.mobile.model.CatalogJson
import dev.sfg.orchard.mobile.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** A single writer checkpoints sessions; history stays on disk and is read in pages. */
class ListeningRepository(context: Context, scope: CoroutineScope) {
    private val helper = Database(context.applicationContext)
    private val updates = Channel<ListeningSession>(Channel.UNLIMITED)
    private val mutableRevision = MutableStateFlow(0L)
    val revision = mutableRevision.asStateFlow()
    private val mutableChanges = MutableStateFlow<ListeningChange?>(null)
    val changes = mutableChanges.asStateFlow()
    private val statistics = ListeningStatsQueries { helper.readableDatabase }

    init {
        scope.launch(Dispatchers.IO) {
            for (session in updates) {
                try {
                    val values = sessionValues(session)
                    val db = helper.writableDatabase
                    db.beginTransaction()
                    try {
                        if (db.update("sessions", values, "id = ?", arrayOf(session.id)) == 0) {
                            db.insertOrThrow("sessions", null, values)
                        }
                        db.setTransactionSuccessful()
                    } finally { db.endTransaction() }
                    mutableRevision.value += 1
                    mutableChanges.value = ListeningChange(mutableRevision.value, session.startedAt)
                } catch (error: Exception) { Log.e("ListeningHistory", "Could not save listening session", error) }
            }
        }
    }

    internal suspend fun importHistory(sessions: List<ListeningSession>) = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            sessions.forEach { db.insertWithOnConflict("sessions", null, sessionValues(it), SQLiteDatabase.CONFLICT_IGNORE) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        mutableRevision.value += 1
    }

    private fun sessionValues(session: ListeningSession) = ContentValues().apply {
        put("id", session.id)
        put("track_id", session.track.id)
        put("artist", session.track.artist.trim().lowercase(java.util.Locale.ROOT))
        put("track", CatalogJson.track(session.track).toString())
        put("started_at", session.startedAt)
        put("listened_ms", session.listenedMs)
        put("duration_ms", session.durationMs)
        put("finished", if (session.finished) 1 else 0)
        put("completed", if (session.completed) 1 else 0)
        put("skipped", if (session.skipped) 1 else 0)
    }

    fun checkpoint(session: ListeningSession) { updates.trySend(session) }

    suspend fun history(beforeRowId: Long = Long.MAX_VALUE, limit: Int = 100, range: ListeningRange = ListeningRange(0, Long.MAX_VALUE)): List<ListeningHistoryRow> =
        withContext(Dispatchers.IO) {
            helper.readableDatabase.rawQuery(
                "SELECT rowid, id, track, started_at, listened_ms, duration_ms, finished FROM sessions WHERE rowid < ? AND started_at >= ? AND started_at < ? AND listened_ms > 0 ORDER BY rowid DESC LIMIT ?",
                arrayOf(beforeRowId.toString(), range.from.toString(), range.until.toString(), limit.coerceIn(1, 200).toString()),
            ).use { cursor -> buildList {
                while (cursor.moveToNext()) add(ListeningHistoryRow(cursor.getLong(0), ListeningSession(
                    cursor.getString(1), CatalogJson.track(JSONObject(cursor.getString(2))), cursor.getLong(3),
                    cursor.getLong(4), cursor.getLong(5), cursor.getInt(6) != 0,
                )))
            } }
        }

    suspend fun stats(range: ListeningRange, buckets: List<ListeningBucket>): ListeningStats = withContext(Dispatchers.IO) {
        statistics.read(range, buckets)
    }

    suspend fun earliestListen(): Long? = withContext(Dispatchers.IO) {
        helper.readableDatabase.rawQuery("SELECT MIN(started_at) FROM sessions WHERE listened_ms > 0", null).use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null
        }
    }

    suspend fun summary(): ListeningSummary = withContext(Dispatchers.IO) {
        helper.readableDatabase.rawQuery(
            "SELECT COALESCE(SUM(listened_ms),0), COUNT(*), COALESCE(SUM(completed),0) FROM sessions WHERE listened_ms > 0", null,
        ).use { it.moveToFirst(); ListeningSummary(it.getLong(0), it.getInt(1), it.getInt(2)) }
    }

    suspend fun topSongs(): List<ListeningTopSong> = withContext(Dispatchers.IO) {
        helper.readableDatabase.rawQuery(
            "SELECT track, SUM(listened_ms) AS total, COUNT(*) FROM sessions WHERE listened_ms > 0 GROUP BY track_id ORDER BY total DESC LIMIT 30", null,
        ).use { cursor -> buildList {
            while (cursor.moveToNext()) add(ListeningTopSong(CatalogJson.track(JSONObject(cursor.getString(0))), cursor.getLong(1), cursor.getInt(2)))
        } }
    }

    suspend fun rank(candidates: List<Track>): List<Track> = withContext(Dispatchers.IO) {
        if (candidates.isEmpty()) return@withContext candidates
        val stats = mutableMapOf<String, SongListeningStats>()
        val artistStats = mutableMapOf<String, SongListeningStats>()
        candidates.map { it.id }.distinct().chunked(500).forEach { ids ->
            val placeholders = ids.joinToString(",") { "?" }
            helper.readableDatabase.rawQuery(
                "SELECT track_id, SUM(listened_ms), COUNT(*), SUM(completed), SUM(skipped), MAX(started_at) FROM sessions WHERE track_id IN ($placeholders) AND listened_ms > 0 GROUP BY track_id",
                ids.toTypedArray(),
            ).use { cursor -> while (cursor.moveToNext()) {
                val value = SongListeningStats(cursor.getString(0), cursor.getLong(1), cursor.getInt(2), cursor.getInt(3), cursor.getInt(4), cursor.getLong(5))
                stats[value.trackId] = value
            } }
        }
        candidates.map { it.artist.trim().lowercase(java.util.Locale.ROOT) }.filter { it.isNotBlank() }.distinct().chunked(500).forEach { artists ->
            val placeholders = artists.joinToString(",") { "?" }
            helper.readableDatabase.rawQuery(
                "SELECT artist, SUM(listened_ms), COUNT(*), SUM(completed), SUM(skipped), MAX(started_at) FROM sessions WHERE artist IN ($placeholders) AND listened_ms > 0 GROUP BY artist",
                artists.toTypedArray(),
            ).use { cursor -> while (cursor.moveToNext()) {
                val value = SongListeningStats(cursor.getString(0), cursor.getLong(1), cursor.getInt(2), cursor.getInt(3), cursor.getInt(4), 0)
                artistStats[value.trackId] = value
            } }
        }
        val now = System.currentTimeMillis()
        val sorted = candidates.distinctBy { it.id }.sortedByDescending {
            ListeningPreference.score(stats[it.id], now) + 0.35 * ListeningPreference.score(artistStats[it.artist.trim().lowercase(java.util.Locale.ROOT)], now)
        }
        // Spread artists without discarding candidates or overriding explicit queue choices.
        val pending = sorted.toMutableList()
        buildList<Track> {
            while (pending.isNotEmpty()) {
                val recentArtists = takeLast(2).map { it.artist }.filter { it.isNotBlank() }.toSet()
                val index = pending.indexOfFirst { it.artist !in recentArtists }.coerceAtLeast(0)
                add(pending.removeAt(index))
            }
        }
    }

    private class Database(context: Context) : SQLiteOpenHelper(context, "listening.db", null, 2) {
        init { setWriteAheadLoggingEnabled(true) }
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE sessions (id TEXT NOT NULL UNIQUE, track_id TEXT NOT NULL, artist TEXT NOT NULL, track TEXT NOT NULL, started_at INTEGER NOT NULL, listened_ms INTEGER NOT NULL, duration_ms INTEGER NOT NULL, finished INTEGER NOT NULL, completed INTEGER NOT NULL, skipped INTEGER NOT NULL)")
            db.execSQL("CREATE INDEX sessions_track ON sessions(track_id, started_at)")
            db.execSQL("CREATE INDEX sessions_artist ON sessions(artist)")
            db.execSQL("CREATE INDEX sessions_time ON sessions(started_at, track_id)")
        }
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) db.execSQL("CREATE INDEX IF NOT EXISTS sessions_time ON sessions(started_at, track_id)")
        }
    }
}
