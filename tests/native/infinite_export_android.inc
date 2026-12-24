// SPDX-License-Identifier: GPL-3.0-or-later
static void checkInfiniteExport(ReverieCore *e)
{
    constexpr auto format = QImage::Format_RGBA8888_Premultiplied;
    assert(e->newDocument(320, 240, true));
    assert(e->infiniteContentBounds().isEmpty());
    const auto mark = [e](int x, int y, QRgb color) {
        const QVector<QRgb> pixels(16 * 16, color);
        e->stampBitmap(x, y, 16, 16, pixels.constData());
    };
    const auto strips = [e](const QRect &source, const QSize &size, int step) {
        QImage output(size, format);
        for (int top = 0; top < size.height(); top += step) {
            QImage strip(size.width(), step, format);
            assert(e->renderInfiniteStrip(strip, source, size, top));
            const int rows = qMin(step, size.height() - top);
            memcpy(output.scanLine(top), strip.constBits(), size_t(rows) * output.bytesPerLine());
        }
        return output;
    };
    const auto red = qRgb(255, 0, 0);
    const auto blue = qRgb(0, 0, 255);
    mark(-600, -130, red);
    assert(e->infiniteContentBounds() == QRect(-600, -130, 16, 16));
    const QString state = QStringLiteral("{\"%1\":true,\"%2\":true}").arg(e->layerUuid(0), e->layerUuid(1));
    const QString path = QStringLiteral("off-frame-comp.png");
    assert(e->renderLayerCompPng(state, path, 0));
    QImage comp(path);
    assert(comp.size() == QSize(16, 16) && comp.pixel(8, 8) == red);
    QImage layer(56, 56, format);
    assert(e->renderLayerThumb(1, 56, 56, layer.bits(), layer.bytesPerLine()));
    assert(layer.pixel(28, 28) == red);
    e->setLayerVisible(1, false);
    assert(e->infiniteContentBounds().isEmpty());
    e->setLayerVisible(1, true);
    mark(100000, 100000, blue);
    const auto thumb = e->renderInfiniteComposite(400, true);
    assert(!thumb.isNull() && qMax(thumb.width(), thumb.height()) == 400);
    assert(thumb.pixel(0, 0) == red && thumb.pixel(thumb.width() - 1, thumb.height() - 1) == blue);
    assert(e->saveRevp(QStringLiteral("infinite-thumbnail.revp")));
    std::puts("PASS off-frame layer, project thumbnail and layer comp PNG");

    assert(e->newDocument(320, 240, true));
    e->setLayerVisible(0, false);
    assert(e->addLayerWithType("style", ReverieCore::NodeTypeStroke));
    assert(e->setLayerStrokeParams(2, 12, 0xff9b22cd, 0, 100));
    mark(16, 0, red);
    const QRect rect(0, -64, 128, 128);
    assert(e->infiniteContentBounds().contains(QPoint(23, -5)));
    QImage reference(rect.size(), format);
    assert(e->renderInfiniteTileToBuffer(reference.bits(), 128, 128, 0, -64, 1));
    assert(reference.pixel(23, 59) == qRgb(155, 34, 205));
    assert(reference == strips(rect, rect.size(), 64));
    QImage upper(128, 64, format);
    assert(e->renderInfiniteTileToBuffer(upper.bits(), 128, 64, 0, -64, 1));
    assert(reference.copy(0, 0, 128, 64) == upper);
    const QSize small(69, 69);
    const auto scaled = strips(rect, small, 64);
    assert(scaled == strips(rect, small, 13));
    assert(qAlpha(scaled.pixel(12, 32)) > 0 && qAlpha(scaled.pixel(0, 0)) == 0);
    assert(!e->renderInfiniteStrip(upper, QRect(), small, 0));
    assert(!e->renderInfiniteStrip(upper, rect, rect.size(), 128));
    std::puts("PASS seamless stroke halo and fractional downscaling across export strips");
}
