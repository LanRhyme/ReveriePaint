// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopPointerWindows.h"
#include "DesktopTablet.h"

#include <algorithm>
#include <array>
#include <climits>
#include <cstddef>
#include <iterator>
#include <optional>
#include <utility>

namespace desktop::tablet {
namespace {

// WinTab 1.1 LOGCONTEXTA and AXIS use 32-bit fields even on Win64. No vendor headers
// or import library are needed. Check the driver's record sizes before reading either.
struct LogContext {
    char name[40];
    UINT options, status, locks, msgBase, device, pktRate;
    DWORD pktData, pktMode, moveMask, btnDnMask, btnUpMask;
    LONG inOrgX, inOrgY, inOrgZ, inExtX, inExtY, inExtZ;
    LONG outOrgX, outOrgY, outOrgZ, outExtX, outExtY, outExtZ;
    DWORD sensX, sensY, sensZ;
    BOOL sysMode;
    int sysOrgX, sysOrgY, sysExtX, sysExtY;
    DWORD sysSensX, sysSensY;
};
struct Axis {
    LONG minimum, maximum;
    UINT units;
    DWORD resolution;
};
static_assert(sizeof(LogContext) == 172 && offsetof(LogContext, sysMode) == 144);
static_assert(sizeof(Axis) == 16);

constexpr UINT defaultSystemContext = 4; // WTI_DEFSYSCTX
constexpr UINT devices = 100;           // WTI_DEVICES
constexpr UINT normalPressure = 15;     // DVC_NPRESSURE
constexpr UINT systemCursor = 0x0001;   // CXO_SYSTEM
constexpr UINT notifications = 0x0004 | 0x0008; // CXO_MESSAGES | CXO_CSRMESSAGES

// Absolute packet fields, in increasing PK_* bit order. No pointer-sized HCTX field.
constexpr DWORD fields = 0x0080 | 0x0100 | 0x0400; // PK_X | PK_Y | PK_NORMAL_PRESSURE
struct Packet {
    LONG x, y;
    UINT pressure;
};
static_assert(sizeof(Packet) == 12);

bool validSystemMapping(const LogContext &context, int x, int y, int width, int height)
{
    // Relative mouse mode has no absolute screen mapping. The driver's selected monitor
    // may be only part of the virtual desktop and may start at a negative coordinate.
    auto fits = [](int origin, int extent, std::int64_t start, int size) {
        return extent > 0 && origin >= start && std::int64_t(origin) + extent <= start + size;
    };
    return (context.options & systemCursor) && !context.sysMode &&
           context.inExtX > 0 && context.inExtY > 0 &&
           fits(context.sysOrgX, context.sysExtX, x, width) && fits(context.sysOrgY, context.sysExtY, y, height);
}

bool validPacketLayout(const LogContext &context)
{
    return context.pktData == fields && !(context.pktMode & fields) && !(context.options & notifications) &&
           !context.outOrgX && !context.outOrgY && context.outExtX > 0 && context.outExtY > 0;
}

bool validPressureAxis(const Axis &axis)
{
    return axis.minimum >= 0 && axis.maximum > axis.minimum;
}

// Context and pressure axis were validated on open. Coordinates are inclusive at the
// tablet endpoints and exclusive at the right and bottom edges of the client rectangle.
std::optional<Sample> mapPacket(const Packet &p, const LogContext &map, const Axis &axis, POINT origin, RECT rect)
{
    if (p.x < 0 || p.x > map.outExtX || p.y < 0 || p.y > map.outExtY ||
        p.pressure > UINT(axis.maximum)) return std::nullopt;
    auto pixel = [](std::int64_t value, LONG range, int extent) {
        return (value * (extent - 1) + range / 2) / range;
    };
    const auto x = pixel(p.x, map.outExtX, map.sysExtX) + map.sysOrgX - origin.x;
    const auto y = pixel(map.outExtY - p.y, map.outExtY, map.sysExtY) + map.sysOrgY - origin.y;
    if (x < 0 || x >= rect.right || y < 0 || y >= rect.bottom) return std::nullopt;
    const LONG pressure = std::max(0L, LONG(p.pressure) - axis.minimum);
    return Sample{int(x), int(y), float(pressure) / float(axis.maximum - axis.minimum)};
}

HMODULE loadDriver()
{
    wchar_t path[MAX_PATH];
    constexpr wchar_t filename[] = L"\\Wintab32.dll";
    const UINT length = GetSystemDirectoryW(path, MAX_PATH);
    if (!length || length > std::size(path) - std::size(filename)) return nullptr;
    std::copy(std::begin(filename), std::end(filename), path + length);
    return LoadLibraryExW(path, nullptr, LOAD_LIBRARY_SEARCH_SYSTEM32);
}

class WinTabDriver {
public:
    explicit WinTabDriver(HWND window) : m_window(window) {}

    ~WinTabDriver()
    {
        if (m_context) m_close(m_context);
        if (m_driver) FreeLibrary(m_driver);
    }

    bool initialize()
    {
        pointer::Surface target;
        if (!surface(target)) return false;
        m_driver = loadDriver();
        if (!m_driver) return false;
        const auto info = pointer::resolve<UINT (WINAPI *)(UINT, UINT, void *)>(m_driver, "WTInfoA");
        const auto create = pointer::resolve<HANDLE (WINAPI *)(HWND, LogContext *, BOOL)>(m_driver, "WTOpenA");
        const auto get = pointer::resolve<BOOL (WINAPI *)(HANDLE, LogContext *)>(m_driver, "WTGetA");
        const auto queueSize = pointer::resolve<int (WINAPI *)(HANDLE)>(m_driver, "WTQueueSizeGet");
        m_packets = pointer::resolve<decltype(m_packets)>(m_driver, "WTPacketsGet");
        m_close = pointer::resolve<decltype(m_close)>(m_driver, "WTClose");
        if (!info || !create || !get || !queueSize || !m_packets || !m_close) return false;

        LogContext config{};
        if (info(defaultSystemContext, 0, nullptr) != sizeof(config) ||
            info(defaultSystemContext, 0, &config) != sizeof(config) || !validMapping(config)) return false;

        // Leave the system cursor, tablet input area, acceleration and button mappings alone.
        // Request a private absolute packet stream in the tablet's native bottom-up coordinates.
        config.options &= ~notifications;
        config.pktData = config.moveMask = fields;
        config.pktMode = 0;
        config.outOrgX = config.outOrgY = 0;
        config.outExtX = config.inExtX;
        config.outExtY = config.inExtY;
        m_context = create(m_window, &config, TRUE);
        if (!m_context || !get(m_context, &m_map) || !validMapping(m_map) ||
            !validPacketLayout(m_map)) return false;

        // Query the actual opened device. Some drivers substitute a different default tablet.
        if (m_map.device >= 100) return false;
        const UINT category = devices + m_map.device;
        if (info(category, normalPressure, nullptr) != sizeof(Axis) ||
            info(category, normalPressure, &m_pressure) != sizeof(Axis) ||
            !validPressureAxis(m_pressure)) return false;
        m_queueSize = queueSize(m_context);
        return m_queueSize > 0 && m_queueSize <= 65536;
    }

    int read(Sample *out, int capacity)
    {
        if (!out || capacity <= 0) return 0;
        pointer::Surface target;
        const bool usable = surface(target) && validMapping(m_map);
        int count = 0, next = 0;
        // A queue's worth of packets bounds EDT work even while the pen is producing more.
        Packet packets[64];
        for (int remaining = m_queueSize; remaining > 0;) {
            const int request = std::min(remaining, int(std::size(packets)));
            const int n = m_packets(m_context, request, packets);
            if (n < 0 || n > request) return 0;
            for (int i = 0; usable && i < n; ++i) {
                const auto sample = mapPacket(packets[i], m_map, m_pressure, target.origin, target.client);
                if (!sample) continue;
                out[next] = *sample;
                if (++next == capacity) next = 0;
                if (count < capacity) ++count;
            }
            if (n < request) break;
            remaining -= n;
        }
        if (count == capacity && next) std::rotate(out, out + next, out + count);
        return count;
    }

private:
    bool surface(pointer::Surface &target) const
    {
        return pointer::localOwner(m_window) && pointer::api().surface(m_window, target);
    }

    static bool validMapping(const LogContext &context)
    {
        const auto metrics = pointer::api().getSystemMetrics;
        return validSystemMapping(context, metrics(SM_XVIRTUALSCREEN), metrics(SM_YVIRTUALSCREEN),
                                  metrics(SM_CXVIRTUALSCREEN), metrics(SM_CYVIRTUALSCREEN));
    }

    HWND m_window;
    HMODULE m_driver = nullptr;
    HANDLE m_context = nullptr;
    BOOL (WINAPI *m_close)(HANDLE) = nullptr;
    int (WINAPI *m_packets)(HANDLE, int, void *) = nullptr;
    LogContext m_map{};
    Axis m_pressure{};
    int m_queueSize = 0;
};

// WM_POINTER and WinTab may describe the very same contact. While receiving real pressure
// from the primary pen, drain WinTab but never enqueue a duplicate of the promoted mouse event.
class Pen final : public pointer::Listener {
public:
    void cancel(DWORD tick) override
    {
        m_tracking = false;
        if (!m_contact && !m_size) return;
        m_size = 0;
        release(tick);
    }

    bool handle(const pointer::Message &message) override
    {
        const auto &p = message.info;
        const bool known = m_tracking && message.id == m_id;
        if (known && (message.code == WM_POINTERLEAVE || message.code == WM_POINTERCAPTURECHANGED)) {
            cancel(message.tick);
            return false;
        }
        const bool down = message.code == WM_POINTERDOWN;
        const bool up = message.code == WM_POINTERUP;
        if (!down && (!known || (!up && message.code != WM_POINTERUPDATE))) return false;
        const auto flags = p.pointerFlags;
        if (message.type != PT_PEN || !(flags & POINTER_FLAG_PRIMARY)) {
            if (known) cancel(message.tick);
            return false;
        }
        if (down && m_tracking) cancel(message.tick);
        const auto required = down ? POINTER_FLAG_DOWN : up ? POINTER_FLAG_UP : POINTER_FLAG_UPDATE;
        if (!message.valid || p.pointerType != PT_PEN || p.pointerId != message.id ||
            !(flags & required) || (flags & (POINTER_FLAG_CANCELED | POINTER_FLAG_CAPTURECHANGED)) ||
            DWORD(message.tick - p.dwTime) > maxAge || (!down && DWORD(p.dwTime - m_time) > INT_MAX)) {
            cancel(message.tick);
            return false;
        }
        if (up) {
            m_tracking = false;
            if (m_contact) release(message.tick);
            return false;
        }
        if (!(flags & POINTER_FLAG_INCONTACT)) {
            cancel(message.tick);
            return false;
        }
        const auto &surface = message.surface;
        const auto x = std::int64_t(p.ptPixelLocation.x) - surface.origin.x;
        const auto y = std::int64_t(p.ptPixelLocation.y) - surface.origin.y;
        const bool inside = x >= 0 && y >= 0 && x < surface.client.right && y < surface.client.bottom;
        if (down && !inside) return false;
        // A zero-pressure down can precede the first measurable move. Keep its identity,
        // never manufacture a default pressure for that down or for a mask-less device.
        m_tracking = true;
        m_id = message.id;
        m_time = p.dwTime;
        if (!inside || !message.hasPressure || !message.pressure || message.pressure > 1024) {
            if (m_contact) release(message.tick);
            return false;
        }
        m_contact = true;
        push({int(x), int(y), float(message.pressure) / 1024.f}, p.dwTime);
        return false;
    }

    // The caller has already drained at most one driver queue into out. Ink replaces that
    // batch only if present, including a short guard after up against lagging WinTab packets.
    int read(Sample *out, int capacity, DWORD now, int winTabCount)
    {
        if (lost) return -1;
        if (!out || capacity <= 0) return 0;
        if (m_recent && DWORD(now - m_last) > maxAge) {
            m_recent = false;
            m_size = 0;
        }
        if (!m_recent) return winTabCount;
        int n = 0;
        m_size = std::min(m_size, unsigned(capacity));
        while (m_size) {
            const auto &entry = m_entries[(m_next + limit - m_size) % limit];
            --m_size;
            if (DWORD(now - entry.time) <= maxAge) out[n++] = entry.sample;
        }
        return n;
    }

private:
    void release(DWORD tick)
    {
        m_contact = false;
        push({0, 0, 0.f}, tick);
    }

    void push(Sample sample, DWORD tick)
    {
        m_entries[m_next] = {sample, tick};
        if (++m_next == limit) m_next = 0;
        if (m_size < limit) ++m_size;
        m_recent = true;
        m_last = tick;
    }

    static constexpr DWORD maxAge = 64; // Same bound as TabletSamples, including a stalled EDT.
    static constexpr unsigned limit = 64;
    struct Entry { Sample sample; DWORD time; };
    std::array<Entry, limit> m_entries{};
    unsigned m_size = 0, m_next = 0;
    UINT32 m_id = 0;
    DWORD m_time = 0, m_last = 0;
    bool m_tracking = false, m_contact = false, m_recent = false;
};

int requestedBackends(Protocol protocol)
{
    switch (protocol) {
    case Protocol::Auto: return WinTab | WindowsInk;
    case Protocol::WinTab: return WinTab;
    case Protocol::WindowsInk: return WindowsInk;
    }
    return 0;
}

class WindowsTablet final : public Source {
public:
    explicit WindowsTablet(HWND window) : m_window(window), m_subscription(window, pointer::Channel::Pen, m_pen) {}

    bool initialize(Protocol protocol)
    {
        const auto requested = requestedBackends(protocol);
        const auto &user = pointer::api();
        pointer::Surface target;
        if (!requested || !pointer::localOwner(m_window) || !user.surface(m_window, target)) return false;
        if (requested & WinTab) {
            auto driver = std::make_unique<WinTabDriver>(m_window);
            if (driver->initialize()) m_driver = std::move(driver);
        }
        // SM_DIGITIZER cannot prove a third-party driver will send WM_POINTER pressure.
        // Advertise an installed listener, not a connected pressure-capable pen.
        if ((requested & WindowsInk) && user.info && user.pen) m_ink = m_subscription.attach();
        return backends() != 0;
    }

    int backends() const override { return (m_driver ? WinTab : 0) | (m_ink ? WindowsInk : 0); }

    int read(Sample *out, int capacity) override
    {
        if (!out || capacity <= 0) return 0;
        const int fallback = m_driver ? m_driver->read(out, capacity) : 0;
        if (!m_ink) return fallback;
        const std::lock_guard<std::mutex> guard(pointer::windows().mutex);
        return m_pen.read(out, capacity, GetTickCount(), fallback);
    }

private:
    HWND m_window;
    std::unique_ptr<WinTabDriver> m_driver;
    Pen m_pen;
    pointer::Subscription m_subscription;
    bool m_ink = false;
};
} // namespace

std::unique_ptr<Source> open(std::uint64_t window, Protocol protocol)
{
    if (!window) return nullptr;
    const auto hwnd = reinterpret_cast<HWND>(window);
    auto source = std::make_unique<WindowsTablet>(hwnd);
    if (!source->initialize(protocol)) return nullptr;
    return source;
}
} // namespace desktop::tablet
