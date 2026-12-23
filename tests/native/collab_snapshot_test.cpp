// SPDX-License-Identifier: GPL-3.0-or-later
// c++ -std=c++17 -fPIC tests/native/collab_snapshot_test.cpp $(pkg-config --cflags --libs Qt6Core) -o /tmp/collab_snapshot_test
#include "../../app/src/main/cpp/CollabSnapshot.h"
#include <QTemporaryDir>
#include <cassert>
#include <cstdio>

using namespace collab_snapshot;

static void checkStream(const QString &dir, quint32 size)
{
    const auto path = dir + "/source.revp";
    QFile input(path);
    assert(input.open(QIODevice::WriteOnly));
    QCryptographicHash expected(QCryptographicHash::Sha256);
    for (quint32 i = 0; i < chunkCount(size); ++i) {
        QByteArray block(chunkSize(size, i), char(i));
        expected.addData(block);
        assert(input.write(block) == block.size());
    }
    input.close();
    auto source = Source::takeFile(path, 77);
    assert(source && source->sequence == 77 && source->size == size && source->digest == expected.result());
    assert(input.remove());
    const auto pattern = dir + "/join-XXXXXX.revp";
    QString completed;
    {
        Sink sink(pattern);
        assert(sink.start(size, chunkCount(size), source->digest));
        auto late = source;
        for (quint32 i = 0; i < sink.total(); ++i) {
            assert(sink.append(i, source->read(i)));
            // A different reader on the same descriptor must not move the first one's position.
            if (i % 53 == 0) assert(late->read(0) == QByteArray(chunkSize(size, 0), 0));
        }
        source.reset();
        assert(late->read(chunkCount(size)).isEmpty());
        completed = sink.finish();
        QFile result(completed);
        assert(result.open(QIODevice::ReadOnly) && result.size() == size);
        QCryptographicHash actual(QCryptographicHash::Sha256);
        assert(actual.addData(&result) && actual.result() == expected.result());
    }
    assert(!QFile::exists(completed));
}

int main(int argc, char **argv)
{
    QTemporaryDir dir;
    assert(dir.isValid());
    const QString pattern = dir.path() + "/join-XXXXXX.revp";
    const QByteArray digest(32, 'x');
    assert(!Sink(pattern).start(0, 0, digest));
    assert(!Sink(pattern).start(maxBytes + 1, 32769, digest));
    assert(!Sink(pattern).start(10, 4, digest));
    assert(!Sink(pattern).start(10, 1, "bad"));
    {
        Sink interrupted(pattern);
        assert(interrupted.start(chunkBytes + 1, 2, digest));
        assert(!interrupted.append(1, "x"));
        assert(!interrupted.append(0, "x"));
        assert(interrupted.append(0, QByteArray(chunkBytes, 'a')));
        assert(!interrupted.append(0, QByteArray(chunkBytes, 'a')));
        assert(interrupted.finish().isEmpty());
    }
    {
        Sink corrupt(pattern);
        assert(corrupt.start(1, 1, digest));
        assert(corrupt.append(0, "a"));
        assert(corrupt.finish().isEmpty());
    }
    checkStream(dir.path(), 1);
    checkStream(dir.path(), chunkBytes);
    checkStream(dir.path(), chunkBytes + 1);
    if (argc > 1) {
        const auto mib = QByteArray(argv[1]).toUInt();
        assert(mib > 0 && mib <= 512);
        checkStream(dir.path(), mib * 1024 * 1024);
    }
    assert(QDir(dir.path()).entryList(QDir::Files | QDir::Hidden).isEmpty());
    std::puts("collab snapshot stream ok");
}
