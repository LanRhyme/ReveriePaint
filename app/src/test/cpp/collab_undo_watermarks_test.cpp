// SPDX-License-Identifier: GPL-3.0-or-later
#include "CollabUndoWatermarks.h"
#include <cassert>

int main()
{
    reverie::CollabUndoWatermarks pending;
    pending.record(4, false, 5, 2);
    assert(pending.consume(4, false) == 5);
    pending.record(4, true, 6, 2);
    pending.record(4, false, 7, 1);
    assert(!pending.consume(3, false));
    // The second tile of the original undo must still protect edits 6 and 7.
    assert(pending.consume(4, false) == 5);
    assert(pending.consume(4, true) == 6);
    assert(pending.consume(4, true) == 6);
    assert(!pending.consume(4, true));
    assert(pending.consume(4, false) == 7);
    assert(!pending.consume(4, false));
    pending.record(8, false, 9, 0);
    assert(!pending.consume(8, false));
    pending.record(10, false, 11, 1);
    pending.clear();
    assert(!pending.consume(10, false));
}
