/*
 * Copyright (C) 2026 SFG545
 *
 * This file is part of Orchard.
 *
 * Orchard is free software: you can redistribute it and/or modify it under the
 * terms of the GNU Affero General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option) any
 * later version.
 *
 * Orchard is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU Affero General Public License for more
 * details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Orchard. If not, see <https://www.gnu.org/licenses/>.
 */

#include "local/local_metadata.h"
#include "offline/download_manager.h"
#include "offline/offline_store.h"
#include "offline/track_export.h"

#include <QDir>
#include <QFileInfo>
#include <QImage>
#include <QProcess>
#include <QSettings>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtTest>

namespace {

QString writePng(const QString &path) {
  QDir().mkpath(QFileInfo(path).absolutePath());
  QImage image(8, 8, QImage::Format_RGB32);
  image.fill(Qt::red);
  image.save(path, "PNG");
  return path;
}

offline::TrackRecord record(const QString &id, const QString &dir, const QString &title = {}) {
  offline::TrackRecord track;
  track.id = id;
  track.meta = QJsonObject{{"id", id},
                           {"type", "song"},
                           {"title", title.isEmpty() ? id : title},
                           {"artist", "Artist"},
                           {"album", "Album"},
                           {"thumbnail", "https://example.invalid/cover=w226-h226"},
                           {"durationSeconds", 187}};
  QDir().mkpath(dir + "/audio");
  track.path = dir + "/audio/" + id + ".m4a";
  track.mimeType = "audio/mp4";
  track.quality = "high";
  track.bitrate = 128000;
  track.bytes = 2048;
  track.downloadedAt = 1000;
  return track;
}

} // namespace

class TrackExportTest : public QObject {
  Q_OBJECT

private slots:
  void initTestCase() {
    QStandardPaths::setTestModeEnabled(true);
    QCoreApplication::setOrganizationName(QStringLiteral("OrchardTests"));
    QSettings::setDefaultFormat(QSettings::IniFormat);
    QSettings().remove(QStringLiteral("downloads"));
  }

  void exportNamesAreSafeOnEveryFileSystem() {
    offline::TrackRecord track;
    track.id = QStringLiteral("a/b");
    QCOMPARE(offline::exportBaseName(track), QStringLiteral("a_b"));
    const auto named = [&track](const QString &artist, const QString &title) {
      track.meta = QJsonObject{{"artist", artist}, {"title", title}};
      return offline::exportBaseName(track);
    };
    QCOMPARE(named("AC/DC", "Who? \\ \"Me\""), QStringLiteral("AC_DC - Who_ _ _Me_"));
    QCOMPARE(named("", "..Wait..."), QStringLiteral("Wait"));
    QCOMPARE(named("", "Con"), QStringLiteral("_Con"));
    QCOMPARE(named("", "Concrete"), QStringLiteral("Concrete"));
    QVERIFY(named("Artist", QString(400, 'x')).size() <= 120);
  }

  void exportTagsUseTheAlbumOnlyForItsOwnSongs() {
    QTemporaryDir dir;
    offline::TrackRecord track = record(QStringLiteral("s1"), dir.path(), QStringLiteral("Song"));
    track.meta.insert("index", "4");
    const offline::ExportTags loose = offline::exportTags(track, nullptr);
    QCOMPARE(loose, (offline::ExportTags{{"title", "Song"}, {"artist", "Artist"}, {"album", "Album"}}));
    track.meta.remove("album");
    offline::CollectionRecord album;
    album.title = QStringLiteral("Saved album");
    album.author = QStringLiteral("Band");
    QCOMPARE(offline::exportTags(track, &album),
             (offline::ExportTags{{"title", "Song"}, {"artist", "Artist"}, {"album", "Saved album"},
                                  {"album_artist", "Band"}, {"track", "4"}}));
  }

  void choosingAMusicFolderCopiesSongsWithTagsAndCover() {
    QTemporaryDir dir;
    QTemporaryDir music;
    offline::OfflineStore store(dir.path());
    for (const QString &id : {QStringLiteral("s1"), QStringLiteral("s2")}) {
      offline::TrackRecord track = record(id, dir.path(), QStringLiteral("Caf\u00e9: \u6771\u4eac"));
      if (QProcess::execute(local::ffmpegProgram(), {"-v", "error", "-y", "-f", "lavfi", "-i", "sine=duration=1",
                                                     "-c:a", "aac", "-f", "mp4", track.path}) != 0)
        QSKIP("ffmpeg with an AAC encoder is not installed");
      track.thumbnailPath = writePng(dir.path() + "/art/" + id + ".jpg");
      store.put(track);
    }
    QVERIFY(store.save());
    const QString first = music.filePath(QStringLiteral("Artist - Caf\u00e9_ \u6771\u4eac.m4a"));
    const QString second = music.filePath(QStringLiteral("Artist - Caf\u00e9_ \u6771\u4eac (2).m4a"));
    {
      DownloadManager manager(nullptr, nullptr, dir.path());
      manager.setExportFolder(QUrl::fromLocalFile(music.path()));
      QTRY_COMPARE_WITH_TIMEOUT(manager.store().tracks.value("s2").exportPath.isEmpty(), false, 30000);
      QCOMPARE(manager.store().tracks.value("s1").exportPath, first);
      QCOMPARE(manager.store().tracks.value("s2").exportPath, second);
      manager.remove(QStringLiteral("s1"));
      QVERIFY(QFileInfo::exists(first));
    }
    QCOMPARE(QDir(music.path()).entryList(QDir::Files).size(), 2);
    const local::Metadata tags = local::probe(first);
    QCOMPARE(tags.title, QStringLiteral("Caf\u00e9: \u6771\u4eac"));
    QCOMPARE(tags.artist, QStringLiteral("Artist"));
    QCOMPARE(tags.album, QStringLiteral("Album"));
    QVERIFY(local::extractCover(first, dir.path() + "/cover.png"));

    DownloadManager reopened(nullptr, nullptr, dir.path());
    QCOMPARE(reopened.exportFolder(), QUrl::fromLocalFile(music.path()));
    QVERIFY(!offline::needsExport(reopened.store().tracks.value("s2"), music.path()));
    QVERIFY(offline::needsExport(reopened.store().tracks.value("s2"), dir.path()));
    reopened.setExportFolder(QUrl());
    QVERIFY(reopened.exportFolderName().isEmpty());
  }

  void startingUpCopiesWhatTheLastSessionLeftOut() {
    QTemporaryDir dir;
    QTemporaryDir music;
    offline::OfflineStore store(dir.path());
    offline::TrackRecord deleted = record(QStringLiteral("deleted"), dir.path());
    if (QProcess::execute(local::ffmpegProgram(), {"-v", "error", "-y", "-f", "lavfi", "-i", "sine=duration=1",
                                                   "-c:a", "aac", "-f", "mp4", deleted.path}) != 0)
      QSKIP("ffmpeg with an AAC encoder is not installed");
    deleted.exportPath = music.filePath(QStringLiteral("Artist - deleted.m4a"));
    offline::TrackRecord missed = record(QStringLiteral("missed"), dir.path());
    QVERIFY(QFile::copy(deleted.path, missed.path));
    store.put(deleted);
    store.put(missed);
    QVERIFY(store.save());
    QSettings().setValue(QStringLiteral("downloads/exportFolder"), music.path());
    DownloadManager manager(nullptr, nullptr, dir.path());
    QTRY_VERIFY_WITH_TIMEOUT(!manager.store().tracks.value("missed").exportPath.isEmpty(), 30000);
    QCOMPARE(QDir(music.path()).entryList(QDir::Files), QStringList{QStringLiteral("Artist - missed.m4a")});
  }
};

QTEST_GUILESS_MAIN(TrackExportTest)
#include "track_export_test.moc"
