// SPDX-License-Identifier: GPL-3.0-or-later
// Android shell smoke test. Run inside an isolated writable directory with packaged libraries.
#include "ReverieCore.h"
#include "ReverieCoreInstance.h"
#include <QFile>
#include <QBuffer>
#include <QImage>
#include <QCoreApplication>
#include <cassert>
#include <cstdio>
#include <cstdlib>

// The standalone test has no Java VM. Isolate Android path and translation lookups.
#include <QDir>
#include <QStandardPaths>
QString QStandardPaths::writableLocation(StandardLocation) { return QDir::currentPath(); }
class KCatalog {
public:
    static QString catalogLocaleDir(const QByteArray &, const QString &);
};
QString KCatalog::catalogLocaleDir(const QByteArray &, const QString &) { return {}; }

#include "infinite_undo_android.inc"
#include "infinite_layers_android.inc"
#include "infinite_edit_android.inc"
#include "infinite_export_android.inc"
#include "infinite_tools_android.inc"

// Check both the partially painted stamp and the empty area left by undo.
static void checkTileRegion(ReverieCore *engine)
{
    constexpr int w = 37, h = 29;
    const QRect region(3, 5, 23, 13);
    for (int sample : {1, 2, 4, 64}) {
        const int x = -100000 - 11 * sample, y = -100000 - 8 * sample;
        QVector<quint32> full(w * h), partial(w * h, 0x71717171);
        auto *dst = reinterpret_cast<quint8 *>(partial.data());
        assert(engine->renderInfiniteTileToBuffer(reinterpret_cast<quint8 *>(full.data()), w, h, x, y, sample));
        assert(!engine->renderInfiniteTileRegion(dst, w, h, x, y, sample, QRect(w - 1, 0, 2, 1)));
        assert(!engine->renderInfiniteTileRegion(dst, w, h, x, y, sample, QRect()));
        assert(engine->renderInfiniteTileRegion(dst, w, h, x, y, sample, region));
        for (int i = 0; i < w * h; ++i) {
            assert(partial[i] == (region.contains(i % w, i / w) ? full[i] : 0x71717171u));
        }
    }
}

// Once a segment is published, neither a new dab nor a change in preview scale
// may clear it. Sample both sides of the negative tile seam before pen-up.
static void checkLiveTiles(ReverieCore *engine)
{
    assert(engine->newDocument(320, 240, true));
    assert(engine->loadBrushPresetFile(QDir::current().absoluteFilePath(QStringLiteral("Basic_circle.kpp"))));
    engine->setBrushColor(QColor(Qt::blue));
    engine->setBrushSize(32);
    QRect dirty[8];
    engine->beginTileFrame(dirty, 8);
    const auto check = [&](int x, int scale) {
        quint8 data[16 * 16 * 4] = {};
        assert(engine->renderInfiniteTileToBuffer(data, 16, 16, x - 8 * scale, -64 - 8 * scale, scale));
        const auto *center = data + (8 * 16 + 8) * 4;
        assert(center[2] > center[0]);
    };
    engine->touchStrokeStart(-600, -64, 1);
    for (int i = 1; i <= 24; ++i) {
        engine->touchStrokeMove(-600 + 32 * i, -64, 1);
        engine->flushStrokeBatch();
        engine->beginTileFrame(dirty, 8);
        if (i >= 6) {
            check(-520, 1);
            check(-504, 2);
            check(-520, 4);
        }
    }
    engine->touchStrokeEnd();
    engine->beginTileFrame(dirty, 8);
    check(-520, 1);
    check(-504, 2);
    check(10, 4);
    std::puts("PASS live stroke across tiles and zoom levels");
}

int main()
{
    QCoreApplication::setApplicationVersion(QStringLiteral("1"));
    QCoreApplication::setApplicationName(QStringLiteral("infinite-test"));
    auto *engine = core();
    assert(engine->newDocument(3200, 2400, false));
    engine->setBrushSize(1350);
    engine->setLiquifyBrushSize(1420);
    assert(engine->brushSize() == 1350);
    assert(engine->liquifyBrushSize() == 1420);
    assert(engine->newDocument(320, 240, true));
    assert(engine->brushSize() == 1000);
    assert(engine->liquifyBrushSize() == 1000);
    engine->setLiquifyBrushSize(2000);
    assert(engine->liquifyBrushSize() == 1000);
    engine->setLiquifyBrushSize(72);
    assert(engine->liquifyBrushSize() == 72);
    engine->setBrushSize(2500);
    assert(engine->brushSize() == 1000);
    engine->setBrushSize(12);
    assert(engine->brushSize() == 12);
    std::puts("PASS infinite brush cap on document switch and size change");
    const auto pixel = [engine](int x, int y, int sample = 1) {
        QRect dirty[8];
        engine->beginTileFrame(dirty, 8);
        quint8 rgba[4] = {};
        assert(engine->renderInfiniteTileToBuffer(rgba, 1, 1, x, y, sample));
        return qRgba(rgba[0], rgba[1], rgba[2], rgba[3]);
    };
    assert(pixel(-128, -128) == qRgb(255, 255, 255));
    QVector<quint32> red(64 * 64, qRgb(255, 0, 0));
    engine->stampBitmap(-100000, -100000, 64, 64, red.constData());
    assert(pixel(-99999, -99999) == red[0]);
    assert(pixel(-100000, -100000, 64) == red[0]);
    checkTileRegion(engine);
    engine->undo();
    assert(pixel(-99999, -99999) == qRgb(255, 255, 255));
    checkTileRegion(engine);
    std::puts("PASS partial tile rendering and undo at 1x/2x/4x/64x");
    engine->redo();
    assert(pixel(-99999, -99999) == red[0]);
    engine->stampBitmap(99999, 99999, 64, 64, red.constData());
    assert(pixel(100000, 100000) == red[0]);
    assert(engine->loadBrushPresetFile(QDir::current().absoluteFilePath(QStringLiteral("Basic_circle.kpp"))));
    engine->setBrushColor(QColor(Qt::blue));
    engine->setBrushSize(24);
    engine->touchStrokeStart(-620, 770, 1);
    engine->touchStrokeMove(-550, 770, 1);
    engine->touchStrokeEnd();
    const auto ink = pixel(-600, 770);
    std::printf("brush=%08x\n", ink);
    assert(qBlue(ink) > qRed(ink));
    for (int i = 0; i < 10; ++i) {
        engine->undo();
        engine->undo();
        assert(pixel(-600, 770) == qRgb(255, 255, 255));
        engine->redo();
        engine->redo();
        assert(pixel(-600, 770) == ink && pixel(100000, 100000) == red[0]);
    }
    std::puts("PASS repeated brush and stamp undo/redo preserve ink");
    const auto path = QStringLiteral("sparse-test.revp");
    assert(engine->saveRevp(path));
    const auto bytes = QFile(path).size();
    assert(bytes > 0 && bytes < 1024 * 1024);
    assert(engine->newDocument(320, 240, false));
    assert(!engine->isInfiniteCanvas());
    assert(engine->loadRevp(path));
    assert(engine->isInfiniteCanvas());
    assert(pixel(-99999, -99999) == red[0]);
    assert(pixel(100000, 100000) == red[0]);
    assert(pixel(-600, 770) == ink);
    assert(pixel(0, 0) == qRgb(255, 255, 255));
    assert(engine->pickColorAt(-99999, -99999) == QStringLiteral("#ff0000"));
    std::printf("PASS sparse round trip, undo, redo, pick and display. %lld bytes\n", (long long)bytes);
    checkInfiniteUndo(engine);
    checkLiveTiles(engine);
    // A capped brush at a distant, negative tile seam must still paint and undo at all zooms.
    engine->setBrushSize(1800);
    assert(engine->brushSize() == 1000);
    engine->touchStrokeStart(-4608, -1024, 1);
    engine->touchStrokeMove(-3584, -1024, 1);
    engine->touchStrokeEnd();
    const auto checkWideStroke = [&](bool painted) {
        for (int sample : {1, 4, 8}) {
            for (int x : {-4104, -4096}) {
                const auto color = pixel(x, -1024, sample);
                assert(painted ? qBlue(color) > qRed(color) : color == qRgb(255, 255, 255));
            }
            assert(pixel(-4096, -1624, sample) == qRgb(255, 255, 255));
        }
    };
    checkWideStroke(true);
    engine->undo();
    checkWideStroke(false);
    engine->redo();
    checkWideStroke(true);
    std::puts("PASS capped brush footprint across a negative seam, undo and redo");
#include "infinite_fill_android.inc"
    checkInfiniteLayers(engine);
    checkInfiniteEdit(engine);
    checkInfiniteExport(engine);
    checkInfiniteVector(engine);
    checkInfiniteLiquify(engine);
    checkInfiniteSelectionTools(engine);
    std::fflush(stdout);
    std::_Exit(0);
}
