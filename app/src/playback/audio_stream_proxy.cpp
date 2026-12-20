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

#include "audio_stream_proxy.h"
#include "audio_ranges.h"
#include "output_health.h"
#include <QNetworkReply>
#include <QPointer>
#include <QRegularExpression>
#include <QTcpSocket>
#include <QTimer>
#include <QUuid>
#include <functional>
#include <utility>

struct StreamRetryState {
    StreamRetryState() { backoff.setSingleShot(true); }
    QTimer backoff;
    int attempts{0};
    qint64 refreshedAt{-1};
};

struct AudioStreamBuffer {
    QByteArray bytes;
    QPointer<QNetworkReply> inFlight;
    StreamRetryState retry;
    bool refreshing{false};
};

namespace {
// Provider reads stay small so a seek never waits behind a large decrypt.
constexpr qint64 kProviderChunkBytes = 512 * 1024;
constexpr qint64 kSocketQueueBytes = 128 * 1024;
constexpr int kStallTimeoutMs = 10000;
// Two stalled requests must leave time to refresh before the decoder times out.
constexpr int kPlaybackStallTimeoutMs = 3000;
constexpr int kRetryDelaysMs[] = {200, 600, 1800};

bool refreshableStatus(int status) {
    return status == 403 || status == 410 || status == 429 || status >= 500;
}

class StreamConnection final : public QObject {
public:
    StreamConnection(QTcpSocket *socket, QNetworkAccessManager *network,
                     QJsonObject stream, QByteArray path, bool suspended,
                     std::function<void(int, const QString &)> failure,
                     std::function<void(int)> refresh,
                     AudioStreamProxy::RangeReader reader, QByteArray head, qint64 replaces,
                     qint64 readAhead, AudioStreamBuffer *buffer)
        : m_socket(socket), m_network(network), m_stream(std::move(stream)),
          m_path(std::move(path)), m_head(std::move(head)), m_shift(m_head.size() - replaces),
          m_readAhead(readAhead), m_buffer(buffer),
          m_failure(std::move(failure)), m_refresh(std::move(refresh)),
          m_reader(m_stream.contains("provider") ? std::move(reader) : nullptr),
          m_suspended(suspended) {
        socket->setParent(this);
        connect(socket, &QTcpSocket::disconnected, this, &QObject::deleteLater);
        connect(socket, &QTcpSocket::readyRead, this, [this] { readRequest(); });
        connect(socket, &QTcpSocket::bytesWritten, this, [this] { pump(); });
    }
    ~StreamConnection() override { releaseReply(); }
    void setSuspended(bool suspended) {
        if (m_suspended == suspended) return;
        m_suspended = suspended;
        if (m_reader) {
            if (!suspended) pump();
            return;
        }
        if (suspended) {
            if (m_reply && m_headersValidated)
                m_offset = m_chunkEnd + 1 - m_chunkRemaining;
            releaseReply();
            retryState().attempts = 0;
            return;
        }
        if (m_started && !m_reply) fetchChunk();
    }
    // An empty stream means the refresh failed.
    void applyRefresh(const QJsonObject &fresh, int status) {
        if (!fresh.isEmpty()) m_stream = fresh;
        if (!std::exchange(m_awaitingRefresh, false)) return;
        // Transport errors don't invalidate the URL. Keep its remaining retries.
        if (fresh.isEmpty() && status) fail(status);
        else fetchChunk();
    }
private:
    StreamRetryState &retryState() { return m_buffer ? m_buffer->retry : m_retry; }
    void reject(int status) {
        m_socket->write("HTTP/1.1 " + QByteArray::number(status) + " Error\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
        m_socket->disconnectFromHost();
    }
    void readRequest() {
        if (m_started) return;
        m_request += m_socket->readAll();
        if (m_request.size() > 16384) { m_started = true; reject(431); return; }
        if (!m_request.contains("\r\n\r\n")) return;
        m_started = true;
        const auto lines = m_request.split('\n');
        const auto first = lines.first().trimmed().split(' ');
        if (first.size() != 3 || first[1] != m_path) { reject(404); return; }
        const bool head = first[0] == "HEAD";
        if (!head && first[0] != "GET") { reject(405); return; }
        m_length = static_cast<qint64>(m_stream.value("contentLength").toDouble()) + m_shift;
        m_end = m_length - 1;
        bool ranged = false;
        for (const auto &line : lines) {
            if (!line.toLower().startsWith("range:")) continue;
            const auto match = QRegularExpression("^bytes=(\\d*)-(\\d*)$").match(QString::fromLatin1(line.mid(6).trimmed()));
            if (!match.hasMatch() || (match.captured(1).isEmpty() && match.captured(2).isEmpty())) { reject(416); return; }
            bool valid = false;
            if (match.captured(1).isEmpty()) {
                const qint64 suffix = match.captured(2).toLongLong(&valid);
                if (!valid || suffix <= 0) { reject(416); return; }
                m_offset = qMax(qint64(0), m_length - suffix);
            } else {
                m_offset = match.captured(1).toLongLong(&valid);
                if (!valid) { reject(416); return; }
                if (!match.captured(2).isEmpty()) {
                    const auto end = match.captured(2).toLongLong(&valid);
                    if (!valid) { reject(416); return; }
                    m_end = qMin(m_end, end);
                }
            }
            ranged = true;
        }
        if (m_offset < 0 || m_offset > m_end || m_end >= m_length) { reject(416); return; }
        QByteArray type = m_stream.value("mimeType").toString().toLatin1().split(';').first();
        if (type.contains('\r') || type.contains('\n') || type.isEmpty()) type = "application/octet-stream";
        QByteArray headers = ranged ? "HTTP/1.1 206 Partial Content\r\n" : "HTTP/1.1 200 OK\r\n";
        headers += "Content-Type: " + type + "\r\nAccept-Ranges: bytes\r\nContent-Length: " + QByteArray::number(m_end - m_offset + 1);
        if (ranged) headers += "\r\nContent-Range: bytes " + QByteArray::number(m_offset) + "-" + QByteArray::number(m_end) + "/" + QByteArray::number(m_length);
        headers += "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n";
        m_socket->write(headers);
        if (head) { m_socket->disconnectFromHost(); return; }
        if (m_offset < m_head.size()) {
            const qint64 stop = qMin(m_end + 1, qint64(m_head.size()));
            m_socket->write(m_head.mid(m_offset, stop - m_offset));
            m_offset = stop;
        }
        // Only a contiguous prefix can satisfy a reconnect. A seek beyond it reads directly.
        if (m_buffer && m_offset > m_buffer->bytes.size())
            m_buffer = nullptr;
        connect(&retryState().backoff, &QTimer::timeout, this, [this] { fetchChunk(); });
        m_nextWrite = m_offset;
        fetchChunk();
    }
    void writeBuffered() {
        const qint64 available = qMin(m_end + 1, qint64(m_buffer->bytes.size())) - m_nextWrite;
        const qint64 count = qMin(available, kSocketQueueBytes - m_socket->bytesToWrite());
        if (count > 0) {
            m_socket->write(m_buffer->bytes.constData() + m_nextWrite, count);
            m_nextWrite += count;
        }
    }
    void fetchChunk() {
        if (m_reader) { pump(); return; }
        if (m_reply || m_socket->state() != QAbstractSocket::ConnectedState) return;
        if (m_buffer) {
            writeBuffered();
            m_offset = m_buffer->bytes.size();
        }
        if (m_offset > m_end) {
            if (!m_buffer || (m_nextWrite > m_end && !m_socket->bytesToWrite()))
                m_socket->disconnectFromHost();
            return;
        }
        if (m_suspended || m_awaitingRefresh || retryState().backoff.isActive() || m_following) return;
        if (m_buffer && m_buffer->refreshing) {
            m_awaitingRefresh = true;
            return;
        }
        // A decoder and mix analysis can be reading the same song concurrently.
        if (m_buffer && m_buffer->inFlight) {
            m_following = true;
            connect(m_buffer->inFlight, &QNetworkReply::readyRead, this, [this] { fetchChunk(); });
            connect(m_buffer->inFlight, &QObject::destroyed, this, [this] {
                m_following = false;
                fetchChunk();
            });
            return;
        }
        // bytesWritten() calls back as the player drains the queue.
        if (!m_buffer && m_socket->bytesToWrite() >= m_readAhead) return;
        m_chunkEnd = qMin(m_end, audioRangeEnd(m_offset, m_length));
        m_chunkRemaining = m_chunkEnd - m_offset + 1;
        m_headersValidated = false;
        QNetworkRequest request(QUrl(m_stream.value("url").toString()));
        const bool resuming = m_refresh && (m_offset > 0 || retryState().attempts > 0);
        request.setTransferTimeout(resuming ? kPlaybackStallTimeoutMs : kStallTimeoutMs);
        request.setAttribute(QNetworkRequest::Http2AllowedAttribute, false);
        request.setRawHeader("User-Agent", m_stream.value("userAgent").toString().toUtf8());
        request.setRawHeader("Accept-Encoding", "identity");
        request.setRawHeader("Range", "bytes=" + QByteArray::number(m_offset - m_shift) + "-" + QByteArray::number(m_chunkEnd - m_shift));
        const auto origin = m_stream.value("origin").toString().toUtf8();
        if (!origin.isEmpty()) { request.setRawHeader("Origin", origin); request.setRawHeader("Referer", origin + "/"); }
        m_reply = m_network->get(request);
        if (m_buffer) m_buffer->inFlight = m_reply;
        m_reply->setReadBufferSize(128 * 1024);
        connect(m_reply, &QNetworkReply::readyRead, this, [this] { pump(); });
        connect(m_reply, &QNetworkReply::finished, this, [this] { pump(); });
    }
    bool tryRefresh(int status) {
        // One replacement per offset, including failures without an HTTP response.
        auto &state = retryState();
        if (!m_refresh || state.refreshedAt == m_offset) return false;
        state.refreshedAt = m_offset;
        if (m_buffer) m_buffer->refreshing = true;
        m_awaitingRefresh = true;
        releaseReply();
        m_refresh(status);
        return true;
    }
    bool validateRange(int status) {
        if (status != 206) {
            if (refreshableStatus(status) && tryRefresh(status)) return false;
            fail(status, status >= 400 ? QString() :
                AudioStreamProxy::tr("The audio server did not return the requested byte range."));
            return false;
        }
        static const QRegularExpression rangePattern(QStringLiteral("^bytes ([0-9]+)-([0-9]+)/([0-9]+|\\*)$"),
                                                      QRegularExpression::CaseInsensitiveOption);
        const auto range = rangePattern.match(QString::fromLatin1(m_reply->rawHeader("Content-Range").trimmed()));
        bool startValid = false, endValid = false, lengthValid = false;
        // Upstream positions mapped past the served head.
        const qint64 start = range.captured(1).toLongLong(&startValid) + m_shift;
        const qint64 end = range.captured(2).toLongLong(&endValid) + m_shift;
        const qint64 length = range.captured(3).toLongLong(&lengthValid) + m_shift;
        const bool unknownLength = range.captured(3) == QStringLiteral("*");
        if (!range.hasMatch() || !startValid || !endValid || start != m_offset ||
            end < start || end > m_chunkEnd || (!unknownLength && (!lengthValid || length != m_length))) {
            fail(status, AudioStreamProxy::tr("The audio server returned an unexpected byte range."));
            return false;
        }
        const QByteArray contentLength = m_reply->rawHeader("Content-Length");
        if (!contentLength.isEmpty()) {
            bool valid = false;
            const qint64 bytes = contentLength.toLongLong(&valid);
            if (!valid || bytes != end - start + 1) {
                fail(status, AudioStreamProxy::tr("The audio server returned an inconsistent chunk length."));
                return false;
            }
        }
        // A CDN may send less than requested. Take its slice and ask for the
        // next one; the cookie jar has already suffered enough bureaucracy.
        m_chunkEnd = end;
        m_chunkRemaining = end - start + 1;
        m_headersValidated = true;
        return true;
    }
    void releaseReply() {
        if (!m_reply) return;
        if (m_buffer) m_buffer->inFlight.clear();
        m_reply->disconnect(this);
        m_reply->abort();
        m_reply->deleteLater();
        m_reply.clear();
    }
    void retryChunk() {
        const qint64 nextOffset = m_headersValidated ? m_chunkEnd + 1 - m_chunkRemaining : m_offset;
        const bool progressed = nextOffset > m_offset;
        m_offset = nextOffset;
        if (m_suspended) {
            releaseReply();
            return;
        }
        auto &state = retryState();
        state.attempts = progressed ? 0 : state.attempts + 1;
        if (state.attempts == 2 && tryRefresh(0)) return;
        if (state.attempts > 3) {
            fail(0, AudioStreamProxy::tr("The audio download was interrupted repeatedly. Please try again."));
            return;
        }
        ++OutputHealth::streamResumes;
        releaseReply();
        state.backoff.start(state.attempts ? kRetryDelaysMs[state.attempts - 1] : 0);
    }
    // Provider mode: one read in flight, and only while the socket has drained.
    void readProvider() {
        if (m_suspended || m_reading || m_socket->state() != QAbstractSocket::ConnectedState)
            return;
        if (m_offset > m_end) {
            if (!m_socket->bytesToWrite()) m_socket->disconnectFromHost();
            return;
        }
        if (m_socket->bytesToWrite() >= kProviderChunkBytes) return;
        const qint64 end = qMin(m_end, m_offset + kProviderChunkBytes - 1);
        m_reading = true;
        QPointer<StreamConnection> self(this);
        m_reader(m_stream, m_offset, end, [self, end](const QByteArray &bytes, int status) {
            if (!self) return;
            self->m_reading = false;
            if (bytes.isEmpty() || bytes.size() > end - self->m_offset + 1) {
                self->fail(status ? status : 502, AudioStreamProxy::tr("The audio source stopped responding."));
                return;
            }
            self->m_socket->write(bytes);
            self->m_offset += bytes.size();
            self->pump();
        });
    }
    void pump() {
        if (m_reader) { readProvider(); return; }
        if (!m_reply) { fetchChunk(); return; }
        if (m_socket->state() != QAbstractSocket::ConnectedState) return;
        if (m_buffer) writeBuffered();
        const int status = m_reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        if (!status) { if (m_reply->isFinished()) retryChunk(); return; }
        if (!m_headersValidated && !validateRange(status)) return;
        // Queue the whole chunk however slowly the player reads; a chunk is at most 1 MiB.
        while (m_reply->bytesAvailable()) {
            if (m_chunkRemaining == 0) {
                fail(status, AudioStreamProxy::tr("The audio server sent more data than its byte range declared."));
                return;
            }
            const auto data = m_reply->read(qMin(qint64(64 * 1024), m_chunkRemaining));
            if (data.isEmpty()) { retryChunk(); return; }
            if (m_buffer) {
                m_buffer->bytes.append(data);
                writeBuffered();
            } else {
                m_socket->write(data);
            }
            m_chunkRemaining -= data.size();
        }
        if (!m_reply->isFinished()) return;
        if (m_chunkRemaining != 0) { retryChunk(); return; }
        // All declared bytes arrived, even if the peer closed just afterward.
        releaseReply();
        retryState().attempts = 0;
        m_offset = m_chunkEnd + 1;
        fetchChunk();
    }
    void fail(int status, const QString &message = QString()) {
        releaseReply();
        m_socket->abort();
        m_failure(status, message);
    }
    QTcpSocket *m_socket;
    QNetworkAccessManager *m_network;
    QJsonObject m_stream;
    QByteArray m_path, m_request;
    QByteArray m_head;
    qint64 m_shift{0};
    qint64 m_readAhead{0};
    AudioStreamBuffer *m_buffer;
    // Socket progress is independent of the shared download offset.
    qint64 m_nextWrite{0};
    bool m_following{false};
    std::function<void(int, const QString &)> m_failure;
    std::function<void(int)> m_refresh;
    AudioStreamProxy::RangeReader m_reader;
    QPointer<QNetworkReply> m_reply;
    qint64 m_length{0}, m_offset{0}, m_end{0}, m_chunkEnd{0}, m_chunkRemaining{0};
    StreamRetryState m_retry;
    bool m_started{false};
    bool m_headersValidated{false};
    bool m_awaitingRefresh{false};
    bool m_suspended{false};
    bool m_reading{false};
};
}

AudioStreamProxy::AudioStreamProxy(QObject *parent) : QObject(parent) {
    connect(&m_server, &QTcpServer::newConnection, this, [this] {
        while (auto *socket = m_server.nextPendingConnection()) {
            auto *connection = new StreamConnection(socket, &m_network, m_stream, m_path, m_suspended,
                [this](int status, const QString &message) {
                    if (m_failed) return;
                    m_failed = true;
                    emit streamFailed(status, message);
                },
                m_refresher ? std::function<void(int)>([this](int status) { refreshStream(status); }) : nullptr,
                m_reader, m_head, m_headReplaces, m_readAhead, m_buffer.get());
            connection->setParent(this);
            m_connections.append(connection);
            connect(connection, &QObject::destroyed, this, [this, connection] { m_connections.removeAll(connection); });
        }
    });
}
AudioStreamProxy::~AudioStreamProxy() { clear(); }

QUrl AudioStreamProxy::open(const QJsonObject &stream) { return open(stream, {}, 0); }

QUrl AudioStreamProxy::open(const QJsonObject &stream, const QByteArray &head, qint64 replaces) {
    clear();
    m_head = head;
    m_headReplaces = replaces;
    if (!m_server.isListening() && !m_server.listen(QHostAddress::LocalHost, 0)) return {};
    m_stream = stream;
    m_failed = false;
    const qint64 length = stream.value("contentLength").toInteger();
    if (!stream.contains("provider") && head.isEmpty() && !replaces && length > 0 && length <= m_readAhead) {
        m_buffer = std::make_unique<AudioStreamBuffer>();
        m_buffer->bytes.reserve(length);
    }
    m_path = "/" + QUuid::createUuid().toString(QUuid::WithoutBraces).toLatin1();
    return QUrl("http://127.0.0.1:" + QString::number(m_server.serverPort()) + QString::fromLatin1(m_path));
}
bool AudioStreamProxy::fullyBuffered() const {
    return m_buffer && m_buffer->bytes.size() == m_stream.value("contentLength").toInteger();
}
void AudioStreamProxy::setSuspended(bool suspended) {
    if (m_suspended == suspended) return;
    m_suspended = suspended;
    const auto connections = m_connections;
    for (auto *connection : connections)
        static_cast<StreamConnection *>(connection)->setSuspended(suspended);
}
void AudioStreamProxy::refreshStream(int status) {
    if (m_refreshing) return;
    m_refreshing = true;
    m_refresher(status, [self = QPointer<AudioStreamProxy>(this), path = m_path, status](const QJsonObject &fresh) {
        if (self && self->m_path == path) self->finishRefresh(fresh, status);
    });
}
void AudioStreamProxy::finishRefresh(const QJsonObject &fresh, int status) {
    m_refreshing = false;
    if (m_buffer) m_buffer->refreshing = false;
    // Offsets carry over only when the replacement addresses the same bytes.
    const auto same = [&](const char *key) { return fresh.value(key) == m_stream.value(key); };
    const bool usable = !fresh.value("url").toString().isEmpty() && same("contentLength") &&
                        same("itag") && same("youtubeVideoId");
    if (usable) m_stream = fresh;
    const auto connections = m_connections;
    for (auto *connection : connections)
        static_cast<StreamConnection *>(connection)->applyRefresh(usable ? fresh : QJsonObject{}, status);
}
void AudioStreamProxy::clear() {
    const auto connections = m_connections;
    for (auto *connection : connections) delete connection;
    m_refreshing = false;
    m_stream = {};
    m_path.clear();
    m_head.clear();
    m_buffer.reset();
    m_headReplaces = 0;
    m_suspended = false;
}
