// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "DesktopPanelPaint.h"

namespace reverie::desktop {

struct PanelGroup {
    std::u16string name;
    PanelJson metadata;
    bool crop = true;
    std::vector<PanelContour> contours;
};

// A creation inserts one independent content layer per group. An update redraws only the
// generated planes in one existing group, even after a divide has given it multiple contours.
struct PanelChange {
    int64_t rootId = 0;
    int64_t groupId = 0;
    int64_t fillId = 0;
    int64_t borderId = 0;
    std::u16string rootName, fillName, contentName, borderName;
    PanelJson defaults;
    std::vector<PanelGroup> groups;
};

} // namespace reverie::desktop
