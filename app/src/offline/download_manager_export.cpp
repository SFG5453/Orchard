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

// Tagged copies in the user's music folder for DownloadManager.

#include "download_manager.h"

#include "track_export.h"

#include <QDir>
#include <QFutureWatcher>
#include <QSettings>
#include <QtConcurrent/QtConcurrentRun>

void DownloadManager::setExportFolder(const QUrl &folder) {
  const QString path = folder.isLocalFile() ? QDir::cleanPath(folder.toLocalFile()) : QString();
  if (path == m_exportFolder)
    return;
  m_exportFolder = path;
  m_exportQueue.clear();
  QSettings().setValue(QStringLiteral("downloads/exportFolder"), path);
  emit settingsChanged();
  for (auto id = m_store.order.crbegin(); id != m_store.order.crend(); ++id)
    queueExport(*id);
}

QString DownloadManager::exportFolderName() const { return QDir::toNativeSeparators(m_exportFolder); }

void DownloadManager::queueExport(const QString &id) {
  const auto record = m_store.tracks.constFind(id);
  if (record == m_store.tracks.cend() || m_exportQueue.contains(id) || !offline::needsExport(*record, m_exportFolder))
    return;
  m_exportQueue.append(id);
  exportNext();
}

// One song at a time: two copies must not pick the same free file name.
void DownloadManager::exportNext() {
  if (m_exporting)
    return;
  while (!m_exportQueue.isEmpty()) {
    const QString id = m_exportQueue.takeFirst();
    const auto record = m_store.tracks.constFind(id);
    if (record == m_store.tracks.cend())
      continue;
    const offline::CollectionRecord *album = nullptr;
    for (const offline::CollectionRecord &collection : std::as_const(m_store.collections)) {
      if (collection.kind == QLatin1String("album") && collection.trackIds.contains(id))
        album = &collection;
    }
    m_exporting = true;
    auto *watcher = new QFutureWatcher<QString>(this);
    connect(watcher, &QFutureWatcher<QString>::finished, this, [this, id, folder = m_exportFolder, watcher] {
      watcher->deleteLater();
      m_exporting = false;
      finishExport(id, folder, watcher->result());
      exportNext();
    });
    watcher->setFuture(QtConcurrent::run([track = *record, tags = offline::exportTags(*record, album),
                                          folder = m_exportFolder] {
      return offline::exportTrack(track, tags, folder);
    }));
    return;
  }
}

void DownloadManager::finishExport(const QString &id, const QString &folder, const QString &path) {
  if (path.isEmpty()) {
    // One notice per folder: a missing drive would otherwise complain about every song.
    if (m_exportFailedFolder != folder)
      emit noticeRequested(tr("Could not copy songs to %1.").arg(QDir::toNativeSeparators(folder)));
    m_exportFailedFolder = folder;
    return;
  }
  m_exportFailedFolder.clear();
  const auto record = m_store.tracks.find(id);
  if (record == m_store.tracks.end())
    return;
  record->exportPath = path;
  // The folder may have been switched while this copy was being written.
  if (folder != m_exportFolder)
    queueExport(id);
  touch();
}
