// SPDX-License-Identifier: GPL-3.0-or-later
#include "VectorInk.h"

static bool infiniteDirtyAt(ReverieCore *e, int x, int y)
{
    QRect dirty[8];
    const int count = e->beginTileFrame(dirty, 8);
    for (int i = 0; i < count; ++i) {
        if (dirty[i].contains(x, y)) return true;
    }
    return false;
}

static QRgb infinitePixel(ReverieCore *e, int x, int y)
{
    QRect dirty[8];
    e->beginTileFrame(dirty, 8);
    quint8 rgba[4] = {};
    assert(e->renderInfiniteTileToBuffer(rgba, 1, 1, x, y, 1));
    return qRgba(rgba[0], rgba[1], rgba[2], rgba[3]);
}

static void checkInfiniteVector(ReverieCore *e)
{
    using namespace reverie::ink;
    constexpr QRgb blue = qRgb(0, 0, 255), white = qRgb(255, 255, 255);
    const float line[] = {-552, -128, 1, 0, 0, 0, 0, -472, -128, 1, 0, 0, 0, 25};
    const float eraser[] = {-512, -128, 1, 0, 0, 0, 0};
    const auto reset = [&](bool infinite) {
        assert(e->newDocument(320, 240, infinite));
        assert(e->loadBrushPresetFile(QDir::current().absoluteFilePath(QStringLiteral("Basic_circle.kpp"))));
        e->setBrushSize(16);
        assert(e->addLayerWithType(QStringLiteral("ink"), ReverieCore::LayerTypeVector));
        e->setCurrentLayer(2);
        assert(e->layerNodeType(2) == ReverieCore::NodeTypeVector);
    };
    reset(false);
    assert(!e->editVectorInk(2, Draw, line, 2, 16, blue, 8));
    reset(true);
    const auto id = e->layerId(2);
    const float outside[] = {131072, -128, 1, 0, 0, 0, 0};
    assert(!e->editVectorInk(2, Draw, outside, 1, 16, blue, 8));
    assert(!e->previewVectorInk(id, 1, outside, 0, 1, 16, blue, Draw, 8));
    assert(infinitePixel(e, -512, -128) == white);
    assert(e->previewVectorInk(id, 1, line, 0, 2, 16, blue, Draw, 8));
    assert(infiniteDirtyAt(e, -512, -128));
    assert(infinitePixel(e, -512, -128) == blue);
    e->cancelVectorPreview(1);
    assert(infinitePixel(e, -512, -128) == white);
    assert(e->previewVectorInk(id, 2, line, 0, 2, 16, blue, Draw, 8));
    assert(e->editVectorInk(2, Draw, line, 2, 16, blue, 8, 2));
    assert(infinitePixel(e, -512, -128) == blue);
    assert(e->previewVectorInk(id, 3, eraser, 0, 1, 24, blue, Erase, 12));
    assert(infinitePixel(e, -512, -128) == white);
    assert(e->editVectorInk(2, Erase, eraser, 1, 24, blue, 12, 3));
    assert(infinitePixel(e, -512, -128) == white && infinitePixel(e, -540, -128) == blue);
    e->undo();
    assert(infinitePixel(e, -512, -128) == blue);
    e->redo();
    assert(infinitePixel(e, -512, -128) == white);
    e->undo();
    const float cut[] = {-512, -150, 1, 0, 0, 0, 0, -512, -110, 1, 0, 0, 0, 25};
    assert(e->previewVectorInk(id, 4, cut, 0, 2, 16, blue, Trim, 5));
    assert(infinitePixel(e, -540, -128) == white);
    assert(e->editVectorInk(2, Trim, cut, 2, 16, blue, 5, 4));
    assert(infinitePixel(e, -540, -128) == white);
    e->undo();
    assert(infinitePixel(e, -540, -128) == blue);
    // Selection and transform must update the vector geometry and clear the old raster cache together.
    e->selectShape(0, -528, -144, -496, -112);
    assert(e->applyTransformLayers({2}, 1, 1, 0, 0, 0, 100512, 100128));
    e->clearSelection();
    assert(infinitePixel(e, -512, -128) == white && infinitePixel(e, -540, -128) == blue);
    assert(infinitePixel(e, 100000, 100000) == blue);
    const auto path = QStringLiteral("infinite-vector.revp");
    assert(e->saveRevp(path) && e->loadRevp(path));
    e->setCurrentLayer(2);
    assert(e->layerNodeType(2) == ReverieCore::NodeTypeVector && infinitePixel(e, 100000, 100000) == blue);
    e->lassoClear({{99995, 99990}, {100005, 99990}, {100005, 100010}, {99995, 100010}});
    assert(infinitePixel(e, 100000, 100000) == white && infinitePixel(e, -540, -128) == blue);
    e->undo();
    assert(infinitePixel(e, 100000, 100000) == blue);
    std::puts("PASS infinite vector preview, erase, selection, sparse move, REVP and lasso clear");
}

static void checkInfiniteLiquify(ReverieCore *e)
{
    constexpr QRgb red = qRgb(255, 0, 0), white = qRgb(255, 255, 255);
    const QVector<quint32> ink(16 * 20, red);
    const auto stamp = [&](int x, int y) { e->stampBitmap(x - 16, y - 10, 16, 20, ink.constData()); };
    assert(e->newDocument(320, 240, true));
    e->setLiquifyProfile(true, .5);
    e->setLiquifyPreviewHostDrawMode(1);
    e->setLiquifyBrushSize(96);
    stamp(-10, -10);
    stamp(100000, 100000);
    e->liquifyBegin();
    assert(!e->liquifyFieldSource(0, 0, 320, 240));
    e->liquifyAt(-10, -10, 100000, 100000, 1, 0);
    assert(infinitePixel(e, 2, -10) == white);
    e->liquifyAt(-10, -10, 14, -10, 1, 0);
    assert(infiniteDirtyAt(e, 2, -10));
    assert(infinitePixel(e, 2, -10) == red);
    e->liquifyCancel();
    assert(infinitePixel(e, 2, -10) == white);
    e->liquifyBegin();
    e->liquifyAt(-10, -10, 14, -10, 1, 0);
    e->liquifyAt(100000, 100000, 100024, 100000, 1, 0);
    e->liquifyEnd();
    assert(infinitePixel(e, 2, -10) == red && infinitePixel(e, 100012, 100000) == red);
    e->undo();
    assert(infinitePixel(e, 2, -10) == white && infinitePixel(e, 100012, 100000) == white);
    e->redo();
    assert(infinitePixel(e, 2, -10) == red && infinitePixel(e, 100012, 100000) == red);

    // Exceed the single-block budget with an off-grid negative top-left.
    stamp(-512, -128);
    e->selectShape(0, -530, -139, -490, -128);
    e->setLiquifyBrushSize(420);
    e->liquifyAt(-512, -128, -488, -128, 1, 0);
    assert(infinitePixel(e, -500, -132) == red && infinitePixel(e, -500, -124) == white);
    e->setLiquifyPreviewHostDrawMode(-1);
    std::puts("PASS signed liquify live tile, cancel, remote dabs, undo/redo and selected writeback");
}

static void checkInfiniteSelectionTools(ReverieCore *e)
{
    assert(e->newDocument(320, 240, true));
    const QVector<quint32> ink(16 * 16, qRgb(255, 0, 0));
    e->stampBitmap(-520, -64, 16, 16, ink.constData());
    e->stampBitmap(640, 400, 16, 16, ink.constData());
    const auto selected = [&](int x, int y) {
        quint8 a = 0;
        if (auto mask = e->currentSelectionPixelSelection()) mask->readBytes(&a, x, y, 1, 1);
        return a != 0;
    };
    e->setSelectionMode(ReverieCore::SelReplace);
    assert(e->magneticLasso({-520, -64}, {-505, -64}, 4).size() > 2);
    e->selectContiguousAt(-512, -56, 10, ReverieCore::SampleAll);
    assert(selected(-512, -56) && !selected(-524, -56) && !selected(648, 408));
    e->applySelectionModifiers(5, 0, 0);
    assert(selected(-524, -56));
    e->applySelectionModifiers(0, 0, 0);
    assert(!selected(-524, -56));
    assert(!e->beginSelectionPreview(false, -131073, -56, 10, ReverieCore::SampleAll));
    assert(selected(-512, -56));
    assert(e->beginSelectionPreview(true, 648, 408, 10, ReverieCore::SampleCurrent));
    e->updateSelectionPreview(18);
    assert(selected(-512, -56) && selected(648, 408));
    e->cancelSelectionPreview();
    assert(selected(-512, -56) && !selected(648, 408));
    e->selectSimilarAt(648, 408, 10, ReverieCore::SampleCurrent);
    assert(selected(-512, -56) && selected(648, 408));
    e->undo();
    assert(selected(-512, -56) && !selected(648, 408));
    e->setSelectionMode(ReverieCore::SelAdd);
    e->selectShape(0, 100000, 100000, 100016, 100016);
    e->setSelectionMode(ReverieCore::SelReplace);
    e->applySelectionModifiers(3, 2, 1);
    assert(selected(-512, -56) && selected(100008, 100008) && !selected(0, 0));
    e->setNextFillViewport(QRect(-1604, 500, 180, 80));
    e->selectContiguousAt(-1550, 510, 10, ReverieCore::SampleCurrent);
    assert(selected(-1550, 510) && !selected(-1550, 499) && !selected(-512, -56));
    e->clearSelection();
    e->setBrushColor(QColor(Qt::blue));
    e->setBrushOpacity(1);
    const QVector<QPoint> box{{-650, -72}, {-610, -72}, {-610, -40}, {-650, -40}};
    assert(infinitePixel(e, -630, -56) == qRgb(255, 255, 255));
    e->lassoFill(box);
    assert(infiniteDirtyAt(e, -630, -56));
    assert(infinitePixel(e, -630, -56) == qRgb(0, 0, 255));
    e->lassoClear(box);
    assert(infiniteDirtyAt(e, -630, -56));
    assert(infinitePixel(e, -630, -56) == qRgb(255, 255, 255));
    std::puts("PASS signed magic wand, similar colour, modifiers, cancellation, viewport and raster lasso");
}
