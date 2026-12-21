// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "ReverieCore.h"
#include <QSet>

namespace reverie {

// Only retain nodes which disappear on one side of the edit. Placement is relative to
// stable UUIDs, never to a flat index which another participant can change.
struct CollabLayerHistory {
    struct Item {
        QString uuid;
        QString parent;
        QString previous;
        KisNodeSP node;
        quint8 opacity = 255;
        bool clipped = false;
        bool move = false;
        bool restoreOpacity = false;
        bool restoreClip = false;
    };
    struct Scene {
        QString selection;
        QVector<Item> items;
    };
    Scene before;
    Scene after;
    QSet<QString> moved;
    qint64 retainedBytes = 0;

    static Scene capture(const ReverieCore &core);
    void finish(const ReverieCore &core);
    bool empty() const { return before.items.isEmpty() && after.items.isEmpty(); }
    bool canReplay(const ReverieCore &core, bool redo) const;
    void replay(ReverieCore &core, bool redo) const;
    bool wouldRemove(const QString &uuid, bool redo) const;
};

} // namespace reverie
