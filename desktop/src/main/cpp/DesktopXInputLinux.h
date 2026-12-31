// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <cstddef>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <dlfcn.h>
#include <memory>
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
struct xcb_input_xi_query_version_reply_t { uint8_t header[8]; uint16_t major_version, minor_version; };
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
uint32_t xcb_generate_id(xcb_connection_t*);
Cookie xcb_create_window(xcb_connection_t*, uint8_t, uint32_t, uint32_t, int16_t, int16_t, uint16_t, uint16_t,
                         uint16_t, uint16_t, uint32_t, uint32_t, const void*);
Cookie xcb_change_property(xcb_connection_t*, uint8_t, uint32_t, uint32_t, uint32_t, uint8_t, uint32_t, const void*);
Cookie xcb_destroy_window(xcb_connection_t*, uint32_t);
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

namespace desktop::xi {

using PointerEvent = xcb_input_button_press_event_t;
using Device = xcb_input_xi_device_info_t;
using Axis = xcb_input_valuator_class_t;
static_assert(sizeof(xcb_input_xi_query_device_reply_t) == 32);
static_assert(sizeof(Device) == 12 && sizeof(Axis) == 44 && sizeof(PointerEvent) == 84);
static_assert(offsetof(Axis, min) == 12 && offsetof(Axis, mode) == 40);
static_assert(offsetof(PointerEvent, event_x) == 44 && offsetof(PointerEvent, sourceid) == 56);

constexpr uint16_t SlavePointer = 3, TouchClass = 8;
constexpr uint8_t GenericEvent = 35;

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

    bool initialize(uint32_t window, uint16_t minimumMinor, uint8_t& opcode) {
        auto* c = connection;
        if (!c || connection_has_error(c)) return false;
        const auto* ext = get_extension_data(c, input);
        if (!ext || !ext->present) return false;
        opcode = ext->major_opcode;
        auto geometry = owned(get_geometry_reply(c, get_geometry(c, window), nullptr));
        if (!geometry || geometry->root == window) return false;
        auto version = owned(input_xi_query_version_reply(c, input_xi_query_version(c, 2, 2), nullptr));
        return version && (version->major_version > 2 ||
            (version->major_version == 2 && version->minor_version >= minimumMinor));
    }

    auto devices() {
        return owned(input_xi_query_device_reply(connection, input_xi_query_device(connection, 0), nullptr));
    }

    bool select(uint32_t window, const std::vector<Mask>& masks) {
        if (masks.empty() || masks.size() > UINT16_MAX) return false;
        auto request = input_xi_select_events_checked(connection, window, static_cast<uint16_t>(masks.size()),
                                                      &masks.front().header);
        auto error = owned(request_check(connection, request));
        return !error && !connection_has_error(connection);
    }
};

template<class T>
T unpack(const uint8_t* bytes) {
    T value;
    std::memcpy(&value, bytes, sizeof(T));
    return value;
}

// Device names are padded to words. Each following class has its own length in words.
struct DeviceList {
    const uint8_t* bytes;
    size_t remaining;

    bool next(Device& device, std::string_view* name = nullptr) {
        if (remaining < sizeof(Device)) return false;
        device = unpack<Device>(bytes);
        const size_t header = sizeof(Device) + ((device.name_len + 3u) & ~3u);
        if (remaining < header) return false;
        if (name) *name = {reinterpret_cast<const char*>(bytes + sizeof(Device)), device.name_len};
        bytes += header;
        remaining -= header;
        return true;
    }

    const uint8_t* nextClass(size_t& size) {
        if (remaining < 4) return nullptr;
        size = 4u * unpack<uint16_t>(bytes + 2);
        if (size < 8 || size > remaining) return nullptr;
        const auto* start = bytes;
        bytes += size;
        remaining -= size;
        return start;
    }
};

} // namespace desktop::xi
