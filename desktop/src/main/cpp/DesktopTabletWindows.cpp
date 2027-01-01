// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopPointerWindows.h"
#include "DesktopTablet.h"

#include <algorithm>
#include <array>
#include <chrono>
#include <climits>
#include <cmath>
#include <cstddef>
#include <cstring>
#include <iterator>
#include <optional>
#include <type_traits>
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
constexpr UINT packetData = 6;          // DVC_PKTDATA
constexpr UINT normalPressure = 15;     // DVC_NPRESSURE
constexpr UINT deviceOrientation = 17;  // DVC_ORIENTATION
constexpr UINT systemCursor = 0x0001;   // CXO_SYSTEM
constexpr UINT messages = 0x0004;       // CXO_MESSAGES
constexpr UINT cursorMessages = 0x0008; // CXO_CSRMESSAGES

// Absolute packet fields, in increasing PK_* bit order. No pointer-sized HCTX field.
constexpr DWORD packetStatus = 0x0002; // PK_STATUS
constexpr DWORD statusInverted = 0x0010; // TPS_INVERT
constexpr DWORD packetTime = 0x0004; // PK_TIME
constexpr DWORD packetOrientation = 0x1000; // PK_ORIENTATION
constexpr DWORD fields = 0x0080 | 0x0100 | 0x0400; // PK_X | PK_Y | PK_NORMAL_PRESSURE
constexpr int packetLimit = 64;
constexpr DWORD maxPacketAge = 64;
constexpr DWORD tapHistory = 2 * maxPacketAge;

// A brief EDT stall can delay both the promoted mouse press and the original tablet packets.
// A timestamped pressure and lift may be delivered together. Never revive a lone stale packet.
// TabletSamples also checks the event's original time.
struct ContactTime {
    bool pressure;
    std::uint64_t age;
    bool timed;
};

// A poll can split an adjacent pair. Remember just the last delivered pressure time,
// consumed by the next non-empty batch. Never replay the pressure or move the lift.
ContactTime takePress(std::optional<DWORD> &press, DWORD now)
{
    const auto tick = std::exchange(press, std::nullopt);
    return {true, tick ? DWORD(now - *tick) : 0, tick.has_value()};
}

template<class Read>
bool completedTap(unsigned index, unsigned count, const Read &read, ContactTime previous)
{
    const auto current = read(index);
    if (!current.timed || current.age > tapHistory) return false;
    if (current.pressure && index + 1 >= count) return false;
    const auto down = current.pressure ? current : (index ? read(index - 1) : previous);
    const auto up = current.pressure ? read(index + 1) : current;
    return down.timed && up.timed && down.pressure && !up.pressure && down.age <= tapHistory &&
           down.age > up.age && down.age - up.age <= maxPacketAge;
}

struct Packet {
    LONG x, y;
    UINT pressure;
};
struct Orientation {
    int azimuth, altitude, twist;
};
struct DecodedPacket {
    DWORD time;
    Packet point;
    Orientation orientation;
    DWORD status;
};
static_assert(sizeof(Packet) == 12);
static_assert(sizeof(DecodedPacket) == 32 && offsetof(DecodedPacket, point) == 4 &&
              offsetof(DecodedPacket, orientation) == 16 && offsetof(DecodedPacket, status) == 28);

using Info = UINT (WINAPI *)(UINT, UINT, void *);

// Some drivers (VEIKK VK1060Pro, #392) write even on a null WTInfoA size probe.
// Query these fixed records once, with room for a larger vendor record. Never
// publish a partial record or one whose ABI differs from the requested type.
template<typename T>
bool readWinTabInfo(Info info, UINT category, UINT index, T &output)
{
    alignas(T) unsigned char buffer[512]{};
    static_assert(std::is_trivially_copyable_v<T> && sizeof(T) <= sizeof(buffer));
    if (!info || info(category, index, buffer) != sizeof(T)) return false;
    std::memcpy(&output, buffer, sizeof(T));
    return true;
}

DWORD optionalPacketFields(Info info, UINT device)
{
    if (device >= 100) return 0;
    DWORD mask = 0;
    const UINT category = devices + device;
    if (!readWinTabInfo(info, category, packetData, mask) || (mask & fields) != fields) return 0;

    // PK_ORIENTATION can be advertised by a tablet without an inclinometer. DVC_ORIENTATION
    // is a single AXIS[3] record (azimuth, altitude, twist). Never probe with a null pointer.
    DWORD result = mask & (packetTime | packetStatus);
    Axis axes[3]{};
    if ((mask & packetOrientation) && readWinTabInfo(info, category, deviceOrientation, axes) &&
        axes[0].resolution && axes[1].resolution) result |= packetOrientation;
    return result;
}

// WTOpen can rewrite its input. Always try a clean copy and prefer retaining pressure and timing.
template<typename Open>
bool openPackets(Info info, const LogContext &config, Open open)
{
    const DWORD available = optionalPacketFields(info, config.device);
    for (const DWORD extra : {packetTime | packetOrientation, packetTime, packetOrientation, DWORD(0)}) {
        if ((available & extra) != extra) continue;
        for (const DWORD status : {packetStatus, DWORD(0)}) {
            if (status && !(available & status)) continue;
            auto request = config;
            request.pktData = fields | extra | status;
            request.moveMask = request.pktData & ~(packetTime | packetStatus);
            if (open(request)) return true;
        }
    }
    return false;
}

// Decode the negotiated layout, including when the driver silently dropped an optional field.
struct PacketBuffer {
    explicit PacketBuffer(DWORD data)
        : timed(data & packetTime), tilted(data & packetOrientation), withStatus(data & packetStatus),
          stride(sizeof(Packet) + (timed ? sizeof(DWORD) : 0) + (tilted ? sizeof(Orientation) : 0) +
                 (withStatus ? sizeof(DWORD) : 0)) {}

    const bool timed, tilted, withStatus;
    const size_t stride;
    alignas(DecodedPacket) unsigned char bytes[packetLimit * sizeof(DecodedPacket)]{};

    bool eraser(const DecodedPacket &packet) const
    {
        if (withStatus) return (packet.status & statusInverted) != 0;
        const auto &o = packet.orientation;
        return tilted && o.azimuth >= 0 && o.azimuth <= 3600 && o.altitude < 0 && o.altitude >= -900;
    }

    // WTPacketsGet reports only a record count. A stale or missing last word could make
    // coordinates from the next record look like a valid pressure in an extended layout.
    void *prepare(int count)
    {
        std::memset(bytes, 0xfe, count * stride);
        return bytes;
    }

    bool complete(int count) const
    {
        if (!count) return true;
        const auto last = at(count - 1);
        return last.point.pressure <= INT_MAX && (!tilted || DWORD(last.orientation.twist) != 0xfefefefeu);
    }

    DecodedPacket at(int index) const
    {
        DecodedPacket p{};
        const auto *src = bytes + index * stride;
        // PK_STATUS precedes PK_TIME on the wire. The remainder is always contiguous.
        const size_t prefix = withStatus ? sizeof(p.status) : 0;
        if (withStatus) std::memcpy(&p.status, src, prefix);
        auto *dest = reinterpret_cast<unsigned char*>(&p) + (timed ? 0 : offsetof(DecodedPacket, point));
        std::memcpy(dest, src + prefix, stride - prefix);
        return p;
    }
};

// DVC_ORIENTATION is shared by tilt-only and twist-aware tablets. Only use a
// calibrated circular third axis. WTInfo reports units per turn in 16.16 format.
struct TwistAxis {
    LONG minimum = 0, maximum = 0;
    double degreesPerUnit = 0;

    static TwistAxis read(Info info, UINT category)
    {
        Axis axes[3]{};
        if (!readWinTabInfo(info, category, deviceOrientation, axes)) return {};
        const auto &axis = axes[2];
        constexpr UINT circle = 3; // TU_CIRCLE
        if (axis.units != circle || !axis.resolution || axis.minimum >= axis.maximum) return {};
        const double turn = double(axis.resolution) / 65536.;
        if (axis.minimum < -turn || axis.maximum > turn || double(axis.maximum) - axis.minimum > turn) return {};
        return {axis.minimum, axis.maximum, 360. / turn};
    }

    float degrees(int raw) const
    {
        if (raw < minimum || raw > maximum) return 0;
        return float(raw * degreesPerUnit);
    }
};

void applyOrientation(Sample &sample, const Orientation &pen, TwistAxis twist = {})
{
    // WinTab reports tenths of a degree clockwise from north, with negative altitude
    // for the eraser. Project onto the same two screen planes as POINTER_PEN_INFO.
    if (!sample.pressure) return;
    sample.rotation = twist.degrees(pen.twist);
    if (pen.azimuth < 0 || pen.azimuth > 3600 || !pen.altitude ||
        pen.altitude <= -900 || pen.altitude >= 900) return;
    constexpr double radians = 3.14159265358979323846 / 180.0;
    const double azimuth = pen.azimuth * radians / 10;
    const double height = std::tan(std::abs(pen.altitude) * radians / 10);
    sample.tiltX = float(std::atan2(std::sin(azimuth), height) / radians);
    sample.tiltY = float(std::atan2(-std::cos(azimuth), height) / radians);
}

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

bool validPacketLayout(const LogContext &context, DWORD requested = fields)
{
    const DWORD allowed = requested & (fields | packetTime | packetOrientation | packetStatus);
    return (context.pktData & fields) == fields && !(context.pktData & ~allowed) &&
           !(context.moveMask & context.pktData & packetTime) && !(context.pktMode & context.pktData) &&
           !(context.options & cursorMessages) &&
           !context.outOrgX && !context.outOrgY && context.outExtX > 0 && context.outExtY > 0;
}

bool validPressureAxis(const Axis &axis)
{
    return axis.minimum >= 0 && axis.maximum > axis.minimum;
}

// Context and pressure axis were validated on open. Coordinates are inclusive at the
// tablet endpoints and exclusive at the right and bottom edges of the client rectangle.
std::optional<Sample> mapPacket(const Packet &p, const LogContext &map, const Axis &axis, POINT origin, RECT rect,
                                bool contact = false)
{
    if (p.x < 0 || p.x > map.outExtX || p.y < 0 || p.y > map.outExtY ||
        p.pressure > UINT(axis.maximum)) return std::nullopt;
    auto pixel = [](std::int64_t value, LONG range, int extent) {
        return (value * (extent - 1) + range / 2) / range;
    };
    const auto x = pixel(p.x, map.outExtX, map.sysExtX) + map.sysOrgX - origin.x;
    const auto y = pixel(map.outExtY - p.y, map.outExtY, map.sysExtY) + map.sysOrgY - origin.y;
    const LONG pressure = std::max(0L, LONG(p.pressure) - axis.minimum);
    if (x < 0 || x >= rect.right || y < 0 || y >= rect.bottom) {
        // A press at the edge may lift one pixel outside. End that contact, but
        // never forward off-window coordinates, hover streams or other presses.
        if (contact && !pressure) return Sample{};
        return std::nullopt;
    }
    return Sample{int(x), int(y), float(pressure) / float(axis.maximum - axis.minimum)};
}

// PK_TIME normally uses Windows system uptime. Assigning receipt time to an
// unknown clock's first batch could revive a delayed press after the pen lifted.
class PacketClock {
public:
    explicit PacketClock(DWORD opened = 0) : m_opened(opened), m_polled(opened) {}

    void breakContact() { m_press.reset(); }

    int apply(Sample *samples, const DWORD *times, int count, DWORD now)
    {
        const DWORD interval = now - std::exchange(m_polled, now);
        if (!count) return 0;
        const auto previous = takePress(m_press, now);
        if (count < 0 || count > packetLimit) return 0;
        const bool wasForeign = std::exchange(m_foreign, false);
        for (int i = 1; i < count; ++i) {
            if (DWORD(times[i] - times[i - 1]) > INT_MAX) return 0;
        }
        const DWORD elapsed = now - m_opened;
        if (DWORD(now - times[count - 1]) > elapsed) {
            // A future stamp or an entire batch predating the context suggests a different epoch.
            // Drop the ambiguous batch. Only subsequent, regularly drained batches may fall back
            // to arrival time. Keep the negotiated stride and never re-open during dispatch.
            if (DWORD(now - times[0]) <= elapsed || DWORD(times[count - 1] - times[0]) > maxPacketAge) return 0;
            m_foreign = true;
            return wasForeign && interval <= maxPacketAge ? count : 0;
        }
        const auto contact = [&](unsigned i) {
            const DWORD age = now - times[i];
            return ContactTime{samples[i].pressure > 0, age, age <= elapsed};
        };
        int next = 0;
        for (int i = 0; i < count; ++i) {
            const DWORD age = now - times[i]; // unsigned subtraction also covers tick wrap
            if (age > elapsed || (age > maxPacketAge && !completedTap(i, count, contact, previous))) continue;
            if (m_last && age > DWORD(now - *m_last)) return 0;
            samples[next] = samples[i];
            samples[next].deviceTick = times[i];
            samples[next++].ageMs = int(age);
        }
        if (next) {
            m_last = times[count - 1];
            if (samples[next - 1].pressure) m_press = m_last;
        }
        return next;
    }

private:
    DWORD m_opened, m_polled;
    std::optional<DWORD> m_last, m_press;
    bool m_foreign = false;
};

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
    WinTabDriver(HWND window, HWND owner) : m_window(window), m_owner(owner) {}

    ~WinTabDriver()
    {
        if (m_context) m_close(m_context);
        if (m_driver) FreeLibrary(m_driver);
    }

    bool initialize()
    {
        pointer::Surface target;
        if (pointer::localOwner(m_owner) != GetCurrentThreadId() || !surface(target)) return false;
        m_driver = loadDriver();
        if (!m_driver) return false;
        const auto info = pointer::resolve<Info>(m_driver, "WTInfoA");
        const auto create = pointer::resolve<HANDLE (WINAPI *)(HWND, LogContext *, BOOL)>(m_driver, "WTOpenA");
        const auto get = pointer::resolve<BOOL (WINAPI *)(HANDLE, LogContext *)>(m_driver, "WTGetA");
        const auto queueSize = pointer::resolve<int (WINAPI *)(HANDLE)>(m_driver, "WTQueueSizeGet");
        m_packets = pointer::resolve<decltype(m_packets)>(m_driver, "WTPacketsGet");
        m_close = pointer::resolve<decltype(m_close)>(m_driver, "WTClose");
        if (!info || !create || !get || !queueSize || !m_packets || !m_close) return false;

        LogContext config{};
        if (!readWinTabInfo(info, defaultSystemContext, 0, config) || !validMapping(config)) return false;

        // Leave the system cursor, tablet input area, acceleration and button mappings alone.
        // Request a private absolute packet stream in the tablet's native bottom-up coordinates.
        config.options = (config.options & ~cursorMessages) | messages;
        config.msgBase = pointer::tabletPacket;
        config.pktMode = 0;
        config.outOrgX = config.outOrgY = 0;
        config.outExtX = config.inExtX;
        config.outExtY = config.inExtY;
        return openPackets(info, config, [&](LogContext &request) {
            if (m_context && !m_close(m_context)) return false;
            const DWORD requested = request.pktData;
            const DWORD opened = GetTickCount();
            m_context = create(m_owner, &request, TRUE);
            LogContext actual{};
            if (!m_context || !get(m_context, &actual) || !validMapping(actual) ||
                !validPacketLayout(actual, requested) || actual.device >= 100) return false;

            // Drivers may substitute a different default tablet or silently drop optional fields.
            const DWORD extra = actual.pktData & ~fields;
            if (extra && actual.device != config.device &&
                (optionalPacketFields(info, actual.device) & extra) != extra) return false;
            const UINT category = devices + actual.device;
            if (!readWinTabInfo(info, category, normalPressure, m_pressure) ||
                !validPressureAxis(m_pressure)) return false;
            m_twist = actual.pktData & packetOrientation ? TwistAxis::read(info, category) : TwistAxis{};
            m_queueSize = queueSize(m_context);
            m_map = actual;
            m_clock = PacketClock(opened);
            return m_queueSize > 0 && m_queueSize <= 65536;
        });
    }

    int read(Sample *out, int capacity)
    {
        if (!out || capacity <= 0) return 0;
        pointer::Surface target;
        const bool usable = surface(target) && validMapping(m_map);
        int count = 0, next = 0;
        // A queue's worth of packets bounds work per message even while the pen is producing more.
        capacity = std::min(capacity, packetLimit);
        DWORD times[packetLimit];
        PacketBuffer packets(m_map.pktData);
        for (int remaining = m_queueSize; remaining > 0;) {
            const int request = std::min(remaining, packetLimit);
            const int n = m_packets(m_context, request, packets.prepare(request));
            if (n < 0 || n > request || !packets.complete(n)) return 0;
            for (int i = 0; usable && i < n; ++i) {
                const auto packet = packets.at(i);
                auto sample = mapPacket(packet.point, m_map, m_pressure, target.origin, target.client, m_contact);
                if (!sample) continue;
                if (packets.tilted) applyOrientation(*sample, packet.orientation, m_twist);
                sample->eraser = sample->pressure > 0 && packets.eraser(packet);
                m_contact = sample->pressure > 0;
                if (packets.timed) times[next] = packet.time;
                out[next] = *sample;
                if (++next == capacity) next = 0;
                if (count < capacity) ++count;
                else m_clock.breakContact();
            }
            if (n < request) break;
            remaining -= n;
        }
        if (count == capacity && next) {
            std::rotate(out, out + next, out + count);
            if (packets.timed) std::rotate(times, times + next, times + count);
        }
        return packets.timed ? m_clock.apply(out, times, count, GetTickCount()) : count;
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

    HWND m_window, m_owner;
    HMODULE m_driver = nullptr;
    HANDLE m_context = nullptr;
    BOOL (WINAPI *m_close)(HANDLE) = nullptr;
    int (WINAPI *m_packets)(HANDLE, int, void *) = nullptr;
    LogContext m_map{};
    PacketClock m_clock;
    Axis m_pressure{};
    TwistAxis m_twist{};
    int m_queueSize = 0;
    bool m_contact = false;
};

// Only this bounded mailbox crosses the peer/EDT boundary. In particular the last
// reference to a live WinTab context must never be released by the polling thread.
class WinTabPackets final : public pointer::Listener {
public:
    // WM_POINTER belongs to the drawing surface. The owner only receives driver
    // notifications and cancels this mailbox on focus loss or destruction.
    bool handle(const pointer::Message &) override { return false; }

    void cancel(DWORD) override
    {
        const std::lock_guard<std::mutex> guard(m_mutex);
        m_size = 0;
        m_truncated = false;
        m_pressureLag = -1;
        m_press.reset();
        if (m_contact == Contact::Delivered) m_contact = Contact::Cancelled;
        if (lost) m_ready = -1;
    }

    // Unlike GetTickCount, the monotonic clock can distinguish a short tap within a timer tick.
    static DWORD clockMs()
    {
        using namespace std::chrono;
        return DWORD(duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count());
    }

    void publish(const Sample *samples, int count, DWORD now = clockMs())
    {
        const std::lock_guard<std::mutex> guard(m_mutex);
        if (m_ready < 0) return;
        m_ready = samples ? 1 : -1;
        m_polled = now;
        for (int i = 0; i < count; ++i) {
            m_ring[m_head] = {samples[i], now};
            if (++m_head == limit) m_head = 0;
            if (m_size < limit) ++m_size;
            else {
                m_truncated = true;
                m_press.reset();
            }
        }
    }

    bool available() const
    {
        const std::lock_guard<std::mutex> guard(m_mutex);
        return m_ready > 0;
    }

    int read(HWND window, Sample *out, int capacity, DWORD (*clock)() = clockMs)
    {
        const std::lock_guard<std::mutex> guard(m_mutex);
        if (m_ready <= 0) return m_ready;
        if (!out || capacity <= 0) return 0;
        const DWORD now = clock();
        // Also drain motionless releases and hover packets, at the EDT timer cadence.
        if (window && DWORD(now - m_polled) >= 16 && DWORD(now - m_wake) >= 32) {
            m_wake = now;
            pointer::api().postMessageW(window, pointer::api().wake, 0, 0);
        }
        int count = 0;
        // A timer may already have moved an unmatched press into TabletSamples.
        // A cancellation invalidates it even if the window stays focused. Deliver
        // the hard reset before any new contact, never as an ordinary timed lift.
        if (m_contact == Contact::Cancelled) {
            out[count++] = {};
            m_contact = Contact::Idle;
            if (count == capacity) return count;
        }
        if (!m_size) return count;
        if (m_size > unsigned(capacity - count)) {
            m_size = unsigned(capacity - count);
            m_truncated = true;
            m_press.reset();
        }
        const bool truncated = std::exchange(m_truncated, false);
        const auto previous = takePress(m_press, now);
        const unsigned available = m_size;
        const auto at = [&](unsigned i) -> const Entry & {
            return m_ring[(m_head + limit - available + i) % limit];
        };
        const auto contact = [&](unsigned i) {
            const auto &entry = at(i);
            return ContactTime{entry.sample.pressure > 0,
                               std::uint64_t(now - entry.time) + std::max(0, entry.sample.ageMs),
                               entry.sample.deviceTick.has_value() && entry.sample.ageMs >= 0};
        };
        // Only mailbox lag may delay a stroke start. High-rate pens can have several
        // positions in flight. Require a continuous track to a fresh, separate delivery.
        // The press keeps its original age and intervening stale moves still expire.
        const auto delayedStart = [&](unsigned i) {
            if (m_contact != Contact::Idle || (i ? contact(i - 1).pressure : truncated)) return false;
            const auto down = contact(i);
            if (!down.timed || !down.pressure || down.age > tapHistory) return false;
            const auto &start = at(i);
            DWORD last = 0;
            for (unsigned j = i + 1; j < available; ++j) {
                const auto drag = contact(j);
                const auto &entry = at(j);
                if (!drag.timed || !drag.pressure || start.sample.eraser != entry.sample.eraser) return false;
                const DWORD gap = *entry.sample.deviceTick - *start.sample.deviceTick;
                if (gap < last || gap > tapHistory) return false;
                if (gap && drag.age <= maxPacketAge && start.time != entry.time) return true;
                last = gap;
            }
            return false;
        };
        while (m_size) {
            const auto &entry = m_ring[(m_head + limit - m_size) % limit];
            --m_size;
            // Driver queue time and mailbox time share one expiry budget.
            const DWORD elapsed = now - entry.time;
            int lag = std::max(0, entry.sample.ageMs);
            const unsigned i = available - m_size - 1;
            if (std::uint64_t(elapsed) + lag > maxPacketAge &&
                !completedTap(i, available, contact, previous) && !delayedStart(i)) {
                continue;
            }
            // A coarse GetTickCount step can place a separately delivered lift before
            // its press. Preserve the observed spacing only then. Never re-date pressure
            // or manufacture a duration for equal stamps in the same delivery.
            const DWORD gap = entry.time - m_pressureTime;
            if (!entry.sample.pressure && m_pressureLag >= 0 && gap && gap <= maxPacketAge &&
                lag >= m_pressureLag + int(gap)) lag = m_pressureLag;
            m_contact = entry.sample.pressure ? Contact::Delivered : Contact::Idle;
            m_pressureLag = entry.sample.pressure ? entry.sample.ageMs : -1;
            m_pressureTime = entry.time;
            if (!m_size && m_pressureLag >= 0 && entry.sample.deviceTick) m_press = entry.time - lag;
            out[count] = entry.sample;
            out[count++].ageMs = int(elapsed) + lag;
        }
        return count;
    }

    static constexpr unsigned limit = packetLimit;

private:
    enum class Contact { Idle, Delivered, Cancelled };
    struct Entry { Sample sample; DWORD time; };
    mutable std::mutex m_mutex;
    std::array<Entry, limit> m_ring{};
    Contact m_contact = Contact::Idle;
    bool m_truncated = false;
    unsigned m_head = 0, m_size = 0;
    int m_ready = 0;
    int m_pressureLag = -1;
    std::optional<DWORD> m_press;
    DWORD m_polled = 0, m_wake = 0, m_pressureTime = 0;
};

class WinTabInput final : public pointer::PeerInput {
public:
    WinTabInput(HWND window, HWND owner, std::shared_ptr<WinTabPackets> packets)
        : m_driver(std::in_place, window, owner), m_packets(std::move(packets)) {}

    void pump() noexcept override
    {
        if (m_busy || !m_driver) return;
        m_busy = true;
        if (!m_open) m_open = m_driver->initialize();
        if (m_open) {
            Sample buffer[WinTabPackets::limit];
            const int count = m_driver->read(buffer, int(std::size(buffer)));
            m_packets->publish(buffer, count);
        } else {
            m_driver.reset();
            m_packets->publish(nullptr, 0);
        }
        m_busy = false;
    }

private:
    std::optional<WinTabDriver> m_driver;
    std::shared_ptr<WinTabPackets> m_packets;
    bool m_busy = false, m_open = false;
};

// WM_POINTER and WinTab may describe the very same contact. While receiving real pressure
// from the primary pen, drain WinTab but never enqueue a duplicate of the promoted mouse event.
class Pen final : public pointer::Listener {
public:
    void cancel(DWORD tick) override
    {
        const bool cancelDriver = m_tracking && m_forwardedWinTab;
        m_tracking = false;
        m_lift.reset();
        m_gap.reset();
        if (m_pressure == Pressure::None && !m_size && !cancelDriver) return;
        m_size = 0;
        m_forwardedWinTab = false; // The shared hard reset covers both input streams.
        invalidate(tick);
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
            if (m_gap) m_gap->up = p.dwTime;
            if (m_pressure != Pressure::None) m_lift = p.dwTime;
            if (m_pressure == Pressure::Driver && m_forwardedWinTab) push({}, p.dwTime);
            else stopPressure(p.dwTime);
            m_pressure = Pressure::None;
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
        if (down && !inside) {
            m_lift.reset();
            m_gap.reset();
            return false;
        }
        // A zero-pressure down can precede the first measurable move. Keep its identity,
        // never manufacture a default pressure for that down or for a mask-less device.
        m_tracking = true;
        m_id = message.id;
        m_time = p.dwTime;
        if (!inside || (message.hasPressure && message.pressure > 1024)) {
            m_gap.reset();
            if (m_pressure != Pressure::None) invalidate(message.tick);
            return false;
        }
        if (down) {
            m_gap.reset();
            // Only a fresh primary down after a real up may cut short the
            // duplicate guard. A missing update during a stroke cannot do so.
            if (m_recent && m_lift && DWORD(p.dwTime - *m_lift) <= maxAge &&
                (!message.hasPressure || !message.pressure)) {
                m_gap = Gap{*m_lift, p.dwTime, int(x), int(y)};
            }
            m_lift.reset();
        }
        // A missing optional field on a validated in-contact update supplies no new sample.
        // Preserve the previous measurements until the next measured update or the real up.
        if (!message.hasPressure) return false;
        if (!message.pressure) {
            stopPressure(p.dwTime);
            return false;
        }
        m_pressure = Pressure::Active;
        m_gap.reset();
        m_lastInk = {int(x), int(y), float(message.pressure) / 1024.f};
        m_lastInk.tiltX = float(message.tiltX);
        m_lastInk.tiltY = float(message.tiltY);
        m_lastInk.rotation = float(message.rotation);
        m_lastInk.eraser = message.eraser && m_lastInk.pressure > 0;
        push(m_lastInk, p.dwTime);
        return false;
    }

    // The caller has already drained at most one driver queue into out. Ink replaces that
    // batch only if present, including a short guard after up against lagging WinTab packets.
    int read(Sample *out, int capacity, DWORD now, int winTabCount)
    {
        if (lost) return -1;
        if (!out || capacity <= 0) return 0;
        // A live WinTab batch still wins as soon as the ordinary duplicate guard expires.
        if (m_recent && DWORD(now - m_last) > maxAge &&
            (winTabCount || !m_size || (m_size == 1 && !m_press) || DWORD(now - m_last) > tapHistory)) {
            m_recent = false;
            m_size = 0;
        }
        if (!m_recent) {
            m_press.reset();
            m_gap.reset();
            if (winTabCount > 0) m_forwardedWinTab = out[winTabCount - 1].pressure > 0;
            if (m_tracking && m_forwardedWinTab && m_pressure == Pressure::None) m_pressure = Pressure::Driver;
            return winTabCount;
        }
        // Keep a reset for pressure previously forwarded to AWT even when Ink takes over.
        // A discarded WinTab duplicate must never invalidate an ongoing Ink contact.
        const bool reset = m_forwardedWinTab && winTabCount > 0 && !out[0].pressure && out[0].ageMs < 0;
        m_forwardedWinTab = false;
        int n = reset ? 1 : 0;
        if (n == capacity) return n;
        if (m_gap && winTabCount > 0) resumeDriver(out, winTabCount, now);
        if (!m_size) return n;
        if (m_size > unsigned(capacity - n)) {
            m_size = unsigned(capacity - n);
            m_press.reset();
        }
        const auto previous = takePress(m_press, now);
        const unsigned available = m_size;
        const auto contact = [&](unsigned i) {
            const auto &entry = m_entries[(m_next + limit - available + i) % limit];
            return ContactTime{entry.sample.pressure > 0, DWORD(now - entry.time), entry.timed};
        };
        while (m_size) {
            const auto &entry = m_entries[(m_next + limit - m_size) % limit];
            --m_size;
            const DWORD age = now - entry.time;
            if (age > maxAge && !completedTap(available - m_size - 1, available, contact, previous)) continue;
            out[n] = entry.sample;
            if (entry.timed) out[n].ageMs = int(age);
            if (!m_size && m_recent && entry.timed && entry.sample.pressure) m_press = entry.time;
            ++n;
        }
        return n;
    }

private:
    // A measured zero can precede the real up. Until then, loss of capture must
    // still invalidate earlier samples already handed to the AWT queue.
    enum class Pressure { None, Active, Paused, Driver };

    struct Gap {
        DWORD lift, down;
        int x, y;
        std::optional<DWORD> up = std::nullopt;

        bool matchesPosition(const Sample &sample) const
        {
            const auto dx = std::int64_t(sample.x) - x, dy = std::int64_t(sample.y) - y;
            // Same physical radius as TabletSamples.match. Reject large deltas before squaring.
            return dx > -4 && dx < 4 && dy > -4 && dy < 4 && dx * dx + dy * dy < 16;
        }
    };

    void resumeDriver(const Sample *samples, int count, DWORD now)
    {
        const auto &gap = *m_gap;
        const DWORD sinceDown = now - gap.down;
        if (sinceDown > maxAge) return;
        for (int i = 0; i < count; ++i) {
            const Sample &start = samples[i];
            if (!start.pressure || start.ageMs < 0 || !gap.matchesPosition(start)) continue;
            const DWORD age = start.deviceTick ? now - *start.deviceTick : DWORD(start.ageMs);
            if (age > sinceDown || age >= DWORD(now - gap.lift)) continue;
            if (!start.deviceTick && (gap.up || gap.matchesPosition(m_lastInk))) continue;
            if (gap.up && age <= DWORD(now - *gap.up)) continue;
            // Preserve the previous Ink tap and its lift if both contacts were
            // queued between polls. A stale driver prefix must never cross that lift.
            for (; i < count; ++i) {
                const Sample &sample = samples[i];
                if (sample.ageMs < 0 || DWORD(sample.ageMs) > maxAge) continue;
                if (gap.up) {
                    // Use the common system clock when Ink has already ended the
                    // contact. Receipt time alone cannot establish this ordering.
                    if (!sample.deviceTick || DWORD(now - *sample.deviceTick) <= DWORD(now - *gap.up)) break;
                    if (DWORD(now - *sample.deviceTick) > sinceDown) continue;
                }
                enqueue(sample, gap.up ? *sample.deviceTick : now - DWORD(sample.ageMs), true);
                m_forwardedWinTab = sample.pressure > 0;
            }
            if (gap.up) {
                // Even a lone driver press needs an end before a later mouse click.
                m_lift = gap.up;
                push({}, *gap.up);
                m_forwardedWinTab = false;
            } else {
                m_pressure = Pressure::Driver;
                m_recent = false;
            }
            m_gap.reset();
            return;
        }
    }

    void stopPressure(DWORD tick)
    {
        if (m_pressure != Pressure::Active) return;
        m_pressure = Pressure::Paused;
        push({0, 0, 0.f}, tick);
    }

    void invalidate(DWORD tick)
    {
        m_press.reset();
        m_pressure = Pressure::None;
        push({0, 0, 0.f}, tick, false);
    }

    void push(Sample sample, DWORD tick, bool timed = true)
    {
        enqueue(sample, tick, timed);
        m_recent = true;
        m_last = tick;
    }

    void enqueue(Sample sample, DWORD tick, bool timed)
    {
        m_entries[m_next] = {sample, tick, timed};
        if (++m_next == limit) m_next = 0;
        if (m_size < limit) ++m_size;
        else m_press.reset();
    }

    static constexpr DWORD maxAge = maxPacketAge;
    static constexpr unsigned limit = 64;
    struct Entry { Sample sample; DWORD time; bool timed; };
    std::array<Entry, limit> m_entries{};
    unsigned m_size = 0, m_next = 0;
    UINT32 m_id = 0;
    DWORD m_time = 0, m_last = 0;
    std::optional<DWORD> m_lift, m_press;
    std::optional<Gap> m_gap;
    Sample m_lastInk{};
    Pressure m_pressure = Pressure::None;
    bool m_tracking = false, m_recent = false, m_forwardedWinTab = false;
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
        const DWORD thread = pointer::localOwner(m_window);
        if (!requested || !thread || !user.surface(m_window, target)) return false;
        // Windows Ink targets the actual Skiko canvas. WinTab associates a context with
        // the top-level AWT peer. Both return coordinates relative to the same canvas.
        if ((requested & WindowsInk) && user.info && user.pen) m_ink = m_subscription.attach();
        if (requested & WinTab) {
            m_owner = user.getAncestor(m_window, GA_ROOT);
            if (m_owner && pointer::localOwner(m_owner) == thread) {
                // A context opened on the Java EDT may look valid but receive no packets.
                m_packets = std::make_shared<WinTabPackets>();
                m_peer.emplace(m_owner, pointer::Channel::Driver, *m_packets);
                if (!m_peer->attach(std::make_shared<WinTabInput>(m_window, m_owner, m_packets))) {
                    m_peer.reset();
                    m_packets.reset();
                }
            }
        }
        return m_ink || m_packets;
    }

    int backends() const override
    {
        return (m_packets && m_packets->available() ? WinTab : 0) | (m_ink ? WindowsInk : 0);
    }

    int read(Sample *out, int capacity) override
    {
        if (!out || capacity <= 0) return 0;
        const int fallback = m_packets ? m_packets->read(m_owner, out, capacity) : 0;
        if (!m_ink) return fallback;
        const std::lock_guard<std::mutex> guard(pointer::windows().mutex);
        return m_pen.read(out, capacity, GetTickCount(), std::max(0, fallback));
    }

private:
    HWND m_window;
    HWND m_owner = nullptr;
    std::shared_ptr<WinTabPackets> m_packets;
    std::optional<pointer::Subscription> m_peer;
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
