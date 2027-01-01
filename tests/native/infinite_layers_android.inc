// SPDX-License-Identifier: GPL-3.0-or-later
// In engine order the top child and the next sibling both follow the subtree.
// Check depth and identity as well as the insertion index.
static void checkGroupInsertion(ReverieCore *engine)
{
    for (bool infinite : {false, true}) {
        assert(engine->newDocument(320, 240, infinite));
        engine->setCurrentLayer(1);
        assert(engine->addGroupLayer("outer") == 2);
        assert(engine->addGroupLayer("inner") == 3);
        const quint64 id = engine->layerId(3);
        assert(engine->addLayer("first") == 4);
        const quint64 first = engine->layerId(4);

        engine->setCurrentLayer(3);
        assert(engine->addLayerWithType("top", ReverieCore::LayerTypePaint, 0, {id, false}));
        assert(engine->currentLayerIndex() == 5 && engine->layerDepth(5) == 2);
        assert(engine->layerId(4) == first);

        engine->setCurrentLayer(3);
        assert(engine->addLayerWithType("sibling", ReverieCore::LayerTypeGroup, 0, {id, true}));
        assert(engine->currentLayerIndex() == 6 && engine->layerDepth(6) == 1);
        engine->undo();
        assert(engine->layerCount() == 6 && engine->layerId(4) == first);
        engine->redo();
        assert(engine->layerCount() == 7 && engine->layerIsGroup(6) && engine->layerDepth(6) == 1);

        engine->setCurrentLayer(6);
        assert(engine->addLayerWithType("stale", ReverieCore::LayerTypePaint, 0, {id, true}));
        assert(engine->layerDepth(7) == 2);
    }
    std::puts("PASS expanded and collapsed group insertion, undo and stale group identity");
}

// A stamp is a snapshot of the document. Its position must not depend on selection or group depth.
static void checkStampPlacement(ReverieCore *engine)
{
    for (bool infinite : {false, true}) {
        assert(engine->newDocument(320, 240, infinite));
        engine->setCurrentLayer(1);
        assert(engine->addGroupLayer("outer") == 2);
        assert(engine->addGroupLayer("inner") == 3);
        assert(engine->addLayer("paint") == 4);
        const quint64 paint = engine->layerId(4);
        const quint64 outer = engine->layerId(2);
        for (int selected : {2, 3, 4, 1}) {
            engine->setCurrentLayer(selected);
            const int stamp = engine->stampVisibleLayers();
            assert(stamp == 5 && engine->currentLayerIndex() == stamp);
            assert(engine->layerDepth(stamp) == 0 && !engine->layerIsGroup(stamp));
            assert(engine->layerId(2) == outer && engine->layerId(4) == paint);
            assert(engine->layerDepth(4) == 2);
            const quint64 id = engine->layerId(stamp);
            engine->undo();
            assert(engine->layerCount() == 5 && engine->layerId(4) == paint);
            engine->redo();
            assert(engine->layerCount() == 6 && engine->layerId(5) == id && engine->layerDepth(5) == 0);
            engine->undo();
        }
    }
    std::puts("PASS top-level stamp above nested groups, children and lower layers, undo and redo");
}

// Sample the source islands rather than the document's original rectangle.
static void checkInfiniteLayers(ReverieCore *engine)
{
    checkGroupInsertion(engine);
    checkStampPlacement(engine);
    constexpr int left = -4200, right = 4711;
    constexpr QRgb red = qRgb(255, 0, 0), blue = qRgb(0, 0, 255), white = qRgb(255, 255, 255);
    const auto reset = [&] {
        assert(engine->newDocument(320, 240, true));
        engine->setCurrentLayer(1);
    };
    const auto mark = [&](int x, int y, QRgb color) {
        const QVector<QRgb> pixels(16 * 16, color);
        engine->stampBitmap(x, y, 16, 16, pixels.constData());
    };
    const auto islands = [&] {
        mark(left, left, red);
        mark(right, right, blue);
    };
    const auto pixel = [&](int x, int y) {
        QRect dirty[8];
        engine->beginTileFrame(dirty, 8);
        quint8 data[4] = {};
        assert(engine->renderInfiniteTileToBuffer(data, 1, 1, x, y, 1));
        return qRgba(data[0], data[1], data[2], data[3]);
    };
    const auto check = [&](QRgb a, QRgb b) {
        assert(pixel(left, left) == a);
        assert(pixel(right, right) == b);
    };

    reset();
    islands();
    assert(engine->stampVisibleLayers() == 2);
    engine->setLayerVisible(1, false);
    check(red, blue);
    engine->setLayerVisible(0, false);
    assert(pixel(left - 1, left) == 0);
    engine->flipLayerHorizontal(2);
    assert(pixel(right, left) == red && pixel(left, right) == blue);
    engine->undo();
    check(red, blue);
    engine->redo();
    assert(pixel(right, left) == red && pixel(left, right) == blue);
    engine->flipCanvasVertical();
    assert(pixel(right, 239 - left) == red && pixel(left, 239 - right) == blue);
    engine->undo();
    assert(pixel(right, left) == red && pixel(left, right) == blue);
    std::puts("PASS sparse stamp, layer and canvas mirrors, undo and redo");

    reset();
    islands();
    assert(engine->addMaskToLayer(1, ReverieCore::MaskTypeTransparency));
    check(red, blue);
    assert(engine->invertMask(2));
    check(white, white);
    engine->undo();
    check(red, blue);
    engine->redo();
    check(white, white);
    assert(engine->applyMask(2));
    assert(engine->layerCount() == 2);
    check(white, white);
    engine->undo();
    assert(engine->layerCount() == 3);
    assert(engine->invertMask(2));
    check(red, blue);
    std::puts("PASS sparse mask default, inversion, apply and undo");

    // A mask occupies its own row between the paint layers. The merge must
    // target the host, apply each mask separately, and undo in a single step.
    const auto mergeMasked = [&](bool infinite, int inverted) {
        assert(engine->newDocument(320, 240, infinite));
        engine->setCurrentLayer(1);
        const int x = infinite ? left : 30;
        const int y = infinite ? right : 170;
        mark(x, x, red);
        assert(engine->addMaskToLayer(1, ReverieCore::MaskTypeTransparency));
        if (inverted == 1) assert(engine->invertMask(2));
        engine->setCurrentLayer(1);
        const int upper = engine->addLayer(QStringLiteral("upper"));
        assert(upper == 3);
        engine->setCurrentLayer(upper);
        mark(y, y, blue);
        assert(engine->addMaskToLayer(upper, ReverieCore::MaskTypeTransparency));
        if (inverted == 2) assert(engine->invertMask(upper + 1));
        const auto verify = [&](int layers) {
            assert(engine->layerCount() == layers);
            const auto a = inverted == 1 ? white : red;
            const auto b = inverted == 2 ? white : blue;
            if (infinite) {
                check(a, b);
            } else {
                const auto comp = engine->renderMergedQImage();
                assert(comp.pixel(x, x) == a && comp.pixel(y, y) == b);
            }
        };
        verify(5);
        assert(engine->mergeDown(upper));
        assert(engine->currentLayerIndex() == 1);
        verify(2);
        engine->undo();
        verify(5);
        engine->redo();
        verify(2);
    };
    for (int inverted : {0, 1, 2}) {
        mergeMasked(true, inverted);
        mergeMasked(false, inverted);
    }
    std::puts("PASS merge two masked layers on infinite and fixed canvas, undo and redo");

    const auto addStyle = [&] {
        assert(engine->addLayerWithType(QStringLiteral("style"), ReverieCore::NodeTypeStroke));
        assert(engine->setLayerStrokeParams(engine->currentLayerIndex(), 8, 0xff00ff00, 0, 100));
        islands();
    };
    reset();
    addStyle();
    engine->setLayerOpacity(2, 0.5);
    const QRgb original = pixel(left, left);
    const QRgb outline = pixel(right - 4, right + 4);
    assert(original != white && outline != white);
    assert(engine->rasterizeLayerStroke(2));
    assert(pixel(left, left) == original && pixel(right - 4, right + 4) == outline);
    engine->undo();
    assert(engine->isLayerStroke(2));
    assert(engine->mergeDown(2));
    assert(pixel(left, left) == original && pixel(right - 4, right + 4) == outline);
    reset();
    assert(engine->addGroupLayer(QStringLiteral("group")) == 2);
    addStyle();
    assert(engine->layerDepth(3) == 1);
    assert(engine->flattenGroup(2));
    check(red, blue);
    assert(pixel(right - 4, right + 4) == qRgb(0, 255, 0));
    const auto path = QStringLiteral("sparse-layers.revp");
    assert(engine->saveRevp(path));
    reset();
    assert(engine->loadRevp(path));
    check(red, blue);
    assert(pixel(right - 4, right + 4) == qRgb(0, 255, 0));
    std::puts("PASS sparse outline opacity, rasterization, merge, flattened group and REVP");
}
