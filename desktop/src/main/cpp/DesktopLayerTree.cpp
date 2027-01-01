// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopAdjustment.h"
#include "DesktopPreview.h"
#include <algorithm>

namespace reverie::desktop {
int Document::indexOf(int64_t id) const
{
    for (int i = 0; i < int(layers.size()); ++i) if (layers[i].id == id) return i;
    return -1;
}

int Document::firstInBranch(int index) const
{
    int first = index;
    while (first > 0 && layers[first - 1].depth > layers[index].depth) --first;
    return first;
}

int Document::parentOf(int index) const
{
    if (layers[index].depth) {
        for (int i = index + 1; i < int(layers.size()); ++i) {
            if (layers[i].depth < layers[index].depth) return i;
        }
    }
    return -1;
}

bool Document::unlocked(int index, bool requireVisible) const
{
    for (; index >= 0; index = parentOf(index)) {
        const auto &layer = layers[index];
        if (layer.locked || (requireVisible && !layer.visible)) return false;
    }
    return true;
}

bool DesktopRaster::hasCopyablePixels() const
{
    if (painting() || !hasLayer(m_current.active)) return false;
    const auto &layer = m_current.layers[m_current.active];
    if ((layer.kind == LayerKind::Group && !layer.maskSelected) ||
        layer.kind == LayerKind::Adjustment || !layer.target()) return false;
    const auto rect = editBounds();
    const auto &selection = m_current.selection;
    for (int y = rect.y; y < rect.y + rect.h; ++y) {
        for (int x = rect.x; x < rect.x + rect.w;) {
            const int end = std::min(rect.x + rect.w, x + Raster::Side - x % Raster::Side);
            const auto *src = layer.target()->span(x, y);
            if (src) {
                for (int i = x; i < end; ++i) {
                    const Pixel raw = src[i - x];
                    if ((raw >> 24) && (!selection.shape || (selection.clipped(raw, i, y) >> 24))) return true;
                }
            }
            x = end;
        }
    }
    return false;
}

int DesktopRaster::findLayersAtPoint(int x, int y, int radius, std::array<int, MaxLayers> &indices)
{
    // Android samples a square, including corners. Clip before narrowing even for extreme JNI coordinates.
    const int64_t r = std::max(0, radius);
    const int left = int(std::max<int64_t>(0, x - r));
    const int top = int(std::max<int64_t>(0, y - r));
    const int right = int(std::min<int64_t>(m_current.width, x + r + 1));
    const int bottom = int(std::min<int64_t>(m_current.height, y + r + 1));
    if (left >= right || top >= bottom) return 0;

    const auto hasInk = [&](const Layer &layer, bool live) {
        // Use the paint plane, not the selected mask, clipped alpha or composited pixel.
        // For a live stroke, composite only this plane onto transparent black to include temporary ink.
        Layer plane;
        if (live) {
            plane.id = layer.id;
            plane.image = layer.image;
        }
        const auto opaque = [](Pixel pixel) { return (pixel >> 24) != 0; };
        for (int row = top; row < bottom; ++row) {
            for (int col = left; col < right;) {
                const int end = std::min(right, col + Raster::Side - col % Raster::Side);
                const auto *src = layer.image->span(col, row);
                if (src && std::any_of(src, src + (end - col), opaque)) return true;
                if (live) {
                    Pixel pixels[Raster::Side] = {};
                    compositeLayer(plane, col, end, row, pixels);
                    if (std::any_of(pixels, pixels + (end - col), opaque)) return true;
                }
                col = end;
            }
        }
        return false;
    };

    int count = 0;
    std::array<bool, MaxDepth + 1> visible{true};
    for (int i = int(m_current.layers.size()) - 1; i >= 0; --i) {
        const auto &layer = m_current.layers[i];
        const bool shown = layer.visible && visible[layer.depth];
        if (layer.kind == LayerKind::Group) {
            if (layer.depth < MaxDepth) visible[layer.depth + 1] = shown;
            continue;
        }
        if (!shown || layer.background || !layer.opacity || layer.kind == LayerKind::Adjustment) continue;
        if (hasInk(layer, i == m_current.active && m_brush >= 0 && !layer.maskSelected)) indices[count++] = i;
    }
    return count;
}

static std::shared_ptr<Raster> repeatPattern(const PatternTile &tile, int w, int h, int width, int height)
{
    auto result = std::make_shared<Raster>(width, height);
    Pixel row[MaxSide];
    for (int y = 0; y < height; ++y) {
        const Pixel *source = tile->data() + (y % h) * w;
        for (int x = 0; x < width; x += w) std::copy_n(source, std::min(w, width - x), row + x);
        result->putRow(y, row);
    }
    return result;
}

static bool validPatternBudget(const Document &doc)
{
    size_t pixels = 0;
    for (const auto &layer : doc.layers) {
        if (layer.pattern) pixels += layer.pattern->size();
    }
    return pixels <= MaxPatternPixels;
}

// Geometry is decoded once by the shared Kotlin model. Require one replacement per original
// group, including hidden groups, before any pixels or history can adopt the new coordinates.
bool Document::mapPanels(const std::vector<PanelJson> &panels)
{
    if (panels.empty()) {
        return std::none_of(layers.begin(), layers.end(), [](const Layer &layer) { return bool(layer.panelJson); });
    }
    if (panels.size() != layers.size()) return false;
    for (size_t i = 0; i < layers.size(); ++i) {
        if (bool(layers[i].panelJson) != bool(panels[i])) return false;
        if (panels[i] && (panels[i]->empty() || panels[i]->size() > MaxPanelLength)) return false;
    }
    for (size_t i = 0; i < layers.size(); ++i) {
        if (panels[i] && *layers[i].panelJson != *panels[i]) layers[i].panelJson = panels[i];
    }
    return true;
}

bool Document::resolveNodes(bool editing)
{
    if (!validPatternBudget(*this)) return false;
    // Reading top to bottom, only a group can introduce a deeper child level.
    int maxDepth = 0;
    hasGroups = false;
    structured = false;
    hasClips = false;
    hasAdjustments = false;
    hasText = false;
    hasVectors = false;
    size_t inkBytes = 0;
    int patchPixels = 0;
    maskCount = 0;
    filterMargin = 0;
    strokeMargin = 0;
    for (int i = int(layers.size()) - 1; i >= 0; --i) {
        auto &layer = layers[i];
        if (layer.depth < 0 || layer.depth > maxDepth || layer.depth > MaxDepth ||
            (!layer.supportsPixelEdits() && layer.alphaLocked)) return false;
        if ((layer.passThrough || layer.panelJson) && layer.kind != LayerKind::Group) return false;
        if (layer.panelJson && (layer.panelJson->empty() || layer.panelJson->size() > MaxPanelLength)) return false;
        if (layer.stroke) {
            if (!layer.stroke->valid() || layer.kind != LayerKind::Paint || layer.background || layer.textJson)
                return false;
            structured = true;
            if (layer.visible) strokeMargin = std::max(strokeMargin, layer.stroke->margin());
        }
        maxDepth = layer.depth + int(layer.kind == LayerKind::Group);
        layer.clipBase = layer.clipEnd = -1;
        if (i != active) layer.maskSelected = false;
        if (layer.mask) {
            if (!layer.supportsMask() || !layer.mask->fits(width, height) ||
                layer.maskId <= 0 || layer.maskUuid.size() > MaxNameLength ||
                layer.maskOpacity < 0 || layer.maskOpacity > 255 || layer.maskName.size() > MaxNameLength) return false;
            ++maskCount;
        } else if (layer.maskId || !layer.maskUuid.empty() ||
                   layer.maskSelected || layer.maskLocked || layer.maskDefaultBlack ||
                   layer.maskOpacity != 255 || !layer.maskName.empty()) {
            return false;
        }
        if (bool(layer.pattern) != (layer.kind == LayerKind::Pattern) ||
            bool(layer.ink) != (layer.kind == LayerKind::Vector)) return false;
        if (layer.ink) {
            // Even a new, unpainted vector row is saved as a 16-byte v2 drawing.
            const size_t savedBytes = layer.ink->blocks.empty() ? 16u : layer.ink->bytes;
            if (layer.background || layer.track || layer.motion ||
                savedBytes > VectorInk::MaxBytes - inkBytes ||
                layer.ink->counts.patchPixels > VectorInk::MaxPatchPixels - patchPixels) return false;
            inkBytes += savedBytes;
            patchPixels += layer.ink->counts.patchPixels;
            hasVectors = true;
        }
        if (layer.mapping && layer.kind != LayerKind::Adjustment) return false;
        if (layer.textJson) {
            if (layer.kind != LayerKind::Paint || layer.background || layer.textJson->empty() ||
                layer.textJson->size() > MaxTextLength) return false;
            hasText = true;
        }
        switch (layer.kind) {
        case LayerKind::Pattern: {
            const int w = layer.patternWidth(), h = layer.patternHeight();
            if (w < 1 || h < 1 || w > MaxPatternSide || h > MaxPatternSide ||
                layer.pattern->size() != size_t(w * h)) return false;
            if (!layer.image || !layer.image->fits(width, height)) {
                layer.image = repeatPattern(layer.pattern, w, h, width, height);
            }
            break;
        }
        case LayerKind::Paint:
        case LayerKind::PaintedFill:
        case LayerKind::Vector:
            if (!layer.image || !layer.image->fits(width, height)) return false;
            break;
        case LayerKind::Clone: {
            const int source = indexOf(layer.sourceId);
            if (source < 0 || layers[source].kind != LayerKind::Paint) return false;
            layer.image = layers[source].image;
            break;
        }
        case LayerKind::Adjustment:
            if (!Adjustment(layer.argument).valid(layer.mapping)) return false;
            Adjustment(layer.argument).prepare(layer);
            hasAdjustments = true;
            if (layer.visible && layer.opacity) {
                const int margin = Adjustment(layer.argument).margin(std::max(width, height));
                filterMargin = std::min(MaxSide, filterMargin + margin);
            }
            [[fallthrough]];
        case LayerKind::Group:
        case LayerKind::Fill:
            hasGroups |= layer.kind == LayerKind::Group;
            if (!layer.image || !layer.image->fits(width, height)) {
                layer.image = std::make_shared<Raster>(width, height,
                    layer.kind == LayerKind::Fill ? layer.argument : 0);
            }
            break;
        default:
            return false;
        }
    }
    if (!fitsCanvas(width, height)) return false;
    structured |= maskCount > 0;
    // Only preceding siblings are eligible as bases. A nested group may itself be
    // clipped, so skip its children when linking its chain to the parent stack.
    std::array<int, MaxDepth + 1> base;
    base.fill(-1);
    for (int i = 0; i < int(layers.size()); ++i) {
        auto &layer = layers[i];
        const int depth = layer.depth;
        if (layer.kind == LayerKind::Group && depth < MaxDepth) base[depth + 1] = -1;
        if (layer.alpha == LayerAlpha::Clip && base[depth] < 0) {
            // A move can put a clipped layer at the bottom of an empty group. Refuse
            // malformed input, but detach a displaced clip as part of the same edit.
            if (!editing) return false;
            layer.alpha = LayerAlpha::Normal;
        }
        if (layer.alpha == LayerAlpha::Clip) {
            hasClips = true;
            layer.clipBase = base[depth];
            layers[base[depth]].clipEnd = i;
        } else {
            base[depth] = i;
        }
        structured |= layer.kind != LayerKind::Paint || layer.alpha != LayerAlpha::Normal;
    }
    // Resolve the destination once, before projecting any rows. A pass-through group
    // inside a clip chain draws into that chain. As the base it still needs its own
    // isolated content so the chain can merge using the base's attributes (Android).
    std::array<int, MaxDepth + 1> parents{};
    parents[0] = -1;
    for (int i = int(layers.size()) - 1; i >= 0; --i) {
        auto &layer = layers[i];
        const int parent = layer.projectionParent = parents[layer.depth];
        if (layer.kind != LayerKind::Group || layer.depth == MaxDepth) continue;
        const bool hidden = parent >= 0 && !layers[parent].visible;
        const bool pass = layer.visible && layer.passesThrough() && layer.clipBase < 0;
        parents[layer.depth + 1] = hidden || pass ? parent : i;
    }
    return true;
}

// A new sibling inside an existing clipping chain must not become its new base.
void Document::inheritClipping(int index, Layer &node) const
{
    const auto &selected = layers[index];
    if (node.depth != selected.depth) return;
    const int base = selected.clipBase >= 0 ? selected.clipBase : index;
    if (layers[base].clipEnd > index) node.alpha = LayerAlpha::Clip;
}

namespace {
// A clone can refer to a keyframe outside the branch about to be flattened.
bool animatedSource(const Document &doc, const Layer &layer)
{
    if (layer.track || layer.motion) return true;
    if (layer.kind != LayerKind::Clone) return false;
    const int source = doc.indexOf(layer.sourceId);
    return source >= 0 && doc.layers[source].track;
}

bool shiftDepth(Document &doc, int first, int last, int delta)
{
    for (int i = first; i <= last; ++i) {
        doc.layers[i].depth += delta;
        if (doc.layers[i].depth > MaxDepth || doc.layers[i].depth < 0) return false;
    }
    return true;
}

// The insertion point is in the original array. Rotating keeps all children
// contiguous, even when the destination lies on the other side of a parent.
void moveBranch(Document &doc, int first, int last, int before)
{
    const int64_t selected = doc.layers[doc.active].id;
    const auto start = doc.layers.begin();
    if (before < first) {
        std::rotate(start + before, start + first, start + last + 1);
    } else if (before > last + 1) {
        std::rotate(start + first, start + last + 1, start + before);
    }
    doc.active = doc.indexOf(selected);
}
} // namespace

bool DesktopRaster::removeLayer(int index)
{
    return editBranches(index, &index, 1, NodeAction::DeleteBranches, false, {});
}

bool DesktopRaster::moveLayer(int from, int to)
{
    if (painting() || !hasLayer(from) || !hasLayer(to) ||
        m_current.parentOf(from) != m_current.parentOf(to)) return false;
    if (from == to) return true;
    if (!m_current.unlocked(from)) return false;
    auto next = m_current;
    moveBranch(next, next.firstInBranch(from), from, from < to ? to + 1 : next.firstInBranch(to));
    commit(std::move(next));
    return true;
}

bool DesktopRaster::setTimelineStatic(int64_t revision, int64_t layerId, bool foreground, bool enabled)
{
    if (revision != m_current.revision || !canChangeTime() || m_timeline || !m_current.animation) return false;
    const int index = m_current.indexOf(layerId);
    if (index < 0) return false;
    auto next = m_current;
    auto &settings = *next.animation;
    if (enabled && m_current.storyboardShots(layerId)) return false;
    auto &marker = foreground ? settings.foregroundId : settings.backgroundId;
    auto &other = foreground ? settings.backgroundId : settings.foregroundId;
    if (enabled) {
        const auto &layer = m_current.layers[index];
        if (layer.background || layer.depth != 0 || layer.kind == LayerKind::Group || layer.locked ||
            layer.maskSelected || (layer.track && layer.track->keys.size() > 1)) return false;
        // A top-level row starts before a group's children. Never split the group or displace paper.
        const int before = foreground ? int(next.layers.size()) : int(next.layers.front().background);
        if (marker == layerId && (index == before || index + 1 == before)) return true;
        moveBranch(next, index, index, before);
        marker = layerId;
        if (other == layerId) other = 0;
    } else {
        // Clearing is metadata only. An imported or subsequently locked layer may still be unmarked.
        if (marker != layerId) return false;
        marker = 0;
    }
    next.bindExposures();
    if (!next.updateTimelineRange()) return false;
    commit(std::move(next));
    return true;
}

bool DesktopRaster::framesToLayers(int64_t revision, int64_t layerId, std::u16string groupName,
                                   std::vector<FrameLayer> frames)
{
    if (revision != m_current.revision || !canChangeTime() || m_timeline || !m_current.animation ||
        frames.empty() || frames.size() > MaxFrameLayers || groupName.empty() || groupName.size() > MaxNameLength) {
        return false;
    }
    const int index = m_current.indexOf(layerId);
    const int count = int(frames.size());
    if (index < 0 || !m_current.unlocked(index, true) ||
        !m_current.fitsCanvas(m_current.width, m_current.height, count + 1)) return false;
    const auto &source = m_current.layers[index];
    if (!source.animatable() || !source.track || source.maskSelected || source.depth >= MaxDepth ||
        m_current.timelineStatic(source.id)) return false;

    // Never make a new group the base for existing clipped siblings. Children precede the group
    // in bottom-first order, with the last requested key on top and ready to paint.
    const auto &base = source.clipBase < 0 ? source : m_current.layers[source.clipBase];
    const int first = std::max(index, base.clipEnd) + 1;
    auto next = m_current;
    next.layers.insert(next.layers.begin() + first, count + 1, Layer{});
    auto &group = next.layers[first + count];
    group.id = m_nextId;
    group.name = std::move(groupName);
    group.kind = LayerKind::Group;
    group.depth = source.depth;
    int previous = -1;
    for (int i = 0; i < count; ++i) {
        auto &frame = frames[i];
        if (frame.time <= previous || frame.name.empty() || frame.name.size() > MaxNameLength) return false;
        const auto *key = source.track->frameAt(frame.time);
        if (!key || key->time != frame.time) return false;
        previous = frame.time;
        auto &layer = next.layers[first + i];
        layer.id = m_nextId + i + 1;
        layer.name = std::move(frame.name);
        layer.depth = source.depth + 1;
        // Share only the immutable unmasked paint device. Each subsequent edit replaces its own plane.
        layer.image = key->image;
    }
    next.active = first + count - 1;
    commit(std::move(next));
    m_nextId += count + 1;
    return true;
}

bool DesktopRaster::duplicateLayer(int index, std::u16string name, const std::vector<TextJson> &texts)
{
    if (painting() || !hasLayer(index) || name.size() > MaxNameLength ||
        !m_current.unlocked(m_current.parentOf(index))) return false;
    const int first = m_current.firstInBranch(index);
    const int count = index - first + 1;
    // The host regenerates object UUIDs. Require exactly one replacement for every copied text layer,
    // indexed in the original document so nested branches cannot receive a sibling's payload.
    if (!texts.empty() && texts.size() != m_current.layers.size()) return false;
    for (int i = 0; i < int(m_current.layers.size()); ++i) {
        // Panel IDs are persistent across reopening. Never produce a second group with the same IDs.
        if (i >= first && i <= index && m_current.layers[i].panelJson) return false;
        const auto &original = m_current.layers[i].textJson;
        const bool needed = i >= first && i <= index && original;
        if (needed != (!texts.empty() && bool(texts[i]))) return false;
        if (needed && (texts[i]->empty() || texts[i]->size() > MaxTextLength || *texts[i] == *original)) return false;
    }
    int planes = m_current.planeCount() + count;
    for (int i = first; i <= index; ++i) if (m_current.layers[i].mask) ++planes;
    if (!validDimensions(m_current.width, m_current.height, planes)) return false;
    auto next = m_current;
    const auto start = m_current.layers.begin();
    next.layers.insert(next.layers.begin() + index + 1, start + first, start + index + 1);
    int64_t nextId = m_nextId + count; // Keep copied host IDs contiguous for clone and selection remapping.
    for (int offset = 0; offset < count; ++offset) {
        auto &copy = next.layers[index + 1 + offset];
        copy.id = m_nextId + offset;
        copy.reference = copy.background = false;
        copy.uuid.clear();
        copy.motion.reset(); // Android clones get a new UUID, without the original motion asset.
        if (copy.mask) {
            ++next.maskCount;
            copy.maskId = nextId++;
            copy.maskUuid.clear();
        }
        if (copy.textJson) copy.textJson = texts[first + offset];
        if (copy.kind == LayerKind::Clone) {
            const int source = m_current.indexOf(copy.sourceId);
            if (source >= first && source <= index) copy.sourceId = m_nextId + source - first;
        }
    }
    // Unlike clones a duplicated branch can acquire independent copies of every key.
    if (!next.updateTimelineRange() || !validPatternBudget(next) || !next.duplicateSelections(first, index)) {
        return false;
    }
    next.active = index + count;
    next.layers[next.active].name = std::move(name);
    commit(std::move(next));
    m_nextId = nextId;
    return true;
}

// Insert the complete set at one boundary of the original tree. Remove only after validation,
// so overlapping selections, a locked ancestor or a surviving clone can never leave a partial edit.
bool DesktopRaster::editBranches(int anchor, const int *indices, int count, NodeAction action,
                                 bool aboveGroup, std::u16string name)
{
    const int size = int(m_current.layers.size());
    const bool group = action == NodeAction::Group;
    const bool remove = action == NodeAction::DeleteBranches;
    const bool inside = action == NodeAction::MoveInto;
    if (painting() || !hasLayer(anchor) || count < 0 || count > size || (!count && !group) ||
        name.size() > MaxNameLength || (count && !indices)) return false;
    if (!group && !remove && !inside && action != NodeAction::MoveAbove && action != NodeAction::MoveBelow) return false;
    if (group && !m_current.fitsCanvas(m_current.width, m_current.height, 1)) return false;
    const auto &layers = m_current.layers;
    std::array<bool, MaxLayers> chosen{};
    for (int k = 0; k < count; ++k) {
        if (!hasLayer(indices[k]) || !m_current.unlocked(indices[k])) return false;
        chosen[indices[k]] = true;
    }
    // Visit parents before their children. A selected parent owns its subtree exactly once.
    std::array<int, MaxLayers> roots;
    roots.fill(-1);
    for (int i = size - 1; i >= 0; --i) {
        if (!chosen[i] || roots[i] >= 0) continue;
        for (int j = m_current.firstInBranch(i); j <= i; ++j) {
            if (remove && (layers[j].locked || layers[j].maskLocked)) return false;
            roots[j] = i;
        }
    }
    int before = -1;
    int depth = 0;
    if (!remove) {
        if (roots[anchor] >= 0) {
            if (!group) return false;
            anchor = roots[anchor];
            aboveGroup = true;
        }
        const bool child = inside || (group && !aboveGroup && layers[anchor].kind == LayerKind::Group);
        if (child && layers[anchor].kind != LayerKind::Group) return false;
        if (!m_current.unlocked(child ? anchor : m_current.parentOf(anchor))) return false;
        depth = layers[anchor].depth + int(child);
        if (depth > MaxDepth) return false;
        before = child ? anchor : (action == NodeAction::MoveBelow ? m_current.firstInBranch(anchor) : anchor + 1);
    }

    auto next = m_current;
    next.layers.clear();
    for (int i = 0; i <= size; ++i) {
        if (i == before) {
            for (int j = 0; j < size; ++j) {
                if (roots[j] < 0) continue;
                auto layer = layers[j];
                layer.depth += depth + int(group) - layers[roots[j]].depth;
                if (layer.depth > MaxDepth) return false;
                next.layers.push_back(std::move(layer));
            }
            if (group) {
                Layer node;
                node.id = m_nextId;
                node.kind = LayerKind::Group;
                node.name = std::move(name);
                node.depth = depth;
                next.layers.push_back(std::move(node));
            }
        }
        if (i == size || roots[i] >= 0) continue;
        if (remove && layers[i].kind == LayerKind::Clone) {
            int source = m_current.indexOf(layers[i].sourceId);
            if (source < 0 || roots[source] >= 0) return false;
        }
        next.layers.push_back(layers[i]);
        if (remove && layers[i].clipBase >= 0 && roots[layers[i].clipBase] >= 0) {
            next.layers.back().alpha = LayerAlpha::Normal;
        }
    }
    if (next.layers.empty()) return false;
    if (!group && !remove && std::equal(layers.begin(), layers.end(), next.layers.begin(),
        [](const Layer &a, const Layer &b) { return a.id == b.id && a.depth == b.depth; })) return true;
    // Moving an inactive row selects it. For a multi-row move keep the active row if it moved too.
    int selected = m_current.active;
    if (!group && !remove && roots[selected] < 0) selected = indices[0];
    next.active = next.indexOf(group ? m_nextId : layers[selected].id);
    if (next.active < 0) {
        int below = 0;
        for (int i = 0; i < m_current.active; ++i) if (roots[i] < 0) ++below;
        // After deleting the active branch, select the nearest survivor below it.
        // If the bottom branch was removed, the first surviving row is the only neighbour.
        next.active = std::max(0, below - 1);
    }
    size_t removed = remove ? size - next.layers.size() : 0;
    if (remove) {
        for (int i = 0; i < size; ++i) if (roots[i] >= 0 && layers[i].mask) ++removed;
    }
    commit(std::move(next), removed * m_current.width * m_current.height * sizeof(Pixel));
    if (group) ++m_nextId;
    return true;
}

// Build a detached stack for both the canvas preview and commit. All source devices
// are shared read-only. Discarding a preview never changes active layer, history or damage.
bool DesktopRaster::prepareAdjustment(Document &next, int index, NodeAction action, int value,
                                      const Mapping &mapping, bool original) const
{
    if (painting() || !hasLayer(index) || !Adjustment(Pixel(value)).valid(mapping)) return false;
    const auto &selected = m_current.layers[index];
    if (action == NodeAction::SetAdjustment) {
        if (selected.kind != LayerKind::Adjustment || !m_current.unlocked(index)) return false;
        next = m_current;
        if (original) {
            // Match the Android compare gesture. Hide only this effect in the detached stack.
            next.layers[index].visible = false;
            return true;
        }
    } else {
        if (action != NodeAction::AddAdjustment && action != NodeAction::AddAdjustmentAbove) return false;
        const bool group = selected.kind == LayerKind::Group;
        if (action == NodeAction::AddAdjustmentAbove && !group) return false;
        const bool child = group && action == NodeAction::AddAdjustment;
        if (!m_current.unlocked(child ? index : m_current.parentOf(index)) ||
            (child && selected.depth >= MaxDepth) ||
            !m_current.fitsCanvas(m_current.width, m_current.height, 1)) return false;
        next = m_current;
        if (original) return true;
        next.active = index + int(!child);
        Layer layer;
        layer.id = m_nextId;
        layer.kind = LayerKind::Adjustment;
        layer.depth = selected.depth + int(child);
        m_current.inheritClipping(index, layer);
        next.layers.insert(next.layers.begin() + next.active, std::move(layer));
    }
    // A shortcut may edit a child of the active group. Only creation changes the current target.
    auto &effect = next.layers[action == NodeAction::SetAdjustment ? index : next.active];
    effect.argument = Pixel(value);
    effect.adjustmentLut.reset();
    effect.mapping = mapping;
    return next.resolveNodes();
}

bool DesktopRaster::renderDetachedRow(LayerArea &area, const Document &preview, int width, int height, int y,
                                         uint8_t *out) const
{
    return renderPreviewRow<MaxCanvasPreviewSide>(area, width, height, y, out,
                                                   [](Pixel p, int, int) { return p; }, &preview);
}

// Render only children. Group visibility, opacity, blend mode and clipping belong to the
// surrounding stack, not to the group's own alpha channel or the new flattened paint plane.
int DesktopRaster::renderGroupRows(int index, const std::function<void(int, const Pixel *)> &consume)
{
    const auto &group = m_current.layers[index];
    const int first = m_current.firstInBranch(index);
    if (first == index) return 0;
    Document children;
    children.width = m_current.width;
    children.height = m_current.height;
    children.layers.assign(m_current.layers.begin() + first, m_current.layers.begin() + index);
    for (auto &child : children.layers) {
        child.depth -= group.depth + 1;
        if (child.kind == LayerKind::Clone) {
            // Its read-only device is already resolved, including for an external source.
            child.kind = LayerKind::Paint;
            child.sourceId = 0;
        }
    }
    if (!children.resolveNodes()) return -1;
    if (children.strokeMargin) {
        const bool ok = renderDocumentRows(children, [&](int y, const Pixel *row) {
            consume(y, row);
            return true;
        });
        return ok ? children.planeCount() : -1;
    }
    Pixel row[MaxSide];
    if (children.filterMargin) projectArea(children, {0, 0, children.width, children.height});
    for (int y = 0; y < children.height; ++y) {
        if (children.filterMargin) {
            consume(y, m_filterArea.pixels.data() + y * children.width);
            continue;
        }
        std::fill_n(row, children.width, 0u);
        for (int x = 0; x < children.width; x += Raster::Side) {
            const int end = std::min(x + Raster::Side, children.width);
            compositeStack<Raster::Side>(children, row + x, end - x, y, x, nullptr, [&](int i, Pixel *target) {
                compositeLayer(children.layers[i], x, end, y, target);
            });
        }
        consume(y, row);
    }
    return children.planeCount();
}

bool DesktopRaster::flattenGroup(int index)
{
    const auto &group = m_current.layers[index];
    // A pass-through branch can depend on pixels outside it. Flattening just its
    // children against transparency would bake the wrong backdrop.
    if (group.kind != LayerKind::Group || group.passThrough || group.mask || group.motion || group.panelJson ||
        !m_current.unlocked(index)) return false;
    const int first = m_current.firstInBranch(index);
    if (first == index) return false;
    // Refuse to leave dangling references to any source removed with the children.
    for (int i = 0; i < int(m_current.layers.size()); ++i) {
        const auto &layer = m_current.layers[i];
        if (i >= first && i < index) {
            if (layer.locked || layer.maskLocked || layer.textJson || layer.panelJson || layer.ink ||
                animatedSource(m_current, layer)) return false;
        } else if (layer.kind == LayerKind::Clone) {
            const int source = m_current.indexOf(layer.sourceId);
            if (source >= first && source < index) return false;
        }
    }

    auto image = std::make_shared<Raster>(m_current.width, m_current.height);
    const int planes = renderGroupRows(index, [&](int y, const Pixel *row) { image->putRow(y, row); });
    if (planes < 1) return false;
    auto next = m_current;
    next.layers[index].kind = LayerKind::Paint;
    next.layers[index].image = std::move(image);
    next.layers.erase(next.layers.begin() + first, next.layers.begin() + index);
    next.active = first;
    const size_t cost = size_t(planes) * next.width * next.height * sizeof(Pixel);
    commit(std::move(next), cost);
    return true;
}

bool DesktopRaster::setFillLayerPattern(int index, int width, int height, PatternTile tile)
{
    if (painting() || !hasLayer(index) || !m_current.unlocked(index, true) ||
        !tile || width < 1 || height < 1 || width > MaxPatternSide || height > MaxPatternSide ||
        tile->size() != size_t(width * height)) return false;
    const auto &layer = m_current.layers[index];
    if (!layer.isFill() || layer.maskSelected) return false;
    // Android fills a marked paint device over the canvas bounds. Only imported
    // generators retain a separate tile and repeat it when the canvas expands.
    if (layer.kind != LayerKind::Pattern) {
        commitLayerAt(index, repeatPattern(tile, width, height, m_current.width, m_current.height));
        return true;
    }
    const Pixel dimensions = Pixel(width << 16 | height);
    if (layer.pattern && layer.argument == dimensions && *tile == *layer.pattern) return true;
    auto next = m_current;
    auto &destination = next.layers[index];
    destination.argument = dimensions;
    destination.pattern = std::move(tile);
    destination.image.reset();
    if (!validPatternBudget(next)) return false;
    commit(std::move(next), size_t(m_current.width) * m_current.height * sizeof(Pixel));
    return true;
}

bool DesktopRaster::changeNode(int index, NodeAction action, int value, std::u16string name, const Mapping &mapping)
{
    if (mapping && action != NodeAction::AddAdjustment && action != NodeAction::AddAdjustmentAbove &&
        action != NodeAction::SetAdjustment) return false;
    if (painting() || !hasLayer(index) || name.size() > MaxNameLength) return false;
    if (action == NodeAction::SetBackground) {
        // Only this explicit operation may replace locked paper. A hidden background stays hidden.
        const Pixel color = Pixel(value);
        if (!m_current.layers[index].background || !m_current.backgroundColor || (color >> 24) != 255) return false;
        if (color == m_current.backgroundColor) return true;
        auto next = m_current;
        next.layers[index].image = std::make_shared<Raster>(next.width, next.height, color);
        const size_t cost = size_t(next.width) * next.height * sizeof(Pixel);
        commit(std::move(next), cost);
        return true;
    }
    if (action == NodeAction::StampVisible || action == NodeAction::StampVisibleAbove) {
        // Both wire codes stamp the whole projection at the root, independently of
        // the selected branch's lock, clipping and insertion mode. Skip view overlays.
        if (!m_current.fitsCanvas(m_current.width, m_current.height, 1)) return false;
        const Pixel *projection = render();
        if (!projection) return false;
        auto next = m_current;
        auto image = std::make_shared<Raster>(next.width, next.height);
        for (int y = 0; y < next.height; ++y) image->putRow(y, projection + y * next.width);
        Layer node;
        node.id = m_nextId;
        node.name = std::move(name);
        node.image = std::move(image);
        next.active = int(next.layers.size());
        next.layers.push_back(std::move(node));
        commit(std::move(next), 0);
        ++m_nextId;
        return true;
    }
    if (action == NodeAction::FlattenGroup) return flattenGroup(index);
    if ((action >= NodeAction::AddMask && action <= NodeAction::RemoveMask) ||
        action == NodeAction::LockMask || action == NodeAction::RenameMask || action == NodeAction::SetMaskOpacity) {
        return changeMask(index, action, value, std::move(name));
    }
    if (action == NodeAction::AddAdjustment || action == NodeAction::AddAdjustmentAbove ||
        action == NodeAction::SetAdjustment) {
        Document next;
        if (!prepareAdjustment(next, index, action, value, mapping)) return false;
        const bool add = action != NodeAction::SetAdjustment;
        if (add) next.layers[next.active].name = std::move(name);
        else if (m_current.layers[index].argument == Pixel(value)) {
            const auto &existing = m_current.layers[index].mapping;
            if (existing == mapping || (existing && mapping && *existing == *mapping)) return true;
        }
        commit(std::move(next), 0);
        if (add) ++m_nextId;
        return true;
    }
    if (action == NodeAction::Group) return editBranches(index, &index, 1, action, true, std::move(name));
    if (action == NodeAction::MoveAbove || action == NodeAction::MoveBelow || action == NodeAction::MoveInto) {
        return editBranches(value, &index, 1, action, false, {});
    }
    const auto &selected = m_current.layers[index];
    const int first = m_current.firstInBranch(index);
    const bool group = selected.kind == LayerKind::Group;
    const bool vector = action == NodeAction::AddVector || action == NodeAction::AddVectorAbove;
    const bool stroke = action == NodeAction::AddStroke || action == NodeAction::AddStrokeAbove;
    const bool above = action == NodeAction::AddPaintAbove || action == NodeAction::AddFillAbove ||
                       action == NodeAction::AddStrokeAbove || action == NodeAction::AddVectorAbove;
    if (above && !group) return false;
    const bool adding = above || stroke || vector || action == NodeAction::AddFill || action == NodeAction::Clone;
    if (adding && !m_current.fitsCanvas(m_current.width, m_current.height, 1)) return false;
    const int parent = m_current.parentOf(index);
    const bool sibling = above || action == NodeAction::Clone ||
        ((stroke || vector || action == NodeAction::AddFill) && !group);
    if (!m_current.unlocked(sibling ? parent : index)) return false;
    auto next = m_current;
    auto &layers = next.layers;
    next.active = index;
    size_t cost = 0;
    switch (action) {
    case NodeAction::SetPassThrough:
        if (!group || (value != 0 && value != 1)) return false;
        if (selected.passThrough == bool(value)) return true;
        layers[index].passThrough = bool(value);
        break;
    case NodeAction::SetAlpha:
        if (value < int(LayerAlpha::Normal) || value > int(LayerAlpha::Inherit)) return false;
        if (value == int(LayerAlpha::Clip) &&
            (first == 0 || layers[first - 1].depth != selected.depth)) return false;
        if (index == 0 && value != int(LayerAlpha::Normal)) return false;
        if (selected.alpha == LayerAlpha(value)) return true;
        layers[index].alpha = LayerAlpha(value);
        break;
    case NodeAction::AddFill:
    case NodeAction::AddFillAbove:
    case NodeAction::AddPaintAbove:
    case NodeAction::AddStroke:
    case NodeAction::AddStrokeAbove:
    case NodeAction::AddVector:
    case NodeAction::AddVectorAbove:
    case NodeAction::Clone: {
        Layer node;
        node.name = std::move(name);
        node.id = m_nextId;
        node.depth = selected.depth;
        if (action == NodeAction::AddPaintAbove || stroke || vector) {
            if (!above && group && ++node.depth > MaxDepth) return false;
            if (stroke) {
                node.stroke.emplace();
                m_current.inheritClipping(index, node);
            }
            node.image = std::make_shared<Raster>(next.width, next.height);
            if (vector) {
                node.kind = LayerKind::Vector;
                node.ink = std::make_shared<VectorInk>();
                m_current.inheritClipping(index, node);
            } else {
                next.initializeCel(node, false);
            }
        } else if (action == NodeAction::AddFill || action == NodeAction::AddFillAbove) {
            node.kind = LayerKind::Fill;
            node.argument = Pixel(value);
            if (!above && group && ++node.depth > MaxDepth) return false;
        } else {
            if (selected.kind != LayerKind::Paint) return false;
            node.kind = LayerKind::Clone;
            node.sourceId = selected.id;
        }
        if (node.depth == selected.depth) ++next.active;
        layers.insert(layers.begin() + next.active, std::move(node));
        break;
    }
    case NodeAction::Ungroup:
        if (!group || selected.mask || selected.motion || selected.panelJson || layers.size() == 1 ||
            !shiftDepth(next, first, index - 1, -1)) return false;
        layers.erase(layers.begin() + index);
        next.active = std::max(0, index - 1);
        break;
    case NodeAction::MoveOut:
        if (parent < 0 || !shiftDepth(next, first, index, -1)) return false;
        moveBranch(next, first, index, parent + 1);
        break;
    case NodeAction::SetFill:
        if (!selected.isFill() || selected.maskSelected) return false;
        if (selected.kind == LayerKind::Fill && selected.argument == Pixel(value)) return true;
        layers[index].kind = LayerKind::Fill;
        layers[index].pattern.reset();
        layers[index].argument = Pixel(value);
        layers[index].image.reset();
        cost = size_t(next.width) * next.height * sizeof(Pixel);
        break;
    case NodeAction::Rasterize:
        if (selected.maskSelected || animatedSource(m_current, selected)) return false;
        if (selected.stroke) {
            // Keep the editable mask and layer properties. They belong outside the raw ink effect.
            layers[index].image = styledImage(selected);
            layers[index].stroke.reset();
            cost = size_t(next.width) * next.height * sizeof(Pixel);
            break;
        }
        if (selected.ink) {
            layers[index].ink.reset();
            layers[index].kind = LayerKind::Paint;
            break;
        }
        if (selected.textJson) {
            layers[index].textJson.reset();
            break;
        }
        if (selected.kind == LayerKind::Adjustment) {
            if (layers.size() == 1) return false;
            // As in ReverieCore::rasterizeLayer, process lower siblings independently. In
            // this stack a group follows its children. Visit it first so that an invisible
            // or locked group protects the entire branch, including nested groups.
            const int limit = selected.clipBase >= 0 ? next.firstInBranch(selected.clipBase) : 0;
            for (int i = index - 1; selected.opacity && i >= limit && layers[i].depth >= selected.depth; --i) {
                auto &target = layers[i];
                if (animatedSource(m_current, target)) return false;
                if (!target.visible || target.locked || target.background) {
                    i = next.firstInBranch(i);
                } else if (target.ink) {
                    return false;
                } else if ((target.kind == LayerKind::Paint || target.isFill()) &&
                           (target.stroke || !bakeAdjustment(target, selected, cost))) {
                    return false;
                }
            }
            // Remove the filter even with no eligible targets. Never reattach its clipped
            // dependents to a different base just because that layer is now below them.
            for (auto &layer : layers) {
                if (layer.clipBase == index) layer.alpha = LayerAlpha::Normal;
            }
            layers.erase(layers.begin() + index);
            next.active = std::max(0, index - 1);
            break;
        }
        if (selected.kind != LayerKind::Clone && !selected.isFill()) return false;
        layers[index].pattern.reset();
        layers[index].kind = LayerKind::Paint;
        layers[index].sourceId = 0;
        layers[index].argument = 0;
        break;
    default:
        return false;
    }
    commit(std::move(next), cost);
    if (adding) ++m_nextId;
    return true;
}
} // namespace reverie::desktop
