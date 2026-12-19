// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <cstddef>
#include <cstdint>
#include <deque>
#include <optional>

namespace reverie {

// The host acknowledges one undo/redo with a patch for each changed region.
// Keep the local edit watermark until the last patch, even if the user has
// already requested another undo or redo of the same stroke.
class CollabUndoWatermarks {
public:
    void clear() { m_pending.clear(); }

    void record(uint32_t id, bool redo, uint32_t watermark, size_t regions)
    {
        if (!regions) return;
        // A host may drop old history without replying. Bound pending requests.
        if (m_pending.size() >= 256) m_pending.pop_front();
        m_pending.push_back({id, redo, watermark, regions});
    }

    std::optional<uint32_t> consume(uint32_t id, bool redo)
    {
        for (auto it = m_pending.begin(); it != m_pending.end(); ++it) {
            if (it->id != id || it->redo != redo) continue;
            const auto watermark = it->watermark;
            if (--it->regions == 0) m_pending.erase(it);
            return watermark;
        }
        return std::nullopt;
    }

private:
    struct Request {
        uint32_t id;
        bool redo;
        uint32_t watermark;
        size_t regions;
    };
    std::deque<Request> m_pending;
};

} // namespace reverie
