// SPDX-License-Identifier: GPL-3.0-or-later
#include <kis_pixel_selection.h>

static void checkInfiniteEdit(ReverieCore *e)
{
    auto pixel = [&](int x, int y) {
        QRect dirty[8];
        e->beginTileFrame(dirty, 8);
        quint8 rgba[4] = {};
        assert(e->renderInfiniteTileToBuffer(rgba, 1, 1, x, y, 1));
        return qRgba(rgba[0], rgba[1], rgba[2], rgba[3]);
    };
    const quint32 red = qRgb(255, 0, 0), blue = qRgb(0, 0, 255), white = qRgb(255, 255, 255);
    const auto reset = [&]() {
        assert(e->newDocument(320, 240, true));
        QVector<quint32> ink(16 * 16, red);
        e->stampBitmap(-600, -130, 16, 16, ink.constData());
        ink.fill(blue);
        e->stampBitmap(800, 419, 16, 16, ink.constData());
    };

    reset();
    assert((e->canvasClipboardCapabilities() & 3) == 3);
    assert(e->copyCanvasToClipboard(false));
    assert(e->pasteCanvasClipboard() == 2);
    e->setLayerVisible(1, false);
    assert(pixel(-595, -125) == red && pixel(805, 424) == blue);

    reset();
    assert(e->selectionFromLayer(1));
    assert(e->hasSelection());
    assert(e->copySelectionToNewLayer(false) == 2);
    e->clearSelection();
    e->setLayerVisible(1, false);
    assert(pixel(-595, -125) == red && pixel(805, 424) == blue);
    const auto area = e->transformPreviewArea({2}, false);
    QImage preview;
    assert(e->startTransformPreview({2}, &preview));
    assert(area.contains(-595, -125) && area.contains(805, 424));
    assert(preview.size() == area.size());
    assert(preview.pixel(QPoint(-595, -125) - area.topLeft()) == red);
    assert(preview.pixel(QPoint(805, 424) - area.topLeft()) == blue);
    assert(pixel(-595, -125) == white);
    e->cancelTransformPreview();
    assert(pixel(-595, -125) == red && pixel(805, 424) == blue);

    // A small selection used to move in place, changing the mask already held by undo.
    const auto checkSelectionHistory = [&](const auto &move, bool multi = false) {
        reset();
        if (multi) {
            assert(e->addLayer(QStringLiteral("upper")) == 2);
            e->setCurrentLayer(2);
            const QVector<quint32> ink(4 * 4, blue);
            e->stampBitmap(-610, -130, 4, 4, ink.constData());
        }
        e->selectShape(0, -620, -140, -570, -105);
        const auto check = [&](bool moved) {
            auto mask = e->currentSelectionPixelSelection();
            const QPoint offset = moved ? QPoint(77, 41) : QPoint();
            assert(mask && mask->selectedExactRect() == QRect(-620, -140, 50, 35).translated(offset));
            assert(pixel(-595, -125) == (moved ? white : red));
            assert(pixel(-518, -84) == (moved ? red : white));
            assert(pixel(805, 424) == blue);
            if (multi) {
                assert(pixel(-609, -129) == (moved ? white : blue));
                assert(pixel(-532, -88) == (moved ? blue : white));
            }
        };
        check(false);
        move();
        check(true);
        e->undo();
        check(false);
        e->redo();
        check(true);
    };
    checkSelectionHistory([&] { e->moveLayerContent(77, 41); });
    checkSelectionHistory([&] { e->moveLayerContentLayers({1, 2}, 77, 41); }, true);
    checkSelectionHistory([&] { assert(e->applyTransformLayers({1}, 1., 1., 0., 0., 0., 77., 41.)); });
    checkSelectionHistory([&] {
        const QVector<QPointF> from{{-620, -140}, {-570, -140}, {-570, -105}, {-620, -105}};
        QVector<QPointF> to;
        for (const auto &p : from) to << p + QPointF(77, 41);
        assert(e->applyWarpMeshTransformLayers({1}, from, to, -620, -140, 50, 35));
    });
    std::puts("PASS negative selection and pixels move, undo and redo together");

    reset();
    e->selectShape(0, -620, -140, -570, -105);
    assert(e->copyCanvasToClipboard(true));
    assert(pixel(-595, -125) == white && pixel(805, 424) == blue);
    e->clearSelection();
    QVector<int> bounds;
    assert(e->startClipboardTransformPreview(&preview, &bounds));
    assert(bounds == QVector<int>({-600, -130, 16, 16}));
    assert(preview.size() == QSize(16, 16) && preview.pixel(5, 5) == red);
    assert(e->applyTransformLayers({1}, 1., 1., 0., 0., 0., -20., 0.));
    assert(pixel(-615, -125) == red && pixel(805, 424) == blue);

    reset();
    QVector<quint32> ink(16 * 16, red);
    e->stampBitmap(-100000, 100000, 16, 16, ink.constData());
    assert(e->selectionFromLayer(1));
    assert(!e->selectionOutline().isEmpty());
    assert(e->copyCanvasToClipboard(false));
    assert(e->startTransformPreview({1}, &preview));
    assert(!preview.isNull() && preview.width() <= 2048 && preview.height() <= 2048);
    e->cancelTransformPreview();
    assert(pixel(-99995, 100005) == red && pixel(805, 424) == blue);
    assert(e->applyTransformLayers({1}, 1., 1., 0., 0., 0., 48., -64.));
    assert(pixel(-99947, 99941) == red && pixel(853, 360) == blue && pixel(805, 424) == white);
    e->undo();
    assert(pixel(-99995, 100005) == red && pixel(805, 424) == blue);
    assert(e->applyTransformLayers({1}, .5, .5, 0., 0., 0., 0., 0., 0., 0.));
    assert(pixel(-49997, 50003) == red && pixel(403, 213) == blue && pixel(805, 424) == white);
    std::puts("PASS sparse selection, clipboard, signed preview, cancellation, paste, undo and scale");
}
