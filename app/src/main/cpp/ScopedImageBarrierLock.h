// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "RenderLockGate.h"
#include <kis_image.h>

// Drain in-flight jobs before editing the graph. A surrounding undo macro
// already owns the scheduler lock, so it must never wait for its own jobs.
class ScopedImageBarrierLock {
public:
    explicit ScopedImageBarrierLock(KisImageSP image) : m_image(image)
    {
        if (m_image) {
            if (reverie::mayWaitForImage(m_image->locked())) {
                m_image->waitForDone();
            }
            m_image->barrierLock(m_image->locked());
        }
    }
    ~ScopedImageBarrierLock() { release(); }
    ScopedImageBarrierLock(const ScopedImageBarrierLock &) = delete;
    ScopedImageBarrierLock &operator=(const ScopedImageBarrierLock &) = delete;
    void release()
    {
        if (m_image) {
            m_image->unlock();
            m_image = KisImageSP();
        }
    }

private:
    KisImageSP m_image;
};
