// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopTablet.h"

#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>

#include <algorithm>
#include <cstddef>
#include <iterator>
#include <optional>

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

template<class T>
T symbol(HMODULE library, const char *name)
{
    return reinterpret_cast<T>(GetProcAddress(library, name));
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

// Use the AWT process's existing User32 module. Never change the process or EDT DPI mode.
struct WindowApi {
    explicit WindowApi(HMODULE lib)
        : owner(symbol<decltype(owner)>(lib, "GetWindowThreadProcessId"))
        , ancestor(symbol<decltype(ancestor)>(lib, "GetAncestor"))
        , foreground(symbol<decltype(foreground)>(lib, "GetForegroundWindow"))
        , toScreen(symbol<decltype(toScreen)>(lib, "ClientToScreen"))
        , clientRect(symbol<decltype(clientRect)>(lib, "GetClientRect"))
        , metrics(symbol<decltype(metrics)>(lib, "GetSystemMetrics"))
        , threadDpi(symbol<decltype(threadDpi)>(lib, "GetThreadDpiAwarenessContext"))
        , windowDpi(symbol<decltype(windowDpi)>(lib, "GetWindowDpiAwarenessContext"))
        , awareness(symbol<decltype(awareness)>(lib, "GetAwarenessFromDpiAwarenessContext"))
    {}

    bool valid(HWND window) const
    {
        DWORD pid = 0;
        return owner && ancestor && foreground && toScreen && clientRect && metrics &&
               threadDpi && windowDpi && awareness && owner(window, &pid) && pid == GetCurrentProcessId() &&
               ancestor(window, GA_ROOT) == foreground() &&
               awareness(threadDpi()) == DPI_AWARENESS_PER_MONITOR_AWARE &&
               awareness(windowDpi(window)) == DPI_AWARENESS_PER_MONITOR_AWARE;
    }

    bool validMapping(const LogContext &context) const
    {
        return validSystemMapping(context, metrics(SM_XVIRTUALSCREEN), metrics(SM_YVIRTUALSCREEN),
                                  metrics(SM_CXVIRTUALSCREEN), metrics(SM_CYVIRTUALSCREEN));
    }

    decltype(&GetWindowThreadProcessId) owner;
    decltype(&GetAncestor) ancestor;
    decltype(&GetForegroundWindow) foreground;
    decltype(&ClientToScreen) toScreen;
    decltype(&GetClientRect) clientRect;
    decltype(&GetSystemMetrics) metrics;
    DPI_AWARENESS_CONTEXT (WINAPI *threadDpi)();
    DPI_AWARENESS_CONTEXT (WINAPI *windowDpi)(HWND);
    DPI_AWARENESS (WINAPI *awareness)(DPI_AWARENESS_CONTEXT);
};

class WinTab final : public Source {
public:
    WinTab(HWND window, HMODULE user32) : m_window(window), m_api(user32) {}

    ~WinTab() override
    {
        if (m_context) m_close(m_context);
        if (m_driver) FreeLibrary(m_driver);
    }

    bool initialize()
    {
        POINT origin{};
        RECT rect{};
        if (!surface(origin, rect)) return false;
        m_driver = loadDriver();
        if (!m_driver) return false;
        const auto info = symbol<UINT (WINAPI *)(UINT, UINT, void *)>(m_driver, "WTInfoA");
        const auto create = symbol<HANDLE (WINAPI *)(HWND, LogContext *, BOOL)>(m_driver, "WTOpenA");
        const auto get = symbol<BOOL (WINAPI *)(HANDLE, LogContext *)>(m_driver, "WTGetA");
        const auto queueSize = symbol<int (WINAPI *)(HANDLE)>(m_driver, "WTQueueSizeGet");
        m_packets = symbol<decltype(m_packets)>(m_driver, "WTPacketsGet");
        m_close = symbol<decltype(m_close)>(m_driver, "WTClose");
        if (!info || !create || !get || !queueSize || !m_packets || !m_close) return false;

        // Some tablet drivers (ex. VEIKK) write even when the output is null. Never ask for the size first.
        struct {
            LogContext data;
            char spare[340];
        } contextAnswer {};

        if (info(defaultSystemContext, 0, &contextAnswer) != sizeof(LogContext)) return false;
        LogContext config = contextAnswer.data;
        if (!m_api.validMapping(config)) return false;

        // Leave the system cursor, tablet input area, acceleration and button mappings alone.
        // Request a private absolute packet stream in the tablet's native bottom-up coordinates.
        config.options &= ~notifications;
        config.pktData = config.moveMask = fields;
        config.pktMode = 0;
        config.outOrgX = config.outOrgY = 0;
        config.outExtX = config.inExtX;
        config.outExtY = config.inExtY;
        m_context = create(m_window, &config, TRUE);
        if (!m_context || !get(m_context, &m_map) || !m_api.validMapping(m_map) ||
            !validPacketLayout(m_map)) return false;

        // Query the actual opened device. Some drivers substitute a different default tablet.
        if (m_map.device >= 100) return false;
        const UINT category = devices + m_map.device;
        struct {
            Axis data;
            char spare[496];
        } axisAnswer {};
        if (info(category, normalPressure, &axisAnswer) != sizeof(Axis)) return false;
        m_pressure = axisAnswer.data;
        if (!validPressureAxis(m_pressure)) return false;
        m_queueSize = queueSize(m_context);
        return m_queueSize > 0 && m_queueSize <= 65536;
    }

    int read(Sample *out, int capacity) override
    {
        if (!out || capacity <= 0) return 0;
        POINT origin{};
        RECT rect{};
        const bool usable = surface(origin, rect) && m_api.validMapping(m_map);
        int count = 0, next = 0;
        // A queue's worth of packets bounds EDT work even while the pen is producing more.
        Packet packets[64];
        for (int remaining = m_queueSize; remaining > 0;) {
            const int request = std::min(remaining, int(std::size(packets)));
            const int n = m_packets(m_context, request, packets);
            if (n < 0 || n > request) return 0;
            for (int i = 0; usable && i < n; ++i) {
                const auto sample = mapPacket(packets[i], m_map, m_pressure, origin, rect);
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
    bool surface(POINT &origin, RECT &rect) const
    {
        return m_api.valid(m_window) && m_api.toScreen(m_window, &origin) && m_api.clientRect(m_window, &rect) &&
               rect.right > 0 && rect.bottom > 0;
    }

    HWND m_window;
    WindowApi m_api;
    HMODULE m_driver = nullptr;
    HANDLE m_context = nullptr;
    BOOL (WINAPI *m_close)(HANDLE) = nullptr;
    int (WINAPI *m_packets)(HANDLE, int, void *) = nullptr;
    LogContext m_map{};
    Axis m_pressure{};
    int m_queueSize = 0;
};
} // namespace

std::unique_ptr<Source> open(std::uint64_t window)
{
    const HMODULE user32 = GetModuleHandleW(L"user32.dll");
    if (!user32 || !window) return nullptr;
    auto source = std::make_unique<WinTab>(reinterpret_cast<HWND>(window), user32);
    if (!source->initialize()) return nullptr;
    return source;
}
} // namespace desktop::tablet
