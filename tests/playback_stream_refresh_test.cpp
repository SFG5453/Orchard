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
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU Affero General Public License for more
 * details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Orchard. If not, see <https://www.gnu.org/licenses/>.
 */

#include "auth/auth_manager.h"
#include "playback/playback_controller.h"
#include "providers/youtube/youtube_provider.h"

#include <QAudioBuffer>
#include <QDataStream>
#include <QFile>
#include <QJsonArray>
#include <QProcess>
#include <QRegularExpression>
#include <QSettings>
#include <QStandardPaths>
#include <QTcpServer>
#include <QTcpSocket>
#include <QTemporaryDir>
#include <QtTest>

namespace {
QList<QJsonObject> invocations;

QByteArray silentWave(int seconds = 60) {
  const QByteArray samples(seconds * 8000 * 2, '\0');
  QByteArray wave;
  QDataStream out(&wave, QIODevice::WriteOnly);
  out.setByteOrder(QDataStream::LittleEndian);
  out.writeRawData("RIFF", 4);
  out << quint32(36 + samples.size());
  out.writeRawData("WAVEfmt ", 8);
  out << quint32(16) << quint16(1) << quint16(1) << quint32(8000)
      << quint32(16000) << quint16(2) << quint16(16);
  out.writeRawData("data", 4);
  out << quint32(samples.size());
  out.writeRawData(samples.constData(), samples.size());
  return wave;
}
}

YouTubeProvider::YouTubeProvider(QObject *parent) : QObject(parent), m_runtime(nullptr) {}
quint64 YouTubeProvider::invoke(const QString &, const QJsonValue &payload) {
  invocations.append(payload.toObject());
  return invocations.size();
}
quint64 YouTubeProvider::loadAccountProfile(const QJsonObject &) { return 0; }
quint64 YouTubeProvider::enrichAccountProfile(const QJsonObject &) { return 0; }
void YouTubeProvider::cancelAll() {}

class PlaybackRecoveryTest final : public QObject {
  Q_OBJECT
private:
  QTemporaryDir m_settings;
  struct Session {
    YouTubeProvider provider;
    AuthManager auth{&provider, true};
    PlaybackController playback{&provider, &auth, nullptr};
  };

  QJsonObject stream() {
    return {{"url", "https://fixture.googlevideo.com/audio"},
            {"provider", "fixture"}, {"mimeType", "audio/wav"},
            {"contentLength", silentWave().size()}, {"durationSeconds", 60}};
  }

  void load(Session &session) {
    auto &playback = session.playback;
    playback.ensurePlaybackBackend();
    playback.m_track = {{"id", "abcdefghijk"}, {"type", "song"}, {"durationSeconds", 60}};
    playback.m_resumePaused = true;
    playback.m_proxy->setRangeReader([wave = silentWave()](const QJsonObject &, qint64 start,
                                                         qint64 end, auto done) {
      QTimer::singleShot(0, [wave, start, end, done] { done(wave.mid(start, end - start + 1), 0); });
    });
    playback.startResolvedStream(stream());
    QTRY_VERIFY(playback.m_player->isSeekable());
    QTRY_VERIFY(playback.m_player->mediaStatus() == QMediaPlayer::LoadedMedia ||
                playback.m_player->mediaStatus() == QMediaPlayer::BufferedMedia);
    invocations.clear();
  }

  QJsonObject serveAudio(QTcpServer &upstream, const QByteArray &audio, const QString &mimeType) {
    connect(&upstream, &QTcpServer::newConnection, &upstream, [&upstream, audio] {
      auto *socket = upstream.nextPendingConnection();
      connect(socket, &QTcpSocket::readyRead, socket, [audio, socket, request = QByteArray()]() mutable {
        request += socket->readAll();
        if (!request.endsWith("\r\n\r\n")) return;
        const auto range = QRegularExpression("Range: bytes=(\\d+)-(\\d+)").match(QString::fromLatin1(request));
        const auto start = range.captured(1).toLongLong(), end = range.captured(2).toLongLong();
        socket->write("HTTP/1.1 206 Partial Content\r\nContent-Length: " + QByteArray::number(end - start + 1) +
                      "\r\nContent-Range: bytes " + QByteArray::number(start) + "-" + QByteArray::number(end) +
                      "/" + QByteArray::number(audio.size()) + "\r\nConnection: close\r\n\r\n" +
                      audio.mid(start, end - start + 1));
        socket->disconnectFromHost();
      });
    });
    return {{"url", QString("http://127.0.0.1:%1/audio").arg(upstream.serverPort())},
            {"contentLength", audio.size()}, {"mimeType", mimeType}};
  }

private slots:
  void initTestCase() {
    QVERIFY(m_settings.isValid());
    QStandardPaths::setTestModeEnabled(true);
    QCoreApplication::setOrganizationName("OrchardTest");
    QCoreApplication::setApplicationName("PlaybackStreamRefresh");
    QSettings::setDefaultFormat(QSettings::IniFormat);
    QSettings::setPath(QSettings::IniFormat, QSettings::UserScope, m_settings.path());
  }

  void init() {
    QSettings settings;
    settings.clear();
    settings.setValue("playback/persistenceEnabled", false);
    settings.setValue("playback/autoplayEnabled", false);
    settings.setValue("playback/crossfadeEnabled", false);
    settings.setValue("playback/youtubeHistoryEnabled", false);
    invocations.clear();
  }

  void rejectedChunkRefreshesWithoutRestartingThePlayer() {
    QTcpServer upstream;
    QVERIFY(upstream.listen(QHostAddress::LocalHost));
    connect(&upstream, &QTcpServer::newConnection, this, [&] {
      auto *socket = upstream.nextPendingConnection();
      connect(socket, &QTcpSocket::readyRead, socket, [socket] {
        socket->readAll();
        socket->write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
        socket->disconnectFromHost();
      });
    });
    Session session;
    load(session);
    auto &playback = session.playback;
    auto source = stream();
    source.remove("provider");
    source.insert("url", QString("http://127.0.0.1:%1/audio").arg(upstream.serverPort()));
    // The spare proxy serves the rejected stream; the decoder's own URL stays valid.
    std::swap(playback.m_proxy, playback.m_nextProxy);
    const QUrl local = playback.m_proxy->open(source);
    QTcpSocket client;
    client.connectToHost(local.host(), local.port());
    QVERIFY(client.waitForConnected());
    client.write("GET " + local.path().toLatin1() + " HTTP/1.1\r\n\r\n");
    QTRY_COMPARE(invocations.size(), 1);
    QVERIFY(invocations.first().value("refreshStream").toBool());
    QCOMPARE(invocations.first().value("track").toObject().value("id").toString(), QString("abcdefghijk"));
    QVERIFY(!playback.loading());
    // A failed refresh falls back to the restart path.
    session.provider.requestFailed(1, "Unable to refresh stream");
    QTRY_COMPARE(invocations.size(), 2);
    QVERIFY(playback.loading());
  }

  void bufferedSongRecoversLocallyAfterDemuxError_data() {
    QTest::addColumn<bool>("paused");
    QTest::newRow("playing") << false;
    QTest::newRow("paused") << true;
  }

  void bufferedSongRecoversLocallyAfterDemuxError() {
    QFETCH(bool, paused);
    bool loading = false;
    QTcpServer upstream;
    QVERIFY(upstream.listen(QHostAddress::LocalHost));
    Session session;
    auto &playback = session.playback;
    playback.ensurePlaybackBackend();
    playback.setGaplessEnabled(true);
    playback.m_track = {{"id", "abcdefghijk"}, {"type", "song"}, {"durationSeconds", 60}};
    const auto source = serveAudio(upstream, silentWave(), "audio/wav");
    playback.startResolvedStream(source);
    QTRY_VERIFY(playback.m_player->isSeekable());
    const QUrl local = playback.m_player->source();
    QTRY_VERIFY(playback.m_proxy->fullyBuffered());
    QTRY_VERIFY(playback.playing());
    playback.pause();
    QTRY_VERIFY(!playback.playing());
    playback.seek(42.0);
    QTRY_COMPARE(playback.position(), 42.0);
    playback.m_preparedTrack = {{"id", "lmnopqrstuv"}, {"type", "song"}};
    playback.m_queue = {playback.m_preparedTrack};
    playback.openPreparedStream(source);
    QTRY_VERIFY(playback.m_nextProxy->fullyBuffered());
    const QUrl prepared = playback.m_nextPlayer->source();
    if (!paused) {
      playback.play();
      QTRY_VERIFY(playback.playing());
      QTRY_VERIFY(playback.position() > 42.0);
    }
    upstream.close();
    invocations.clear();

    const double resumeAt = playback.position();
    connect(&playback, &PlaybackController::stateChanged, this, [&] { loading |= playback.loading(); });
    playback.m_player->errorOccurred(QMediaPlayer::ResourceError, "Demuxing failed");
    QTRY_VERIFY(playback.m_retried);
    QTRY_VERIFY(playback.m_player->isSeekable());
    if (paused)
      QTRY_COMPARE(playback.m_player->position(), 42000);
    else
      QTRY_VERIFY(playback.m_player->position() > resumeAt * 1000);
    QVERIFY(playback.position() < resumeAt + 2.0);
    QCOMPARE(playback.m_player->source(), local);
    QCOMPARE(playback.m_nextPlayer->source(), prepared);
    QCOMPARE(playback.playing(), !paused);
    QVERIFY(invocations.isEmpty());
    QVERIFY(!loading);
    QVERIFY(playback.errorMessage().isEmpty());
  }

  void bufferedRecoveryPreservesDecodedFrames_data() {
    QTest::addColumn<QString>("encoder");
    QTest::addColumn<QString>("filename");
    QTest::addColumn<QString>("mimeType");
    QTest::newRow("Opus") << "libopus" << "audio.webm" << "audio/webm";
    QTest::newRow("AAC") << "aac" << "audio.m4a" << "audio/mp4";
  }

  void bufferedRecoveryPreservesDecodedFrames() {
    QFETCH(QString, encoder);
    QFETCH(QString, filename);
    QFETCH(QString, mimeType);
    QFile file(m_settings.filePath(filename));
    QProcess ffmpeg;
    // 3.2 seconds at 48 kHz is a whole number of packets for both codecs.
    ffmpeg.start("ffmpeg", {"-v", "error", "-y", "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo",
                            "-t", "3.2", "-c:a", encoder, file.fileName()});
    if (!ffmpeg.waitForFinished(10000) || ffmpeg.exitCode() != 0)
      QSKIP("Needs FFmpeg with the test audio encoder");
    QVERIFY(file.open(QIODevice::ReadOnly));
    QTcpServer upstream;
    QVERIFY(upstream.listen(QHostAddress::LocalHost));
    int frames = 0;
    Session session;
    auto &playback = session.playback;
    playback.ensurePlaybackBackend();
    playback.m_track = {{"id", "abcdefghijk"}, {"type", "song"}};
    connect(&playback.m_audioEngineOutput, &AudioEngineOutput::decodedAudio, &playback,
            [&](const QString &, const QAudioBuffer &buffer) { frames += buffer.frameCount(); });
    playback.startResolvedStream(serveAudio(upstream, file.readAll(), mimeType));
    QTRY_VERIFY(playback.m_proxy->fullyBuffered());
    QTRY_VERIFY(playback.position() > 1.0);
    upstream.close();
    invocations.clear();
    playback.m_player->errorOccurred(QMediaPlayer::ResourceError, "Demuxing failed");
    QTRY_VERIFY(playback.m_retried);
    QTRY_COMPARE(playback.m_player->mediaStatus(), QMediaPlayer::EndOfMedia);
    QTRY_COMPARE(frames, 153600);
    QVERIFY(invocations.isEmpty());
  }
};

QTEST_MAIN(PlaybackRecoveryTest)
#include "playback_stream_refresh_test.moc"
