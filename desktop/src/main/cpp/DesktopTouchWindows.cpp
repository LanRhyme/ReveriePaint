// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopPointerWindows.h"
#include "DesktopTouch.h"

#include <array>
#include <climits>

namespace desktop::touch {
namespace {

using pointer::Message;

constexpr unsigned maxContacts = 32;
constexpr unsigned bufferSize = 256;

bool touchDigitizer(int flags)
{
    return (flags & NID_READY) && (flags & (NID_INTEGRATED_TOUCH | NID_EXTERNAL_TOUCH));
}

// Only consume a sequence that starts on this surface. A dropped transition invalidates
// the entire group: a later one-finger update cannot turn the remaining pinch into a stroke.
class Contacts final : public pointer::Listener {
public:
    void cancel(DWORD tick) override
    {
        if (!m_count && !m_size) return;
        m_waitForPrimary = true;
        m_count = m_head = 0;
        m_size = 1;
        m_samples[0] = {0, 0, 0, tick, Cancel};
    }

    bool handle(const Message &message) override
    {
        const auto &p = message.info;
        unsigned slot = 0;
        while (slot < m_count && m_ids[slot] != message.id) ++slot;
        const bool known = slot < m_count;
        if (message.code == WM_POINTERCAPTURECHANGED || message.code == WM_POINTERLEAVE) {
            if (known) cancel(message.tick);
            return known;
        }
        if (message.type != PT_TOUCH) {
            // GetPointerInfo can fail after capture loss. Never consume a real pen or mouse.
            if (known) cancel(message.tick);
            return known && !message.type;
        }
        const bool down = message.code == WM_POINTERDOWN;
        const bool up = message.code == WM_POINTERUP;
        if (!down && !up && message.code != WM_POINTERUPDATE) return false;
        if (!message.valid || p.pointerId != message.id || p.pointerType != PT_TOUCH) {
            if (!m_count && !m_waitForPrimary) return false;
            cancel(message.tick);
            return true;
        }

        const bool primary = (p.pointerFlags & POINTER_FLAG_PRIMARY) != 0;
        if (m_waitForPrimary) {
            if (!down || !primary) return true;
            m_waitForPrimary = false;
        }
        // Ignore a drag already owned by AWT before this listener was attached.
        if (!m_count && (!down || !primary)) return false;

        const auto flags = p.pointerFlags;
        const bool contact = (flags & POINTER_FLAG_INCONTACT) != 0;
        const auto required = down ? POINTER_FLAG_DOWN : up ? POINTER_FLAG_UP : POINTER_FLAG_UPDATE;
        const auto &surface = message.surface;
        const std::int64_t x = std::int64_t(p.ptPixelLocation.x) - surface.origin.x;
        const std::int64_t y = std::int64_t(p.ptPixelLocation.y) - surface.origin.y;
        const bool outside = x < 0 || y < 0 || x >= surface.client.right || y >= surface.client.bottom;
        if (down && !m_count && outside) return false;
        // A new primary cannot join a live group. Its presence implies a missed terminal message.
        const bool broken = down ? known || (m_count && primary) : !known;
        if (broken || (flags & (POINTER_FLAG_CANCELED | POINTER_FLAG_CAPTURECHANGED)) ||
            !(flags & required) || (up ? contact : !contact) || (down && (outside || m_count == maxContacts)) ||
            x < INT_MIN || x > INT_MAX || y < INT_MIN || y > INT_MAX ||
            (m_count && DWORD(p.dwTime - m_lastTick) > INT_MAX) || m_size == bufferSize) {
            cancel(message.tick);
            return true;
        }
        if (down) m_ids[m_count++] = p.pointerId;
        if (up) m_ids[slot] = m_ids[--m_count];
        m_lastTick = p.dwTime;
        m_samples[(m_head + m_size++) % bufferSize] = {
            p.pointerId, int(x), int(y), p.dwTime, down ? Down : up ? Up : Move,
        };
        return true;
    }

    int read(Sample *out, int capacity)
    {
        int n = 0;
        while (out && n < capacity && m_size) {
            out[n++] = m_samples[m_head];
            if (++m_head == bufferSize) m_head = 0;
            --m_size;
        }
        return n;
    }

private:
    std::array<UINT32, maxContacts> m_ids{};
    std::array<Sample, bufferSize> m_samples{};
    unsigned m_count = 0, m_head = 0, m_size = 0;
    DWORD m_lastTick = 0;
    bool m_waitForPrimary = false;
};

class WindowsTouch final : public Source {
public:
    explicit WindowsTouch(HWND window) : m_subscription(window, pointer::Channel::Touch, m_contacts) {}

    bool attach() { return m_subscription.attach(); }

    int read(Sample *out, int capacity) override
    {
        const std::lock_guard<std::mutex> guard(pointer::windows().mutex);
        const int n = m_contacts.read(out, capacity);
        return n || !m_contacts.lost ? n : -1;
    }

private:
    Contacts m_contacts;
    pointer::Subscription m_subscription;
};
} // namespace

std::unique_ptr<Source> open(std::uint64_t window)
{
    const auto hwnd = reinterpret_cast<HWND>(window);
    const auto &user = pointer::api();
    if (!hwnd || !pointer::localOwner(hwnd) || !touchDigitizer(user.getSystemMetrics(SM_DIGITIZER))) return nullptr;
    pointer::Surface surface;
    if (!user.info || !user.type || !user.surface(hwnd, surface)) return nullptr;
    auto source = std::make_unique<WindowsTouch>(hwnd);
    if (!source->attach()) return nullptr;
    return source;
}

} // namespace desktop::touch
