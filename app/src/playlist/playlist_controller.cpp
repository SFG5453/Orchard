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

#include "playlist_controller.h"
#include "integrations/apple_music.h"
#include "integrations/catalog_source.h"

#include "auth/auth_manager.h"
#include "local/local_albums.h"
#include "local/local_library.h"
#include "local/local_track.h"
#include "offline/offline_library.h"
#include "offline/offline_store.h"
#include "orchard_core.h"
#include "providers/youtube/catalog/youtube_catalog.h"

#include <QByteArray>
#include <QFutureWatcher>
#include <QImage>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QNetworkReply>
#include <QNetworkRequest>
#include <QPointer>
#include <QRegularExpression>
#include <QSharedPointer>
#include <QUrl>
#include <QtConcurrent/QtConcurrentRun>
#include <algorithm>
#include <cstdlib>
#include <utility>

namespace {
QVariantList rgb(int red, int green, int blue) { return {red, green, blue}; }

QString browseIdFromItem(const QVariantMap &item) {
  const QVariantMap payload =
      item.value(QStringLiteral("browsePayload")).toMap();
  return payload.value(QStringLiteral("browseId"))
                 .toString()
                 .trimmed()
                 .isEmpty()
             ? item.value(QStringLiteral("browseId")).toString().trimmed()
             : payload.value(QStringLiteral("browseId")).toString().trimmed();
}

int trackCount(const QVariantMap &item) {
  static const QRegularExpression countPattern(
      QStringLiteral("([\\d,]+)\\s+(?:songs?|tracks?|videos?)\\b"),
      QRegularExpression::CaseInsensitiveOption);
  int count = item.value(QStringLiteral("totalTrackCount")).toInt();
  for (const auto &key :
       {QStringLiteral("itemCount"), QStringLiteral("subtitle")}) {
    const auto match = countPattern.match(item.value(key).toString());
    if (match.hasMatch())
      count = qMax(count, match.captured(1).remove(',').toInt());
  }
  return count;
}

void copyIfMissing(QVariantMap &target, const QVariantMap &source,
                   const QString &key) {
  if (!target.value(key).isValid() ||
      target.value(key).toString().trimmed().isEmpty())
    target.insert(key, source.value(key));
}

} // namespace

PlaylistController::PlaylistController(YouTubeCatalog *catalog,
                                       AuthManager *auth, LocalLibrary *local,
                                       QObject *parent)
    : QObject(parent), m_catalog(catalog), m_auth(auth), m_local(local), m_network(this),
      m_palette(defaultPalette()) {
  Q_ASSERT(m_catalog);
  Q_ASSERT(m_auth);

  connect(m_catalog, &YouTubeCatalog::playlistReady, this,
          &PlaylistController::receivePlaylist);
  connect(m_catalog, &YouTubeCatalog::playlistPageReady, this,
          &PlaylistController::receivePlaylistPage);
  connect(m_catalog, &YouTubeCatalog::requestFailed, this,
          &PlaylistController::receiveFailure);
  connect(m_auth, &AuthManager::sessionChanged, this,
          &PlaylistController::clear);
  if (m_local)
    connect(m_local, &LocalLibrary::detailChanged, this,
            &PlaylistController::syncLocal);
}

QVariantMap PlaylistController::defaultPalette() {
  return {
      {QStringLiteral("seam"), rgb(38, 48, 43)},
      {QStringLiteral("accent"), rgb(127, 190, 144)},
      {QStringLiteral("accentSoft"), rgb(150, 202, 164)},
      {QStringLiteral("deep"), rgb(15, 21, 18)},
      {QStringLiteral("ink"), rgb(8, 12, 10)},
      {QStringLiteral("surface"), rgb(24, 31, 27)},
      {QStringLiteral("surfaceRaised"), rgb(50, 62, 53)},
      {QStringLiteral("onAccent"), rgb(9, 16, 11)},
  };
}

void PlaylistController::openPlaylist(const QVariantMap &item) {
  const QString itemId = item.value(QStringLiteral("id")).toString();
  if (m_local && (local::isLocalPlaylistId(itemId) || local::isLocalAlbumId(itemId))) {
    openLocal(item);
    return;
  }
  if (m_offline && (m_offline->offline() ||
                    offline::isCollectionId(item.value(QStringLiteral("id")).toString()))) {
    openOffline(item);
    return;
  }
  m_localOpen = false;
  m_offlineId.clear();
  m_requestId = 0;
  cancelArtwork();
  resetSort();
  m_detail.clear();
  m_sourceTracks.clear();
  m_heldDetail.clear();
  m_heldTracks.clear();
  m_cacheKey.clear();
  m_continuation.clear();
  m_loadedContinuations.clear();
  m_pagesUnpublished = false;
  m_publishTimer.invalidate();
  const QString browseId = browseIdFromItem(item);
  if (browseId.isEmpty()) {
    m_pendingItem = item;
    m_loading = false;
    m_loadingPage = false;
    m_errorMessage = tr("This page is missing its YouTube browse ID.");
    emit stateChanged();
    emit detailChanged();
    return;
  }
  const bool appleId = AppleMusic::isAppleMusicId(browseId);
  const bool appleSource = m_source && m_source->apple();
  QString blocked;
  if (appleSource && !appleId)
    blocked = tr("This is a YouTube Music playlist. Switch to YouTube Music in Settings to open it.");
  else if (!appleSource && appleId)
    blocked = tr("This is an Apple Music playlist. Switch to Apple Music in Settings to open it.");
  else if (appleSource && !m_appleMusic->connected())
    blocked = tr("Connect Apple Music in Settings to open this.");
  if (!blocked.isEmpty()) {
    m_pendingItem = item;
    m_loading = false;
    m_loadingPage = false;
    m_errorMessage = blocked;
    emit stateChanged();
    emit detailChanged();
    return;
  }
  if (!appleId && !m_auth->isSignedIn()) {
    m_pendingItem = item;
    m_loading = false;
    m_loadingPage = false;
    m_errorMessage = tr("Sign in to open playlists.");
    emit stateChanged();
    emit detailChanged();
    return;
  }

  m_pendingItem = item;
  m_detail = item;
  m_palette = defaultPalette();
  m_errorMessage.clear();
  m_loading = true;
  m_loadingPage = false;
  showCached(browseId);
  if (appleId) {
    // The high bit keeps these ids apart from YouTubeCatalog's request counter.
    const quint64 requestId = (quint64{1} << 63) | ++m_appleRequests;
    m_requestId = requestId;
    m_appleMusic->playlistStart(browseId, [this, requestId](const QJsonObject &page, const QString &error) {
      if (page.isEmpty())
        receiveFailure(requestId, error.isEmpty() ? tr("Apple Music could not load this playlist.") : error);
      else
        receivePlaylist(requestId, page);
    });
  } else {
    m_auth->refreshSession();
    m_requestId = m_catalog->fetchPlaylist(browseId, m_auth->sessionObject());
  }
  emit stateChanged();
  emit detailChanged();
  emit paletteChanged();
}

void PlaylistController::fetchNextPage() {
  if (m_continuation.isEmpty() || m_loadingPage || m_loading)
    return;

  m_errorMessage.clear();
  m_loadingPage = true;
  const auto startIndex = static_cast<int>(m_sourceTracks.size());
  if (m_appleMusic && AppleMusic::isAppleMusicId(m_detail.value(QStringLiteral("browseId")).toString())) {
    const quint64 requestId = (quint64{1} << 63) | ++m_appleRequests;
    m_requestId = requestId;
    m_appleMusic->playlistMore(m_continuation, startIndex,
                               [this, requestId](const QJsonObject &page, const QString &error) {
      if (page.isEmpty())
        receiveFailure(requestId, error.isEmpty() ? tr("Apple Music could not load the rest of this playlist.") : error);
      else
        receivePlaylistPage(requestId, page);
    });
  } else {
    m_requestId = m_catalog->fetchPlaylistPage(m_continuation, startIndex,
                                               m_auth->sessionObject());
  }
  emit stateChanged();
}

void PlaylistController::retry() {
  if (!m_continuation.isEmpty() && !m_detail.isEmpty())
    fetchNextPage();
  else if (!m_pendingItem.isEmpty())
    openPlaylist(m_pendingItem);
}

void PlaylistController::clear() {
  m_localOpen = false;
  m_offlineId.clear();
  m_requestId = 0;
  cancelArtwork();
  resetSort();
  m_pendingItem.clear();
  m_detail.clear();
  m_sourceTracks.clear();
  m_heldDetail.clear();
  m_heldTracks.clear();
  m_cacheKey.clear();
  m_continuation.clear();
  m_loadedContinuations.clear();
  m_pagesUnpublished = false;
  m_publishTimer.invalidate();
  m_palette = defaultPalette();
  m_errorMessage.clear();
  m_loading = false;
  m_loadingPage = false;
  emit stateChanged();
  emit detailChanged();
  emit paletteChanged();
}

void PlaylistController::receivePlaylist(quint64 requestId,
                                         const QJsonObject &playlist) {
  if (requestId != m_requestId)
    return;

  m_requestId = 0;
  m_loading = false;
  m_errorMessage.clear();
  m_detail = playlist.toVariantMap();
  const int knownTotal = trackCount(m_pendingItem) > 0
                             ? trackCount(m_pendingItem)
                             : trackCount(m_detail);
  m_detail.insert(QStringLiteral("totalTrackCount"), knownTotal);
  copyIfMissing(m_detail, m_pendingItem, QStringLiteral("title"));
  copyIfMissing(m_detail, m_pendingItem, QStringLiteral("author"));
  copyIfMissing(m_detail, m_pendingItem, QStringLiteral("thumbnail"));
  copyIfMissing(m_detail, m_pendingItem, QStringLiteral("audioPlaylistId"));
  copyIfMissing(m_detail, m_pendingItem, QStringLiteral("playlistId"));
  if (m_detail.value(QStringLiteral("browseId")).toString().isEmpty())
    m_detail.insert(QStringLiteral("browseId"),
                    browseIdFromItem(m_pendingItem));

  m_continuation = m_detail.value(QStringLiteral("continuation")).toString();

  QVariantList tracks = m_detail.value(QStringLiteral("tracks")).toList();
  for (QVariant &value : tracks) {
    QVariantMap track = value.toMap();
    copyIfMissing(track, m_detail, QStringLiteral("thumbnail"));
    // A playlist track can have its own album, so we don't override
    // album/albumId like album_controller does.
    value = track;
  }
  m_sourceTracks = tracks;
  applySort();
  m_detail.insert(QStringLiteral("kind"), QStringLiteral("playlist"));
  m_detail.insert(QStringLiteral("totalTrackCount"),
                  qMax(knownTotal, static_cast<int>(tracks.size())));
  // Queue the next page before QML rebuilds the list.
  fetchNextPage();
  if (m_continuation.isEmpty())
    cacheComplete();
  const bool held = !m_heldDetail.isEmpty();
  const QString heldArtwork = m_heldDetail.value(QStringLiteral("thumbnail")).toString();
  const Settled settled = settleCached(m_continuation.isEmpty());
  if (!held || m_detail.value(QStringLiteral("thumbnail")).toString() != heldArtwork)
    requestArtwork(m_detail.value(QStringLiteral("thumbnail")).toString());
  emit stateChanged();
  if (settled == Settled::NotHeld || settled == Settled::Replaced)
    emit detailChanged();
}

void PlaylistController::receivePlaylistPage(quint64 requestId,
                                             const QJsonObject &page) {
  if (requestId != m_requestId)
    return;

  m_requestId = 0;
  m_loadingPage = false;
  m_loadedContinuations.insert(m_continuation);
  m_continuation = page.value(QStringLiteral("continuation")).toString();
  m_errorMessage.clear();
  if (m_loadedContinuations.contains(m_continuation)) {
    m_continuation.clear();
    m_errorMessage = tr(
        "YouTube repeated a playlist page. Reopen the playlist to try again.");
  }

  QVariantList newTracks =
      page.value(QStringLiteral("tracks")).toArray().toVariantList();

  for (QVariant &value : newTracks) {
    QVariantMap track = value.toMap();
    copyIfMissing(track, m_detail, QStringLiteral("thumbnail"));
    value = track;
  }

  m_sourceTracks.append(newTracks);
  m_detail.insert(QStringLiteral("continuation"), m_continuation);
  m_detail.insert(QStringLiteral("hasMoreTracks"), !m_continuation.isEmpty());
  m_pagesUnpublished = true;
  // Request the next page before the UI work.
  fetchNextPage();
  const bool complete = m_continuation.isEmpty() && m_errorMessage.isEmpty();
  if (complete)
    cacheComplete();
  switch (settleCached(complete)) {
  case Settled::NotHeld:
    publishPages(m_continuation.isEmpty());
    break;
  case Settled::Replaced:
    publishPages(true);
    break;
  case Settled::Unchanged:
    // QML already shows these rows; a publish would only reset the scroll.
    // detail() still feeds Play, so it needs every page.
    m_pagesUnpublished = false;
    applySort();
    emit stateChanged();
    break;
  case Settled::Holding:
    emit stateChanged();
    break;
  }
}

// Every publish makes QML re-read the whole track list, so streaming pages
// are published at most once a second.
void PlaylistController::publishPages(bool force) {
  if (!m_pagesUnpublished)
    return;
  if (!force && m_publishTimer.isValid() && m_publishTimer.elapsed() < 1000)
    return;
  m_pagesUnpublished = false;
  m_publishTimer.restart();
  applySort();
  m_detail.insert(
      QStringLiteral("totalTrackCount"),
      qMax(m_detail.value(QStringLiteral("totalTrackCount")).toInt(),
           static_cast<int>(m_sourceTracks.size())));
  emit stateChanged();
  emit detailChanged();
}

void PlaylistController::receiveFailure(quint64 requestId,
                                        const QString &message) {
  if (requestId != m_requestId)
    return;

  m_requestId = 0;
  if (m_loadingPage) {
    m_loadingPage = false;
    m_errorMessage = message;
    // A failed refresh leaves the complete cached copy on screen.
    if (m_heldDetail.isEmpty())
      publishPages(true);
  } else {
    m_loading = false;
    m_errorMessage = message;
  }
  emit stateChanged();
}

namespace {
QString normalizedPlaylistId(const QString &id) {
  return id.startsWith(QLatin1String("VL")) ? id.mid(2) : id;
}

QString detailPlaylistId(const QVariantMap &primary, const QVariantMap &held) {
  for (const QVariantMap *map : {&primary, &held})
    for (const QString &key : {QStringLiteral("playlistId"), QStringLiteral("browseId")})
      if (const QString id = normalizedPlaylistId(map->value(key).toString().trimmed()); !id.isEmpty())
        return id;
  return {};
}

bool removeMatchingRow(QVariantList &rows, const QString &setVideoId, const QString &videoId) {
  auto dropBy = [&rows](const QString &key, const QString &value) {
    if (value.isEmpty()) return false;
    for (qsizetype i = 0; i < rows.size(); ++i) {
      if (rows.at(i).toMap().value(key).toString() == value) { rows.removeAt(i); return true; }
    }
    return false;
  };
  return dropBy(QStringLiteral("setVideoId"), setVideoId) || dropBy(QStringLiteral("id"), videoId);
}
} // namespace

void PlaylistController::addTrack(const QString &playlistId, const QVariantMap &track) {
  const QString shownId = detailPlaylistId(m_detail, m_heldDetail);
  const QString targetId = normalizedPlaylistId(playlistId.trimmed());
  const QString trackId = track.value(QStringLiteral("id")).toString();
  if (targetId.isEmpty() || shownId != targetId || trackId.isEmpty())
    return;
  const auto hasTrack = [&trackId](const QVariantList &rows) {
    return std::any_of(rows.cbegin(), rows.cend(), [&](const QVariant &v) {
      return v.toMap().value(QStringLiteral("id")).toString() == trackId;
    });
  };
  QVariantMap row = track;
  copyIfMissing(row, m_heldDetail.isEmpty() ? m_detail : m_heldDetail, QStringLiteral("thumbnail"));
  bool changed = false;
  if (!hasTrack(m_sourceTracks)) {
    m_sourceTracks.append(row);
    m_detail.insert(QStringLiteral("totalTrackCount"),
                    qMax(m_detail.value(QStringLiteral("totalTrackCount")).toInt() + 1, static_cast<int>(m_sourceTracks.size())));
    changed = true;
  }
  if (!m_heldDetail.isEmpty() && !hasTrack(m_heldTracks)) {
    m_heldTracks.append(row);
    m_heldDetail.insert(QStringLiteral("totalTrackCount"),
                        qMax(m_heldDetail.value(QStringLiteral("totalTrackCount")).toInt() + 1, static_cast<int>(m_heldTracks.size())));
    changed = true;
  }
  if (!changed)
    return;
  applySort();
  if (m_continuation.isEmpty() && m_heldDetail.isEmpty())
    cacheComplete();
  emit detailChanged();
}

void PlaylistController::removeTrack(const QString &playlistId, const QString &setVideoId,
                                     const QString &videoId) {
  const QString shownId = detailPlaylistId(m_detail, m_heldDetail);
  const QString targetId = normalizedPlaylistId(playlistId.trimmed());
  if (targetId.isEmpty() || shownId != targetId)
    return;
  const bool removedSource = removeMatchingRow(m_sourceTracks, setVideoId, videoId);
  const bool removedHeld = !m_heldDetail.isEmpty() && removeMatchingRow(m_heldTracks, setVideoId, videoId);
  if (!removedSource && !removedHeld)
    return;
  const auto decTotal = [](QVariantMap &detail) {
    if (const int total = detail.value(QStringLiteral("totalTrackCount")).toInt(); total > 0)
      detail.insert(QStringLiteral("totalTrackCount"), total - 1);
  };
  if (removedSource) decTotal(m_detail);
  if (removedHeld) decTotal(m_heldDetail);
  applySort();
  if (m_continuation.isEmpty() && m_heldDetail.isEmpty())
    cacheComplete();
  emit detailChanged();
}
