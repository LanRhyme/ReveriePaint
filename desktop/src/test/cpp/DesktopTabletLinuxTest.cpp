// SPDX-License-Identifier: GPL-3.0-or-later
// g++ -std=c++17 -Wall -Wextra desktop/src/test/cpp/DesktopTabletLinuxTest.cpp -ldl -o /tmp/test-tablet
// Add -DREVERIE_XCB_RUNTIME_ONLY to exercise the fallback even on systems with XCB headers.
#ifdef NDEBUG
#undef NDEBUG
#endif
#include "../../main/cpp/DesktopTabletLinux.cpp"
#include <array>
#include <cassert>
#include <cstdio>

namespace {
using namespace desktop::tablet;
using Frame = std::array<uint8_t, 116>;
using DeviceInfo = std::array<uint8_t, 72>;

template<class T>
void put(uint8_t* bytes, size_t offset, T value) {
    std::memcpy(bytes + offset, &value, sizeof(value));
}

// Independent byte fixtures use the XInput2 wire offsets, including XCB's full_sequence.
DeviceInfo stylus() {
    DeviceInfo bytes{};
    bytes[0] = 11;  // slave pointer attached to master 2
    bytes[2] = 3;
    bytes[4] = 2;
    bytes[6] = 1;   // one class
    bytes[8] = 6;   // name padded to 8 bytes
    bytes[10] = 1;  // enabled
    std::memcpy(bytes.data() + 12, "Stylus", 6);
    bytes[20] = 2;  // valuator class, 11 words
    bytes[22] = 11;
    bytes[24] = 11; // source id
    bytes[26] = 2;  // pressure axis 2
    bytes[28] = 31; // Abs Pressure atom
    put(bytes.data(), 40, int32_t(2048));
    bytes[60] = 1;  // absolute
    return bytes;
}

Frame motion(int x, int y, int pressure) {
    Frame bytes{};
    bytes[0] = 35;
    bytes[1] = 131;
    bytes[4] = 20; // XGE length beyond 32 wire bytes, excluding XCB's sequence word
    bytes[8] = 6;
    bytes[10] = bytes[56] = 11;
    put(bytes.data(), 24, uint32_t(789));
    put(bytes.data(), 44, int32_t(x * 65536));
    put(bytes.data(), 48, int32_t(y * 65536));
    bytes[52] = bytes[54] = 1; // one button mask word, one valuator mask word
    bytes[84] = 2; // button 1
    bytes[88] = 7; // axes 0, 1, 2
    put(bytes.data(), 92, int32_t(x));
    put(bytes.data(), 100, int32_t(y));
    put(bytes.data(), 108, int32_t(pressure));
    return bytes;
}

// Check the byte fixtures against libxcb-xinput's generated accessors when installed.
// No display connection, input device, or development package is needed.
void runtimeLayout() {
    void* lib = dlopen("libxcb-xinput.so.0", RTLD_LOCAL | RTLD_NOW);
    if (!lib) {
        std::puts("libxcb-xinput unavailable, skipping runtime layout check");
        return;
    }
    using Size = int (*)(const void*);
    using MaskData = uint32_t* (*)(const PointerEvent*);
    using Values = xcb_input_fp3232_t* (*)(const PointerEvent*);
    auto deviceSize = reinterpret_cast<Size>(dlsym(lib, "xcb_input_xi_device_info_sizeof"));
    auto eventSize = reinterpret_cast<Size>(dlsym(lib, "xcb_input_button_press_sizeof"));
    auto buttons = reinterpret_cast<MaskData>(dlsym(lib, "xcb_input_button_press_button_mask"));
    auto axes = reinterpret_cast<MaskData>(dlsym(lib, "xcb_input_button_press_valuator_mask"));
    auto values = reinterpret_cast<Values>(dlsym(lib, "xcb_input_button_press_axisvalues"));
    assert(deviceSize && eventSize && buttons && axes && values);
    alignas(Device) auto device = stylus();
    alignas(PointerEvent) auto frame = motion(42, 10, 512);
    const auto* event = reinterpret_cast<const PointerEvent*>(frame.data());
    assert(deviceSize(device.data()) == 64 && eventSize(event) == 116);
    assert(reinterpret_cast<uint8_t*>(buttons(event)) == frame.data() + 84);
    assert(reinterpret_cast<uint8_t*>(axes(event)) == frame.data() + 88);
    assert(reinterpret_cast<uint8_t*>(values(event)) == frame.data() + 92);
    dlclose(lib);
}

void deviceFiltering() {
    const auto valid = stylus();
    auto rejected = [](const DeviceInfo& bytes, size_t size = 64) {
        std::vector<Pen> pens;
        return !parseDevices(bytes.data(), size, 1, 31, pens) && pens.empty();
    };
    for (size_t n = 0; n < 64; ++n) assert(rejected(valid, n));
    for (int offset : {2, 4, 10, 22, 24, 28, 60}) {
        auto invalid = valid;
        invalid[offset] = 0;
        assert(rejected(invalid));
    }
    auto flat = valid;
    put(flat.data(), 40, int32_t(0));
    assert(rejected(flat));
    auto touch = valid;
    touch[6] = 2;
    touch[64] = 8; // touch class overrides an otherwise valid pressure axis
    touch[66] = 2;
    assert(rejected(touch, touch.size()));
    auto pad = valid;
    pad[8] = 8;
    std::memcpy(pad.data() + 12, "Touchpad", 8);
    assert(rejected(pad));
    std::array<uint8_t, 136> devices{};
    std::memcpy(devices.data(), touch.data(), 72);
    std::memcpy(devices.data() + 72, valid.data(), 64);
    std::vector<Pen> pens;
    assert(parseDevices(devices.data(), devices.size(), 2, 31, pens));
    assert(pens.size() == 1 && pens[0].id == 11 && pens[0].axis == 2 && pens[0].range == 2048);
}

void packetFiltering() {
    PacketQueue queue{789, 131, {{11, 2, 0, 2048}}};
    Sample result{};
    const auto valid = motion(123, -3, 1024);
    // Synthetic event, wrong extension, press, master device, other window, other pen, emulated pointer.
    for (int offset : {0, 1, 8, 10, 24, 56, 62}) {
        auto invalid = valid;
        invalid[offset] = offset == 0 ? 35 | 0x80 : offset == 8 ? 4 : invalid[offset] + 1;
        assert(!queue.parse(invalid.data(), result));
    }
    for (int length = 0; length < 20; ++length) {
        auto truncated = valid;
        truncated[4] = length;
        assert(!queue.parse(truncated.data(), result));
    }
    auto malformed = valid;
    malformed[54] = 255;
    assert(!queue.parse(malformed.data(), result));
    assert(queue.parse(valid.data(), result));
    assert(result.x == 123 && result.y == -3 && result.pressure == 0.5f);
}

void pressureAndContact() {
    PacketQueue queue{789, 131, {{11, 2, 0, 2048}, {12, 9, 10, 100}}};
    Sample result{};
    auto pressure = [&](const Frame& event) {
        assert(queue.parse(event.data(), result));
        return result.pressure;
    };
    assert(pressure(motion(4, 5, 1024)) == 0.5f);
    auto sparse = motion(5, 6, 0);
    sparse[4] = 18;
    sparse[88] = 3; // unchanged pressure omitted
    assert(pressure(sparse) == 0.5f);
    auto eraser = motion(0, 0, 0);
    eraser[10] = eraser[56] = 12;
    eraser[88] = 1;
    eraser[89] = 2; // only axes 0 and 9
    eraser[4] = 18;
    put(eraser.data(), 100, int32_t(22));
    put(eraser.data(), 104, uint32_t(0x80000000));
    assert(pressure(eraser) == 0.125f);
    assert(pressure(sparse) == 0.5f);
    assert(pressure(motion(1, 1, -1)) == 0);
    assert(pressure(motion(1, 1, 4096)) == 1);
    auto hover = motion(1, 1, 2048);
    hover[84] = 4; // side button alone
    assert(pressure(hover) == 0 && pressure(sparse) == 0);
    assert(pressure(motion(1, 1, 512)) == 0.25f);
    auto release = hover;
    release[8] = 5;
    release[16] = 2;
    assert(!queue.parse(release.data(), result));
    assert(pressure(sparse) == 0.25f);
    release[16] = 1;
    assert(pressure(release) == 0 && pressure(sparse) == 0);
}

void keepNewestInOrder() {
    PacketQueue queue{789, 131, {{11, 2, 0, 2048}}};
    Sample out[3]{};
    std::vector<Frame> frames;
    for (int i = 0; i < 8; ++i) frames.push_back(motion(i, 0, 1024));
    frames.push_back(Frame{});
    size_t next = 0;
    auto poll = [&] { return next < frames.size() ? frames[next++].data() : nullptr; };
    assert(queue.read(out, 0, poll) == 0 && queue.read(nullptr, 3, poll) == 0 && next == 0);
    assert(queue.read(out, 3, poll) == 3);
    assert(out[0].x == 5 && out[1].x == 6 && out[2].x == 7);
    assert(queue.read(out, 3, poll) == 0);
}

} // namespace

int main() {
    runtimeLayout();
    deviceFiltering();
    packetFiltering();
    pressureAndContact();
    keepNewestInOrder();
    std::puts("DesktopTabletLinux: device filtering, XI2 packets, contact and queue passed");
}
