// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"
#include "DesktopPattern.h"

#include <algorithm>
#include <unordered_set>

namespace reverie::desktop {
namespace {

// Preserve full precision between the two axes. At MaxSide the largest
// associated channel sum is bounded by (2 * 8192)^2 * 255^2.
struct Weighted {
    uint64_t a = 0, r = 0, g = 0, b = 0;

    void add(Pixel pixel, unsigned weight)
    {
        const uint64_t alpha = (pixel >> 24) * weight;
        a += alpha;
        r += ((pixel >> 16) & 255) * alpha;
        g += ((pixel >> 8) & 255) * alpha;
        b += (pixel & 255) * alpha;
    }

    void add(const Weighted &other, unsigned weight)
    {
        a += other.a * weight;
        r += other.r * weight;
        g += other.g * weight;
        b += other.b * weight;
    }

    Pixel straight(unsigned area) const
    {
        const auto alpha = (a + area / 2) / area;
        if (!alpha) return 0;
        const auto channel = [&](uint64_t value) { return (value + a / 2) / a; };
        return Pixel(alpha << 24 | channel(r) << 16 | channel(g) << 8 | channel(b));
    }
};

// Integer weights avoid seams on nonintegral scales. Reduction integrates the
// whole source interval. Enlargement interpolates between neighboring centers.
struct Footprint {
    int first, last;
    unsigned head, middle, tail;

    unsigned weight(int i) const { return i == first ? head : i == last ? tail : middle; }

    template<class T>
    Weighted sample(const T *row) const
    {
        Weighted result;
        for (int i = first; i <= last; ++i) result.add(row[i], weight(i));
        return result;
    }
};

struct Axis {
    unsigned denominator;
    std::vector<Footprint> pixels;

    Axis(int source, int target) : denominator(source >= target ? source : 2 * target), pixels(target)
    {
        for (int i = 0; i < target; ++i) {
            if (source >= target) {
                const int start = i * source, end = (i + 1) * source;
                const int first = start / target, last = (end - 1) / target;
                pixels[i] = {first, last, unsigned((first + 1) * target - start),
                             unsigned(target), unsigned(end - last * target)};
            } else {
                const int scale = 2 * target;
                const int center = std::clamp((2 * i + 1) * source - target, 0, (source - 1) * scale);
                const int first = center / scale;
                const unsigned fraction = center % scale;
                pixels[i] = {first, first + (fraction != 0), denominator - fraction, 0, fraction};
            }
        }
    }
};

int nearestCenter(int i, int source, int target)
{
    return (2 * i + 1) * source / (2 * target);
}

std::shared_ptr<Raster> scaleNearest(const Raster &source, int width, int height)
{
    auto image = std::make_shared<Raster>(width, height);
    Pixel input[MaxSide], output[MaxSide];
    int columns[MaxSide];
    for (int x = 0; x < width; ++x) columns[x] = nearestCenter(x, source.width(), width);
    int previous = -1;
    for (int y = 0; y < height; ++y) {
        const int row = nearestCenter(y, source.height(), height);
        if (row != previous) {
            source.readRow(row, input);
            for (int x = 0; x < width; ++x) output[x] = input[columns[x]];
            previous = row;
        }
        image->putRow(y, output);
    }
    return image;
}

std::shared_ptr<Raster> scaleSmooth(const Raster &source, const Axis &horizontal, const Axis &vertical)
{
    const int width = int(horizontal.pixels.size()), height = int(vertical.pixels.size());
    const unsigned area = horizontal.denominator * vertical.denominator;
    auto image = std::make_shared<Raster>(width, height);
    Pixel input[MaxSide], output[MaxSide];
    // Shrink first on mixed scales. Even an 8192x1 -> 1x8192 transformation
    // needs only one or two weighted rows, never a full intermediate raster.
    if (height <= source.height()) {
        std::vector<Weighted> row(source.width());
        for (int y = 0; y < height; ++y) {
            const auto &span = vertical.pixels[y];
            std::fill(row.begin(), row.end(), Weighted{});
            for (int i = span.first; i <= span.last; ++i) {
                source.readRow(i, input);
                const auto weight = span.weight(i);
                for (int x = 0; x < source.width(); ++x) row[x].add(input[x], weight);
            }
            for (int x = 0; x < width; ++x) output[x] = horizontal.pixels[x].sample(row.data()).straight(area);
            image->putRow(y, output);
        }
    } else {
        std::vector<Weighted> rows(2 * width);
        int cached[] = {-1, -1};
        const auto fetch = [&](int index) {
            const int slot = index % 2;
            auto *row = rows.data() + slot * width;
            if (cached[slot] != index) {
                source.readRow(index, input);
                for (int x = 0; x < width; ++x) row[x] = horizontal.pixels[x].sample(input);
                cached[slot] = index;
            }
            return row;
        };
        for (int y = 0; y < height; ++y) {
            const auto &span = vertical.pixels[y];
            const auto *first = fetch(span.first);
            const auto *last = fetch(span.last);
            for (int x = 0; x < width; ++x) {
                Weighted sum;
                sum.add(first[x], span.head);
                sum.add(last[x], span.tail);
                output[x] = sum.straight(area);
            }
            image->putRow(y, output);
        }
    }
    return image;
}

DirtyRect translateAndClip(DirtyRect rect, int width, int height, int dx, int dy)
{
    const int left = std::max(0, rect.x + dx), top = std::max(0, rect.y + dy);
    const int right = std::min(width, rect.x + rect.w + dx);
    const int bottom = std::min(height, rect.y + rect.h + dy);
    if (left >= right || top >= bottom) return {};
    return {left, top, right - left, bottom - top};
}
} // namespace

bool DesktopRaster::renderTimelineFrame(const int *indices, int count, int width, int height,
                                        const ReadTimelinePlane &read, const WriteRow &write, int time)
{
    if (time < 0 || time > MaxTimelineTime) return false;
    if (!m_timeline || count < 0 || count > MaxLayers || (count && (!indices || !read)) || !write) return false;
    auto &renderer = *m_timeline;
    if (!renderer.m_stagedTracks.empty()) return false;
    auto &current = renderer.m_current;
    if (width < 1 || width > current.width || height < 1 || height > current.height) return false;

    // Stage the changed planes, sharing unchanged tiles. Resolve clone sources
    // together and publish only after all rows were delivered successfully.
    bool seen[MaxLayers]{};
    Document next = current;
    if (next.hasMotion()) next.animation.emplace().current = time;
    for (int i = 0; i < count; ++i) {
        const int index = indices[i];
        if (!renderer.hasLayer(index) || seen[index]) return false;
        auto &layer = next.layers[index];
        if (!layer.animatable()) return false;
        seen[index] = true;
        layer.image = read(i, next.width, next.height);
        if (!layer.image) return false;
    }
    if (count && !next.resolveNodes()) return false;
    if (!renderer.renderSizedRows(next, width, height, write)) return false;
    current = std::move(next);
    return true;
}

// Record only the committed drawing. The live viewport can include a solo mask, a partially
// painted stroke or onion references and is deliberately never used as a capture source.
bool DesktopRaster::captureDocument(int width, int height, const WriteRow &write)
{
    if (!write || painting() || m_freehand.image || m_current.layers.empty() ||
        width < 1 || height < 1 || width > 3840 || height > 3840 ||
        width > m_current.width || height > m_current.height) return false;
    return renderSizedRows(m_current, width, height, write);
}

// Read either one raw key or the finished composite in canvas coordinates.
// Source pixels are straight ARGB. Filter the associated channels before division.
template<class Render>
static bool sampledRows(const Document &doc, int width, int height,
                        const DesktopRaster::WriteRow &write, const Render &render)
{
    if (width == doc.width && height == doc.height) return render(write);
    // A source row can contribute to two output rows on fractional scales.
    const Axis horizontal(doc.width, width), vertical(doc.height, height);
    const unsigned area = horizontal.denominator * vertical.denominator;
    std::vector<Weighted> row(doc.width);
    std::vector<Pixel> out(width);
    int y = 0;
    const auto reduce = [&](int sourceY, const Pixel *pixels) {
        while (y < height && vertical.pixels[y].first <= sourceY) {
            const auto &span = vertical.pixels[y];
            const auto weight = span.weight(sourceY);
            for (int x = 0; x < doc.width; ++x) row[x].add(pixels[x], weight);
            if (sourceY != span.last) break;
            for (int x = 0; x < width; ++x) out[x] = horizontal.pixels[x].sample(row.data()).straight(area);
            if (!write(y, out.data())) return false;
            ++y;
            std::fill(row.begin(), row.end(), Weighted{});
        }
        return true;
    };
    return render(reduce) && y == height;
}

bool DesktopRaster::renderSizedRows(const Document &doc, int width, int height, const WriteRow &write)
{
    return sampledRows(doc, width, height, write, [&](const WriteRow &consume) {
        return renderDocumentRows(doc, consume);
    });
}

int DesktopRaster::renderTimelineKeyPreview(int64_t revision, int64_t layerId, int time,
                                             int width, int height, const WriteRow &write) const
{
    const auto &doc = m_current;
    if (doc.revision != revision || !doc.animation || painting() || m_timeline || !write ||
        width < 1 || width > doc.width || height < 1 || height > doc.height) return -1;
    const int index = doc.indexOf(layerId);
    if (index < 0) return -1;
    const auto &track = doc.layers[index].track;
    const auto *key = track ? track->frameAt(time) : nullptr;
    if (!key || key->time != time) return -1;
    // Classify the original. A faint dab can round to zero at thumbnail scale.
    if (dirtyRectEmpty(key->image->alphaBounds(true))) return 0;
    const auto read = [&](const WriteRow &consume) {
        Pixel row[MaxSide];
        for (int y = 0; y < doc.height; ++y) {
            key->image->readRow(y, row);
            if (!consume(y, row)) return false;
        }
        return true;
    };
    return sampledRows(doc, width, height, write, read) ? 1 : -1;
}

// A page transform keeps the old devices alive. Count actual storage once, even when
// a clone, a duplicate or the current animation exposure points at the same image.
size_t Raster::snapshotCost(const Document &doc)
{
#ifdef REVERIE_KRITA
    // Krita owns its tiles. Keep the conservative logical size for that backend.
    return size_t(doc.storedPlaneCount()) * doc.width * doc.height * sizeof(Pixel);
#else
    std::unordered_set<const Raster *> images;
    std::unordered_set<const Tile *> sharedTiles;
    size_t bytes = 0;
    const auto add = [&](const std::shared_ptr<const Raster> &image) {
        if (!image || !images.insert(image.get()).second) return;
        bytes += sizeof(Raster) + image->m_tiles.capacity() * sizeof(image->m_tiles[0]);
        for (const auto &tile : image->m_tiles) {
            // Empty tiles have no pixels. A solid plane may reference just one tile,
            // and edited copies can still share every tile outside the changed area.
            if (!tile || (tile.use_count() > 1 && !sharedTiles.insert(tile.get()).second)) continue;
            bytes += sizeof(Tile) + tile->capacity() * sizeof(Pixel);
        }
    };
    for (const auto &layer : doc.layers) {
        add(layer.image);
        add(layer.mask);
        if (layer.track) for (const auto &key : layer.track->keys) add(key.image);
    }
    return bytes;
#endif
}

void DesktopRaster::commitResize(Document next)
{
    // The undo stack receives the old layers. Charging the new size as well
    // would count a large image twice when it is enlarged and then reduced.
    const size_t stored = Raster::snapshotCost(m_current);
    const size_t count = next.width * next.height;
    // Prepare all growing buffers before changing the document or history.
    // Keep the largest size while undo or redo could restore those dimensions.
    const size_t growth = count > m_composite.size() ? count : 0;
    std::vector<Pixel> composite(growth);
    std::vector<uint8_t> frame(growth * 4), coverage(growth);
    commit(std::move(next), stored, true);
    if (growth) {
        m_composite.swap(composite);
        m_frame.swap(frame);
        m_coverage.swap(coverage);
    }
}

bool DesktopRaster::resizeImage(int width, int height, bool nearest, const std::vector<PanelJson> &panels)
{
    if (painting() || !m_current.fitsCanvas(width, height)) return false;
    if (m_current.width == width && m_current.height == height) return true;
    if (m_current.hasText || m_current.hasVectors) return false;
    auto next = m_current;
    if (!next.mapPanels(panels)) return false;
    next.width = width;
    next.height = height;
    if (!next.mapMotion(m_nextRevision, double(width) / m_current.width,
                        double(height) / m_current.height, 0, 0)) return false;
    // Keep the sampled mask value exact even when the painting is resampled smoothly.
    if (!next.mapSelections([&](const SelectionRegion &mask, int x, int y) {
        return mask.coverage(nearestCenter(x, m_current.width, width), nearestCenter(y, m_current.height, height));
    })) return false;
    if (nearest) {
        for (auto &layer : next.layers) {
            layer.mapImages([&](const Raster &plane) { return scaleNearest(plane, width, height); });
            if (layer.mask) layer.mask = scaleNearest(*layer.mask, width, height);
        }
    } else {
        const Axis horizontal(m_current.width, width), vertical(m_current.height, height);
        for (auto &layer : next.layers) {
            layer.mapImages([&](const Raster &plane) { return scaleSmooth(plane, horizontal, vertical); });
            if (layer.mask) layer.mask = scaleSmooth(*layer.mask, horizontal, vertical);
        }
    }
    // Retain every pixel touched by the old selection, including subpixel edges.
    const auto rect = m_current.selection;
    if (!dirtyRectEmpty(rect) && !rect.shape) {
        const int left = rect.x * width / m_current.width;
        const int top = rect.y * height / m_current.height;
        const int right = ((rect.x + rect.w) * width + m_current.width - 1) / m_current.width;
        const int bottom = ((rect.y + rect.h) * height + m_current.height - 1) / m_current.height;
        next.selection = {left, top, right - left, bottom - top};
    }
    commitResize(std::move(next));
    return true;
}

bool DesktopRaster::resizeCanvas(int width, int height, int offsetX, int offsetY,
                                 const std::vector<TextJson> &texts, const std::vector<PanelJson> &panels,
                                 const PageInk &inks, const RestoreInkMargin &restoreInk)
{
    // Require overlap before performing any arithmetic on untrusted offsets.
    if (painting() || !m_current.fitsCanvas(width, height) ||
        offsetX <= -m_current.width || offsetX >= width || offsetY <= -m_current.height || offsetY >= height) {
        return false;
    }
    if (m_current.width == width && m_current.height == height && !offsetX && !offsetY) return true;
    const bool moveText = m_current.hasText && (offsetX || offsetY);
    if (texts.size() != (moveText ? m_current.layers.size() : 0)) return false;
    auto next = m_current;
    if (!next.mapPage(panels, inks)) return false;
    for (size_t i = 0; i < texts.size(); ++i) {
        // Do not let a missing or misplaced payload silently drop a text layer, including a hidden one.
        auto &text = next.layers[i].textJson;
        if (bool(text) != bool(texts[i])) return false;
        text = texts[i];
    }
    next.width = width;
    next.height = height;
    if (!next.mapMotion(m_nextRevision, 1, 1, offsetX, offsetY)) return false;
    if (!next.mapSelections([&](const SelectionRegion &mask, int x, int y) {
        return mask.coverage(x - offsetX, y - offsetY);
    })) return false;
    const DirtyRect old{0, 0, m_current.width, m_current.height};
    const auto overlap = translateAndClip(old, width, height, offsetX, offsetY);
    Pixel input[MaxSide], output[MaxSide];
    const auto move = [&](const Raster &plane, Pixel background) {
        // putRow skips transparent spans on a fresh raster. Initializing the whole
        // device to white would reveal fully erased mask tiles inside the overlap.
        auto image = std::make_shared<Raster>(width, height);
        std::fill_n(output, width, background);
        if (background) {
            for (int y = 0; y < overlap.y; ++y) image->putRow(y, output);
            for (int y = overlap.y + overlap.h; y < height; ++y) image->putRow(y, output);
        }
        for (int y = overlap.y; y < overlap.y + overlap.h; ++y) {
            plane.readRow(y - offsetY, input);
            std::copy_n(input + overlap.x - offsetX, overlap.w, output + overlap.x);
            image->putRow(y, output);
        }
        return image;
    };
    for (size_t i = 0; i < next.layers.size(); ++i) {
        auto &layer = next.layers[i];
        if (layer.kind == LayerKind::Pattern) translatePattern(layer, offsetX, offsetY);
        // A newly created solid covers only the old document. Exposed margins must
        // match a marked paint layer reopened from REVP, including a pure translation.
        if (layer.kind == LayerKind::Fill && (overlap.w < width || overlap.h < height)) {
            layer.kind = LayerKind::PaintedFill;
        }
        if (layer.ink) {
            // Preserve every old pixel in the overlap. Only the newly visible margins need rendering.
            auto image = move(*layer.image, 0);
            if (!restoreInk(int(i), *image, overlap)) return false;
            layer.image = std::move(image);
        } else {
            layer.mapImages([&](const Raster &plane) { return move(plane, 0); });
        }
        if (layer.mask) layer.mask = move(*layer.mask, layer.maskDefaultBlack ? 0xff000000u : 0xffffffffu);
    }
    commitResize(std::move(next));
    return true;
}
} // namespace reverie::desktop
