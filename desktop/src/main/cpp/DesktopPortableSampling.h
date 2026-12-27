// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "DesktopAdjustment.h"
#include <future>
#include <thread>

namespace reverie::desktop {
// Large, expensive kernels read one immutable snapshot and write disjoint output rows.
// The engine thread handles one band and joins every task before publishing or releasing buffers.
// Small live redraws stay synchronous and allocate no jobs.
template<class Operation>
void samplingRows(DirtyRect rect, Operation run)
{
    if (rect.w * rect.h < 512 * 512) return run(0, rect.h);
    const int workers = std::min(int(std::thread::hardware_concurrency()), 4);
    if (workers < 2) return run(0, rect.h);
    std::future<void> jobs[3];
    for (int i = 1; i < workers; ++i) {
        jobs[i - 1] = std::async(run, rect.h * i / workers, rect.h * (i + 1) / workers);
    }
    run(0, rect.h / workers);
    for (int i = 0; i < workers - 1; ++i) jobs[i].get();
}

void applySamplingFilter(const Adjustment &filter, Pixel *pixels, const Pixel *source, FilterRegion region);
} // namespace reverie::desktop
