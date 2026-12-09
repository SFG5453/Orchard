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

import { queryString } from '../shared/queryString.js';
import { scoreTrackCandidate } from './lyricsMatching.js';

const BASE62 = 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789';
const BASE64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
const WEAPI_PRESET_KEY = asciiBytes('0CoJUm6Qyw8W8jud');
const WEAPI_IV = asciiBytes('0102030405060708');
const WEAPI_MODULUS = BigInt(
  '0xe0b509f6259df8642dbc35662901477df22677ec152b5ff68ace615bb7b72515' +
  '2b3ab17a876aea8a5aa76d2e417629ec4ee341f56135fccf695280104e0312ec' +
  'bda92557c93870114af6c9d05c4f7f0c3685b7a46bee255932575cce10b424d8' +
  '13cfe4875d3e82047b97ddef52741d546b8e289dc6935b3ece0462db0a22b8e7'
);
const WEAPI_EXPONENT = 0x10001n;
const MATCH_SCORE_THRESHOLD = 100;

const SBOX = new Uint8Array([
  0x63, 0x7c, 0x77, 0x7b, 0xf2, 0x6b, 0x6f, 0xc5, 0x30, 0x01, 0x67, 0x2b, 0xfe, 0xd7, 0xab, 0x76,
  0xca, 0x82, 0xc9, 0x7d, 0xfa, 0x59, 0x47, 0xf0, 0xad, 0xd4, 0xa2, 0xaf, 0x9c, 0xa4, 0x72, 0xc0,
  0xb7, 0xfd, 0x93, 0x26, 0x36, 0x3f, 0xf7, 0xcc, 0x34, 0xa5, 0xe5, 0xf1, 0x71, 0xd8, 0x31, 0x15,
  0x04, 0xc7, 0x23, 0xc3, 0x18, 0x96, 0x05, 0x9a, 0x07, 0x12, 0x80, 0xe2, 0xeb, 0x27, 0xb2, 0x75,
  0x09, 0x83, 0x2c, 0x1a, 0x1b, 0x6e, 0x5a, 0xa0, 0x52, 0x3b, 0xd6, 0xb3, 0x29, 0xe3, 0x2f, 0x84,
  0x53, 0xd1, 0x00, 0xed, 0x20, 0xfc, 0xb1, 0x5b, 0x6a, 0xcb, 0xbe, 0x39, 0x4a, 0x4c, 0x58, 0xcf,
  0xd0, 0xef, 0xaa, 0xfb, 0x43, 0x4d, 0x33, 0x85, 0x45, 0xf9, 0x02, 0x7f, 0x50, 0x3c, 0x9f, 0xa8,
  0x51, 0xa3, 0x40, 0x8f, 0x92, 0x9d, 0x38, 0xf5, 0xbc, 0xb6, 0xda, 0x21, 0x10, 0xff, 0xf3, 0xd2,
  0xcd, 0x0c, 0x13, 0xec, 0x5f, 0x97, 0x44, 0x17, 0xc4, 0xa7, 0x7e, 0x3d, 0x64, 0x5d, 0x19, 0x73,
  0x60, 0x81, 0x4f, 0xdc, 0x22, 0x2a, 0x90, 0x88, 0x46, 0xee, 0xb8, 0x14, 0xde, 0x5e, 0x0b, 0xdb,
  0xe0, 0x32, 0x3a, 0x0a, 0x49, 0x06, 0x24, 0x5c, 0xc2, 0xd3, 0xac, 0x62, 0x91, 0x95, 0xe4, 0x79,
  0xe7, 0xc8, 0x37, 0x6d, 0x8d, 0xd5, 0x4e, 0xa9, 0x6c, 0x56, 0xf4, 0xea, 0x65, 0x7a, 0xae, 0x08,
  0xba, 0x78, 0x25, 0x2e, 0x1c, 0xa6, 0xb4, 0xc6, 0xe8, 0xdd, 0x74, 0x1f, 0x4b, 0xbd, 0x8b, 0x8a,
  0x70, 0x3e, 0xb5, 0x66, 0x48, 0x03, 0xf6, 0x0e, 0x61, 0x35, 0x57, 0xb9, 0x86, 0xc1, 0x1d, 0x9e,
  0xe1, 0xf8, 0x98, 0x11, 0x69, 0xd9, 0x8e, 0x94, 0x9b, 0x1e, 0x87, 0xe9, 0xce, 0x55, 0x28, 0xdf,
  0x8c, 0xa1, 0x89, 0x0d, 0xbf, 0xe6, 0x42, 0x68, 0x41, 0x99, 0x2d, 0x0f, 0xb0, 0x54, 0xbb, 0x16
]);
const RCON = [0x01, 0x02, 0x04, 0x08, 0x10, 0x20, 0x40, 0x80, 0x1b, 0x36];

function asciiBytes(text) {
  const out = new Uint8Array(text.length);
  for (let i = 0; i < text.length; i++) out[i] = text.charCodeAt(i) & 0xff;
  return out;
}

function utf8Bytes(text) {
  const bytes = [];
  for (let i = 0; i < text.length; i++) {
    let code = text.charCodeAt(i);
    if (code >= 0xd800 && code <= 0xdbff && i + 1 < text.length) {
      const next = text.charCodeAt(i + 1);
      if (next >= 0xdc00 && next <= 0xdfff) {
        code = ((code - 0xd800) << 10) + (next - 0xdc00) + 0x10000;
        i++;
      }
    }
    if (code < 0x80) {
      bytes.push(code);
    } else if (code < 0x800) {
      bytes.push(0xc0 | (code >> 6), 0x80 | (code & 0x3f));
    } else if (code < 0x10000) {
      bytes.push(0xe0 | (code >> 12), 0x80 | ((code >> 6) & 0x3f), 0x80 | (code & 0x3f));
    } else {
      bytes.push(
        0xf0 | (code >> 18),
        0x80 | ((code >> 12) & 0x3f),
        0x80 | ((code >> 6) & 0x3f),
        0x80 | (code & 0x3f)
      );
    }
  }
  return new Uint8Array(bytes);
}

function toBase64(bytes) {
  let out = '';
  for (let i = 0; i < bytes.length; i += 3) {
    const a = bytes[i];
    const b = i + 1 < bytes.length ? bytes[i + 1] : 0;
    const c = i + 2 < bytes.length ? bytes[i + 2] : 0;
    const n = (a << 16) | (b << 8) | c;
    out += BASE64[(n >> 18) & 63];
    out += BASE64[(n >> 12) & 63];
    out += i + 1 < bytes.length ? BASE64[(n >> 6) & 63] : '=';
    out += i + 2 < bytes.length ? BASE64[n & 63] : '=';
  }
  return out;
}

function xtime(value) {
  return ((value << 1) ^ ((value & 0x80) ? 0x1b : 0)) & 0xff;
}

function expandAes128Key(key) {
  const rk = new Uint8Array(176);
  rk.set(key);
  for (let i = 16, round = 0; i < 176; i += 4) {
    let t0 = rk[i - 4], t1 = rk[i - 3], t2 = rk[i - 2], t3 = rk[i - 1];
    if (i % 16 === 0) {
      const tmp = t0;
      t0 = SBOX[t1] ^ RCON[round++];
      t1 = SBOX[t2];
      t2 = SBOX[t3];
      t3 = SBOX[tmp];
    }
    rk[i] = rk[i - 16] ^ t0;
    rk[i + 1] = rk[i - 15] ^ t1;
    rk[i + 2] = rk[i - 14] ^ t2;
    rk[i + 3] = rk[i - 13] ^ t3;
  }
  return rk;
}

function aesEncryptBlock(block, rk) {
  const s = new Uint8Array(16);
  for (let i = 0; i < 16; i++) s[i] = block[i] ^ rk[i];
  for (let round = 1; round <= 10; round++) {
    const t = new Uint8Array(16);
    t[0] = SBOX[s[0]]; t[1] = SBOX[s[5]]; t[2] = SBOX[s[10]]; t[3] = SBOX[s[15]];
    t[4] = SBOX[s[4]]; t[5] = SBOX[s[9]]; t[6] = SBOX[s[14]]; t[7] = SBOX[s[3]];
    t[8] = SBOX[s[8]]; t[9] = SBOX[s[13]]; t[10] = SBOX[s[2]]; t[11] = SBOX[s[7]];
    t[12] = SBOX[s[12]]; t[13] = SBOX[s[1]]; t[14] = SBOX[s[6]]; t[15] = SBOX[s[11]];
    if (round < 10) {
      for (let col = 0; col < 16; col += 4) {
        const a0 = t[col], a1 = t[col + 1], a2 = t[col + 2], a3 = t[col + 3];
        const xorAll = a0 ^ a1 ^ a2 ^ a3;
        t[col] = a0 ^ xorAll ^ xtime(a0 ^ a1);
        t[col + 1] = a1 ^ xorAll ^ xtime(a1 ^ a2);
        t[col + 2] = a2 ^ xorAll ^ xtime(a2 ^ a3);
        t[col + 3] = a3 ^ xorAll ^ xtime(a3 ^ a0);
      }
    }
    const offset = round * 16;
    for (let i = 0; i < 16; i++) s[i] = t[i] ^ rk[offset + i];
  }
  return s;
}

function aes128CbcBase64(plainBytes, keyBytes, ivBytes) {
  const pad = 16 - (plainBytes.length % 16);
  const padded = new Uint8Array(plainBytes.length + pad);
  padded.set(plainBytes);
  padded.fill(pad, plainBytes.length);
  const rk = expandAes128Key(keyBytes);
  const out = new Uint8Array(padded.length);
  let prev = ivBytes;
  for (let offset = 0; offset < padded.length; offset += 16) {
    const block = new Uint8Array(16);
    for (let i = 0; i < 16; i++) block[i] = padded[offset + i] ^ prev[i];
    const encrypted = aesEncryptBlock(block, rk);
    out.set(encrypted, offset);
    prev = encrypted;
  }
  return toBase64(out);
}

function modPow(base, exponent, modulus) {
  let result = 1n;
  let b = base % modulus;
  let e = exponent;
  while (e > 0n) {
    if (e & 1n) result = (result * b) % modulus;
    b = (b * b) % modulus;
    e >>= 1n;
  }
  return result;
}

function randomSecret() {
  let secret = '';
  for (let i = 0; i < 16; i++) secret += BASE62[Math.floor(Math.random() * BASE62.length)];
  return secret;
}

export function encryptNeteaseWeApi(payload, secret = randomSecret()) {
  const first = aes128CbcBase64(utf8Bytes(JSON.stringify(payload || {})), WEAPI_PRESET_KEY, WEAPI_IV);
  const params = aes128CbcBase64(asciiBytes(first), asciiBytes(secret), WEAPI_IV);
  let reversedHex = '';
  for (let i = secret.length - 1; i >= 0; i--) {
    reversedHex += secret.charCodeAt(i).toString(16).padStart(2, '0');
  }
  const encSecKey = modPow(BigInt(`0x${reversedHex}`), WEAPI_EXPONENT, WEAPI_MODULUS)
    .toString(16)
    .padStart(256, '0');
  return { params, encSecKey };
}

async function requestNeteaseWeApi(url, payload, fetchWithTimeout) {
  const form = encryptNeteaseWeApi(payload);
  const response = await fetchWithTimeout(url, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/x-www-form-urlencoded',
      Accept: 'application/json',
      Referer: 'https://music.163.com/',
      'User-Agent': 'Mozilla/5.0 (Macintosh; Intel Mac OS X 11_1_0) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/88.0.4324.87 Safari/537.36'
    },
    body: `params=${encodeURIComponent(form.params)}&encSecKey=${encodeURIComponent(form.encSecKey)}`
  });
  if (!response.ok) return null;
  return response.json();
}

export async function resolveNeteaseLyrics(metadata, { fetchWithTimeout, parseLrc }) {
  const keyword = metadata.title && metadata.artist
    ? `${metadata.title} ${metadata.artist}`
    : (metadata.title || metadata.artist);
  if (!keyword) return { status: 'unavailable', mode: '', lines: [], source: 'netease' };

  const search = await requestNeteaseWeApi(
    'https://music.163.com/weapi/cloudsearch/pc',
    { s: keyword, type: 1, offset: 0, total: true, limit: 50 },
    fetchWithTimeout
  );
  if (!search || Number(search.code ?? 200) !== 200) {
    return { status: 'unavailable', mode: '', lines: [], source: 'netease' };
  }

  const songs = Array.isArray(search.result?.songs) ? search.result.songs : [];
  let bestId = '';
  let bestScore = -1;
  for (const song of songs) {
    const artists = Array.isArray(song?.ar) ? song.ar.map((item) => item?.name || '').filter(Boolean) : [];
    const score = scoreTrackCandidate(metadata, {
      title: song?.name || '',
      artists,
      album: song?.al?.name || '',
      durationMs: Number(song?.dt || 0)
    });
    if (score > bestScore) {
      bestScore = score;
      bestId = String(song?.id || '');
    }
  }
  if (!bestId || bestScore < MATCH_SCORE_THRESHOLD) {
    return { status: 'unavailable', mode: '', lines: [], source: 'netease' };
  }

  const lyricData = await requestNeteaseWeApi(
    'https://music.163.com/weapi/song/lyric',
    { id: bestId, lv: -1, kv: -1, tv: -1, os: 'osx' },
    fetchWithTimeout
  );
  if (!lyricData || Number(lyricData.code ?? 200) !== 200) {
    return { status: 'unavailable', mode: '', lines: [], source: 'netease' };
  }

  const lrc = String(lyricData.lrc?.lyric || '');
  const parsed = lrc ? parseLrc(lrc) : null;
  if (parsed?.synced?.length) {
    return { status: 'ready', mode: 'synced', lines: parsed.synced, source: 'netease' };
  }
  return { status: 'unavailable', mode: '', lines: [], source: 'netease' };
}

export async function resolveQQMusicLyrics(metadata, { fetchWithTimeout, parseLrc }) {
  const keyword = metadata.artist && metadata.title
    ? `${metadata.artist} ${metadata.title}`
    : (metadata.title || metadata.artist);
  if (!keyword) return { status: 'unavailable', mode: '', lines: [], source: 'qqmusic' };

  const searchResponse = await fetchWithTimeout('https://u.y.qq.com/cgi-bin/musicu.fcg', {
    method: 'POST',
    headers: {
      Accept: 'application/json',
      'Content-Type': 'application/json',
      'User-Agent': 'Mozilla/5.0 (compatible; MSIE 9.0; Windows NT 6.1; WOW64; Trident/5.0)'
    },
    body: JSON.stringify({
      comm: {
        ct: 19,
        cv: '1845',
        v: '1003006',
        os_ver: '12',
        phonetype: '0',
        devicelevel: '31',
        tmeAppID: 'qqmusiclight',
        nettype: 'NETWORK_WIFI'
      },
      req: {
        module: 'music.search.SearchCgiService',
        method: 'DoSearchForQQMusicLite',
        param: {
          query: keyword,
          search_type: 0,
          num_per_page: 50,
          page_num: 0,
          nqc_flag: 0,
          grp: 0
        }
      }
    })
  });
  if (!searchResponse.ok) return { status: 'unavailable', mode: '', lines: [], source: 'qqmusic' };

  const search = await searchResponse.json();
  if (Number(search?.code ?? 0) !== 0 || Number(search?.req?.code ?? 0) !== 0) {
    return { status: 'unavailable', mode: '', lines: [], source: 'qqmusic' };
  }

  const songs = Array.isArray(search?.req?.data?.body?.item_song) ? search.req.data.body.item_song : [];
  let bestMid = '';
  let bestScore = -1;
  for (const song of songs) {
    const artists = Array.isArray(song?.singer) ? song.singer.map((item) => item?.name || '').filter(Boolean) : [];
    const score = scoreTrackCandidate(metadata, {
      title: song?.songname || song?.name || song?.title || '',
      artists,
      album: song?.albumname || song?.album?.name || song?.album?.title || '',
      durationMs: song?.interval ? Number(song.interval) * 1000 : 0
    });
    if (score > bestScore) {
      bestScore = score;
      bestMid = String(song?.mid || '');
    }
  }
  if (!bestMid || bestScore < MATCH_SCORE_THRESHOLD) {
    return { status: 'unavailable', mode: '', lines: [], source: 'qqmusic' };
  }

  const query = queryString({
    songmid: bestMid,
    g_tk: '5381',
    format: 'json',
    inCharset: 'utf8',
    outCharset: 'utf-8',
    nobase64: '1'
  });
  const lyricResponse = await fetchWithTimeout(
    `https://i.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?${query}`,
    {
      headers: {
        Accept: 'application/json',
        Referer: 'https://y.qq.com'
      }
    }
  );
  if (!lyricResponse.ok) return { status: 'unavailable', mode: '', lines: [], source: 'qqmusic' };

  const lyricData = await lyricResponse.json();
  if (
    Number(lyricData?.code ?? 0) !== 0 ||
    Number(lyricData?.retcode ?? 0) !== 0 ||
    Number(lyricData?.subcode ?? 0) !== 0
  ) {
    return { status: 'unavailable', mode: '', lines: [], source: 'qqmusic' };
  }

  const lrc = String(lyricData?.lyric || '');
  const parsed = lrc ? parseLrc(lrc) : null;
  if (parsed?.synced?.length) {
    return { status: 'ready', mode: 'synced', lines: parsed.synced, source: 'qqmusic' };
  }
  return { status: 'unavailable', mode: '', lines: [], source: 'qqmusic' };
}
