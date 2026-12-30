// SPDX-License-Identifier: GPL-3.0-or-later
#include "DesktopTablet.h"
#include "DesktopXInputLinux.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <iterator>
#include <utility>

namespace desktop::tablet {
namespace {
using namespace desktop::xi;

// Never select presses, raw events or master pointer events. They can take motion away from AWT.
// HierarchyChanged carries topology only and must use XIAllDevices, even on a single application window.
constexpr uint16_t Changed = 1, Release = 5, Motion = 6, Hierarchy = 11;
constexpr uint16_t ButtonClass = 1, ValuatorClass = 2;
constexpr uint8_t Absolute = 1;
constexpr uint32_t EmulatedPointer = 1u << 16;

struct Coordinate {
    uint16_t axis = 0;
    double min = 0, max = 0;
    int pixels = 0;

    double pixel(double raw) const {
        return pixels > 0 && max > min && raw >= min && raw <= max
            ? (raw - min) * pixels / (max - min + 1.0) : -1;
    }
};

struct Pen {
    uint16_t id, axis;
    double min, range;
    float pressure = 0;
    Coordinate x{}, y{};
    bool buttonless = false;
    double previous = 0;
};

enum class Tool : uint8_t { Unknown, Pen, NonPen };
struct Devices {
    uint32_t pressure = 0, x = 0, y = 0;
    int width = 0, height = 0;
    std::array<Tool, 256> type{};
};

// XIQueryDevice exposes classes but not the driver's tool type. The fixed prefix of XI1
// ListInputDevices supplies that optional hint, without opening a device or selecting XI1 events.
#if __has_include(<xcb/xinput.h>) && !defined(REVERIE_XCB_RUNTIME_ONLY)
using TypeInfo = xcb_input_device_info_t;
using TypeList = xcb_input_list_input_devices_reply_t;
using RequestList = decltype(&xcb_input_list_input_devices);
using ReadList = decltype(&xcb_input_list_input_devices_reply);
static_assert(offsetof(xcb_get_geometry_reply_t, width) == 16 && offsetof(xcb_get_geometry_reply_t, height) == 18);
#else
struct TypeInfo { uint32_t device_type; uint8_t device_id, pad[3]; };
struct TypeList { uint8_t header[4]; uint32_t length; uint8_t devices_len, pad[23]; };
using RequestList = Cookie (*)(xcb_connection_t*);
using ReadList = TypeList* (*)(xcb_connection_t*, Cookie, xcb_generic_error_t**);
#endif
static_assert(sizeof(TypeInfo) == 8 && sizeof(TypeList) == 32);

Devices describe(Xcb& xcb, uint32_t root) {
    auto* c = xcb.connection;
    struct Atom { const char* name; Tool type = Tool::Unknown; };
    constexpr Atom names[] = {
        {"Abs Pressure"}, {"Abs X"}, {"Abs Y"},
        {"TABLET", Tool::Pen}, {"STYLUS", Tool::Pen}, {"ERASER", Tool::Pen}, {"PEN", Tool::Pen},
        {"TOUCHPAD", Tool::NonPen}, {"TOUCHSCREEN", Tool::NonPen}, {"TOUCH", Tool::NonPen},
        {"MOUSE", Tool::NonPen}, {"TRACKBALL", Tool::NonPen},
    };
    // Pipeline the name lookups. A newly connected device can introduce atoms not present at startup.
    std::array<decltype(xcb.intern_atom(c, 1, 0, nullptr)), std::size(names)> lookups{};
    for (size_t i = 0; i < lookups.size(); ++i) {
        lookups[i] = xcb.intern_atom(c, 1, static_cast<uint16_t>(std::strlen(names[i].name)), names[i].name);
    }
    auto geometry = owned(xcb.get_geometry_reply(c, xcb.get_geometry(c, root), nullptr));
    std::array<uint32_t, std::size(names)> atoms{};
    for (size_t i = 0; i < lookups.size(); ++i) {
        auto reply = owned(xcb.intern_atom_reply(c, lookups[i], nullptr));
        if (reply) atoms[i] = reply->atom;
    }
    Devices devices{atoms[0], atoms[1], atoms[2]};
    if (geometry) {
        const auto* bytes = reinterpret_cast<const uint8_t*>(geometry.get());
        devices.width = unpack<uint16_t>(bytes + 16);
        devices.height = unpack<uint16_t>(bytes + 18);
    }
    auto request = reinterpret_cast<RequestList>(dlsym(xcb.library, "xcb_input_list_input_devices"));
    auto read = reinterpret_cast<ReadList>(dlsym(xcb.library, "xcb_input_list_input_devices_reply"));
    if (!request || !read) return devices;
    auto reply = owned(read(c, request(c), nullptr));
    if (!reply || size_t(reply->length) * 4 < sizeof(TypeInfo) * reply->devices_len) return devices;
    const auto* info = reinterpret_cast<const uint8_t*>(reply.get() + 1);
    for (unsigned i = 0; i < reply->devices_len; ++i) {
        const auto item = unpack<TypeInfo>(info + sizeof(TypeInfo) * i);
        if (item.device_type == 0) continue;
        for (size_t j = 0; j < atoms.size(); ++j) {
            if (atoms[j] == item.device_type) devices.type[item.device_id] = names[j].type;
        }
    }
    return devices;
}

double fixed(xcb_input_fp3232_t value) {
    return value.integral + value.frac / 4294967296.0;
}

// Some older touchpads report Abs Pressure without an XI2 Touch class.
bool penName(std::string_view name, Tool type) {
    auto contains = [name](std::string_view token) {
        return std::search(name.begin(), name.end(), token.begin(), token.end(), [](char c, char lower) {
            return (c >= 'A' && c <= 'Z' ? c + ('a' - 'A') : c) == lower;
        }) != name.end();
    };
    if (type == Tool::NonPen || contains("touchpad") || contains("touch pad") || contains("trackpad") ||
        contains("track pad") || contains("touchscreen") || contains("touch screen") || contains("finger") ||
        contains("mouse") || contains("trackball")) return false;
    return type == Tool::Pen || contains("stylus") || contains("eraser") ||
        (!contains("touch") && (contains("pen") || contains("tablet")));
}

bool parseDevices(const uint8_t* bytes, size_t length, uint16_t count, const Devices& labels, std::vector<Pen>& pens) {
    DeviceList devices{bytes, length};
    for (unsigned i = 0; i < count; ++i) {
        Device device;
        std::string_view name;
        if (!devices.next(device, &name)) return false;
        const auto type = device.deviceid < labels.type.size() ? labels.type[device.deviceid] : Tool::Unknown;
        bool candidate = device.enabled && device.type == SlavePointer && device.deviceid > 1 &&
            device.attachment > 1 && device.attachment != device.deviceid && penName(name, type);
        Pen pen{};
        for (unsigned j = 0; j < device.num_classes; ++j) {
            size_t size;
            const auto* item = devices.nextClass(size);
            if (!item) return false;
            const auto kind = unpack<uint16_t>(item);
            if (kind == TouchClass) candidate = false;
            if (!candidate || unpack<uint16_t>(item + 4) != device.deviceid) continue;
            if (kind == ButtonClass) pen.buttonless = unpack<uint16_t>(item + 6) == 0;
            if (kind != ValuatorClass || size < sizeof(Axis)) continue;
            const auto axis = unpack<Axis>(item);
            if (!axis.label || axis.mode != Absolute) continue;
            const double min = fixed(axis.min), max = fixed(axis.max);
            if (max <= min) continue;
            if (axis.label == labels.pressure) {
                pen.id = device.deviceid;
                pen.axis = axis.number;
                pen.min = min;
                pen.range = max - min;
                pen.previous = fixed(axis.value);
            } else if (axis.label == labels.x) {
                pen.x = {axis.number, min, max, labels.width};
            } else if (axis.label == labels.y) {
                pen.y = {axis.number, min, max, labels.height};
            }
        }
        if (candidate && pen.id) pens.push_back(pen);
    }
    return true;
}

// XI2 sends only the reported axes, sorted by axis number, after a variable-size bit mask.
struct Values {
    const uint8_t* mask;
    size_t bytes;
    bool get(uint16_t axis, double& value) const {
        const size_t byte = axis / 8;
        const unsigned bit = 1u << (axis % 8);
        if (byte >= bytes || !(mask[byte] & bit)) return false;
        size_t index = __builtin_popcount(mask[byte] & (bit - 1));
        for (size_t i = 0; i < byte; ++i) index += __builtin_popcount(mask[i]);
        value = fixed(unpack<xcb_input_fp3232_t>(mask + bytes + index * sizeof(xcb_input_fp3232_t)));
        return true;
    }

    int position(const Coordinate& coord, int32_t window, int32_t root) const {
        // Xorg delivers slave Motion before updating the master pointer. event_x/y can
        // lag a whole packet. The absolute valuators already include the server's CTM.
        // Use the current window origin, not an origin cached before the window moved.
        double raw;
        const double pixel = get(coord.axis, raw) ? coord.pixel(raw) : -1;
        if (pixel >= 0) {
            return static_cast<int>(std::floor(pixel + (double(window) - root) / 65536.0));
        }
        return static_cast<int>(std::floor(window / 65536.0));
    }
};

bool decode(Pen& pen, const PointerEvent& event, const uint8_t* payload, size_t length, Sample& sample) {
    const size_t buttonBytes = 4u * event.buttons_len;
    const size_t maskBytes = 4u * event.valuators_len;
    if (length < buttonBytes + maskBytes) return false;
    const Values values{payload + buttonBytes, maskBytes};
    size_t count = 0;
    for (size_t i = 0; i < maskBytes; ++i) count += __builtin_popcount(values.mask[i]);
    if (length - buttonBytes - maskBytes < count * sizeof(xcb_input_fp3232_t)) return false;
    if (event.event_type == Release) {
        if (event.detail != 1) return false;
        values.get(pen.axis, pen.previous);
        pen.pressure = 0;
    } else {
        // A buttonless XI2 tool can still carry a full zero-filled mask. Only use an
        // actual pressure reading in that case, never infer one from coordinates.
        const bool tip = buttonBytes && (payload[0] & 2u);
        const bool noButtons = !buttonBytes || (pen.buttonless &&
            std::all_of(payload, payload + buttonBytes, [](uint8_t b) { return !b; }));
        const bool measured = values.get(pen.axis, pen.previous);
        if (!tip && !noButtons) pen.pressure = 0;
        else if (measured) {
            pen.pressure = static_cast<float>(std::clamp((pen.previous - pen.min) / pen.range, 0.0, 1.0));
        } else if (!tip) pen.pressure = 0;
    }
    sample = {values.position(pen.x, event.event_x, event.root_x),
              values.position(pen.y, event.event_y, event.root_y), pen.pressure};
    return true;
}

struct PacketQueue {
    uint32_t window;
    uint8_t opcode;
    std::vector<Pen> pens;
    bool changed = false;

    bool parse(const uint8_t* bytes, Sample& sample) {
        if (bytes[0] != GenericEvent || bytes[1] != opcode) return false;
        const auto type = unpack<uint16_t>(bytes + 8);
        if (type == Hierarchy || type == Changed) {
            changed = true;
            // Retire samples from a removed pen before its numeric ID can be reused.
            sample = {};
            return std::any_of(pens.begin(), pens.end(), [](const Pen& p) { return p.pressure > 0; });
        }
        // XCB inserts full_sequence after the first 32 bytes of each XGE event.
        const size_t length = 36 + size_t(unpack<uint32_t>(bytes + 4)) * 4;
        if (length < sizeof(PointerEvent)) return false;
        const auto event = unpack<PointerEvent>(bytes);
        if (event.event != window || (event.flags & EmulatedPointer) ||
            (type != Motion && type != Release)) return false;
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
        for (int i = 0; i < 1024 && !changed; ++i) {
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

// A slave XI2 ButtonPress subscription would implicitly grab this pen on Xorg.
// Instead inspect one read-only snapshot. Master and slave must both identify
// this pen as the only pressed pointer; a hovering pen cannot tag a mouse click.
float pressedPen(const uint8_t* bytes, size_t length, uint16_t count,
                 const std::vector<Pen>& pens, int rootX, int rootY) {
    constexpr uint16_t MasterPointer = 1;
    DeviceList devices{bytes, length};
    uint16_t master = 0, source = 0, slave = 0, attached = 0;
    float pressure = 0;
    for (unsigned i = 0; i < count; ++i) {
        Device device;
        if (!devices.next(device)) return 0;
        const auto pen = std::find_if(pens.begin(), pens.end(), [&](const Pen& p) { return p.id == device.deviceid; });
        int buttonSource = 0;
        double x = -1, y = -1, raw = 0;
        bool measured = false;
        for (unsigned j = 0; j < device.num_classes; ++j) {
            size_t size;
            const auto* item = devices.nextClass(size);
            if (!item) return 0;
            const auto kind = unpack<uint16_t>(item);
            if (kind == ButtonClass && unpack<uint16_t>(item + 6)) {
                if (size < 12) return 0;
                if (item[8] & 2u) buttonSource = unpack<uint16_t>(item + 4);
            }
            if (pen == pens.end()) continue;
            if (kind == TouchClass) return 0;
            if (kind != ValuatorClass || size < sizeof(Axis)) continue;
            const auto axis = unpack<Axis>(item);
            if (axis.sourceid != pen->id || axis.mode != Absolute) continue;
            if (axis.number == pen->x.axis) x = pen->x.pixel(fixed(axis.value));
            if (axis.number == pen->y.axis) y = pen->y.pixel(fixed(axis.value));
            if (axis.number == pen->axis) {
                measured = true;
                raw = fixed(axis.value);
            }
        }
        if (!device.enabled || !buttonSource) continue;
        if (device.type == MasterPointer) {
            if (master) return 0;
            master = device.deviceid;
            source = buttonSource;
        } else if (device.type == SlavePointer) {
            if (slave || pen == pens.end() || buttonSource != pen->id || pen->buttonless) return 0;
            // QueryDevice retains stale valuators absent from the latest packet.
            if (!measured || raw == pen->previous || raw <= pen->min || raw > pen->min + pen->range) return 0;
            if (x < 0 || y < 0 || std::abs(x - rootX) >= 3 || std::abs(y - rootY) >= 3) return 0;
            slave = pen->id;
            attached = device.attachment;
            pressure = static_cast<float>((raw - pen->min) / pen->range);
        }
    }
    return slave && slave == source && attached == master ? pressure : 0;
}

class LinuxTablet final : public Source {
    Xcb xcb;
    PacketQueue packets;
    uint32_t root = 0;
    unsigned pending = 0;
    using Flush = int (*)(xcb_connection_t*);
    using Poll = int (*)(xcb_connection_t*, unsigned, void**, xcb_generic_error_t**);
    using Discard = void (*)(xcb_connection_t*, unsigned);
    Flush flush = reinterpret_cast<Flush>(dlsym(xcb.library, "xcb_flush"));
    Poll poll = reinterpret_cast<Poll>(dlsym(xcb.library, "xcb_poll_for_reply"));
    Discard discard = reinterpret_cast<Discard>(dlsym(xcb.library, "xcb_discard_reply"));

    bool refresh() {
        if (pending) discard(xcb.connection, std::exchange(pending, 0));
        const auto labels = describe(xcb, root);
        auto reply = xcb.devices();
        std::vector<Pen> pens;
        if (!reply || !parseDevices(reinterpret_cast<const uint8_t*>(reply.get() + 1), size_t(reply->length) * 4,
                                    reply->num_infos, labels, pens)) return false;
        // XISelectEvents replaces masks per device. Do not drop the XIAllDevices
        // hierarchy mask. An unplugged ID may already be gone when deselected.
        for (const auto& old : packets.pens) {
            if (std::none_of(pens.begin(), pens.end(), [&](const Pen& pen) { return pen.id == old.id; })) {
                xcb.select(packets.window, {{{old.id, 1}, 0}});
            }
        }
        std::vector<Mask> masks;
        for (const auto& pen : pens) {
            masks.push_back({{pen.id, 1}, (1u << Changed) | (1u << Motion) | (1u << Release)});
        }
        // If the list raced another unplug, keep the monitor alive for the next topology notification.
        if (!masks.empty() && !xcb.select(packets.window, masks)) pens.clear();
        packets.pens = std::move(pens);
        packets.changed = false;
        return !xcb.connection_has_error(xcb.connection);
    }

public:
    explicit LinuxTablet(uint32_t id) : packets{id, 0, {}} {}

    bool start() {
        if (!xcb.initialize(packets.window, 0, packets.opcode)) return false;
        auto* c = xcb.connection;
        auto geometry = owned(xcb.get_geometry_reply(c, xcb.get_geometry(c, packets.window), nullptr));
        if (!geometry || !xcb.select(packets.window, {{{0, 1}, 1u << Hierarchy}})) return false;
        root = geometry->root;
        return refresh();
    }

    int backends() const override { return packets.pens.empty() ? 0 : XInput2; }

    float press(bool request, int x, int y) override {
        auto* c = xcb.connection;
        if (packets.pens.empty() || !flush || !poll || !discard) return 0;
        const unsigned prior = std::exchange(pending, 0);
        if (request) {
            if (prior) discard(c, prior);
            pending = xcb.input_xi_query_device(c, 0).sequence;
            flush(c);
            return 0;
        }
        if (!prior) return 0;
        void* raw = nullptr;
        if (!poll(c, prior, &raw, nullptr)) {
            discard(c, prior);
            return 0;
        }
        auto reply = owned(static_cast<xcb_input_xi_query_device_reply_t*>(raw));
        return reply ? pressedPen(reinterpret_cast<const uint8_t*>(reply.get() + 1), size_t(reply->length) * 4,
                                  reply->num_infos, packets.pens, x, y) : 0;
    }

    int read(Sample* out, int capacity) override {
        if (xcb.connection_has_error(xcb.connection)) return -1;
        auto event = owned<xcb_generic_event_t>(nullptr);
        const int count = packets.read(out, capacity, [&] {
            event.reset(xcb.poll_for_event(xcb.connection));
            return reinterpret_cast<const uint8_t*>(event.get());
        });
        if (packets.changed && !refresh()) return -1;
        return count;
    }
};

} // namespace

std::unique_ptr<Source> open(std::uint64_t window, Protocol) {
    if (!window || window > UINT32_MAX) return nullptr;
    auto tablet = std::make_unique<LinuxTablet>(static_cast<uint32_t>(window));
    if (!tablet->start()) return nullptr;
    return tablet;
}

} // namespace desktop::tablet
