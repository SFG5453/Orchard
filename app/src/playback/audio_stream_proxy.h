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

#pragma once

#include <QJsonObject>
#include <QNetworkAccessManager>
#include <QTcpServer>
#include <QUrl>
#include <functional>
#include <memory>

struct AudioStreamBuffer;

// Serves only the active stream on an unguessable loopback URL. Qt's media
// backend can seek normally while upstream requests retain YouTube's headers.
class AudioStreamProxy final : public QObject {
    Q_OBJECT
public:
    // Up to the inclusive byte range of a provider stream. `done` gets a
    // nonempty prefix, or an empty array and an HTTP-like status on failure.
    using RangeReader = std::function<void(const QJsonObject &stream, qint64 start, qint64 end,
                                           std::function<void(const QByteArray &, int status)> done)>;

    // Status 0 means a transport interruption. Resolve with an empty object on failure.
    using StreamRefresher = std::function<void(int status, std::function<void(const QJsonObject &)> done)>;

    explicit AudioStreamProxy(QObject *parent = nullptr);
    ~AudioStreamProxy() override;
    // Streams carrying "provider" read through this instead of fetching "url".
    void setRangeReader(RangeReader reader) { m_reader = std::move(reader); }
    // Without one, a rejected chunk reports streamFailed.
    void setStreamRefresher(StreamRefresher refresher) { m_refresher = std::move(refresher); }
    // Streams that fit the read-ahead budget stay available across decoder connections.
    void setReadAhead(qint64 bytes) { m_readAhead = bytes; }
    QUrl open(const QJsonObject &stream);
    // Serves `head` in place of the first `replaces` upstream bytes; "contentLength" stays upstream's.
    QUrl open(const QJsonObject &stream, const QByteArray &head, qint64 replaces);
    QJsonObject stream() const { return m_stream; }
    bool fullyBuffered() const;
    void setSuspended(bool suspended);
    void clear();
signals:
    void streamFailed(int status, const QString &message);
private:
    void refreshStream(int status);
    void finishRefresh(const QJsonObject &fresh, int status);
    QTcpServer m_server;
    QNetworkAccessManager m_network;
    QJsonObject m_stream;
    QByteArray m_path;
    QByteArray m_head;
    std::unique_ptr<AudioStreamBuffer> m_buffer;
    qint64 m_headReplaces{0};
    qint64 m_readAhead{128 * 1024};
    QList<QObject *> m_connections;
    RangeReader m_reader;
    StreamRefresher m_refresher;
    bool m_refreshing{false};
    bool m_suspended{false};
    // One report per opened stream; clients that reconnect would repeat it.
    bool m_failed{false};
};
