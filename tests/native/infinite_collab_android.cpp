// SPDX-License-Identifier: GPL-3.0-or-later
// Run via scripts/test_infinite_collab_android.sh SERIAL. That script builds
// one test translation unit with the actual CollabRuntime implementation.
// Only EasyTier and signaling are bypassed. The byte stream uses socketpair.
#include <unistd.h>
#include <QCoreApplication>
#include <QDir>
#include "ReverieCoreInstance.h"
#include <tiles3/kis_tiled_data_manager.h>

#include <QStandardPaths>
QString QStandardPaths::writableLocation(QStandardPaths::StandardLocation)
{
    return QDir::currentPath();
}
class KCatalog
{
  public:
    static QString catalogLocaleDir(const QByteArray &, const QString &);
};
QString KCatalog::catalogLocaleDir(const QByteArray &, const QString &)
{
    return {};
}

#include <sys/resource.h>
#include <sys/wait.h>
#include <cassert>
#include <random>
using R = reverie::CollabRuntime;

static void checkIncompleteJoin(ReverieCore *engine, R *room)
{
    const auto previousHost = room->m_hostPeerId;
    room->onHostChanged(room->m_selfPeerId);
    assert(room->isHost() && !room->documentReady());
    assert(room->pollEventsJson().contains("host_not_ready"));
    assert(!engine->collabCanEditBackground());
    assert(!engine->collabCanModifyLayerProps(engine->m_currentLayer));
    auto &link = room->m_peerConns["late"];
    link.waitingHello = true;
    room->handleInboundPacket({"late", room->buildHelloPacket(true), false});
    room->emitCtrlAction(packMsgHeader(MsgLayerOp), true);
    room->servePendingSnapshots();
    assert(link.waitingHello && !link.wantsSnapshot && !room->m_encoding && !room->m_hostGlobalSeq);
    room->onHostChanged(previousHost);
    room->m_peers[previousHost].ctrlOpen = true;
    room->handleInboundPacket({"stale", wrapWithSeq(15, packMsgHeader(MsgLayerOp)), false});
    assert(!room->m_lastAppliedSeq.load());

    // Model stale undo and a preview left on a peer before a full resync.
    room->m_hasLoadedSnapshot = true;
    assert(engine->beginFillPreview(20, 20, 5, 0, 0, 0, 0));
    room->m_nextLocalOpId = 42;
    room->m_myUndoSteps.resize(1);
    room->m_myUndoCursor = 1;
    room->m_hasLoadedSnapshot = false;
    assert(!room->canUndo() && !room->undo());
    puts("PASS incomplete join cannot become a snapshot source or apply stale edits");
}

static void checkLegacy(ReverieCore *engine, R *room)
{
    QByteArray hello = packMsgHeader(MsgHello);
    QDataStream ds(&hello, QIODevice::Append);
    ds.setByteOrder(QDataStream::LittleEndian);
    writeUtf8(ds, "legacy");
    writeUtf8(ds, "legacy");
    ds << quint32(1) << quint64(0) << quint8(1);
    auto &link = room->m_peerConns["legacy"];
    link.waitingHello = true;
    room->handleInboundPacket({"legacy", hello, false});
    assert(link.incompatible && !link.wantsSnapshot);
    assert(room->pollEventsJson().contains("incompatible_canvas"));
    room->handleInboundPacket({"legacy", packMsgHeader(MsgStrokeCommit), false});
    assert(!room->m_hostGlobalSeq);
    link = R::SocketPeerConn{};
    link.waitingHello = true;
    engine->setInfiniteCanvas(false);
    room->handleInboundPacket({"legacy", hello, false});
    assert(!link.incompatible && link.wantsSnapshot);
    assert(engine->beginFillPreview(20, 20, 5, 0, 0, 0, 0));
    room->servePendingSnapshots();
    assert(link.wantsSnapshot && room->m_snapshotRequested && !room->m_encoding);
    engine->cancelFillPreview();
    room->servePendingSnapshots();
    for (int i = 0; i < 5000 && !link.source; ++i) {
        usleep(1000);
        room->drainInbound();
    }
    assert(link.source && !link.tx.empty());
    room->m_peerConns.remove("legacy");
    engine->setInfiniteCanvas(true);
    puts("PASS protocol v1 rejected on sparse canvas and admitted on fixed canvas");
}

static void checkModeration(ReverieCore *engine, bool infinite)
{
    assert(engine->newDocument(96, 96, infinite));
    const int other = engine->addLayer("other");
    engine->setLayerOwnerPeerId(other, "other");
    engine->setLayerCollabPermission(other, 1);
    const int owned = engine->addLayer("owned");
    engine->setLayerOwnerPeerId(owned, "target");
    engine->setLayerCollabPermission(owned, 2);
    engine->setLayerLocked(owned, true);
    const QString ownedId = engine->layerUuid(owned);
    auto *room = new R(engine);
    room->m_active = room->m_isHost = room->m_hasLoadedSnapshot = true;
    room->m_selfPeerId = room->m_hostPeerId = "host";
    engine->m_collab = room;
    engine->m_collabActive = true;
    assert(engine->collabCanManageLayerOwnership(other));
    assert(engine->collabApplyModeration(true, ""));
    assert(room->isHost() && !engine->collabCanEditBackground());
    assert(!engine->collabCanManageLayerOwnership(other));
    engine->setLayerOwnerPeerId(other, "host");
    assert(engine->layerOwnerPeerId(other) == "other");
    room->m_peers["target"].peerId = "target";
    assert(engine->collabApplyModeration(false, "target"));
    assert(!room->m_peers.contains("target"));
    room->onPeerJoined("target", "stale", false);
    assert(!room->m_peers.contains("target"));
    assert(engine->collabCanManageLayerOwnership(other));
    engine->syncLayersFromImage();
    assert(engine->layerOwnerPeerId(owned).isEmpty() && !engine->layerCollabPermission(owned));
    assert(engine->collabCanEditLayer(owned) && !engine->layerLocked(owned));
    assert(engine->layerOwnerPeerId(other) == "other" && !room->m_hostGlobalSeq);
    engine->collabStopSession();

    // A kicked device prunes its original copy, never the converted shared state.
    engine->setLayerOwnerPeerId(owned, "target");
    engine->setLayerCollabPermission(owned, 1);
    int group = engine->addGroupLayer("foreign");
    engine->setLayerOwnerPeerId(group, "other");
    engine->setLayerCollabPermission(group, 1);
    assert(engine->moveLayerToGroup(engine->layerIndexByUuid(ownedId), group));
    assert(engine->collabPruneNonOwnLayersForExit("target", true));
    assert(engine->layerCount() == 2 && engine->layerUuid(1) == ownedId);
    assert(!engine->backgroundColor().alpha());
    assert(engine->collabPruneNonOwnLayersForExit("no-owned-layers", true));
    assert(engine->layerCount() == 1);
    puts("PASS vote host restrictions, local sharing, strict nested exit and empty ownership");
}

static void checkGraphAndHistory(ReverieCore *engine, bool infinite)
{
    // A new transaction can implicitly commit the previous one. Redo must
    // restore the exact default pixel even for a revision with no tiles.
    quint8 initial = 0, first = 37, second = 93;
    KisTiledDataManager tiles(1, &initial);
    const auto a = tiles.getMemento();
    tiles.setDefaultPixel(&first);
    const auto b = tiles.getMemento();
    tiles.setDefaultPixel(&second);
    tiles.commit();
    for (int i = 0; i < 8; ++i) {
        tiles.rollback(b);
        assert(*tiles.defaultPixel() == first);
        tiles.rollback(a);
        assert(*tiles.defaultPixel() == initial);
        tiles.rollforward(a);
        assert(*tiles.defaultPixel() == first);
        tiles.rollforward(b);
        assert(*tiles.defaultPixel() == second);
    }
    puts("PASS interrupted transaction, repeated undo and redo restore default pixels");

    assert(engine->newDocument(128, 128, false));
    const auto snapshot = [engine] {
        QByteArray pixels(128 * 128 * 4, 0);
        assert(engine->renderToBuffer(reinterpret_cast<quint8 *>(pixels.data()), 128, 128, true));
        return pixels;
    };
    const QVector<quint32> ink(32 * 32, qRgb(255, 0, 0));
    engine->stampBitmap(32, 32, 32, 32, ink.constData());
    const auto before = snapshot();
    engine->setLiquifyBrushSize(60);
    engine->liquifyBegin();
    engine->liquify(60, 48, 76, 48, 1.0, 0);
    engine->liquifyEnd();
    const auto after = snapshot();
    assert(after != before);
    for (int i = 0; i < 8; ++i) {
        engine->undo();
        assert(snapshot() == before);
        engine->redo();
        assert(snapshot() == after);
    }
    puts("PASS repeated liquify undo and redo match full frame");

    for (int round = 0; round < 12; ++round) {
        assert(engine->newDocument(256, 192, infinite));
        const auto own = engine->layerUuid(1);
        engine->setLayerOwnerPeerId(1, "self");
        engine->setLayerCollabPermission(1, 1);
        const int group = engine->addGroupLayer("foreign");
        engine->setLayerOwnerPeerId(group, "peer");
        engine->setLayerCollabPermission(group, 1);
        assert(engine->moveLayerToGroup(engine->layerIndexByUuid(own), group));
        for (int i = 0; i < 4; ++i) {
            const int index = engine->addLayer("remote");
            engine->setLayerOwnerPeerId(index, "peer");
            engine->setLayerCollabPermission(index, 1);
        }
        engine->m_document->refreshGraphAsync();
        engine->removeLayer(engine->m_currentLayer);
        engine->undo();
        engine->redo();
        engine->m_document->refreshGraphAsync();
        assert(engine->collabPruneNonOwnLayersForExit("self", round % 2));
        assert(engine->layerCount() == 2 && engine->layerUuid(1) == own);
        assert(!engine->m_document->locked() && !engine->canUndo() && !engine->canRedo());
        engine->m_document->refreshGraphAsync();
        engine->closeDocument();
    }
    puts("PASS queued projections, remove, nested room exit and immediate document close");
}

static void side(int fd, bool host, int backup)
{

    setvbuf(stdout, nullptr, _IONBF, 0);
    QDir().mkpath(host ? "host" : "peer");
    QDir::setCurrent(host ? "host" : "peer");
    QCoreApplication::setApplicationVersion("1.0");
    QCoreApplication::setApplicationName("collabtest");
    auto *c = core();
    checkModeration(c, host);
    checkGraphAndHistory(c, host);
    assert(c->newDocument(320, 240, host));
    auto *r = new R(c);
    r->m_active = true;
    r->m_isHost = host;
    r->m_hasLoadedSnapshot = host;
    r->m_cacheDir = QDir::currentPath();
    r->m_snapshotTempPath = r->m_cacheDir + "/snapshot-test.revp";
    r->m_selfName = r->m_selfPeerId = host ? "host" : "peer";
    r->m_roomCode = "TEST";
    r->m_hostPeerId = "host";
    QString other = host ? "peer" : "host";
    c->m_collab = r;
    c->m_collabActive = true;
    c->m_undoCaptureEnabled = false;
    r->m_peers[other].ctrlOpen = true;
    r->m_brushCacheDir = r->m_cacheDir;
    assert(c->loadBrushPresetFile(QDir::current().absoluteFilePath("../Basic_circle.kpp")));
    if (host) {
        checkLegacy(c, r);
        r->m_peerConns["third"].waitingHello = false;
    } else {
        checkIncompleteJoin(c, r);
    }
    auto &con = r->m_peerConns[other];
    con.fd = fd;
    con.handshakeDone = true;
    con.waitingHello = host;
    int sz = 16384;
    for (int socketFd : {fd, backup})
        assert(setsockopt(socketFd, SOL_SOCKET, SO_SNDBUF, &sz, sizeof sz) == 0);
    assert(fcntl(fd, F_SETFL, O_NONBLOCK) == 0);
    auto pixel = [&](int x, int y) {
        QRect dirty[8];
        c->beginTileFrame(dirty, 8);
        quint8 rgba[4] = {};
        assert(c->renderInfiniteTileToBuffer(rgba, 1, 1, x, y, 1));
        return qRgba(rgba[0], rgba[1], rgba[2], rgba[3]);
    };
    auto stamp = [&](int x, int y, QRgb col) {
        QVector<quint32> data(64 * 64, col);
        c->stampBitmap(x, y, 64, 64, data.constData());
        printf("%s after stamp %d %08x seq=%llu\n", host ? "host" : "peer", x, pixel(x + 1, y + 1), r->m_hostGlobalSeq);
        assert(pixel(x + 1, y + 1) == col);
    };
    if (host) {
        c->m_collabActive = false;
        stamp(-100000, -100000, qRgb(255, 0, 0));
        // Keep the stream larger than the kernel send buffer even after compression.
        std::mt19937 random(0);
        QVector<quint32> noisy(512 * 512);
        for (auto &v : noisy)
            v = random() | 0xff000000;
        c->stampBitmap(90000, 90000, 512, 512, noisy.constData());
        c->m_collabActive = true;
    }
    R::enqueueFrameToConn(con, r->buildHelloPacket(false));
    bool sent = false, ready = false, retried = false, crossed = false;
    int step = 0;
    int chunks = 0;
    for (int n = 0; n < 12000; ++n) {
        if (R::flushSocketTx(con) < 0)
            break;
        std::vector<QByteArray> frames;
        auto rc = R::drainSocketFrames(fd, con.rx, frames);
        for (auto &fr : frames) {
            if (quint8(fr[0]) == MsgSnapshotChunk)
                ++chunks;
            r->dispatchIncomingFrame(other, std::move(fr));
        }
        c->collabDrainInbound();
        auto events = c->collabPollEventsJson();
        if (events.contains("snapshot_error")) {
            printf("%s\n", qPrintable(events));
            abort();
        }
        if (host && retried && !sent && con.encodingSnapshot) {
            puts("host editing during snapshot encoding");
            stamp(100000, -100000, qRgb(0, 255, 0));
            sent = true;
        }
        if (!retried && ((host && con.nextChunk >= 5) || (!host && rc < 0))) {
            printf("%s interrupted at %d chunks\n", host ? "host" : "peer", host ? int(con.nextChunk) : chunks);
            close(fd);
            fd = backup;
            con = R::SocketPeerConn{};
            con.fd = fd;
            con.handshakeDone = true;
            con.waitingHello = host;
            r->queueDisconnect(other);
            c->collabDrainInbound();
            assert(!r->m_incomingSnapshot.sink);
            assert(fcntl(fd, F_SETFL, O_NONBLOCK) == 0);
            R::enqueueFrameToConn(con, r->buildHelloPacket(false));
            if (host) {
                // Simulate a third artist already drawing when the peer rejoins.
                QString brush;
                QByteArray preset;
                r->serializeCurrentPreset(brush, preset);
                assert(!brush.isEmpty());
                r->handleStrokeBegin("third", 7, c->layerUuid(c->m_currentLayer), brush, 1337u, qRgb(0, 0, 255), 24, 1,
                                     0, -620, 770, 1, 0, 0, 0);
            }
            retried = true;
            chunks = 0;
            continue;
        }
        // Finish the third artist's stroke before the last snapshot chunk leaves.
        if (host && retried && !crossed && con.source && con.nextChunk > 0) {
            QByteArray msg = packMsgHeader(MsgStrokeCommit);
            QDataStream ds(&msg, QIODevice::Append);
            ds.setByteOrder(QDataStream::LittleEndian);
            ds.setFloatingPointPrecision(QDataStream::SinglePrecision);
            writeUtf8(ds, "third");
            ds << quint32(7) << quint32(2);
            for (float x : {-620.f, -550.f})
                ds << x << 770.f << 1.f << 0.f << 0.f << 0.f << 0.f;
            r->handleInboundPacket({"third", msg, false});
            printf("host streaming at chunk %u, size=%u\n", con.nextChunk, con.source->size);
            printf("host cross commit %08x seq=%llu\n", pixel(-600, 770), r->m_hostGlobalSeq);
            assert(qBlue(pixel(-600, 770)) > qRed(pixel(-600, 770)));
            crossed = true;
        }
        if (!host && r->m_hasLoadedSnapshot && !ready) {
            assert(c->isInfiniteCanvas());
            assert(!c->m_fillPreview.active && r->m_myUndoSteps.isEmpty() && !r->canUndo());
            assert(r->m_nextLocalOpId == 42);
            printf("peer loaded %d chunks at seq=%llu\n", chunks, r->m_lastAppliedSeq.load());
            assert(chunks > 2);
            assert(pixel(-99999, -99999) == qRgb(255, 0, 0));
            ready = true;
        }
        if (!host && ready && r->m_lastAppliedSeq.load() >= 2 && step == 0 && r->m_remoteStrokes.isEmpty()) {
            printf("peer after catch-up %08x\n", pixel(100001, -99999));
            assert(pixel(100001, -99999) == qRgb(0, 255, 0));
            printf("peer cross commit %08x\n", pixel(-600, 770));
            assert(qBlue(pixel(-600, 770)) > qRed(pixel(-600, 770)));
            stamp(-100000, 100000, qRgb(0, 0, 255));
            assert(R::flushSocketTx(con) == 0);
            step = 1;
        } else if (!host && step == 1 && r->m_lastAppliedSeq.load() >= 3) {
            printf("peer undo\n");
            assert(c->collabUndo());
            assert(pixel(-99999, 100001) == qRgb(255, 255, 255));
            step = 2;
        } else if (!host && step == 2 && r->m_lastAppliedSeq.load() >= 4) {
            printf("peer redo\n");
            assert(c->collabRedo());
            assert(pixel(-99999, 100001) == qRgb(0, 0, 255));
            assert(R::flushSocketTx(con) == 0);
            struct rusage ru;
            getrusage(RUSAGE_SELF, &ru);
            printf("peer peak RSS %ld KiB\n", ru.ru_maxrss);
            // Wait for the host to echo the redo after checking its local pixels.
            step = 3;
        } else if (!host && step == 3 && r->m_lastAppliedSeq.load() >= 5) {
            _exit(0);
        }
        if (host && sent && r->m_hostGlobalSeq >= 3 && step == 0) {
            printf("host after reverse %08x\n", pixel(-99999, 100001));
            assert(pixel(-99999, 100001) == qRgb(0, 0, 255));
            step = 1;
        } else if (host && step == 1 && r->m_hostGlobalSeq >= 4) {
            printf("host received undo, %08x\n", pixel(-99999, 100001));
            assert(pixel(-99999, 100001) == qRgb(255, 255, 255));
            step = 2;
        } else if (host && step == 2 && r->m_hostGlobalSeq >= 5) {
            printf("host received redo, %08x\n", pixel(-99999, 100001));
            assert(pixel(-99999, 100001) == qRgb(0, 0, 255));
            assert(R::flushSocketTx(con) == 0);
            struct rusage ru;
            getrusage(RUSAGE_SELF, &ru);
            printf("host peak RSS %ld KiB\n", ru.ru_maxrss);
            return;
        }
        if (rc < 0)
            break;
        usleep(host ? 1000 : 3000);
    }
    fprintf(stderr, "%s timeout sent=%d loaded=%d seq=%llu chunks=%d\n", host ? "host" : "peer", sent, ready,
            r->m_lastAppliedSeq.load(), chunks);
    _exit(2);
}
int main()
{
    int fds[2];
    assert(socketpair(AF_UNIX, SOCK_STREAM, 0, fds) == 0);
    int extra[2];
    assert(socketpair(AF_UNIX, SOCK_STREAM, 0, extra) == 0);
    int child = fork();
    assert(child >= 0);
    if (child == 0) {
        close(fds[0]);
        close(extra[0]);
        side(fds[1], false, extra[1]);
        _exit(0);
    }
    close(fds[1]);
    close(extra[1]);
    side(fds[0], true, extra[0]);
    int st;
    assert(waitpid(child, &st, 0) == child);
    assert(st == 0);
    puts("PASS two-process sparse join, interrupted, restarted, reverse edit + undo/redo");
    _exit(0);
}
