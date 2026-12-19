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

#include "library_actions.h"

#include "auth/auth_manager.h"
#include "playback/playback_controller.h"
#include "providers/youtube/youtube_provider.h"

#include <QDateTime>

namespace {
constexpr qint64 kMembershipOverrideTtlMs = 60'000;

QString normalizePlaylistId(const QString &id) {
  return id.startsWith(QLatin1String("VL")) ? id.mid(2) : id;
}

QString overrideKey(const QString &playlistId, const QString &videoId) {
  return normalizePlaylistId(playlistId) + QLatin1Char('\n') + videoId;
}
} // namespace

void LibraryActions::pruneOverrides() {
  const qint64 cutoff = QDateTime::currentMSecsSinceEpoch() - kMembershipOverrideTtlMs;
  for (auto it = m_membershipOverrides.begin(); it != m_membershipOverrides.end();) {
    if (it.value().updatedAtMs < cutoff)
      it = m_membershipOverrides.erase(it);
    else
      ++it;
  }
}

void LibraryActions::recordOverride(const QString &playlistId, const QStringList &videoIds,
                                    bool containsTrack, PendingWrite *pending) {
  pruneOverrides();
  const QString norm = normalizePlaylistId(playlistId);
  if (norm.isEmpty())
    return;
  const qint64 now = QDateTime::currentMSecsSinceEpoch();
  if (pending) {
    pending->playlistId = norm;
    pending->videoIds.clear();
    pending->previous.clear();
  }
  for (const QString &vid : videoIds) {
    if (vid.isEmpty())
      continue;
    const QString key = overrideKey(norm, vid);
    if (pending) {
      pending->videoIds.append(vid);
      if (const auto it = m_membershipOverrides.constFind(key); it != m_membershipOverrides.cend())
        pending->previous.insert(key, it.value());
    }
    m_membershipOverrides.insert(key, {containsTrack, now});
  }
  applyOverridesToTargets();
}

void LibraryActions::rollbackOverride(PendingWrite &pending) {
  for (const QString &vid : std::as_const(pending.videoIds)) {
    const QString key = overrideKey(pending.playlistId, vid);
    if (const auto it = pending.previous.constFind(key); it != pending.previous.cend())
      m_membershipOverrides.insert(key, it.value());
    else
      m_membershipOverrides.remove(key);
  }
  pending = {};
  applyOverridesToTargets();
}

bool LibraryActions::hasRecentRemoval(const QString &playlistId, const QStringList &videoIds) {
  pruneOverrides();
  const QString norm = normalizePlaylistId(playlistId);
  for (const QString &vid : videoIds) {
    if (vid.isEmpty())
      continue;
    const auto it = m_membershipOverrides.constFind(overrideKey(norm, vid));
    if (it != m_membershipOverrides.cend() && !it.value().containsTrack)
      return true;
  }
  return false;
}

void LibraryActions::applyOverridesToTargets() {
  pruneOverrides();
  if (m_targets.isEmpty() || m_membershipOverrides.isEmpty())
    return;
  for (QVariant &entry : m_targets) {
    QVariantMap target = entry.toMap();
    const QString norm = normalizePlaylistId(target.value(QStringLiteral("id")).toString());
    if (norm.isEmpty())
      continue;
    const MembershipOverride *matched = nullptr;
    for (const QString &vid : {m_targetsVideoId, m_targetsTrackId}) {
      if (vid.isEmpty())
        continue;
      const auto it = m_membershipOverrides.constFind(overrideKey(norm, vid));
      if (it != m_membershipOverrides.cend() && (!matched || it.value().updatedAtMs > matched->updatedAtMs))
        matched = &it.value();
    }
    if (!matched)
      continue;
    target.insert(QStringLiteral("containsTrack"), matched->containsTrack);
    entry = target;
  }
}

void LibraryActions::removeFromPlaylist(const QVariantMap &track, const QString &playlistId,
                                        const QString &title) {
  const QString id = track.value(QStringLiteral("id")).toString();
  if (id.isEmpty() || playlistId.isEmpty() || m_removeRequest || appleMode())
    return;
  m_pendingRemove = {};
  recordOverride(playlistId, {id, m_playback->playbackVideoId(id)}, false, &m_pendingRemove);
  m_removeRequest = m_provider->invoke(
      QStringLiteral("library.playlist.remove"),
      QJsonObject{{QStringLiteral("session"), m_auth->sessionObject()},
                  {QStringLiteral("track"), QJsonObject::fromVariantMap(track)},
                  {QStringLiteral("playlistId"), playlistId},
                  {QStringLiteral("title"), title}});
  emit targetsChanged();
}

void LibraryActions::removeFromPlaylistTarget(const QVariantMap &track, const QString &playlistId,
                                              const QString &title) {
  const QString id = track.value(QStringLiteral("id")).toString();
  if (id.isEmpty() || playlistId.isEmpty() || m_removeRequest || m_saveRequest || appleMode())
    return;
  QVariantMap targetTrack = PlaybackController::sanitizeTrack(track);
  targetTrack.remove(QStringLiteral("setVideoId"));
  QString videoId = (id == m_targetsTrackId) ? m_targetsVideoId : QString();
  if (videoId.isEmpty())
    videoId = m_playback->playbackVideoId(id);
  if (!videoId.isEmpty())
    targetTrack.insert(QStringLiteral("id"), videoId);
  m_pendingRemove = {};
  recordOverride(playlistId, {id, videoId}, false, &m_pendingRemove);
  m_removeRequest = m_provider->invoke(
      QStringLiteral("library.playlist.remove"),
      QJsonObject{{QStringLiteral("session"), m_auth->sessionObject()},
                  {QStringLiteral("track"), QJsonObject::fromVariantMap(targetTrack)},
                  {QStringLiteral("playlistId"), playlistId},
                  {QStringLiteral("title"), title}});
  emit targetsChanged();
}
