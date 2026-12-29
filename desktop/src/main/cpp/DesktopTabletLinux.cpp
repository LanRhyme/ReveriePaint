// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopTablet.h"
#include "DesktopXInputLinux.h"

#include <algorithm>
#include <cmath>

namespace desktop::tablet {
namespace {
using namespace desktop::xi;

// XI2.0 device events. Selecting a press may take an implicit grab from AWT. Motion
// carries the current button state, so never select presses, raw input or master devices.
constexpr uint16_t Release = 5, Motion = 6;
constexpr uint16_t ValuatorClass = 2;
constexpr uint8_t Absolute = 1;
constexpr uint32_t EmulatedPointer = 1u << 16;

struct Pen {
    uint16_t id, axis;
    double min, range;
    float pressure = 0;
};

double fixed(xcb_input_fp3232_t value) {
    return value.integral + value.frac / 4294967296.0;
}

// Touchpads can expose an absolute pressure axis too, even without a Touch class.
bool penName(std::string_view name) {
    auto contains = [name](std::string_view token) {
        return std::search(name.begin(), name.end(), token.begin(), token.end(), [](char c, char lower) {
            return (c >= 'A' && c <= 'Z' ? c + ('a' - 'A') : c) == lower;
        }) != name.end();
    };
    return !contains("touchpad") && !contains("trackpad") &&
        (contains("stylus") || contains("pen") || contains("eraser") || contains("tablet"));
}

bool parseDevices(const uint8_t* bytes, size_t length, uint16_t count, uint32_t pressure, std::vector<Pen>& pens) {
    DeviceList devices{bytes, length};
    for (unsigned i = 0; i < count; ++i) {
        Device device;
        std::string_view name;
        if (!devices.next(device, &name)) return false;
        bool candidate = device.enabled && device.type == SlavePointer && device.attachment && penName(name);
        Pen pen{};
        for (unsigned j = 0; j < device.num_classes; ++j) {
            size_t size;
            const auto* item = devices.nextClass(size);
            if (!item) return false;
            const auto type = unpack<uint16_t>(item);
            if (type == TouchClass) candidate = false;
            if (candidate && type == ValuatorClass && size >= sizeof(Axis)) {
                const auto axis = unpack<Axis>(item);
                if (axis.mode == Absolute && axis.label == pressure && axis.sourceid == device.deviceid) {
                    const double min = fixed(axis.min), max = fixed(axis.max);
                    if (max > min) pen = {device.deviceid, axis.number, min, max - min};
                }
            }
        }
        if (candidate && pen.id) pens.push_back(pen);
    }
    return !pens.empty();
}

bool decode(Pen& pen, const PointerEvent& event, const uint8_t* payload, size_t length, Sample& sample) {
    if (event.event_type == Release) {
        if (event.detail != 1) return false;
        pen.pressure = 0;
    } else {
        const size_t buttonBytes = 4u * event.buttons_len;
        const size_t maskBytes = 4u * event.valuators_len;
        if (length < buttonBytes + maskBytes) return false;
        // Button numbers start at one. Hover or a side switch alone is never a stroke.
        if (!buttonBytes || !(payload[0] & 2u)) {
            pen.pressure = 0;
        } else {
            const auto* mask = payload + buttonBytes;
            const size_t byte = pen.axis / 8;
            const unsigned bit = 1u << (pen.axis % 8);
            // XI2 packs only changed valuators, in ascending axis order.
            if (byte < maskBytes && (mask[byte] & bit)) {
                size_t index = __builtin_popcount(mask[byte] & (bit - 1));
                for (size_t i = 0; i < byte; ++i) index += __builtin_popcount(mask[i]);
                if (length - buttonBytes - maskBytes < (index + 1) * sizeof(xcb_input_fp3232_t)) return false;
                const auto* value = mask + maskBytes + index * sizeof(xcb_input_fp3232_t);
                const double raw = fixed(unpack<xcb_input_fp3232_t>(value));
                pen.pressure = static_cast<float>(std::clamp((raw - pen.min) / pen.range, 0.0, 1.0));
            }
        }
    }
    sample = {static_cast<int>(std::floor(event.event_x / 65536.0)),
              static_cast<int>(std::floor(event.event_y / 65536.0)), pen.pressure};
    return true;
}

struct PacketQueue {
    uint32_t window;
    uint8_t opcode;
    std::vector<Pen> pens;

    bool parse(const uint8_t* bytes, Sample& sample) {
        if (bytes[0] != GenericEvent || bytes[1] != opcode) return false;
        // XCB inserts full_sequence after the first 32 bytes of each XGE event.
        const size_t length = 36 + size_t(unpack<uint32_t>(bytes + 4)) * 4;
        if (length < sizeof(PointerEvent)) return false;
        const auto event = unpack<PointerEvent>(bytes);
        if (event.event != window || (event.flags & EmulatedPointer) ||
            (event.event_type != Motion && event.event_type != Release)) return false;
        for (auto& pen : pens) {
            if (event.sourceid == pen.id && event.deviceid == pen.id) {
                return decode(pen, event, bytes + sizeof(event), length - sizeof(event), sample);
            }
        }
        return false;
    }

    // The supplied event stays valid until the next poll.
    template<class Poll>
    int read(Sample* out, int capacity, Poll poll) {
        if (!out || capacity <= 0) return 0;
        int count = 0, next = 0;
        // Bound a single poll on the EDT even if the server never stops sending motion.
        for (int i = 0; i < 1024; ++i) {
            const auto* event = poll();
            if (!event) break;
            Sample sample{};
            if (!parse(event, sample)) continue;
            out[next] = sample;
            if (++next == capacity) next = 0;
            if (count < capacity) ++count;
        }
        if (count == capacity && next) std::rotate(out, out + next, out + count);
        return count;
    }
};

class LinuxTablet final : public Source {
    Xcb xcb;
    PacketQueue packets;

public:
    explicit LinuxTablet(uint32_t id) : packets{id, 0, {}} {}

    bool start() {
        if (!xcb.initialize(packets.window, 0, packets.opcode)) return false;
        auto* c = xcb.connection;
        constexpr char label[] = "Abs Pressure";
        auto atom = owned(xcb.intern_atom_reply(c, xcb.intern_atom(c, 1, sizeof(label) - 1, label), nullptr));
        if (!atom || !atom->atom) return false;
        auto reply = xcb.devices();
        auto& pens = packets.pens;
        if (!reply || !parseDevices(reinterpret_cast<const uint8_t*>(reply.get() + 1), size_t(reply->length) * 4,
                                    reply->num_infos, atom->atom, pens)) return false;

        std::vector<Mask> masks;
        masks.reserve(pens.size());
        for (const auto& pen : pens) masks.push_back({{pen.id, 1}, (1u << Motion) | (1u << Release)});
        return xcb.select(packets.window, masks);
    }

    int read(Sample* out, int capacity) override {
        if (xcb.connection_has_error(xcb.connection)) return -1;
        auto event = owned<xcb_generic_event_t>(nullptr);
        return packets.read(out, capacity, [&] {
            event.reset(xcb.poll_for_event(xcb.connection));
            return reinterpret_cast<const uint8_t*>(event.get());
        });
    }
};

} // namespace

std::unique_ptr<Source> open(std::uint64_t window) {
    if (!window || window > UINT32_MAX) return nullptr;
    auto tablet = std::make_unique<LinuxTablet>(static_cast<uint32_t>(window));
    if (!tablet->start()) return nullptr;
    return tablet;
}

} // namespace desktop::tablet
