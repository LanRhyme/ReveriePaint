// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <functional>

namespace reverie::desktop {

struct StampSketch {
    bool enabled = false;
    int width = 1;
    float probability = .5f, offset = .3f;
    bool simple = false, connect = true, magnet = true, randomRgb = false;
    bool randomOpacity = false, distanceOpacity = false, distanceDensity = true, antialias = false;
    float widthScale = 1, densityScale = 1, offsetScale = 1;

    bool valid() const
    {
        const auto unit = [](float value) { return value >= 0 && value <= 1; };
        return width >= 1 && width <= 100 && unit(probability) && offset >= 0 && offset <= 2 &&
               unit(widthScale) && unit(densityScale) && unit(offsetScale);
    }
};

// Link only to real pointer samples. Reusing the dab-spacing cursor here would change the drawing
// when a caller splits a stroke or adjusts spacing. Old bucket links expire as the ring wraps.
class SketchHistory {
public:
    static constexpr unsigned Capacity = 8192;
    static constexpr unsigned Candidates = 192;
    struct Sample {
        float x, y;
        uint64_t previous;
    };

    void reset()
    {
        m_heads.fill(0);
        m_count = 0;
    }

    uint64_t count() const { return m_count; }

    void add(float x, float y)
    {
        auto &head = m_heads[bucket(cell(x), cell(y))];
        m_samples[++m_count % Capacity] = {x, y, head};
        head = m_count;
    }

    template<class Visit>
    void neighbors(float x, float y, float radius, const Visit &visit) const
    {
        if (!m_count || !(radius > 0)) return;
        const int left = cell(x - radius), right = cell(x + radius);
        const int top = cell(y - radius), bottom = cell(y + radius);
        std::array<uint64_t, Candidates> found;
        unsigned used = 0;
        for (int cy = top; cy <= bottom; ++cy) {
            for (int cx = left; cx <= right; ++cx) {
                auto index = m_heads[bucket(cx, cy)];
                while (index && m_count - index < Capacity) {
                    const auto &point = m_samples[index % Capacity];
                    // Hash collisions must neither duplicate ink nor consume the line budget.
                    if (cell(point.x) == cx && cell(point.y) == cy &&
                        std::abs(point.x - x) <= radius && std::abs(point.y - y) <= radius) {
                        if (used < Candidates) {
                            found[used++] = index;
                            if (used == Candidates) std::make_heap(found.begin(), found.end(), std::greater<>{});
                        } else {
                            if (index <= found.front()) break;
                            std::pop_heap(found.begin(), found.end(), std::greater<>{});
                            found.back() = index;
                            std::push_heap(found.begin(), found.end(), std::greater<>{});
                        }
                    }
                    index = point.previous;
                }
            }
        }
        std::sort(found.begin(), found.begin() + used);
        for (unsigned i = 0; i < used; ++i) {
            const auto &point = m_samples[found[i] % Capacity];
            if (!visit(point.x, point.y, found[i])) return;
        }
    }

private:
    static constexpr unsigned Buckets = 4096;
    static int cell(float value) { return int(std::floor(value / 64.f)); }
    static unsigned bucket(int x, int y)
    {
        return (uint32_t(x) * 0x8da6b343u ^ uint32_t(y) * 0xd8163841u) % Buckets;
    }
    uint64_t m_count = 0;
    std::array<uint64_t, Buckets> m_heads{};
    std::array<Sample, Capacity> m_samples;
};

} // namespace reverie::desktop
