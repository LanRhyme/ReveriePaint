// SPDX-License-Identifier: GPL-3.0-or-later
// Include in main() after the last document round trip, with engine and pixel(x, y) in scope.
{
    assert(engine->newDocument(320, 240, true));
    const auto paper = qRgb(255, 255, 255);
    const auto outline = qRgb(0, 0, 0);
    const auto paint = qRgb(0, 0, 255);
    const auto stamp = [&](int x, int y, int w, int h) {
        QVector<quint32> data(w * h, outline);
        engine->stampBitmap(x, y, w, h, data.constData());
    };
    // A closed contour spans negative coordinates and both edges of the initial canvas.
    stamp(-120, -60, 600, 8);
    stamp(-120, 110, 600, 8);
    stamp(-120, -60, 8, 178);
    stamp(472, -60, 8, 178);
    stamp(100000, 100000, 8, 8);
    stamp(-100000, -100000, 8, 8);
    engine->setBrushColor(QColor(Qt::blue));
    engine->setBrushOpacity(0.25);
    engine->setNextFillViewport(QRect(-100, -50, 200, 100));
    engine->floodFillAt(-40, -12, 16, ReverieCore::SampleAll);
    assert(pixel(-80, -32) == paint);
    assert(pixel(412, 57) == paint);
    assert(pixel(-163, 57) == paper);
    assert(pixel(474, 57) == outline);
    assert(pixel(100002, 100002) == outline);
    engine->undo();
    assert(pixel(-80, -32) == paper && pixel(412, 57) == paper);
    engine->redo();
    assert(pixel(-80, -32) == paint && pixel(412, 57) == paint);
    // Open paper fills only the requested world-space viewport. Preview cancellation restores it.
    const QRect window(-12000, 6100, 200, 160);
    engine->setNextFillViewport(window);
    assert(engine->beginFillPreview(-11900, 6160, 12, ReverieCore::SampleCurrent, 0, 0, 0, 0.5));
    engine->setBrushOpacity(0.75);
    engine->updateFillPreview(16);
    const auto preview = pixel(-11900, 6160);
    assert(qAbs(qRed(preview) - 128) <= 1 && qBlue(preview) == 255);
    assert(pixel(-12002, 6160) == paper);
    engine->cancelFillPreview();
    assert(pixel(-11900, 6160) == paper);
    engine->setNextFillViewport(window);
    engine->floodFillAt(-11900, 6160, 16, ReverieCore::SampleAll);
    assert(pixel(-11998, 6102) == paint && pixel(-11802, 6257) == paint);
    assert(pixel(-12002, 6160) == paper && pixel(-11797, 6160) == paper);
    engine->undo();
    assert(pixel(-11900, 6160) == paper);
    QImage tile(4, 4, QImage::Format_ARGB32);
    tile.fill(qRgb(255, 0, 0));
    QByteArray png;
    QBuffer encoded(&png);
    assert(encoded.open(QIODevice::WriteOnly));
    assert(tile.save(&encoded, "PNG"));
    encoded.close();
    engine->setNextFillViewport(window);
    assert(engine->floodFillPatternAt(-11900, 6160, 16, ReverieCore::SampleCurrent,
                                      0, 0, 0, 1.0, QStringLiteral("normal"), png));
    assert(pixel(-11900, 6160) == qRgb(255, 0, 0) && pixel(-12002, 6160) == paper);
    engine->undo();
    assert(pixel(-11900, 6160) == paper);

    assert(engine->brushOpacity() == 0.75);
    engine->setBrushOpacity(1);
    engine->encloseAndFill({{-12000, 6100}, {-11800, 6100}, {-11800, 6260}, {-12000, 6260}},
                           16, ReverieCore::SampleCurrent, 0, 0, 0, 0, 0, true);
    assert(pixel(-11900, 6160) == paint && pixel(-12002, 6160) == paper);
    engine->undo();
    assert(pixel(-11900, 6160) == paper);
    std::puts("PASS pattern and enclosed fills at negative coordinates");
    std::puts("PASS infinite fill across original bounds, undo, preview cancellation and bounded open fill");
}
// On a regular canvas, direct fill, live preview and gradient each use their own opacity.
{
    assert(engine->newDocument(64, 64, false));
    engine->setBrushColor(QColor(Qt::black));
    engine->setBrushSecondaryColor(QColor(Qt::black));
    engine->setBrushOpacity(0.25);
    const auto checkGray = [engine](int expected) {
        QColor pixelColor(engine->pickColorAt(32, 32));
        assert(pixelColor.isValid() && qAbs(pixelColor.red() - expected) <= 1);
    };
    engine->floodFillAt(32, 32, 16, ReverieCore::SampleCurrent, 0, 0, 0, 0.5);
    checkGray(128);
    engine->undo();
    checkGray(255);
    assert(engine->beginFillPreview(32, 32, 16, ReverieCore::SampleCurrent, 0, 0, 0, 0.75));
    checkGray(64);
    engine->setBrushOpacity(0.125);
    engine->updateFillPreview(24);
    checkGray(64);
    engine->commitFillPreview();
    checkGray(64);
    engine->undo();
    checkGray(255);
    engine->gradientFill(0, 0, 63, 63, 0, 0, false, 0.5f);
    checkGray(128);
    assert(engine->brushOpacity() == 0.125);
    engine->undo();
    checkGray(255);
    engine->setBrushOpacity(1);
    std::puts("PASS independent fill and gradient opacity, preview updates, commit and undo");
}
