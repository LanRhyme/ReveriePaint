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
        return !parseDevices(bytes.data(), size, 1, Devices{31}, pens) || pens.empty();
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
    assert(parseDevices(devices.data(), devices.size(), 2, Devices{31}, pens));
    assert(pens.size() == 1 && pens[0].id == 11 && pens[0].axis == 2 && pens[0].range == 2048);
}

// The Xorg inputtest PointerAbsoluteProximity fixture advertises pressure on axis 4,
// an optional button class with zero buttons and a TABLET type independent of its name.
std::vector<uint8_t> probe(std::string_view name = "Pressure Probe") {
    const auto original = stylus();
    size_t offset = 12 + ((name.size() + 3u) & ~3u);
    std::vector<uint8_t> bytes(offset + 3 * 44 + 8);
    std::memcpy(bytes.data(), original.data(), 12);
    bytes[6] = 4;
    bytes[8] = static_cast<uint8_t>(name.size());
    std::memcpy(bytes.data() + 12, name.data(), name.size());
    for (int axis : {0, 1, 4}) {
        std::memcpy(bytes.data() + offset, original.data() + 20, 44);
        bytes[offset + 6] = axis;
        bytes[offset + 8] = axis == 4 ? 31 : 32 + axis;
        put(bytes.data(), offset + 20, int32_t(axis == 4 ? 1000 : 65535));
        offset += 44;
    }
    bytes[offset] = 1; // button class
    bytes[offset + 2] = 2;
    bytes[offset + 4] = 11;
    return bytes;
}

std::vector<Pen> detect(const std::vector<uint8_t>& device, Tool type = Tool::Pen) {
    Devices labels{31, 32, 33, 800, 600};
    labels.type[11] = type;
    std::vector<Pen> pens;
    assert(parseDevices(device.data(), device.size(), 1, labels, pens));
    return pens;
}

void toolHints() {
    const auto device = probe();
    const auto pens = detect(device);
    assert(pens.size() == 1 && pens[0].axis == 4 && pens[0].buttonless);
    assert(detect(device, Tool::Unknown).empty());
    assert(detect(probe("XP-Pen stylus"), Tool::Unknown).size() == 1);
    assert(detect(device, Tool::Eraser).at(0).eraser);
    assert(detect(probe("Wacom Pen ERASER"), Tool::Unknown).at(0).eraser);
    assert(!detect(probe("Wacom Pen ERASER"), Tool::Pen).at(0).eraser);
    assert(!detect(probe("Pen and Eraser"), Tool::Unknown).at(0).eraser);
    assert(detect(probe("Tablet Trackpad"), Tool::Eraser).empty());
    assert(detect(probe("Wacom Pen and Touch stylus")).size() == 1);
    assert(detect(probe("Tablet"), Tool::NonPen).empty());
    for (auto name : {"Touchscreen", "Pen Touch Pad", "Tablet Trackpad", "Pen Finger", "Open Mouse"}) {
        assert(detect(probe(name)).empty());
    }
    auto touch = device;
    touch[touch.size() - 8] = 8;
    assert(detect(touch).empty());
    for (auto offset : {0, 4}) {
        auto invalid = device;
        invalid[offset] = offset ? 11 : 1;
        assert(detect(invalid).empty());
    }
    // Relative, reversed or zero-range pressure; the labels alone do not make an axis usable.
    auto invalid = device;
    const size_t pressure = invalid.size() - 8 - 44;
    invalid[pressure + 40] = 0;
    assert(detect(invalid).empty());
    invalid[pressure + 40] = 1;
    put(invalid.data(), pressure + 12, int32_t(1500));
    assert(detect(invalid).empty());
}

// A current master pointer, plus the slave that supplied its classes. QueryDevice
// includes the pressed button mask and the most recently reported axis values.
void currentTip() {
    auto device = probe();
    auto pens = detect(device);
    pens[0].buttonless = false;
    pens[0].previous = 214;
    auto buttons = [](uint8_t* bytes) {
        bytes[0] = 1;  // button class, 4 words
        bytes[2] = 4;
        bytes[4] = 11; // source
        bytes[6] = 1;
        bytes[8] = 2;  // tip pressed
    };
    std::vector<uint8_t> bytes(28);
    bytes[0] = 2; bytes[2] = 1; bytes[6] = 1; bytes[10] = 1;
    buttons(bytes.data() + 12);
    device.resize(device.size() + 8);
    buttons(device.data() + device.size() - 16);
    bytes.insert(bytes.end(), device.begin(), device.end());
    const auto tip = bytes.size() - 16;
    constexpr size_t x = 28 + 28, y = x + 44, pressure = y + 44;
    put(bytes.data(), x + 28, int32_t(20100));
    put(bytes.data(), y + 28, int32_t(15500));
    put(bytes.data(), pressure + 28, int32_t(390));
    auto read = [&](const auto& data, int px = 245, int py = 141, int count = 2) {
        return pressedPen(data.data(), data.size(), count, pens, px, py).pressure;
    };
    assert(read(bytes) == .39f && read(bytes, 244, 140) == .39f);
    assert(read(bytes, 249) == 0 && read(bytes, 245, 137) == 0);
    for (size_t i = 0; i < bytes.size(); ++i) assert(!pressedPen(bytes.data(), i, 2, pens, 245, 141).pressure);
    // Wrong master, another pointer, unpressed/disabled device, changed axes or touch.
    for (size_t i : std::array<size_t, 11>{0, 16, 20, 28, 32, 38, tip + 4, tip + 8, x + 40, y + 4, pressure + 40}) {
        auto invalid = bytes;
        invalid[i] = 0;
        assert(read(invalid) == 0);
    }
    for (int value : {-1, 0, 214, 1001}) {
        auto invalid = bytes; // 214 is unchanged from hover, not evidence of pressure on down
        put(invalid.data(), pressure + 28, int32_t(value));
        assert(read(invalid) == 0);
    }
    auto mouse = bytes;
    mouse[16] = 7;
    assert(read(mouse) == 0);
    auto simultaneous = bytes;
    device[0] = 7;
    device[device.size() - 12] = 7;
    simultaneous.insert(simultaneous.end(), device.begin(), device.end());
    assert(read(simultaneous, 245, 141, 3) == 0);
    auto touch = bytes;
    touch[pressure] = 8;
    assert(read(touch) == 0);

    // XI2 can omit the first movement entirely. The async QueryDevice reply must carry
    // pressure and inclination together and seed any unchanged axes for subsequent motion.
    auto tilted = bytes;
    tilted[28 + 6] = 6;
    auto append = [&](int number, int degrees) {
        const auto offset = tilted.size();
        tilted.resize(offset + 44);
        std::memcpy(tilted.data() + offset, bytes.data() + pressure, 44);
        tilted[offset + 6] = number;
        put(tilted.data(), offset + 28, int32_t(degrees));
    };
    pens[0].tiltX.number = 5;
    pens[0].tiltY.number = 6;
    append(5, -34);
    append(6, 47);
    const auto axes = bytes.size();
    put(tilted.data(), axes + 32, uint32_t(0x80000000));
    auto snapshot = [&] { return pressedPen(tilted.data(), tilted.size(), 2, pens, 245, 141); };
    auto value = snapshot();
    assert(value.pressure == .39f && value.tiltX == -33.5f && value.tiltY == 47);
    assert(!value.eraser);
    pens[0].eraser = true;
    assert(snapshot().eraser);
    assert(pens[0].tiltX.degrees == value.tiltX && pens[0].tiltY.degrees == value.tiltY);
    put(tilted.data(), axes + 44 + 28, int32_t(200));
    tilted[16] = 7; // Pressure came from a different pointing device. Do not replace either axis.
    value = snapshot();
    assert(!value.pressure && !value.tiltX && !value.tiltY && !value.eraser && pens[0].tiltY.degrees == 47);
    tilted[16] = 11;
    value = snapshot();
    assert(value.pressure == .39f && value.tiltX == -33.5f && value.tiltY == 0);
    tilted[axes + 4] = 7; // Ignore a tilted axis from the wrong source without dropping valid pressure.
    value = snapshot();
    assert(value.pressure == .39f && value.tiltX == 0 && value.tiltY == 0);

    pens[0].buttonless = true;
    assert(read(bytes) == 0);
}

void signedTilt() {
    auto original = stylus();
    // Axis numbers come from the driver. Tilt Y is in the second mask byte.
    std::array<uint8_t, 64 + 2 * 44> device{};
    std::memcpy(device.data(), original.data(), 64);
    device[6] = 3;
    for (int i : {0, 1}) {
        const size_t offset = 64 + i * 44;
        std::memcpy(device.data() + offset, original.data() + 20, 44);
        device[offset + 6] = i == 0 ? 3 : 11;
        device[offset + 8] = 34 + i;
        put(device.data(), offset + 12, int32_t(-64));
        put(device.data(), offset + 20, int32_t(63));
    }
    Devices labels{31, 32, 33, 800, 600, 34, 35};
    PacketQueue queue{789, 131, {}};
    assert(parseDevices(device.data(), device.size(), 1, labels, queue.pens));
    assert(queue.pens.size() == 1 && queue.pens[0].tiltX.number == 3 && queue.pens[0].tiltY.number == 11);
    auto base = motion(41, 21, 512);
    std::array<uint8_t, 132> packet{};
    std::memcpy(packet.data(), base.data(), base.size());
    packet[4] = 24;
    packet[88] |= 8;
    packet[89] = 8;
    put(packet.data(), 116, int32_t(-33));
    put(packet.data(), 120, uint32_t(0x80000000));
    put(packet.data(), 124, int32_t(41));
    Sample result{};
    assert(queue.parse(packet.data(), result));
    assert(result.pressure == .25f && result.tiltX == -32.5f && result.tiltY == 41);
    packet[4] = 20;
    assert(!queue.parse(packet.data(), result)); // Truncated valuators cannot replace the pair.
    packet[88] = 4; // pressure and tilt Y changed
    put(packet.data(), 92, int32_t(1024));
    put(packet.data(), 100, int32_t(-22));
    assert(queue.parse(packet.data(), result));
    assert(result.pressure == .5f && result.tiltX == -32.5f && result.tiltY == -22);
    put(packet.data(), 100, int32_t(512));
    assert(queue.parse(packet.data(), result) && result.pressure == .5f && result.tiltY == 0);
    auto release = base;
    release[8] = 5;
    release[16] = 1;
    assert(queue.parse(release.data(), result) && !result.pressure && !result.tiltX && !result.tiltY);
    assert(queue.parse(base.data(), result) && result.pressure == .25f && !result.tiltX && !result.tiltY);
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
    malformed = valid;
    malformed[88] = 15; // fourth value missing, even though pressure is present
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
    queue.pens[1].eraser = true;
    eraser[10] = eraser[56] = 12;
    eraser[88] = 1;
    eraser[89] = 2; // only axes 0 and 9
    eraser[4] = 18;
    put(eraser.data(), 100, int32_t(22));
    put(eraser.data(), 104, uint32_t(0x80000000));
    assert(pressure(eraser) == 0.125f && result.eraser);
    assert(pressure(sparse) == 0.5f && !result.eraser);
    eraser[84] = 4;
    assert(!pressure(eraser) && !result.eraser);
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

void coordinatesAndButtonlessPressure() {
    PacketQueue queue{789, 131, detect(probe())};
    Sample sample{};
    auto check = [&](const Frame& frame, int x, int y, float pressure) {
        assert(queue.parse(frame.data(), sample));
        assert(sample.x == x && sample.y == y && sample.pressure == pressure);
    };
    auto frame = motion(192, 141, 498);
    frame[84] = 0;
    frame[88] = 19; // pressure on axis 4
    auto position = [&](int x, int y, int rootX, int rootY) {
        put(frame.data(), 92, int32_t(x));
        put(frame.data(), 100, int32_t(y));
        put(frame.data(), 36, int32_t(rootX * 65536));
        put(frame.data(), 40, int32_t(rootY * 65536));
    };
    position(20100, 15500, 192, 141); // slave event position one packet behind
    check(frame, 245, 141, .498f);
    position(27200, 15500, 259, 170); // window moved to (67, 29)
    check(frame, 265, 112, .498f);
    position(41813, 24732, 192, 141); // CTM already applied by Xorg
    put(frame.data(), 104, uint32_t(0x33333333));
    check(frame, 510, 226, .498f);
    position(65535, 0, 192, 141);
    check(frame, 799, 0, .498f);
    position(65536, 0, 192, 141);
    check(frame, 192, 0, .498f); // out-of-range X falls back independently
    auto sparse = frame;
    sparse[4] = 16;
    sparse[88] = 2; // Y only: no tip button and no pressure
    put(sparse.data(), 92, int32_t(15500));
    check(sparse, 192, 141, 0);
    sparse[88] = 1;
    put(sparse.data(), 92, int32_t(20100));
    check(sparse, 245, 141, 0);
    frame[84] = 4; // side button alone
    check(frame, 192, 0, 0);
    frame[52] = 0; // no button mask
    frame[4] = 19;
    std::memmove(frame.data() + 84, frame.data() + 88, 28);
    check(frame, 192, 0, .498f);
    auto device = probe();
    device[28 + 40] = 0; // relative X
    put(device.data(), 28 + 44 + 20, int32_t(0)); // zero-range Y
    queue.pens = detect(device);
    check(sparse, 192, 141, 0);
    check(frame, 192, 141, .498f);
}

void topologyChange() {
    for (int type : {1, 11}) { // DeviceChanged and HierarchyChanged
        PacketQueue queue{789, 131, {{11, 2, 0, 2048}}};
        Frame changed{};
        changed[0] = 35;
        changed[1] = 131;
        changed[8] = type;
        const Frame packets[]{motion(4, 5, 1024), changed, motion(8, 9, 2048)};
        size_t index = 0;
        auto poll = [&] { return index < std::size(packets) ? packets[index++].data() : nullptr; };
        Sample out[3]{};
        assert(queue.read(out, 3, poll) == 2 && index == 2 && queue.changed);
        assert(out[0].pressure == .5f && out[1].pressure == 0);
        queue.pens.clear(); // the same ID can now belong to a non-pen device
        queue.changed = false;
        assert(queue.read(out, 3, poll) == 0 && index == 3);
        assert(!queue.parse(changed.data(), out[0]) && queue.changed);
    }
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

Frame timedMotion(int x, int y, int pressure, uint32_t tick) {
    auto frame = motion(x, y, pressure);
    put(frame.data(), 12, tick);
    return frame;
}

void delayedRead() {
    PacketQueue queue{789, 131, {{11, 2, 0, 1000}}};
    queue.local = true;
    queue.lastPoll = 984;
    Sample out[4]{};
    assert(queue.parse(timedMotion(128, 349, 180, 1000).data(), out[0], 1000));
    assert(out[0].ageMs == 0);
    queue.lastPoll = 1000;
    // One EDT stall, with the middle AWT drag coalesced. These are server times, not delivery times.
    const Frame frames[] = {
        timedMotion(153, 355, 240, 1022), timedMotion(179, 362, 300, 1044), timedMotion(204, 369, 360, 1063),
    };
    size_t next = 0;
    auto poll = [&] { return next < std::size(frames) ? frames[next++].data() : nullptr; };
    assert(queue.read(out, 4, poll, [] { return 1076u; }) == 3);
    assert(queue.lastPoll == 1076);
    assert(out[0].ageMs == 54 && out[0].pressure == .24f);
    assert(out[1].ageMs == 32 && out[1].pressure == .3f);
    assert(out[2].ageMs == 13 && out[2].pressure == .36f);

    auto old = timedMotion(459, 437, 960, 1085);
    assert(queue.parse(old.data(), out[0], 1174));
    assert(out[0].ageMs == 89); // Still too old. Never restart an expired packet's lifetime.
    auto release = timedMotion(459, 437, 0, 1170);
    release[8] = 5;
    release[16] = 1;
    assert(queue.parse(release.data(), out[1], 1174));
    assert(out[1].ageMs == 4 && out[1].pressure == 0);

    Frame changed{};
    changed[0] = 35;
    changed[1] = 131;
    changed[8] = 11;
    assert(queue.parse(changed.data(), out[2], 1174));
    assert(queue.changed && !out[2].pressure && out[2].ageMs < 0); // Reset even after a timed release.
}

void serverClock() {
    ClockProbe probe{417, UINT32_MAX - 2};
    std::array<uint8_t, 32> frame{};
    frame[0] = 28;
    put(frame.data(), 4, uint32_t(417));
    put(frame.data(), 8, uint32_t(39));
    put(frame.data(), 12, uint32_t(1));
    assert(probe.matches(frame.data(), 3));
    assert(!probe.matches(nullptr, 3));
    assert(!probe.matches(frame.data(), 0)); // Future stamp.
    assert(!probe.matches(frame.data(), 77)); // Slow round trip.
    frame[0] |= 128; // Synthetic notification.
    assert(!probe.matches(frame.data(), 3));
    frame[0] = 28;
    assert(!ClockProbe{}.matches(frame.data(), 3));
    probe.window++;
    assert(!probe.matches(frame.data(), 3));
    probe.window--;
    put(frame.data(), 12, uint32_t(UINT32_MAX - 4));
    assert(!probe.matches(frame.data(), 3));

    // No warm-up or previous pressure event. Even a late first poll retains the exact ages.
    PacketQueue queue{789, 131, {{11, 2, 0, 1000}}};
    Sample sample{};
    queue.local = queue.verified = true;
    queue.lastPoll = 1110;
    assert(queue.parse(timedMotion(128, 349, 180, 1112).data(), sample, 1135));
    assert(sample.ageMs == 23);
    assert(queue.parse(timedMotion(204, 369, 360, 1200).data(), sample, 1216));
    assert(sample.ageMs == 16 && sample.pressure == .36f);
    queue.pens = {{11, 2, 0, 1000}};
    assert(queue.parse(timedMotion(128, 349, 180, 1300).data(), sample, 1389));
    assert(sample.ageMs == 89); // Verification never revives a stale packet.
}

void delayedCalibration() {
    // Captured on a busy local Xorg. The first pressure motion preceded this poll by 2 ms.
    for (uint32_t delay : {2u, 3u, 4u}) {
        PacketQueue queue{789, 131, {{11, 2, 0, 1000}}};
        queue.local = true;
        queue.lastPoll = 1797787;
        Sample out[3]{};
        assert(queue.parse(timedMotion(128, 349, 180, 1797813).data(), out[0], 1797813 + delay));
        assert(out[0].ageMs == int(delay));
        queue.lastPoll = 1797813 + delay;
        Frame frames[] = {
            timedMotion(153, 355, 240, 1797836), timedMotion(179, 362, 300, 1797859),
            timedMotion(204, 369, 360, 1797881),
        };
        size_t next = 0;
        auto poll = [&] { return next < std::size(frames) ? frames[next++].data() : nullptr; };
        assert(queue.read(out, 3, poll, [] { return 1797894u; }) == 3);
        assert(out[0].ageMs == 58 && out[1].ageMs == 35 && out[2].ageMs == 13);
        assert(out[2].pressure == .36f);
    }
}

void clockDomains() {
    PacketQueue queue{789, 131, {{11, 2, 0, 1000}, {12, 2, 0, 1000}}};
    auto read = [&](uint32_t time, uint32_t now, int id = 11) {
        auto frame = timedMotion(120, 90, 470, time);
        frame[10] = frame[56] = id;
        Sample sample{};
        assert(queue.parse(frame.data(), sample, now));
        queue.lastPoll = now;
        return sample;
    };
    queue.lastPoll = 997;
    assert(read(1000, 1000).ageMs < 0); // Non-local X11, even if a timestamp happens to coincide.
    queue.local = true;
    assert(read(3050, 1010).ageMs < 0);
    assert(read(3060, 1020).pressure == .47f);
    assert(read(1025, 1030).ageMs < 0); // No near-synchronous observation yet.
    assert(read(1029, 1031).ageMs < 0); // Close to now, but before the previous poll.
    assert(read(1120, 1120).ageMs < 0); // Never establish the time base from a stalled poll.
    assert(read(1129, 1130).ageMs == 1);
    assert(read(1140, 1168, 12).ageMs < 0); // A second pen has its own clock.
    assert(read(1140, 1168).ageMs == 28);
    const auto reversed = read(1139, 1170);
    assert(reversed.ageMs < 0 && reversed.pressure == 0);
    assert(read(1171, 1176).ageMs < 0);
    assert(read(1180, 1180).ageMs == 0);
    const auto future = read(1200, 1190);
    assert(future.ageMs < 0 && future.pressure == 0);

    queue.lastPoll = UINT32_MAX - 9;
    assert(read(UINT32_MAX - 6, UINT32_MAX - 6).ageMs == 0);
    assert(read(UINT32_MAX - 1, 6).ageMs == 8);
    assert(read(0, 6).ageMs == 6);
    assert(read(1, 6).ageMs == 5);
    queue.pens = {{11, 2, 0, 1000}}; // Newly attached device reusing the old numeric identifier.
    assert(read(8, 24).ageMs < 0);
}

void singleTimeBasePerRead() {
    PacketQueue queue{789, 131, {{11, 2, 0, 1000}}};
    queue.local = true;
    queue.lastPoll = 995;
    Frame frames[] = {
        timedMotion(110, 90, 200, 1000), timedMotion(120, 90, 350, 1001),
        timedMotion(125, 90, 450, 1002), timedMotion(125, 90, 0, 1003),
    };
    frames[3][8] = 5;
    frames[3][16] = 1;
    size_t next = 0;
    uint32_t clock = 1000;
    auto poll = [&] {
        if (next == std::size(frames)) return static_cast<uint8_t*>(nullptr);
        clock = 1000 + next * 2; // Deliberately cross a millisecond boundary between each pair of reads.
        return frames[next++].data();
    };
    Sample out[3]{};
    assert(queue.read(out, 3, poll, [&] { return clock; }) == 3);
    assert(out[0].pressure == .35f && out[0].ageMs == 5);
    assert(out[1].pressure == .45f && out[1].ageMs == 4);
    assert(out[2].pressure == 0 && out[2].ageMs == 3);
}

} // namespace

int main() {
    runtimeLayout();
    deviceFiltering();
    toolHints();
    currentTip();
    signedTilt();
    packetFiltering();
    pressureAndContact();
    coordinatesAndButtonlessPressure();
    topologyChange();
    keepNewestInOrder();
    delayedRead();
    serverClock();
    delayedCalibration();
    clockDomains();
    singleTimeBasePerRead();
    std::puts("DesktopTabletLinux: tool types, XI2 pressure, tilt, coordinates, hotplug, queue and clock passed");
}
