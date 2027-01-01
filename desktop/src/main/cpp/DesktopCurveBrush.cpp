// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopRaster.h"

#include <algorithm>

namespace reverie::desktop {

void DesktopRaster::curvePoint(Point p)
{
    auto &tip = *m_stamp;
    const auto &brush = tip.response.curveBrush;
    if (!tip.maximum || !(m_color >> 24) || !m_brushFlow) return;
    if (m_last.x == p.x && m_last.y == p.y) return;
    tip.curveHistory.append(p.x, p.y, brush.history);
    const auto v = tip.vary(tip.dabIndex++, p.pressure, p.tilt, 1);
    const DabFlow flow{m_brushFlow * v.flow, int(255 * v.opacity + .5f)};
    if (!flow.limit || !flow.amount || !p.pressure || !v.size) return;
    const auto response = [&](StampCurves::Channel channel) {
        return tip.response.value(channel, p.pressure, 1.f);
    };
    // In curvebrush the normal brush diameter controls line width, not the history window.
    const float width = std::max(.9f, 2 * m_radius * v.size * brush.widthScale * response(StampCurves::LineWidth));
    if (brush.connect) stampLine(m_last, p, width, 1, flow, m_color);
    const float alpha = brush.opacity * brush.opacityScale * response(StampCurves::CurvesOpacity);
    if (alpha <= 0) return;
    tip.curveHistory.trace(brush, width, m_copyCount + 1, [&](float x0, float y0, float x1, float y1) {
        stampLine({x0, y0, p.pressure}, {x1, y1, p.pressure}, width, alpha, flow, m_color);
    });
}

} // namespace reverie::desktop
