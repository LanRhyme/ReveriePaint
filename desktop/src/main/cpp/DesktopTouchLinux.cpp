// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopTouch.h"
#include "DesktopXInputLinux.h"

#include <algorithm>
#include <cmath>

namespace desktop::touch {
namespace {
using namespace desktop::xi;

constexpr uint8_t DirectTouch = 1;
constexpr uint16_t TouchBegin = 18, TouchUpdate = 19, TouchEnd = 20;
constexpr uint32_t TouchEvents = (1u << TouchBegin) | (1u << TouchUpdate) | (1u << TouchEnd);

struct Screen {
    uint16_t device, master;
};

bool parseScreens(const uint8_t* bytes, size_t length, uint16_t count, std::vector<Screen>& screens) {
    DeviceList devices{bytes, length};
    for (unsigned i = 0; i < count; ++i) {
        Device device;
        if (!devices.next(device)) return false;
        bool direct = false;
        for (unsigned j = 0; j < device.num_classes; ++j) {
            size_t size;
            const auto* item = devices.nextClass(size);
            if (!item) return false;
            if (unpack<uint16_t>(item) == TouchClass) {
                // XI2 TouchClass: type, length, source id, mode and maximum contact count.
                direct = unpack<uint16_t>(item + 4) == device.deviceid && item[6] == DirectTouch;
            }
        }
        // Ignore floating devices and the transient classes a master copies from its last slave.
        if (direct && device.enabled && device.type == SlavePointer && device.deviceid > 1 &&
            device.attachment > 1 && device.attachment != device.deviceid) {
            screens.push_back({device.deviceid, device.attachment});
        }
    }
    return !screens.empty();
}

// XI2 pointer emulation is resolved on the master. A slave-only selection can still leave
// AWT receiving a duplicate core button press. Select the three touch events together on
// each relevant master at the Skiko surface, without a grab or a core mouse selection.
std::vector<Mask> touchMasks(const std::vector<Screen>& screens) {
    std::vector<Mask> masks;
    for (const auto& screen : screens) {
        if (std::none_of(masks.begin(), masks.end(), [&](const Mask& mask) {
                return mask.header.deviceid == screen.master;
            })) {
            masks.push_back({{screen.master, 1}, TouchEvents});
        }
    }
    return masks;
}

struct TouchQueue {
    uint32_t window;
    uint8_t opcode;
    std::vector<Screen> screens;

    bool parse(const uint8_t* bytes, Sample& out) const {
        if (bytes[0] != GenericEvent || bytes[1] != opcode) return false;
        // XCB adds full_sequence to XGE packets. XI2 touch events have the same fixed
        // header as a button event, with detail holding the unsigned touch identifier.
        const size_t length = 36 + size_t(unpack<uint32_t>(bytes + 4)) * 4;
        if (length < sizeof(PointerEvent)) return false;
        const auto event = unpack<PointerEvent>(bytes);
        if (event.event != window || 4u * (event.buttons_len + event.valuators_len) > length - sizeof(event)) {
            return false;
        }
        int kind;
        switch (event.event_type) {
        case TouchBegin: kind = Down; break;
        case TouchUpdate: kind = Move; break;
        case TouchEnd: kind = Up; break;
        default: return false;
        }
        // A touchpad and screen often share a master. Only forward the known direct
        // source, including its first contact even when TouchEmulatingPointer is set.
        for (const auto& screen : screens) {
            if (screen.device != event.sourceid || screen.master != event.deviceid) continue;
            out = {event.detail, static_cast<int>(std::floor(event.event_x / 65536.0)),
                   static_cast<int>(std::floor(event.event_y / 65536.0)), event.time, kind};
            return true;
        }
        return false;
    }

    template<class Poll>
    int read(Sample* out, int capacity, Poll poll) const {
        if (!out || capacity <= 0) return 0;
        // Stop before consuming the next event. Losing a begin or end would leave
        // Compose with an incomplete set of contacts. Bound unrelated traffic per tick.
        int count = 0;
        for (int i = 0; i < 1024 && count < capacity; ++i) {
            const auto* bytes = poll();
            if (!bytes) break;
            if (parse(bytes, out[count])) ++count;
        }
        return count;
    }
};

class LinuxTouch final : public Source {
    Xcb m_xcb;
    TouchQueue m_packets;

public:
    explicit LinuxTouch(uint32_t id) : m_packets{id, 0, {}} {}

    bool start() {
        if (!m_xcb.initialize(m_packets.window, 2, m_packets.opcode)) return false;
        auto reply = m_xcb.devices();
        if (!reply || !parseScreens(reinterpret_cast<const uint8_t*>(reply.get() + 1), size_t(reply->length) * 4,
                                    reply->num_infos, m_packets.screens)) return false;
        return m_xcb.select(m_packets.window, touchMasks(m_packets.screens));
    }

    int read(Sample* out, int capacity) override {
        if (m_xcb.connection_has_error(m_xcb.connection)) return -1;
        auto event = owned<xcb_generic_event_t>(nullptr);
        const int count = m_packets.read(out, capacity, [&] {
            event.reset(m_xcb.poll_for_event(m_xcb.connection));
            return reinterpret_cast<const uint8_t*>(event.get());
        });
        return m_xcb.connection_has_error(m_xcb.connection) ? -1 : count;
    }
};

} // namespace

std::unique_ptr<Source> open(std::uint64_t window) {
    if (!window || window > UINT32_MAX) return nullptr;
    auto touch = std::make_unique<LinuxTouch>(static_cast<uint32_t>(window));
    if (!touch->start()) return nullptr;
    return touch;
}

} // namespace desktop::touch
