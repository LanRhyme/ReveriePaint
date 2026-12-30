// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"

#include <algorithm>
#include <unordered_map>
#include <unordered_set>

namespace reverie::desktop {

// A comp lives outside the pixel undo stack. Bind the same archive UUID to every
// snapshot of each live layer so undoing a move, removal or reference toggle
// cannot disconnect a saved comp from its original layer.
bool DesktopRaster::bindLayerUuids(int64_t revision, std::vector<std::u16string> ids)
{
    if (painting() || m_current.revision != revision || ids.empty() || ids.size() != 2 * m_current.layers.size()) {
        return false;
    }
    // Each host has a second slot reserved for its attached mask. History lookup
    // uses independent runtime IDs even when a mask is removed and added again.
    std::unordered_map<int64_t, size_t> uuidSlots;
    const auto add = [&](int64_t key, const std::u16string &uuid, size_t slot) {
        const auto &id = ids[slot];
        if (key <= 0 || id.empty() || id.size() > MaxNameLength || (!uuid.empty() && uuid != id)) return false;
        return uuidSlots.emplace(key, slot).second;
    };
    for (size_t i = 0; i < m_current.layers.size(); ++i) {
        const auto &layer = m_current.layers[i];
        if (!add(layer.id, layer.uuid, 2 * i)) return false;
        if (layer.mask) {
            if (!add(layer.maskId, layer.maskUuid, 2 * i + 1)) return false;
        } else if (!ids[2 * i + 1].empty()) return false;
    }
    // A reference marker which has just been undone may already have assigned
    // an ID to this layer. Prefer that ID to a newly generated one.
    for (const auto &step : m_redo) {
        for (const auto &layer : step.state.layers) {
            if (layer.uuid.empty()) continue;
            const auto found = uuidSlots.find(layer.id);
            if (found != uuidSlots.end() && m_current.layers[found->second / 2].uuid.empty()) {
                ids[found->second] = layer.uuid;
            }
        }
    }
    std::unordered_set<std::u16string> unique;
    for (const auto &id : ids) if (!id.empty() && !unique.insert(id).second) return false;
    // Allocate before changing any snapshot. No image, revision or redo state changes.
    struct Binding {
        std::u16string *target;
        std::u16string id;
        History *step;
        bool undo;
    };
    std::vector<Binding> bindings;
    const auto collect = [&](Document &doc, History *step, bool undo) {
        const auto bind = [&](int64_t key, std::u16string &target) {
            const auto found = uuidSlots.find(key);
            if (found == uuidSlots.end()) return true;
            const auto &id = ids[found->second];
            if (target.empty()) bindings.push_back({&target, id, step, undo});
            else if (target != id) return false;
            return true;
        };
        for (auto &layer : doc.layers) {
            if (!bind(layer.id, layer.uuid) || (layer.mask && !bind(layer.maskId, layer.maskUuid))) return false;
        }
        return true;
    };
    if (!collect(m_current, nullptr, false)) return false;
    for (auto &step : m_undo) if (!collect(step.state, &step, true)) return false;
    for (auto &step : m_redo) if (!collect(step.state, &step, false)) return false;
    for (auto &binding : bindings) {
        const size_t bytes = binding.id.size() * sizeof(char16_t);
        if (binding.step) binding.step->bytes += bytes;
        if (binding.undo) m_undoBytes += bytes;
        *binding.target = std::move(binding.id);
    }
    return true;
}

bool DesktopRaster::layerComp(int64_t revision, const std::vector<LayerCompState> &states, Document *preview)
{
    if (painting() || m_selectionPreview || !m_clipboard.source.layers.empty() ||
        m_current.revision != revision || states.empty() || states.size() != m_current.layers.size()) return false;
    auto next = m_current;
    bool changed = false;
    for (size_t i = 0; i < states.size(); ++i) {
        auto &layer = next.layers[i];
        const auto &state = states[i];
        if (layer.uuid.empty() || layer.maskUuid.empty() != (state.maskOpacity < 0)) return false;
        if (!layer.maskUuid.empty()) {
            if (!layer.mask || state.maskOpacity > 255) return false;
            changed |= layer.maskEnabled != state.maskEnabled || layer.maskOpacity != state.maskOpacity;
            layer.maskEnabled = state.maskEnabled;
            layer.maskOpacity = state.maskOpacity;
        }
        changed |= layer.visible != state.visible;
        layer.visible = state.visible;
        if (layer.background) continue;
        if (state.opacity < 0 || state.opacity > 255 || !supportsBlendMode(state.blend)) return false;
        changed |= layer.opacity != state.opacity || layer.blendMode != state.blend;
        layer.opacity = state.opacity;
        layer.blendMode = state.blend;
    }
    if (preview) {
        // Adjustment visibility affects the sampling margin of the detached projection.
        if (!next.resolveNodes()) return false;
        *preview = std::move(next);
    } else if (changed) {
        commit(std::move(next));
    }
    return true;
}

bool DesktopRaster::renderLayerComp(int64_t revision, const std::vector<LayerCompState> &states, const WriteRow &write)
{
    Document doc;
    if (!layerComp(revision, states, &doc)) return false;
    return renderDocumentRows(doc, write);
}

bool DesktopRaster::renderDocumentRows(const Document &source, const WriteRow &write)
{
    std::optional<Document> posed;
    if (source.hasMotion()) {
        posed.emplace(source);
        if (!prepareMotion(*posed, nullptr)) return false;
    }
    const auto &doc = posed ? *posed : source;
#ifdef REVERIE_KRITA
    if (usesGraph(doc)) return renderGraphRows(doc, write);
#endif
    // The same straight-ARGB projection as refresh(), with its own scratch space.
    // Spatial filters need source pixels on both sides of each band. Only emit
    // inner rows, so a blur or a stack of adjustments has no seams at the joins.
    LayerArea area;
    const int margin = doc.filterMargin;
    const int rows = doc.strokeMargin ? LayerStroke::BandHeight : (margin ? Raster::Side : 1);
    const int band = std::max(rows, margin);
    for (int start = 0; start < doc.height; start += band) {
        const int first = std::max(0, start - margin);
        const int end = std::min(doc.height, start + band);
        const int limit = std::min(doc.height, end + margin);
        projectArea(doc, {0, first, doc.width, limit - first}, area);
        for (int y = start; y < end; ++y) {
            auto *row = area.pixels.data() + (y - first) * doc.width;
            for (int x = 0; x < doc.width; ++x) if (!(row[x] >> 24)) row[x] = 0;
            if (!write(y, row)) return false;
        }
    }
    return true;
}

} // namespace reverie::desktop
