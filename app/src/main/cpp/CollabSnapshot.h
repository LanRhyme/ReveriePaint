// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <QCryptographicHash>
#include <QFile>
#include <QTemporaryFile>
#include <cerrno>
#include <memory>
#include <unistd.h>

namespace collab_snapshot {

constexpr quint32 chunkBytes = 16 * 1024;
constexpr quint32 maxBytes = 32768 * chunkBytes; // v1 receiver limit

inline quint32 chunkCount(quint32 bytes)
{
    return bytes / chunkBytes + (bytes % chunkBytes != 0);
}

inline quint32 chunkSize(quint32 bytes, quint32 index)
{
    if (index >= chunkCount(bytes)) return 0;
    return qMin(chunkBytes, bytes - index * chunkBytes);
}

// One immutable, unlinked inode per snapshot. pread keeps peers' positions
// independent and avoids moving a QFile between engine and network threads.
class Source {
public:
    const quint64 sequence;
    const quint32 size;
    const QByteArray digest;

    static std::shared_ptr<const Source> takeFile(const QString &path, quint64 seq)
    {
        QFile file(path);
        if (!file.open(QIODevice::ReadOnly)) return {};
        const qint64 bytes = file.size();
        if (bytes <= 0 || bytes > maxBytes) return {};
        QCryptographicHash hash(QCryptographicHash::Sha256);
        if (!hash.addData(&file) || file.pos() != bytes) return {};
        const int fd = dup(file.handle());
        if (fd < 0) return {};
        return std::shared_ptr<const Source>(new Source(fd, seq, quint32(bytes), hash.result()));
    }

    Source(const Source &) = delete;
    Source &operator=(const Source &) = delete;
    ~Source() { close(m_fd); }

    QByteArray read(quint32 index) const
    {
        const quint32 len = chunkSize(size, index);
        if (!len) return {};
        QByteArray data(int(len), Qt::Uninitialized);
        quint32 done = 0;
        while (done < len) {
            const ssize_t n = pread(m_fd, data.data() + done, len - done, index * chunkBytes + done);
            if (n < 0 && errno == EINTR) continue;
            if (n <= 0) return {};
            done += quint32(n);
        }
        return data;
    }

private:
    Source(int fd, quint64 seq, quint32 bytes, QByteArray sha)
        : sequence(seq), size(bytes), digest(std::move(sha)), m_fd(fd) {}
    const int m_fd;
};

// v1 runs over a reliable ordered socket. Never hold a second copy of the
// compressed document, even when verifying the last chunk.
class Sink {
public:
    explicit Sink(const QString &pathTemplate) : m_file(pathTemplate) {}

    bool start(quint32 bytes, quint32 chunks, const QByteArray &sha)
    {
        if (!bytes || bytes > maxBytes || chunks != chunkCount(bytes) || sha.size() != 32) return false;
        m_size = bytes;
        m_expected = sha;
        return m_file.open();
    }

    bool append(quint32 index, const QByteArray &chunk)
    {
        if (index != m_received || chunk.isEmpty() || chunk.size() != chunkSize(m_size, index)) return false;
        if (m_file.write(chunk) != chunk.size()) return false;
        m_hash.addData(chunk);
        ++m_received;
        return true;
    }

    quint32 received() const { return m_received; }
    quint32 total() const { return chunkCount(m_size); }

    QString finish()
    {
        if (!m_size || received() != total() || m_hash.result() != m_expected ||
            !m_file.flush() || m_file.size() != m_size) return {};
        const QString path = m_file.fileName();
        m_file.close();
        return path;
    }

private:
    QTemporaryFile m_file;
    QCryptographicHash m_hash{QCryptographicHash::Sha256};
    QByteArray m_expected;
    quint32 m_size = 0;
    quint32 m_received = 0;
};

} // namespace collab_snapshot
