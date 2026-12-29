// SPDX-License-Identifier: GPL-3.0-or-later
// g++ -std=c++17 -Wall -Wextra desktop/src/test/cpp/DesktopTouchLinuxTest.cpp -ldl -o /tmp/test-touch
#ifdef NDEBUG
#undef NDEBUG
#endif
#include "../../main/cpp/DesktopTouchLinux.cpp"
#include <array>
#include <cassert>
#include <cstdio>

namespace {
using namespace desktop::touch;
using DeviceInfo = std::array<uint8_t, 28>;
using Frame = std::array<uint8_t, 100>;

template<class T>
void put(uint8_t* bytes, size_t offset, T value) {
    std::memcpy(bytes + offset, &value, sizeof(value));
}

// XIQueryDevice fixtures with a five-byte name padded to two words.
DeviceInfo screen(uint8_t device = 12, uint8_t master = 2) {
    DeviceInfo data{};
    data[0] = device;
    data[2] = 3; // attached slave pointer
    data[4] = master;
    data[6] = 1;
    data[8] = 5;
    data[10] = 1;
    std::memcpy(data.data() + 12, "Panel", 5);
    data[20] = 8; // TouchClass
    data[22] = 2; // two words
    data[24] = device;
    data[26] = 1; // DirectTouch
    data[27] = 10;
    return data;
}

Frame touch(uint8_t kind, uint32_t id, uint32_t time, uint8_t device = 12) {
    Frame data{};
    data[0] = 35; // XGE
    data[1] = 131;
    data[4] = 16; // 32 wire bytes + 16 words + XCB's full_sequence
    data[8] = kind;
    data[10] = 2; // master
    put(data.data(), 12, time);
    put(data.data(), 16, id);
    put(data.data(), 24, uint32_t(729));
    put(data.data(), 36, int32_t(600 << 16)); // root coordinates must not leak
    put(data.data(), 44, int32_t(25 * 65536 + 65535));
    put(data.data(), 48, int32_t(-65537));
    data[52] = data[54] = 1;
    data[56] = device;
    put(data.data(), 60, uint32_t(1u << 17)); // TouchEmulatingPointer
    data[88] = 1; // valuator mask, one packed FP3232 value follows
    return data;
}

// Check offsets against the installed XCB runtime without contacting an X server.
void runtimeLayout() {
    void* library = dlopen("libxcb-xinput.so.0", RTLD_LOCAL | RTLD_NOW);
    if (!library) {
        std::puts("libxcb-xinput unavailable, skipping ABI check");
        return;
    }
    using Size = int (*)(const void*);
    const auto deviceSize = reinterpret_cast<Size>(dlsym(library, "xcb_input_xi_device_info_sizeof"));
    const auto eventSize = reinterpret_cast<Size>(dlsym(library, "xcb_input_touch_begin_sizeof"));
    assert(deviceSize && eventSize);
    alignas(Device) const auto info = screen();
    alignas(PointerEvent) const auto frame = touch(18, 123, 900);
    assert(deviceSize(info.data()) == int(info.size()));
    assert(eventSize(frame.data()) == int(frame.size()));
    dlclose(library);
}

void selectOnlyScreenMasters() {
    const auto valid = screen();
    auto rejected = [](const DeviceInfo& info, size_t length = 28) {
        std::vector<Screen> screens;
        return !parseScreens(info.data(), length, 1, screens) && screens.empty();
    };
    for (size_t i = 0; i < valid.size(); ++i) assert(rejected(valid, i));
    for (int index : {0, 2, 4, 6, 10, 20, 22, 24, 26}) {
        auto invalid = valid;
        invalid[index] = 0;
        assert(rejected(invalid));
    }
    auto trackpad = screen(13);
    trackpad[26] = 2; // DependentTouch
    assert(rejected(trackpad));
    auto virtualPointer = valid;
    virtualPointer[2] = 1;
    assert(rejected(virtualPointer));
    assert(rejected(screen(12, 1))); // XIAllMasterDevices
    assert(rejected(screen(12, 12)));
    auto malformed = valid;
    malformed[22] = 255;
    assert(rejected(malformed));
    malformed = valid;
    malformed[6] = 2;
    assert(rejected(malformed));

    std::vector<uint8_t> data;
    for (const auto& info : {valid, trackpad, virtualPointer, screen(14), screen(19, 7)}) {
        data.insert(data.end(), info.begin(), info.end());
    }
    std::vector<Screen> screens;
    assert(parseScreens(data.data(), data.size(), 5, screens));
    assert(screens.size() == 3);
    const auto masks = touchMasks(screens);
    assert(masks.size() == 2 && masks[0].header.deviceid == 2 && masks[1].header.deviceid == 7);
    for (const auto& mask : masks) {
        assert(mask.header.mask_len == 1 && mask.events == ((1u << 18) | (1u << 19) | (1u << 20)));
    }
}

void eventFiltering() {
    TouchQueue queue{729, 131, {{12, 2}, {19, 7}}};
    Sample result{};
    const auto valid = touch(18, UINT32_MAX, 0);
    assert(queue.parse(valid.data(), result));
    assert(result.id == UINT32_MAX && result.time == 0 && result.x == 25 && result.y == -2 && result.kind == Down);
    for (int index : {0, 1, 10, 24, 52, 54, 56}) {
        auto invalid = valid;
        invalid[index] = index == 0 ? 35 | 0x80 : 255;
        assert(!queue.parse(invalid.data(), result));
    }
    for (int length = 0; length < 14; ++length) {
        auto truncated = valid;
        truncated[4] = length;
        assert(!queue.parse(truncated.data(), result));
    }
    for (int kind : {4, 5, 6, 17, 21, 22, 23, 24}) assert(!queue.parse(touch(kind, 9, 8).data(), result));
    assert(!queue.parse(touch(18, 9, 8, 13).data(), result)); // touchpad on same master
    auto other = touch(19, 0, UINT32_MAX, 19);
    assert(!queue.parse(other.data(), result));
    other[10] = 7;
    put(other.data(), 60, uint32_t(0)); // non-emulating second contact
    assert(queue.parse(other.data(), result));
    assert(result.id == 0 && result.time == UINT32_MAX && result.kind == Move);
}

void preserveEveryTransition() {
    const TouchQueue queue{729, 131, {{12, 2}}};
    const Frame frames[] = {
        touch(18, 0, UINT32_MAX), touch(18, 11, 0), touch(19, 0, 1),
        touch(19, 11, 2), touch(20, 0, 3), touch(20, 11, 3),
    };
    size_t i = 0;
    auto poll = [&] { return i < std::size(frames) ? frames[i++].data() : nullptr; };
    Sample out[2]{};
    assert(queue.read(nullptr, 2, poll) == 0 && queue.read(out, 0, poll) == 0 && !i);
    for (int kind : {Down, Move, Up}) {
        assert(queue.read(out, 2, poll) == 2);
        assert(out[0].kind == kind && out[1].kind == kind);
        assert(out[0].id == 0 && out[1].id == 11);
    }
    assert(queue.read(out, 2, poll) == 0);
    int ignored = 0;
    const auto unrelated = touch(6, 0, 0);
    assert(queue.read(out, 2, [&] { ++ignored; return unrelated.data(); }) == 0);
    assert(ignored == 1024);
}
} // namespace

int main() {
    assert(!desktop::touch::open(0));
    assert(!desktop::touch::open(uint64_t(UINT32_MAX) + 1));
    runtimeLayout();
    selectOnlyScreenMasters();
    eventFiltering();
    preserveEveryTransition();
    std::puts("DesktopTouchLinux: direct device masks, XGE filtering and ordered batches passed");
}
