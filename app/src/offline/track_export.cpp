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

#include "track_export.h"

#include "local/local_metadata.h"

#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QRegularExpression>

namespace offline {
namespace {

constexpr int kMaxNameLength = 120;

QString metaText(const TrackRecord &track, const QString &key) { return track.meta.value(key).toString().trimmed(); }

} // namespace

ExportTags exportTags(const TrackRecord &track, const CollectionRecord *album) {
  ExportTags tags;
  const auto add = [&tags](const QString &name, const QString &value) {
    if (!value.isEmpty())
      tags.append({name, value});
  };
  add(QStringLiteral("title"), metaText(track, QStringLiteral("title")));
  add(QStringLiteral("artist"), metaText(track, QStringLiteral("artist")));
  const QString albumTitle = metaText(track, QStringLiteral("album"));
  add(QStringLiteral("album"), albumTitle.isEmpty() && album ? album->title : albumTitle);
  if (!album)
    return tags;
  add(QStringLiteral("album_artist"), album->author);
  // Outside an album the index is only the row's place in a list.
  const int number = track.meta.value(QStringLiteral("index")).toVariant().toInt();
  if (number > 0)
    add(QStringLiteral("track"), QString::number(number));
  return tags;
}

QString exportBaseName(const TrackRecord &track) {
  const QString artist = metaText(track, QStringLiteral("artist"));
  const QString title = metaText(track, QStringLiteral("title"));
  QString name = artist.isEmpty() || title.isEmpty() ? artist + title : artist + QStringLiteral(" - ") + title;
  static const QRegularExpression unsafe(QStringLiteral("[<>:\"/\\\\|?*\\x00-\\x1f\\x7f]"));
  name.replace(unsafe, QStringLiteral("_"));
  name.truncate(kMaxNameLength);
  if (!name.isEmpty() && name.back().isHighSurrogate())
    name.chop(1);
  // Windows drops trailing dots and spaces, and a leading dot hides the file elsewhere.
  static const QRegularExpression edges(QStringLiteral("^[. ]+|[. ]+$"));
  name.remove(edges);
  static const QRegularExpression reserved(QStringLiteral("^(con|prn|aux|nul|com\\d|lpt\\d)(\\.|$)"),
                                           QRegularExpression::CaseInsensitiveOption);
  if (reserved.match(name).hasMatch())
    name.prepend(QLatin1Char('_'));
  return name.isEmpty() ? OfflineStore::stem(track.id) : name;
}

bool needsExport(const TrackRecord &track, const QString &folder) {
  if (folder.isEmpty())
    return false;
  const QFileInfo copy(track.exportPath);
  return track.exportPath.isEmpty() || !copy.exists() || copy.absoluteDir() != QDir(folder);
}

QString exportTrack(const TrackRecord &track, const ExportTags &tags, const QString &folder) {
  if (!QDir().mkpath(folder))
    return {};
  const QDir dir(folder);
  const QString base = exportBaseName(track);
  const QString partial = dir.filePath(OfflineStore::stem(track.id) + QStringLiteral(".part"));
  if (!local::writeTaggedCopy(track.path, track.thumbnailPath, tags, partial))
    return {};
  // rename() never replaces a file, so songs that share a name each keep their copy.
  for (int copy = 1; copy < 100; ++copy) {
    const QString suffix = copy == 1 ? QString() : QStringLiteral(" (%1)").arg(copy);
    const QString path = dir.filePath(base + suffix + QStringLiteral(".m4a"));
    if (!QFileInfo::exists(path) && QFile::rename(partial, path))
      return path;
  }
  QFile::remove(partial);
  return {};
}

} // namespace offline
