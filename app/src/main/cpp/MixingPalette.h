// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <array>
#include <cstdint>

namespace reverie {

// Local scratch surface, unrelated to the active document. Only accessed on
// the engine thread. Coordinates are in palette pixels, not document pixels.
class MixingPalette {
public:
    static constexpr int width = 384, height = 256, depth = 12;
    enum Command { Refresh, Paint, Blend, Move, Finish, Cancel, Clear, Undo, Redo, Pick };
    void apply(Command command, float x = 0, float y = 0, float radius = 0,
               uint32_t rgb = 0, bool pigment = false);
    void render(void *dest, int stride) const;
    uint32_t pick(float x, float y) const;
    int flags() const { return (m_undo ? 1 : 0) | (m_redo ? 2 : 0); }

private:
    using Surface = std::array<uint32_t, width * height>;
    std::array<Surface, depth + 1> m_history{};
    Surface m_preview{};
    std::array<uint8_t, width * height> m_coverage{};
    int m_index = 0, m_undo = 0, m_redo = 0;
    bool m_drawing = false, m_changed = false, m_pigment = false, m_blend = false;
    float m_x = 0, m_y = 0, m_radius = 0, m_distance = 0;
    uint32_t m_color = 0;

    const Surface &surface() const { return m_drawing ? m_preview : m_history[m_index]; }
    void commit();
    void dab(float x, float y);
    void drag(float x, float y, bool finish);
};

// Shared only by the single live app session. No document handles or JVM references.
MixingPalette &mixingPalette();

} // namespace reverie
