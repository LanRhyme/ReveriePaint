// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopKritaInternal.h"
#include <KoColorSpaceRegistry.h>
#include <KoCompositeOp.h>
#include <KoCompositeOpRegistry.h>
#include <kis_clone_layer.h>
#include <kis_group_layer.h>
#include <stdexcept>

namespace reverie::desktop {
namespace {
const KoColorSpace *rgb()
{
    ensureKritaApplication();
    const auto *cs = KoColorSpaceRegistry::instance()->rgb8();
    if (!cs || cs->pixelSize() != sizeof(Pixel)) throw std::runtime_error("Krita RGB8 unavailable");
    return cs;
}

const QString &modeId(BlendMode mode)
{
    static const QString modes[] = {
        COMPOSITE_OVER, COMPOSITE_DARKEN, COMPOSITE_MULT, COMPOSITE_LIGHTEN, COMPOSITE_SCREEN,
        COMPOSITE_OVERLAY, COMPOSITE_HARD_LIGHT, COMPOSITE_DIFF, COMPOSITE_EXCLUSION,
        COMPOSITE_ERASE, COMPOSITE_BURN, COMPOSITE_LINEAR_BURN, COMPOSITE_DODGE, COMPOSITE_LINEAR_DODGE,
        COMPOSITE_ADD, COMPOSITE_LUMINOSITY_SAI, COMPOSITE_GLOW, COMPOSITE_SOFT_LIGHT_PHOTOSHOP,
        COMPOSITE_VIVID_LIGHT, COMPOSITE_PIN_LIGHT, COMPOSITE_LINEAR_LIGHT, COMPOSITE_SUBTRACT, COMPOSITE_DIVIDE,
        COMPOSITE_HUE, COMPOSITE_SATURATION, COMPOSITE_COLOR, COMPOSITE_VALUE
    };
    static_assert(std::size(modes) == int(BlendMode::Count));
    return modes[int(mode)];
}

const auto &blendOperations()
{
    static const auto ops = [] {
        std::array<const KoCompositeOp *, int(BlendMode::Count)> result{};
        const auto *cs = rgb();
        for (size_t i = 0; i < result.size(); ++i) {
            const auto &id = modeId(BlendMode(i));
            // compositeOp() alone can silently return normal for an unknown ID.
            if (!cs->hasCompositeOp(id)) continue;
            const auto *op = cs->compositeOp(id);
            if (op && op->id() == id) result[i] = op;
        }
        return result;
    }();
    return ops;
}

// Presets may sample the Krita image even when display uses the shared stack.
bool passesThrough(const Layer &layer)
{
    return layer.passThrough && layer.clipEnd < 0;
}

void configure(KisLayerSP node, const Layer &layer)
{
    const bool pass = passesThrough(layer);
    if (auto *group = dynamic_cast<KisGroupLayer *>(node.data())) group->setPassThroughMode(pass);
    node->setName(QString::fromStdU16String(layer.name));
    node->setOpacity(pass ? 255 : layer.opacity);
    node->setVisible(layer.visible);
    node->enableClippingLayer(layer.alpha == LayerAlpha::Clip);
    node->disableAlphaChannel(!pass && layer.alpha == LayerAlpha::Inherit);
    if (auto *paint = dynamic_cast<KisPaintLayer *>(node.data())) paint->setAlphaLocked(layer.alphaLocked);
    node->setUserLocked(layer.locked);
    node->setCompositeOpId(modeId(pass ? BlendMode::Normal : layer.blendMode));
}
} // namespace

uint32_t supportedBlendModes()
{
    static const uint32_t mask = [] {
        const auto &ops = blendOperations();
        uint32_t result = 0;
        for (size_t i = 0; i < ops.size(); ++i) if (ops[i]) result |= 1u << i;
        return result;
    }();
    return mask;
}

Raster::Raster(int w, int h, Pixel background)
    : m_device(std::make_shared<Device>()), m_width(w), m_height(h), m_cols((w + Side - 1) / Side)
{
    m_device->pixels = new KisPaintDevice(rgb());
    m_device->changed.resize(m_cols * ((h + Side - 1) / Side), true);
    if (background) m_device->pixels->fill(0, 0, w, h, reinterpret_cast<const quint8 *>(&background));
}

Raster::Raster(const Raster &other)
    : m_device(std::make_shared<Device>()), m_width(other.m_width), m_height(other.m_height), m_cols(other.m_cols)
{
    m_device->pixels = new KisPaintDevice(*other.device().pixels);
    m_device->changed.resize(other.m_device->changed.size());
}

const Raster::Device &Raster::device() const
{
    m_device->writer.clear();
    m_device->reader.clear();
    return *m_device;
}

int Raster::tileStride(int) const { return Side; } // Krita also stores a full tile at the right edge.

const Pixel *Raster::span(int x, int y) const
{
    auto &d = *m_device;
    if (!d.reader && !d.writer) d.reader = d.pixels->createRandomConstAccessorNG();
    KisRandomConstAccessorNG *cursor = d.writer ? d.writer.data() : d.reader.data();
    cursor->moveTo(x, y);
    return reinterpret_cast<const Pixel *>(cursor->rawDataConst());
}

Pixel *Raster::detach(int x, int y)
{
    auto &d = *m_device;
    if (!d.writer) {
        d.reader.clear();
        d.writer = d.pixels->createRandomAccessorNG();
    }
    d.changed[index(x, y)] = true;
    d.writer->moveTo(x, y);
    return reinterpret_cast<Pixel *>(d.writer->rawData());
}

void Raster::touched(DirtyRect rect)
{
    for (int y = rect.y / Side * Side; y < rect.y + rect.h; y += Side) {
        for (int x = rect.x / Side * Side; x < rect.x + rect.w; x += Side) m_device->changed[index(x, y)] = true;
    }
}

size_t Raster::changeCost(const Raster &) const
{
    const auto &changed = device().changed;
    return std::count(changed.begin(), changed.end(), true) * Side * Side * sizeof(Pixel);
}

// The layer devices and history are Krita tile snapshots. Keep a single projection graph
// across strokes. A changed layer shares the committed tiles without an ARGB round trip.
void DesktopRaster::syncGraph(const Document &doc, std::shared_ptr<KritaGraph> &cache)
{
    // Opacity projections share the original revision. Check the override in both directions,
    // including when a preset needs the committed graph before the next display refresh.
    if (cache && cache->state.revision == doc.revision &&
        std::equal(doc.layers.begin(), doc.layers.end(), cache->state.layers.begin(), cache->state.layers.end(),
                   [](const Layer &a, const Layer &b) { return a.opacity == b.opacity; })) return;
    const bool rebuild = !cache || doc.width != cache->state.width || doc.height != cache->state.height ||
        !std::equal(doc.layers.begin(), doc.layers.end(), cache->state.layers.begin(), cache->state.layers.end(),
                    [](const Layer &a, const Layer &b) {
                        return a.id == b.id && a.depth == b.depth && a.kind == b.kind && a.sourceId == b.sourceId;
                    });
    if (rebuild) {
        auto graph = std::make_shared<KritaGraph>();
        graph->image = new KisImage(nullptr, doc.width, doc.height, rgb(), QStringLiteral("ReveriePaint"));
        graph->layers.resize(doc.layers.size());
        const auto parentOf = [&](int i) -> KisNodeSP {
            const int parent = doc.parentOf(i);
            if (parent < 0) return graph->image->rootLayer();
            return graph->layers[parent];
        };
        // Parents precede children in reverse order. Insert each child at the
        // bottom, then attach clones after every potential source is in the graph.
        for (int i = int(doc.layers.size()) - 1; i >= 0; --i) {
            const auto &layer = doc.layers[i];
            if (layer.kind == LayerKind::Clone) continue;
            auto &node = graph->layers[i];
            if (layer.kind == LayerKind::Group) {
                node = new KisGroupLayer(graph->image, {}, layer.opacity, rgb());
            } else {
                KisPaintDeviceSP pixels = new KisPaintDevice(*layer.image->device().pixels);
                node = new KisPaintLayer(graph->image, {}, layer.opacity, pixels);
            }
            configure(node, layer);
            if (!graph->image->addNode(node, parentOf(i), KisNodeSP())) throw std::runtime_error("Krita layer");
        }
        for (int i = 0; i < int(doc.layers.size()); ++i) {
            const auto &layer = doc.layers[i];
            if (layer.kind != LayerKind::Clone) continue;
            auto &node = graph->layers[i];
            node = new KisCloneLayer(graph->layers[doc.indexOf(layer.sourceId)], graph->image, {}, layer.opacity);
            configure(node, layer);
            KisNodeSP below;
            if (i && doc.layers[i - 1].depth == layer.depth) below = graph->layers[i - 1];
            if (!graph->image->addNode(node, parentOf(i), below)) throw std::runtime_error("Krita clone");
        }
        graph->image->initialRefreshGraph();
        graph->image->waitForDone();
        graph->state = doc;
        cache = std::move(graph);
        return;
    }
    auto &graph = *cache;
    for (size_t i = 0; i < doc.layers.size(); ++i) {
        const auto &layer = doc.layers[i];
        const auto &prev = graph.state.layers[i];
        auto node = graph.layers[i];
        if (layer.image != prev.image && layer.kind != LayerKind::Clone) {
            node->original()->makeCloneFromRough(layer.image->device().pixels, graph.image->bounds());
            node->setDirty(graph.image->bounds());
        }
        if (layer.opacity != prev.opacity || layer.visible != prev.visible || layer.blendMode != prev.blendMode ||
            layer.locked != prev.locked || layer.alphaLocked != prev.alphaLocked ||
            layer.alpha != prev.alpha || layer.name != prev.name || passesThrough(layer) != passesThrough(prev)) {
            configure(node, layer);
            node->setDirty(graph.image->bounds());
        }
    }
    graph.image->waitForDone();
    graph.state = doc;
}

// Keep the live graph and its projection revision intact while exporting a comp.
bool DesktopRaster::renderGraphRows(const Document &doc, const WriteRow &write)
{
    std::shared_ptr<KritaGraph> graph;
    syncGraph(doc, graph);
    const auto projection = graph->image->projection();
    std::vector<Pixel> row(doc.width);
    for (int y = 0; y < doc.height; ++y) {
        projection->readBytes(reinterpret_cast<quint8 *>(row.data()), 0, y, doc.width, 1);
        for (auto &pixel : row) if (!(pixel >> 24)) pixel = 0;
        if (!write(y, row.data())) return false;
    }
    return true;
}

// Preview and animation samplers must use the image's RGB8 composite operations.
// Krita applies layer opacity and rounds each channel at different stages than the portable renderer.
Pixel DesktopRaster::layerPixel(Pixel dst, Pixel src, const Layer &layer)
{
    const auto &ops = blendOperations();
    const Pixel alpha = dst & 0xff000000u;
    const bool preserve = layer.alpha != LayerAlpha::Normal;
    if (preserve) {
        if (!alpha) return 0;
        dst |= 0xff000000u;
    } else if (!alpha && layer.blendMode == BlendMode::LuminositySai) {
        dst = 0; // Fully erased pixels still carry RGB. Never let that bleed into a later SAI layer.
    }
    ops[int(layer.blendMode)]->composite(reinterpret_cast<quint8 *>(&dst), 4,
                                         reinterpret_cast<const quint8 *>(&src), 4,
                                         nullptr, 0, 1, 1, layer.opacity / 255.f);
    return preserve ? (dst & 0xffffffu) | alpha : dst;
}

void DesktopRaster::project(DirtyRect rect)
{
    auto projection = m_graph->image->projection();
    for (int y = rect.y; y < rect.y + rect.h; ++y) {
        auto *out = reinterpret_cast<quint8 *>(m_composite.data() + y * m_current.width + rect.x);
        projection->readBytes(out, rect.x, y, rect.w, 1);
    }
}
} // namespace reverie::desktop
