"""Exercise the repository's actual SQL with SQLite, without an Android device."""
from pathlib import Path
import re
import sqlite3
import unittest

SOURCE = Path(__file__).resolve().parents[1] / 'mobile/android/app/src/main/java/dev/sfg/orchard/mobile/listening/ListeningRepository.kt'
STATEMENTS = re.findall(r'"((?:CREATE |SELECT )[^"\n]+)"', SOURCE.read_text(encoding='utf-8'))


def query(prefix):
    return next(sql for sql in STATEMENTS if sql.startswith(prefix)).replace('$placeholders', '?')


class ListeningSqlTest(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(':memory:')
        for sql in STATEMENTS:
            if sql.startswith('CREATE '):
                self.db.execute(sql)
        for index in range(250):
            self.db.execute('INSERT INTO sessions VALUES (?,?,?,?,?,?,?,?,?,?)',
                            (str(index), 'song-' + str(index % 2), 'artist', '{}', index * 1000,
                             1000, 180000, 1, 0, 1))

    def tearDown(self):
        self.db.close()

    def test_history_reaches_all_sessions_without_duplicates(self):
        sql = query('SELECT rowid, id, track,')
        first = self.db.execute(sql, (2**63 - 1, 0, 2**63 - 1, 100)).fetchall()
        second = self.db.execute(sql, (first[-1][0], 0, 2**63 - 1, 100)).fetchall()
        third = self.db.execute(sql, (second[-1][0], 0, 2**63 - 1, 100)).fetchall()
        self.assertEqual([100, 100, 50], [len(first), len(second), len(third)])
        self.assertEqual(250, len({row[0] for row in first + second + third}))
        self.assertEqual('249', first[0][1])

    def test_checkpoint_updates_do_not_change_pagination_identity(self):
        row_id = self.db.execute("SELECT rowid FROM sessions WHERE id = '123'").fetchone()[0]
        self.db.execute("UPDATE sessions SET listened_ms = 200000, completed = 1, skipped = 0 WHERE id = '123'")
        self.assertEqual(row_id, self.db.execute("SELECT rowid FROM sessions WHERE id = '123'").fetchone()[0])
        self.assertEqual((449000, 250, 1), self.db.execute(query('SELECT COALESCE(SUM(listened_ms),0),')).fetchone())

    def test_song_and_artist_preferences_aggregate_repeated_sessions(self):
        song = self.db.execute(query('SELECT track_id, SUM(listened_ms),'), ('song-0',)).fetchone()
        self.assertEqual(('song-0', 125000, 125, 0, 125, 248000), song)
        artist = self.db.execute(query('SELECT artist, SUM(listened_ms),'), ('artist',)).fetchone()
        self.assertEqual(('artist', 250000, 250, 0, 250, 249000), artist)

    def test_zero_time_sessions_do_not_count_as_plays(self):
        self.db.execute('INSERT INTO sessions VALUES (?,?,?,?,?,?,?,?,?,?)',
                        ('empty', 'song-0', 'artist', '{}', 0, 0, 0, 0, 0, 0))
        self.assertEqual((250000, 250, 0), self.db.execute(query('SELECT COALESCE(SUM(listened_ms),0),')).fetchone())
        self.assertEqual(2, len(self.db.execute(query('SELECT track, SUM(listened_ms)')).fetchall()))

    def test_date_filter_only_returns_the_selected_period(self):
        rows = self.db.execute(query('SELECT rowid, id, track,'), (2**63 - 1, 100000, 150000, 100)).fetchall()
        self.assertEqual(50, len(rows))
        self.assertEqual('149', rows[0][1])
        self.assertEqual('100', rows[-1][1])

    def test_range_statistics_and_chart_use_the_same_boundaries(self):
        text = (SOURCE.parent / 'ListeningStatsQueries.kt').read_text(encoding='utf-8')
        statements = re.findall(r'"((?:SELECT )[^"\n]+)"', text)
        condition = re.search(r'val filter = "([^"]+)"', text).group(1)
        def stat(prefix):
            return next(s for s in statements if s.startswith(prefix)).replace('$filter', condition)
        total = self.db.execute(stat('SELECT COALESCE(SUM(listened_ms),0),'), (100000, 150000)).fetchone()
        self.assertEqual((50000, 50, 0, 2), total)
        cases = 'WHEN started_at >= ? AND started_at < ? THEN 0 WHEN started_at >= ? AND started_at < ? THEN 1'
        chart = stat('SELECT CASE').replace('$cases', cases)
        rows = self.db.execute(chart, (100000, 125000, 125000, 150000, 100000, 150000)).fetchall()
        self.assertEqual([(0, 25000), (1, 25000)], rows)

    def test_time_index_upgrade_preserves_recorded_sessions(self):
        self.db.execute('DROP INDEX sessions_time')
        migration = next(s for s in STATEMENTS if s.startswith('CREATE INDEX IF NOT EXISTS sessions_time'))
        self.db.execute(migration)
        self.assertEqual(250, self.db.execute('SELECT COUNT(*) FROM sessions').fetchone()[0])
        self.assertIn('sessions_time', [r[1] for r in self.db.execute('PRAGMA index_list(sessions)')])


if __name__ == '__main__':
    unittest.main()
