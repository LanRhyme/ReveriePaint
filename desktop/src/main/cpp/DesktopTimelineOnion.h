// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "DesktopRaster.h"
#include <algorithm>

namespace reverie::desktop {

// Borrow the document only during refresh(). A held exposure may point at the same raster as
// an independently editable duplicate. Select by key identity, never by raster address.
struct DesktopRaster::OnionLayer {
    struct Reference {
        int index;
        Pixel tint;
    };

    const RasterTrack *track;
    Reference references[FrameView::MaxGhosts];
    int count;
    int strength;

    void prepare(const FrameView &view, const Layer &layer, int time, bool blank)
    {
        track = layer.track.get();
        count = 0;
        strength = view.tint;
        for (int i = 0; i < view.count; ++i) {
            const auto [offset, tint] = view.ghosts[i];
            if (!(tint >> 24)) continue;
            int index;
            if (view.background == FrameView::TimelineExposures) {
                const auto *key = track->frameAt(time + offset);
                if (!key) continue;
                index = int(key - track->keys.data());
                // An uncommitted automatic blank splits the hold at the playhead. The old
                // exposure is still visible in the past, but not in the new blank's future.
                if (index == layer.exposure && (!blank || offset > 0)) continue;
            } else {
                index = layer.exposure + offset;
                if (blank && offset < 0) ++index;
                if (index < 0 || index >= int(track->keys.size())) continue;
            }
            add(index, tint);
        }
    }

    // Draw faint to strong. Adjacent times inside one hold contribute its strongest tint once.
    void add(int index, Pixel tint)
    {
        const auto alpha = tint >> 24;
        for (int i = 0; i < count; ++i) {
            if (references[i].index != index) continue;
            if ((references[i].tint >> 24) >= alpha) return;
            std::move(references + i + 1, references + count, references + i);
            --count;
            break;
        }
        int slot = count++;
        while (slot > 0 && (references[slot - 1].tint >> 24) > alpha) {
            references[slot] = references[slot - 1];
            --slot;
        }
        references[slot] = {index, tint};
    }

    // Never retain raster spans across accesses. The live source can share a device with a key.
    bool draw(int x, int y, int length, Pixel *out) const
    {
        bool present = false;
        for (int i = 0; i < count; ++i) {
            const auto [index, tint] = references[i];
            const Pixel *span = track->keys[index].image->span(x, y);
            if (!span) continue;
            if (!present) {
                std::fill_n(out, length, 0u);
                present = true;
            }
            for (int j = 0; j < length; ++j) {
                if (span[j] >> 24) out[j] = ghostPixel(out[j], span[j], tint, strength, tint >> 24);
            }
        }
        return present;
    }
};

// Resolve relative offsets once per damaged projection. Clones sample the same unmasked paint
// as their host and retain their own position, visibility, blending and clipping in the stack.
struct DesktopRaster::OnionView {
    OnionLayer tracks[MaxLayers];
    const OnionLayer *layers[MaxLayers]{};

    OnionView(const Document &doc, const FrameView &view, bool autoBlank)
    {
        for (int i = 0; i < int(doc.layers.size()); ++i) {
            const auto &layer = doc.layers[i];
            if (!layer.track || doc.timelineStatic(layer.id) || (!layer.track->onion && i != view.active)) continue;
            tracks[i].prepare(view, layer, doc.playhead(), autoBlank && i == doc.active);
            if (tracks[i].count) layers[i] = &tracks[i];
        }
        for (int i = 0; i < int(doc.layers.size()); ++i) {
            const auto &layer = doc.layers[i];
            if (layer.kind != LayerKind::Clone) continue;
            const int source = doc.indexOf(layer.sourceId);
            if (source >= 0) layers[i] = layers[source];
        }
    }
};

} // namespace reverie::desktop
