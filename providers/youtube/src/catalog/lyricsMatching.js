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

const noiseTagPattern = '(?:official|video|visualizer|lyrics?|audio|remaster|hd|4k|mv|live)';
const asciiParenNoise = new RegExp(`\\([^)]*${noiseTagPattern}[^)]*\\)`, 'gi');
const asciiBracketNoise = new RegExp(`\\[[^\\]]*${noiseTagPattern}[^\\]]*\\]`, 'gi');
const cjkBrackets = /[（【〈《][^）】〉》]*[）】〉》]/g;
const featSuffix = /\s+(?:feat|ft|with)\.?\s+.*$/i;
const featInline = /\((?:feat|ft|with)\.?[^)]*\)|\[(?:feat|ft|with)\.?[^\]]*\]/gi;

export function cleanLookupText(value = '') {
  const raw = String(value || '').replace(/[\r\n\t]+/g, ' ').replace(/\s+/g, ' ').trim();
  if (!raw) return '';
  const cleaned = raw
    .replace(asciiParenNoise, ' ')
    .replace(asciiBracketNoise, ' ')
    .replace(featInline, ' ')
    .replace(cjkBrackets, ' ')
    .replace(featSuffix, ' ')
    .replace(/\s+-\s+Topic$/i, '')
    .replace(/\s+/g, ' ')
    .trim();
  if (cleaned) return cleaned;
  return raw.replace(/[()[\]{}（）【】〈〉《》]/g, ' ').replace(/\s+/g, ' ').trim();
}

export function normalizeMatchText(value = '') {
  return String(value || '')
    .replace(/[\r\n\t]+/g, ' ')
    .toLowerCase()
    .replace(/\([^)]*\)|\[[^\]]*\]|\{[^}]*\}|（[^）]*）|【[^】]*】|〈[^〉]*〉|《[^》]*》/g, ' ')
    .replace(/\b(?:feat|ft|with|vs)\.?\b/g, ' ')
    .replace(/[^a-z0-9\u4e00-\u9fff\u3040-\u30ff\uac00-\ud7af]+/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

const cjkCharPattern = /[\u4e00-\u9fff\u3040-\u30ff\uac00-\ud7af]/g;

function countTokenOverlap(left, right) {
  if (!left || !right) return 0;
  const rightSet = new Set(right.split(' ').filter(Boolean));
  let overlap = 0;
  for (const token of left.split(' ')) {
    if (token && rightSet.has(token)) overlap++;
  }
  return overlap;
}

function cjkOverlapScore(left, right, partialScore) {
  const leftChars = left.match(cjkCharPattern);
  const rightChars = right.match(cjkCharPattern);
  if (!leftChars || !rightChars) return 0;
  const rightSet = new Set(rightChars);
  let shared = 0;
  for (const ch of new Set(leftChars)) {
    if (rightSet.has(ch)) shared++;
  }
  const minLen = Math.min(new Set(leftChars).size, rightSet.size);
  if (shared === 0 || (minLen >= 2 && shared * 2 < minLen)) return 0;
  const maxLen = Math.max(new Set(leftChars).size, rightSet.size);
  return Math.round((partialScore * shared) / maxLen);
}

function scoreTextMatch(target, candidate, exactScore, partialScore) {
  if (!target || !candidate) return 0;
  if (target === candidate) return exactScore;
  if (target.includes(candidate) || candidate.includes(target)) return partialScore;
  const tokenScore = countTokenOverlap(target, candidate) * 5;
  if (tokenScore > 0) return tokenScore;
  return cjkOverlapScore(target, candidate, partialScore);
}

function scoreDurationSeconds(targetSeconds, candidateSeconds) {
  if (!(targetSeconds > 0) || !(candidateSeconds > 0)) return 0;
  const diff = Math.abs(Math.round(targetSeconds) - Math.round(candidateSeconds));
  return Math.max(0, 35 - Math.min(35, diff));
}

export function scoreTrackCandidate(metadata, candidate) {
  const targetTitle = normalizeMatchText(metadata?.title);
  const targetArtist = normalizeMatchText(metadata?.artist);
  const targetAlbum = normalizeMatchText(metadata?.album);
  const targetDurationMs = Number(metadata?.durationMs || 0);

  const titleScore = scoreTextMatch(targetTitle, normalizeMatchText(candidate?.title), 100, 55);
  if (targetTitle && titleScore === 0) return 0;

  let bestArtistScore = 0;
  const artists = Array.isArray(candidate?.artists) ? candidate.artists : [];
  for (const artist of artists) {
    const artistScore = scoreTextMatch(targetArtist, normalizeMatchText(artist), 70, 35);
    if (artistScore > bestArtistScore) bestArtistScore = artistScore;
  }
  if (targetArtist && artists.length > 0 && bestArtistScore === 0) return 0;

  let score = titleScore + bestArtistScore;

  score += scoreTextMatch(targetAlbum, normalizeMatchText(candidate?.album), 20, 10);

  const durationMs = Number(candidate?.durationMs || 0);
  if (targetDurationMs > 0 && durationMs > 0 && Math.abs(targetDurationMs - durationMs) < 5000) {
    score += 35;
  }

  return score;
}

export function selectBestLrclibRecord(metadata, records) {
  if (!Array.isArray(records) || records.length === 0) return null;

  const targetTitle = normalizeMatchText(metadata?.title);
  const targetArtist = normalizeMatchText(metadata?.artist);
  const targetAlbum = normalizeMatchText(metadata?.album);
  const targetDurationSeconds = metadata?.durationMs ? metadata.durationMs / 1000 : 0;

  let bestRecord = null;
  let bestScore = -1e9;

  for (const record of records) {
    if (!record) continue;
    const hasSynced = Boolean(String(record.syncedLyrics || '').trim());
    const hasPlain = Boolean(String(record.plainLyrics || '').trim());
    const isInstrumental = Boolean(record.instrumental);
    if (!hasSynced && !hasPlain && !isInstrumental) continue;

    const candidateTitle = normalizeMatchText(record.trackName || record.name);
    const candidateArtist = normalizeMatchText(record.artistName || record.artist);
    const titleScore = scoreTextMatch(targetTitle, candidateTitle, 100, 55);
    const artistScore = scoreTextMatch(targetArtist, candidateArtist, 70, 35);
    if (targetTitle && candidateTitle && titleScore === 0) continue;
    if (targetArtist && candidateArtist && artistScore === 0) continue;

    let score = hasSynced ? 120 : hasPlain ? 40 : 10;
    score += titleScore;
    score += artistScore;
    score += scoreTextMatch(targetAlbum, normalizeMatchText(record.albumName || record.album), 20, 10);
    score += scoreDurationSeconds(targetDurationSeconds, Number(record.duration || 0));

    if (score > bestScore) {
      bestScore = score;
      bestRecord = record;
    }
  }

  return bestRecord;
}
