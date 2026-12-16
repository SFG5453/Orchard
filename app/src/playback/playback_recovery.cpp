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

#include "auth/auth_manager.h"
#include "output_health.h"
#include "playback_controller.h"
#include "providers/youtube/youtube_provider.h"
#include <QDebug>
#include <QSignalBlocker>

namespace {
// Holds most songs whole. The CDN resets a response read at playback rate after about 30 s.
constexpr qint64 kSongReadAheadBytes = 8 * 1024 * 1024;
}

void PlaybackController::wireStreamProxy(AudioStreamProxy *proxy) {
  proxy->setReadAhead(kSongReadAheadBytes);
  // GVS checks tokens past the first chunk, so a song can be rejected mid-playback.
  // Replacing the URL inside the proxy keeps the decoder and its buffer alive.
  proxy->setStreamRefresher([this, proxy](int status, std::function<void(const QJsonObject &)> done) {
    const QVariantMap track = proxy == m_proxy ? m_track : m_preparedTrack;
    if (track.isEmpty()) {
      done({});
      return;
    }
    ++OutputHealth::streamRefreshes;
    OutputHealth::lastStreamStatus = status;
    if (status)
      qInfo() << "Playback: refreshing stream after HTTP" << status;
    else
      qInfo() << "Playback: refreshing interrupted stream";
    const quint64 request = m_provider->invoke(
        "playback.resolve",
        QJsonObject{{"track", QJsonObject::fromVariantMap(track)},
                    {"session", m_auth->sessionObject()},
                    {"streamQuality", youtubeQuality()},
                    {"refreshStream", true}});
    auto *waiter = new QObject(this);
    connect(m_provider, &YouTubeProvider::resultReady, waiter,
            [request, waiter, done](quint64 id, const QJsonValue &result) {
              if (id != request)
                return;
              waiter->deleteLater();
              const auto fresh = result.toObject();
              const QUrl url(fresh.value("url").toString());
              const bool valid = url.scheme() == "https" && (url.host().endsWith(".googlevideo.com") ||
                                                              url.host().endsWith(".c.youtube.com"));
              done(valid ? fresh : QJsonObject{});
            });
    connect(m_provider, &YouTubeProvider::requestFailed, waiter,
            [request, waiter, done](quint64 id, const QString &) {
              if (id != request)
                return;
              waiter->deleteLater();
              done({});
            });
  });
  connect(proxy, &AudioStreamProxy::streamFailed, this,
          [this, proxy](int status, const QString &message) {
            ++OutputHealth::streamFailures;
            OutputHealth::lastStreamStatus = status;
            qInfo() << "Playback:" << (proxy == m_proxy ? "current" : "preload")
                    << "stream failed with HTTP" << status << message;
            if (qEnvironmentVariableIsSet("ORCHARD_PLAYBACK_TIMING"))
              qInfo() << "Playback:" << (proxy == m_proxy ? "current" : "preload")
                      << "stream failed with HTTP" << status << message;
            if (proxy != m_proxy) {
              const auto generation = m_generation;
              const auto source = m_nextPlayer ? m_nextPlayer->source() : QUrl();
              QMetaObject::invokeMethod(this, [this, proxy, status, generation, source] {
                if (generation == m_generation && proxy == m_nextProxy &&
                    m_nextPlayer && source == m_nextPlayer->source() && !m_nextRequest)
                  failPreparedTrack(status);
              }, Qt::QueuedConnection);
              return;
            }
            const bool retryable = status == 0 || status == 403 || status == 410 ||
                                   status == 429 || status >= 500;
            scheduleStreamRecovery(retryable,
                message.isEmpty() ? tr("YouTube audio request failed (HTTP %1).").arg(status)
                                  : message);
          });
}

void PlaybackController::scheduleStreamRecovery(bool retryable, const QString &message) {
  if (!m_player || m_player->source().isEmpty() || m_track.isEmpty() || m_switchingTrack)
    return;
  const auto generation = m_generation;
  const auto source = m_player->source();
  auto *player = m_player;
  const auto timeline = m_playerTimelines.value(player);
  const double resumeAt = m_resumePosition > 0.0 ? m_resumePosition :
                         qMax(position(), timeline.position);
  const double streamDuration = duration();
  const bool paused = m_resumePaused || timeline.paused;
  // Both the proxy and decoder can report the same interruption. Defer teardown
  // until their handlers return, and invalidate sibling failures on recovery.
  QMetaObject::invokeMethod(this, [this, generation, source, player, retryable,
                                  message, resumeAt, streamDuration, paused] {
    if (generation != m_generation || player != m_player || source != player->source() ||
        m_track.isEmpty())
      return;
    if (!retryable || m_retried || m_proxy->stream().isEmpty()) {
      fail(message);
      return;
    }

    const bool buffered = !m_crossfadeActive && m_proxy->fullyBuffered();
    if (!buffered) {
      m_loading = true;
      clearPreparedTrack();
      // A completed mix may have promoted its incoming player during cancellation.
      if (player != m_player)
        return;
    }
    m_retried = true;
    ++m_generation;
    m_request = 0;
    m_restoredDuration = streamDuration;
    m_error.clear();
    if (buffered) {
      // Keep queued audio playing while the decoder reopens the local copy.
      {
        const QSignalBlocker blocker(player);
        player->setSource(QUrl());
      }
      m_resumePosition = paused ? resumeAt : qMax(resumeAt, m_audioEngineOutput.prepareDecoderResume());
      m_resumePaused = false;
      m_loading = false;
      player->setSource(source);
      if (paused)
        player->pause();
      else
        player->play();
      applyPendingResume();
    } else {
      reportQobuzEnded(m_proxy, m_player);
      m_player->stop();
      m_player->setSource(QUrl());
      m_proxy->clear();
      m_audioEngineOutput.flush();
      // stop() can emit LoadedMedia; the resume seek belongs to the fresh source.
      m_resumePosition = resumeAt;
      m_resumePaused = paused;
      if (!m_videoSourceTrackId.isEmpty()) {
        m_videoSourceTrackId.clear();
        emit videoSourceLost();
      }
      requestStream(true);
    }
    emit stateChanged();
    updateSystemMedia();
  }, Qt::QueuedConnection);
}
