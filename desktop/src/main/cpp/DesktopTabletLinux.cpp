// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopTablet.h"

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdlib>
#include <cstring>
#include <dlfcn.h>
#include <string_view>
#include <vector>

#if __has_include(<xcb/xinput.h>) && !defined(REVERIE_XCB_RUNTIME_ONLY)
#include <xcb/xinput.h>
#else
// The portable build also runs on machines with only the XCB runtime. These are the fixed
// portions of the public xcb/xproto.h and xcb/xinput.h ABI used below. No link dependency.
struct xcb_connection_t;
struct xcb_extension_t;
struct xcb_generic_error_t;
struct xcb_generic_event_t;
struct Cookie { unsigned int sequence; };
struct xcb_query_extension_reply_t { uint8_t header[8], present, major_opcode; };
struct xcb_get_geometry_reply_t { uint8_t header[8]; uint32_t root; };
struct xcb_intern_atom_reply_t { uint8_t header[8]; uint32_t atom; };
struct xcb_input_xi_query_version_reply_t { uint8_t header[8]; uint16_t major_version; };
struct xcb_input_xi_query_device_reply_t {
    uint8_t header[4];
    uint32_t length;
    uint16_t num_infos;
    uint8_t pad[22];
};
struct xcb_input_event_mask_t { uint16_t deviceid, mask_len; };
struct xcb_input_xi_device_info_t {
    uint16_t deviceid, type, attachment, num_classes, name_len;
    uint8_t enabled, pad;
};
struct xcb_input_fp3232_t { int32_t integral; uint32_t frac; };
struct xcb_input_valuator_class_t {
    uint16_t type, len, sourceid, number;
    uint32_t label;
    xcb_input_fp3232_t min, max, value;
    uint32_t resolution;
    uint8_t mode, pad[3];
};
struct xcb_input_button_press_event_t {
    uint8_t response_type, extension;
    uint16_t sequence;
    uint32_t length;
    uint16_t event_type, deviceid;
    uint32_t time, detail, root, event, child, full_sequence;
    int32_t root_x, root_y, event_x, event_y;
    uint16_t buttons_len, valuators_len, sourceid, pad;
    uint32_t flags, mods[4], group;
};

xcb_connection_t* xcb_connect(const char*, int*);
int xcb_connection_has_error(xcb_connection_t*);
void xcb_disconnect(xcb_connection_t*);
const xcb_query_extension_reply_t* xcb_get_extension_data(xcb_connection_t*, xcb_extension_t*);
Cookie xcb_get_geometry(xcb_connection_t*, uint32_t);
xcb_get_geometry_reply_t* xcb_get_geometry_reply(xcb_connection_t*, Cookie, xcb_generic_error_t**);
Cookie xcb_intern_atom(xcb_connection_t*, uint8_t, uint16_t, const char*);
xcb_intern_atom_reply_t* xcb_intern_atom_reply(xcb_connection_t*, Cookie, xcb_generic_error_t**);
Cookie xcb_input_xi_query_version(xcb_connection_t*, uint16_t, uint16_t);
xcb_input_xi_query_version_reply_t* xcb_input_xi_query_version_reply(xcb_connection_t*, Cookie, xcb_generic_error_t**);
Cookie xcb_input_xi_query_device(xcb_connection_t*, uint16_t);
xcb_input_xi_query_device_reply_t* xcb_input_xi_query_device_reply(xcb_connection_t*, Cookie, xcb_generic_error_t**);
Cookie xcb_input_xi_select_events_checked(xcb_connection_t*, uint32_t, uint16_t, const xcb_input_event_mask_t*);
xcb_generic_error_t* xcb_request_check(xcb_connection_t*, Cookie);
xcb_generic_event_t* xcb_poll_for_event(xcb_connection_t*);
#endif

namespace desktop::tablet {
namespace {

using PointerEvent = xcb_input_button_press_event_t;
using Device = xcb_input_xi_device_info_t;
using Axis = xcb_input_valuator_class_t;
static_assert(sizeof(xcb_input_xi_query_device_reply_t) == 32);
static_assert(sizeof(Device) == 12 && sizeof(Axis) == 44 && sizeof(PointerEvent) == 84);
static_assert(offsetof(Axis, min) == 12 && offsetof(Axis, mode) == 40);
static_assert(offsetof(PointerEvent, event_x) == 44 && offsetof(PointerEvent, sourceid) == 56);

// XI2.0 device events. Selecting a press may take an implicit grab from AWT. Motion
// carries the current button state, so never select presses, raw input or master devices.
constexpr uint16_t Release = 5, Motion = 6;
constexpr uint16_t SlavePointer = 3, ValuatorClass = 2, TouchClass = 8;
constexpr uint8_t GenericEvent = 35, Absolute = 1;
constexpr uint32_t EmulatedPointer = 1u << 16;

struct Mask {
    xcb_input_event_mask_t header;
    uint32_t events;
};
static_assert(sizeof(Mask) == 8);

template<class T>
auto owned(T* raw) {
    return std::unique_ptr<T, decltype(&std::free)>(raw, &std::free);
}

// Resolve core XCB from the extension's dependencies. This connection never shares
// an event queue or error handler with AWT, even if its surface vanishes during open.
struct Xcb {
    void* library = dlopen("libxcb-xinput.so.0", RTLD_LOCAL | RTLD_NOW);
    bool ready = true;
    template<class T> T load(const char* name) {
        void* symbol = library ? dlsym(library, name) : nullptr;
        if (!symbol) ready = false;
        return reinterpret_cast<T>(symbol);
    }

    xcb_extension_t* input = load<xcb_extension_t*>("xcb_input_id");
#define XCB_FUNCTION(name) decltype(&xcb_##name) name = load<decltype(&xcb_##name)>("xcb_" #name)
    XCB_FUNCTION(connect);
    XCB_FUNCTION(connection_has_error);
    XCB_FUNCTION(disconnect);
    XCB_FUNCTION(get_extension_data);
    XCB_FUNCTION(get_geometry);
    XCB_FUNCTION(get_geometry_reply);
    XCB_FUNCTION(intern_atom);
    XCB_FUNCTION(intern_atom_reply);
    XCB_FUNCTION(input_xi_query_version);
    XCB_FUNCTION(input_xi_query_version_reply);
    XCB_FUNCTION(input_xi_query_device);
    XCB_FUNCTION(input_xi_query_device_reply);
    XCB_FUNCTION(input_xi_select_events_checked);
    XCB_FUNCTION(request_check);
    XCB_FUNCTION(poll_for_event);
#undef XCB_FUNCTION

    xcb_connection_t* connection = ready ? connect(nullptr, nullptr) : nullptr;
    Xcb() = default;
    Xcb(const Xcb&) = delete;
    Xcb& operator=(const Xcb&) = delete;
    ~Xcb() {
        if (connection) disconnect(connection);
        if (library) dlclose(library);
    }
};

struct Pen {
    uint16_t id, axis;
    double min, range;
    float pressure = 0;
};

double fixed(xcb_input_fp3232_t value) {
    return value.integral + value.frac / 4294967296.0;
}

template<class T>
T unpack(const uint8_t* bytes) {
    T value;
    std::memcpy(&value, bytes, sizeof(T));
    return value;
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
    for (unsigned i = 0; i < count; ++i) {
        if (length < sizeof(Device)) return false;
        const auto device = unpack<Device>(bytes);
        const size_t header = sizeof(Device) + ((device.name_len + 3u) & ~3u);
        if (length < header) return false;
        const std::string_view name(reinterpret_cast<const char*>(bytes + sizeof(Device)), device.name_len);
        bool candidate = device.enabled && device.type == SlavePointer && device.attachment && penName(name);
        bytes += header;
        length -= header;
        Pen pen{};
        for (unsigned j = 0; j < device.num_classes; ++j) {
            if (length < 4) return false;
            const auto type = unpack<uint16_t>(bytes);
            const size_t size = 4u * unpack<uint16_t>(bytes + 2);
            if (size < 8 || size > length) return false;
            if (type == TouchClass) candidate = false;
            if (candidate && type == ValuatorClass && size >= sizeof(Axis)) {
                const auto axis = unpack<Axis>(bytes);
                if (axis.mode == Absolute && axis.label == pressure && axis.sourceid == device.deviceid) {
                    const double min = fixed(axis.min), max = fixed(axis.max);
                    if (max > min) pen = {device.deviceid, axis.number, min, max - min};
                }
            }
            bytes += size;
            length -= size;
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
        auto* c = xcb.connection;
        if (!c || xcb.connection_has_error(c)) return false;
        const auto* ext = xcb.get_extension_data(c, xcb.input);
        if (!ext || !ext->present) return false;
        packets.opcode = ext->major_opcode;
        const auto window = packets.window;
        auto geometry = owned(xcb.get_geometry_reply(c, xcb.get_geometry(c, window), nullptr));
        if (!geometry || geometry->root == window) return false;
        auto version = owned(xcb.input_xi_query_version_reply(c, xcb.input_xi_query_version(c, 2, 2), nullptr));
        if (!version || version->major_version < 2) return false;
        constexpr char label[] = "Abs Pressure";
        auto atom = owned(xcb.intern_atom_reply(c, xcb.intern_atom(c, 1, sizeof(label) - 1, label), nullptr));
        if (!atom || !atom->atom) return false;
        auto reply = owned(xcb.input_xi_query_device_reply(c, xcb.input_xi_query_device(c, 0), nullptr));
        auto& pens = packets.pens;
        if (!reply || !parseDevices(reinterpret_cast<const uint8_t*>(reply.get() + 1), size_t(reply->length) * 4,
                                    reply->num_infos, atom->atom, pens)) return false;

        std::vector<Mask> masks;
        masks.reserve(pens.size());
        for (const auto& pen : pens) masks.push_back({{pen.id, 1}, (1u << Motion) | (1u << Release)});
        const auto request = xcb.input_xi_select_events_checked(c, window, static_cast<uint16_t>(masks.size()),
                                                               &masks.front().header);
        auto error = owned(xcb.request_check(c, request));
        return !error && !xcb.connection_has_error(c);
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
