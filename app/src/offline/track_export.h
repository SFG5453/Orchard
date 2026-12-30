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

#pragma once

#include "offline_store.h"

#include <QList>
#include <QPair>
#include <QString>

namespace offline {

using ExportTags = QList<QPair<QString, QString>>;

// ffmpeg tag names and values. `album` is the saved album the song belongs to, or null.
ExportTags exportTags(const TrackRecord &track, const CollectionRecord *album);

// "Artist - Title" without characters or names that file systems reject.
QString exportBaseName(const TrackRecord &track);

// Whether the song still needs a copy in `folder`.
bool needsExport(const TrackRecord &track, const QString &folder);

// Writes a tagged .m4a copy with the cover inside and returns its path, or an empty string.
// Blocks on ffmpeg, so call it off the GUI thread.
QString exportTrack(const TrackRecord &track, const ExportTags &tags, const QString &folder);

} // namespace offline
