// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"

#include <algorithm>
#include <cmath>
#include <cstring>

namespace reverie::desktop {
namespace {
// Android LayerMotion.h and AnimationMotionModel store unaligned little-endian Int/Float words.
uint32_t word(const uint8_t *p)
{
    return unsigned(p[0]) | unsigned(p[1]) << 8 | unsigned(p[2]) << 16 | unsigned(p[3]) << 24;
}

float scalar(const uint8_t *p)
{
    const uint32_t bits = word(p);
    float value;
    static_assert(sizeof(value) == sizeof(bits));
    std::memcpy(&value, &bits, sizeof(value));
    return value;
}

void store(uint8_t *p, float value)
{
    uint32_t bits;
    std::memcpy(&bits, &value, sizeof(value));
    for (int i = 0; i < 4; ++i) p[i] = uint8_t(bits >> (i * 8));
}

double bezier(double x, const uint8_t *curve)
{
    const auto axis = [](double u, double a, double b) {
        const double v = 1 - u;
        return 3 * v * u * (v * a + u * b) + u * u * u;
    };
    if (x <= 0 || x >= 1) return x;
    double lo = 0, hi = 1;
    for (int i = 0; i < 24; ++i) {
        const double mid = (lo + hi) * .5;
        const double value = axis(mid, scalar(curve), scalar(curve + 8));
        if (value == x) return axis(mid, scalar(curve + 4), scalar(curve + 12));
        if (value < x) lo = mid;
        else hi = mid;
    }
    return axis((lo + hi) * .5, scalar(curve + 4), scalar(curve + 12));
}

bool bindMotion(Document &doc, int index, TimelineMotion motion, int64_t revision, std::u16string uuid)
{
    auto &layer = doc.layers[index];
    if (!layer.canMove() || !motion.valid()) return false;
    if (layer.uuid.empty()) {
        if (uuid.size() != 36) return false;
        for (const auto &other : doc.layers) if (other.uuid == uuid || other.maskUuid == uuid) return false;
        layer.uuid = std::move(uuid);
    }
    int budget = MaxTotalMotionKeys - motion.count();
    for (const auto &other : doc.layers) {
        if (&other != &layer && other.motion) budget -= other.motion->count();
    }
    if (budget < 0) return false;
    motion.revision = revision;
    layer.motion = std::make_shared<const TimelineMotion>(std::move(motion));
    return true;
}
} // namespace

int TimelineMotion::frame(int index) const
{
    return int(word(bytes.data() + 1 + index * stride()));
}

bool TimelineMotion::valid() const
{
    if (bytes.empty() || bytes.size() > MaxMotionBytes || (bytes[0] != 1 && bytes[0] != 2)) return false;
    if (bytes.size() % stride() != 1 || !count() || count() > MaxMotionKeys) return false;
    int previous = -1;
    for (int i = 0; i < count(); ++i) {
        const auto *key = bytes.data() + 1 + i * stride();
        if (word(key) > MaxTimelineTime || frame(i) <= previous) return false;
        previous = frame(i);
        for (int j = 4; j <= 24; j += 4) {
            if (!(std::abs(scalar(key + j)) <= 1000000.f)) return false;
        }
        const float scale = scalar(key + 12);
        if (scale < .01f || scale > 20 || word(key + 28) > (stride() == 48 ? 5u : 4u)) return false;
        for (int j = 32; j < stride(); j += 4) {
            const float v = scalar(key + j);
            if (!(v >= 0 && v <= 1)) return false;
        }
    }
    return true;
}

MotionPose TimelineMotion::sample(int time) const
{
    int lo = 0, hi = count();
    while (lo < hi) {
        const int mid = (lo + hi) / 2;
        if (frame(mid) <= time) lo = mid + 1;
        else hi = mid;
    }
    const int a = std::max(0, lo - 1), b = std::min(count() - 1, lo);
    const auto *left = bytes.data() + 1 + a * stride();
    const auto *right = bytes.data() + 1 + b * stride();
    double t = a == b ? 0. : double(time - frame(a)) / (frame(b) - frame(a));
    // The left key owns the outgoing segment. Angles interpolate directly, including whole turns.
    switch (word(left + 28)) {
    case 1: t *= t; break;
    case 2: t *= 2 - t; break;
    case 3: t = t * t * (3 - 2 * t); break;
    case 4: t = 0; break;
    case 5: t = bezier(t, left + 32); break;
    default: break;
    }
    const auto mix = [&](int pos) {
        const double start = scalar(left + pos);
        return start + (scalar(right + pos) - start) * t;
    };
    return {mix(4), mix(8), mix(12), mix(16), mix(20), mix(24)};
}

bool Document::hasMotion() const
{
    return std::any_of(layers.begin(), layers.end(), [](const Layer &layer) { return bool(layer.motion); });
}

// Conjugate the local transform when all document pixels are transformed. Pivots are positions,
// translations are vectors. A non-uniform stretch of a rotation cannot be expressed as a LayerPose.
bool Document::mapMotion(int64_t revision, double sx, double sy, double dx, double dy, bool swapAxes)
{
    for (auto &layer : layers) {
        if (!layer.motion) continue;
        auto motion = std::make_shared<TimelineMotion>(*layer.motion);
        for (int i = 0; i < motion->count(); ++i) {
            auto *key = motion->bytes.data() + 1 + i * motion->stride();
            const auto map = [&](int pos, double offsetX, double offsetY) {
                const float x = scalar(key + pos), y = scalar(key + pos + 4);
                store(key + pos, float((swapAxes ? y : x) * sx + offsetX));
                store(key + pos + 4, float((swapAxes ? x : y) * sy + offsetY));
            };
            map(4, 0, 0);
            map(20, dx, dy);
            const float angle = scalar(key + 16);
            if (angle && std::abs(sx) != std::abs(sy)) return false;
            if ((sx * sy < 0) != swapAxes) store(key + 16, -angle);
        }
        if (!motion->valid()) return false;
        motion->revision = revision;
        layer.motion = std::move(motion);
    }
    return true;
}

bool DesktopRaster::stageTimelineMotion(int index, TimelineMotion motion, std::u16string uuid)
{
    if (!m_timeline || !m_timeline->hasLayer(index)) return false;
    auto &doc = m_timeline->m_current;
    if (doc.layers[index].motion) return false;
    return bindMotion(doc, index, std::move(motion), m_nextRevision, std::move(uuid));
}

bool DesktopRaster::setTimelineMotion(int64_t revision, int64_t layerId, TimelineMotion motion, std::u16string uuid)
{
    if (m_current.revision != revision || !canChangeTime() || m_timeline) return false;
    const int index = m_current.indexOf(layerId);
    if (index < 0 || !m_current.unlocked(index)) return false;
    const auto &host = m_current.layers[index];
    if (!host.canMove() || host.maskSelected) return false;
    if (host.motion ? host.motion->bytes == motion.bytes : motion.bytes.empty()) return true;
    auto next = m_current;
    if (motion.bytes.empty()) next.layers[index].motion.reset();
    else if (!bindMotion(next, index, std::move(motion), m_nextRevision, std::move(uuid))) return false;
    if (!next.animation) next.animation.emplace();
    if (!next.updateTimelineRange()) return false;
    commit(std::move(next));
    return true;
}

bool DesktopRaster::renderMotionPreview(int64_t revision, int64_t layerId, TimelineMotion pose,
                                        int width, int height, const WriteRow &write)
{
    if (m_current.revision != revision || !canChangeTime() || m_timeline || !write ||
        width < 1 || width > m_current.width || height < 1 || height > m_current.height) return false;
    const int index = m_current.indexOf(layerId);
    if (index < 0 || !m_current.layers[index].canMove()) return false;
    if (pose.bytes.empty()) return renderSizedRows(m_current, width, height, write);
    if (!pose.valid() || pose.count() != 1 || pose.frame(0) != std::max(0, m_current.playhead())) return false;
    auto preview = m_current;
    preview.layers[index].motion = std::make_shared<const TimelineMotion>(std::move(pose));
    return renderSizedRows(preview, width, height, write);
}
} // namespace reverie::desktop
