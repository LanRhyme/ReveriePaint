// SPDX-License-Identifier: GPL-3.0-or-later
// An unconditional read can hide stale display tiles. Check the invalidation as well as the pixel.
static void checkInfiniteUndo(ReverieCore *engine)
{
    assert(engine->newDocument(320, 240, true));
    assert(engine->loadBrushPresetFile(QDir::current().absoluteFilePath(QStringLiteral("Basic_circle.kpp"))));
    engine->setBrushColor(QColor(Qt::blue));
    engine->setBrushSize(24);
    QRect dirty[32];
    engine->beginTileFrame(dirty, 32);
    bool valid = true;
    const auto check = [&](const char *phase, int x, int y, bool painted) {
        const int count = engine->beginTileFrame(dirty, 32);
        bool invalidated = false;
        for (int i = 0; i < count; ++i) invalidated |= dirty[i].contains(x, y);
        quint8 rgba[4] = {};
        assert(engine->renderInfiniteTileToBuffer(rgba, 1, 1, x, y, 1));
        const QRgb pixel = qRgba(rgba[0], rgba[1], rgba[2], rgba[3]);
        const bool correct = painted ? qBlue(pixel) > qRed(pixel) : pixel == qRgb(255, 255, 255);
        if (!invalidated || !correct) {
            std::fprintf(stderr, "%s (%d,%d) pixel=%08x dirty=%d", phase, x, y, pixel, count);
            for (int i = 0; i < count; ++i) {
                const QRect &r = dirty[i];
                std::fprintf(stderr, " [%d,%d %dx%d]", r.x(), r.y(), r.width(), r.height());
            }
            std::fprintf(stderr, "\n");
            valid = false;
        }
    };
    const auto stroke = [&](int x, int y, int length) {
        engine->touchStrokeStart(x, y, 1);
        engine->touchStrokeMove(x + length, y, 1);
        engine->touchStrokeEnd();
        check("draw", x + 20, y, true);
        engine->undo();
        check("undo", x + 20, y, false);
        engine->redo();
        check("redo", x + 20, y, true);
    };
    stroke(32, 40, 70);          // inside the initial frame
    stroke(-620, 770, 70);       // entirely outside
    stroke(1310, -615, 70);      // opposite quadrant
    stroke(-700, 120, 800);      // crosses the left edge and multiple display tiles
    assert(valid);
    std::puts("PASS infinite undo/redo pixels and dirty regions");
}
