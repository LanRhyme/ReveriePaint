// SPDX-License-Identifier: GPL-3.0-or-later
// Standalone Windows test. No system input or tablet driver is needed.
// x86_64-w64-mingw32-clang++ -std=c++17 -static DesktopTabletWindowsTest.cpp -luser32 -o tablet-test.exe
// Optional --window exercises the real Windows forwarding procedure on a private hidden peer.
#include "../../main/cpp/DesktopTabletWindows.cpp"

#include <atomic>
#include <cstdio>
#include <thread>
#include <cstring>
#include <limits>

namespace {
using namespace desktop::tablet;

LogContext monitor(int x = 0, int y = 0)
{
    LogContext map{};
    map.options = 0x0001; // CXO_SYSTEM
    map.pktData = 0x0580; // PK_X | PK_Y | PK_NORMAL_PRESSURE
    map.inExtX = map.outExtX = 8192;
    map.inExtY = map.outExtY = 4096;
    map.sysOrgX = x;
    map.sysOrgY = y;
    map.sysExtX = 1920;
    map.sysExtY = 1080;
    return map;
}

struct Checks {
    int total = 0;
    int failed = 0;

    void expect(bool result, const char *description)
    {
        ++total;
        if (result) return;
        ++failed;
        std::fprintf(stderr, "FAIL %s\n", description);
    }

    void sample(const std::optional<Sample> &actual, Sample expected, const char *description)
    {
        expect(actual && actual->x == expected.x && actual->y == expected.y &&
               actual->pressure == expected.pressure, description);
    }
};

constexpr RECT screen{0, 0, 1920, 1080};
constexpr Axis pen{0, 8192, 0, 0};

void checkMapping(Checks &check)
{
    const auto map = monitor();
    check.expect(validSystemMapping(map, 0, 0, 1920, 1080), "primary screen");
    check.expect(validPacketLayout(map), "absolute X/Y/pressure layout");
    check.sample(mapPacket({0, 4096, 0}, map, pen, {}, screen), {0, 0, 0.f}, "upper left, lift");
    check.sample(mapPacket({8192, 4096, 8192}, map, pen, {}, screen), {1919, 0, 1.f}, "upper right");
    check.sample(mapPacket({0, 0, 2048}, map, pen, {}, screen), {0, 1079, .25f}, "lower left");
    check.sample(mapPacket({8192, 0, 4096}, map, pen, {}, screen), {1919, 1079, .5f}, "lower right");
    check.sample(mapPacket({4096, 2048, 1}, map, pen, {}, screen), {960, 540, 1.f / 8192}, "center rounds up");

    const auto left = monitor(-1920, -360);
    check.expect(validSystemMapping(left, -1920, -360, 4480, 1800), "secondary monitor spans negative axes");
    const POINT origin{-1110, -45};
    const RECT client{0, 0, 600, 450};
    check.sample(mapPacket({4096, 2048, 4096}, left, pen, origin, client), {150, 225, .5f},
                 "negative monitor and client origins use physical pixels");
    check.expect(!mapPacket({0, 4096, 4096}, left, pen, origin, client), "outside client window");
    check.expect(!mapPacket({4096, 2048, 4096}, left, pen, origin, {0, 0, 150, 450}), "exclusive right");
    check.expect(!mapPacket({4096, 2048, 4096}, left, pen, origin, {0, 0, 600, 225}), "exclusive bottom");
    const RECT edge{0, 0, 150, 225};
    check.expect(!mapPacket({4096, 2048, 0}, left, pen, origin, edge), "outside hover is ignored");
    check.sample(mapPacket({4096, 2048, 0}, left, pen, origin, edge, true), {0, 0, 0.f},
                 "a lift one pixel beyond the canvas bounds the preceding contact");
    check.expect(!mapPacket({4096, 2048, 1}, left, pen, origin, edge, true), "no outside drag forwarded");
    check.expect(!mapPacket({-1, 2048, 0}, left, pen, origin, edge, true), "invalid coordinates cannot lift");
    check.sample(mapPacket({4096, 2048, 30}, left, {32, 1056, 0, 0}, origin, edge, true), {0, 0, 0.f},
                 "release outside respects the pressure floor");

    auto large = map;
    large.outExtX = large.outExtY = 2000000000;
    check.sample(mapPacket({1500000000, 1000000000, 6144}, large, pen, {}, screen),
                 {1439, 540, .75f}, "high-resolution axes need 64-bit intermediate products");
}

void checkPressure(Checks &check)
{
    constexpr Axis offset{32, 1056, 0, 0};
    check.expect(validPressureAxis(pen) && validPressureAxis(offset), "zero and nonzero minimum pressures");
    check.expect(!validPressureAxis({-1, 100, 0, 0}), "negative minimum");
    check.expect(!validPressureAxis({0, 0, 0, 0}), "empty pressure axis");
    check.expect(!validPressureAxis({64, 63, 0, 0}), "reversed pressure axis");
    const auto packet = [](const Axis &axis, UINT pressure) {
        return mapPacket({0, 4096, pressure}, monitor(), axis, {}, screen);
    };
    check.sample(packet(offset, 0), {0, 0, 0.f}, "true zero survives nonzero minimum");
    check.sample(packet(offset, 31), {0, 0, 0.f}, "below threshold");
    check.sample(packet(offset, 32), {0, 0, 0.f}, "minimum");
    check.sample(packet(offset, 544), {0, 0, .5f}, "offset normalization");
    check.sample(packet(offset, 1056), {0, 0, 1.f}, "maximum");
    check.expect(!packet(offset, 1057), "above maximum");
    check.expect(!packet(offset, std::numeric_limits<UINT>::max()), "unsigned pressure overflow");
}

void checkInvalidInputs(Checks &check)
{
    auto map = monitor();
    check.expect(!mapPacket({-1, 0, 0}, map, pen, {}, screen), "negative packet X");
    check.expect(!mapPacket({0, -1, 0}, map, pen, {}, screen), "negative packet Y");
    check.expect(!mapPacket({8193, 0, 0}, map, pen, {}, screen), "packet X past tablet");
    check.expect(!mapPacket({0, 4097, 0}, map, pen, {}, screen), "packet Y past tablet");
    check.expect(!validSystemMapping(map, 0, 0, 1919, 1080), "mapping beyond virtual desktop");
    check.expect(!validSystemMapping(monitor(-1), 0, 0, 1920, 1080), "mapping before virtual desktop");
    check.expect(!validSystemMapping(monitor(std::numeric_limits<int>::max()), 0, 0, 1920, 1080),
                 "mapping end cannot wrap into the virtual desktop");
    map.sysMode = TRUE;
    check.expect(!validSystemMapping(map, 0, 0, 1920, 1080), "relative cursor mode");
    map = monitor();
    map.sysExtY = 0;
    check.expect(!validSystemMapping(map, 0, 0, 1920, 1080), "empty monitor extent");
    map = monitor();
    map.pktData |= 0x0001;
    check.expect(!validPacketLayout(map), "extra packet field changes ABI");
    map = monitor();
    map.pktMode = 0x0400;
    check.expect(!validPacketLayout(map), "relative pressure");
    map = monitor();
    map.outExtX = 0;
    check.expect(!validPacketLayout(map), "zero output range");
    map = monitor();
    map.outOrgY = 1;
    check.expect(!validPacketLayout(map), "driver rejected zero origin");
}

using desktop::pointer::Message;

Message stylus(UINT code, DWORD time, UINT32 pressure = 512, UINT32 id = 5)
{
    Message message{code, id, time};
    auto &p = message.info;
    message.type = p.pointerType = PT_PEN;
    p.pointerId = id;
    p.dwTime = time;
    p.pointerFlags = POINTER_FLAG_PRIMARY;
    p.pointerFlags |= code == WM_POINTERDOWN ? POINTER_FLAG_DOWN | POINTER_FLAG_INCONTACT :
                      code == WM_POINTERUP ? POINTER_FLAG_UP : POINTER_FLAG_UPDATE | POINTER_FLAG_INCONTACT;
    p.ptPixelLocation = {-1280, -240};
    message.surface = {{-1540, -375}, {0, 0, 740, 500}};
    message.hasPressure = true;
    message.pressure = pressure;
    message.valid = true;
    return message;
}

// Inject only the SDK entry points used by currentMessage. No device or real cursor is involved.
void checkLookup(Checks &check)
{
    using namespace desktop::pointer;
    static const HWND target = reinterpret_cast<HWND>(std::uintptr_t(32));
    static POINTER_INFO point;
    static POINTER_PEN_INFO penData;
    static int penQueries;
    point = stylus(WM_POINTERDOWN, GetTickCount()).info;
    point.hwndTarget = target;
    point.frameId = 100;
    penData.pointerInfo = point;
    penData.penMask = PEN_MASK_PRESSURE;
    penData.pressure = 768;
    auto user = api();
    user.info = [](UINT32 id, POINTER_INFO *result) -> BOOL {
        *result = point;
        return id == result->pointerId;
    };
    user.pen = [](UINT32 id, POINTER_PEN_INFO *result) -> BOOL {
        ++penQueries;
        *result = penData;
        return id == result->pointerInfo.pointerId;
    };
    user.legacy = true;
    user.getAncestor = [](HWND w, UINT) { return w; };
    user.getForegroundWindow = [] { return target; };
    user.isWindowEnabled = user.isWindowVisible = [](HWND) -> BOOL { return TRUE; };
    user.isIconic = [](HWND) -> BOOL { return FALSE; };
    user.getClientRect = [](HWND, RECT *out) -> BOOL { *out = {0, 0, 740, 500}; return TRUE; };
    user.clientToScreen = [](HWND, POINT *out) -> BOOL { *out = {-1540, -375}; return TRUE; };
    const auto query = [&](bool enabled = true) {
        return currentMessage(user, target, WM_POINTERDOWN, point.pointerId, enabled);
    };
    check.expect(!query(false).hasPressure && !penQueries, "touch listener alone never queries pen data");
    auto down = query();
    check.expect(down.valid && down.hasPressure && down.pressure == 768 && penQueries == 1, "SDK pen pressure");
    penData.penFlags = PEN_FLAG_ERASER;
    check.expect(query().eraser, "Ink eraser tool");
    penData.penFlags = PEN_FLAG_INVERTED;
    check.expect(query().eraser, "Ink inverted tool");
    penData.penFlags = PEN_FLAG_BARREL;
    check.expect(!query().eraser, "Ink side button is not an eraser");
    penData.penFlags = PEN_FLAG_NONE;
    penData.tiltX = -30;
    penData.tiltY = 45;
    check.expect(!query().tiltX && !query().tiltY, "unmarked axes ignored");
    penData.rotation = 315;
    check.expect(!query().rotation, "unmarked barrel rotation ignored");
    penData.penMask |= PEN_MASK_ROTATION;
    check.expect(query().rotation == 315, "clockwise rotation independent of tilt");
    penData.rotation = 360;
    check.expect(!query().rotation && query().hasPressure, "invalid rotation never drops pressure");
    penData.penMask |= PEN_MASK_TILT_X;
    auto tilted = query();
    check.expect(tilted.tiltX == -30 && !tilted.tiltY, "one axis only");
    penData.penMask |= PEN_MASK_TILT_Y;
    tilted = query();
    check.expect(tilted.hasPressure && tilted.tiltX == -30 && tilted.tiltY == 45, "two signed pen axes");
    penData.tiltY = INT_MIN;
    tilted = query();
    check.expect(tilted.hasPressure && tilted.tiltX == -30 && !tilted.tiltY, "invalid tilt never drops pressure");
    const auto canceled = currentMessage(user, target, WM_POINTERDOWN,
                                         MAKEWPARAM(point.pointerId, POINTER_MESSAGE_FLAG_CANCELED), true);
    check.expect(canceled.info.pointerFlags & POINTER_FLAG_CANCELED, "WPARAM cancellation carried to contact");
    penData.penMask = PEN_MASK_TILT_X;
    check.expect(!query().hasPressure, "pressure field is not valid without a pressure mask");
    penData.penMask = PEN_MASK_PRESSURE;
    penData.pointerInfo.frameId++;
    check.expect(!query().hasPressure, "do not cross message frames");
    penData.pointerInfo = point;
    penData.pointerInfo.hwndTarget = nullptr;
    check.expect(!query().hasPressure, "do not accept another surface's pen data");
    penData.pointerInfo = point;
    penData.pointerInfo.pointerId++;
    check.expect(!query().hasPressure, "failed pen query ignored");
    user.pen = nullptr;
    check.expect(!query().hasPressure, "missing GetPointerPenInfo does not break touch");
    point.pointerType = PT_TOUCH;
    down = query();
    check.expect(down.valid && down.type == PT_TOUCH && !down.hasPressure, "touch remains independent");
}

void checkInk(Checks &check)
{
    check.expect(requestedBackends(Protocol::WinTab) == WinTab, "WinTab mode never attaches Ink");
    check.expect(requestedBackends(Protocol::WindowsInk) == WindowsInk, "Ink mode never opens WinTab");
    check.expect(requestedBackends(Protocol::Auto) == (WinTab | WindowsInk), "automatic mode considers both");
    check.expect(!requestedBackends(static_cast<Protocol>(99)), "unknown protocol rejected");
    check.expect(!open(0, Protocol::WindowsInk), "invalid surface rejected");
    Pen queue;
    Sample samples[4]{};
    auto down = stylus(WM_POINTERDOWN, 0xfffffffe, 1);
    down.tiltX = 16;
    down.tiltY = -38;
    down.rotation = 177;
    down.eraser = true;
    check.expect(!queue.handle(down) && !queue.handle(stylus(WM_POINTERUPDATE, 0xffffffff, 600)) &&
                 !queue.handle(stylus(WM_POINTERUPDATE, 0, 1024)), "primary messages never consumed");
    check.expect(queue.read(nullptr, 4, 1, 0) == 0 && queue.read(samples, 0, 1, 0) == 0, "invalid read does not drain");
    check.expect(queue.read(samples, 4, 1, 1) == 3, "ordered pen batch replaces WinTab at DWORD wrap");
    check.sample(samples[0], {260, 135, 1.f / 1024}, "negative monitor coordinates and minimum pressure");
    check.sample(samples[1], {260, 135, 600.f / 1024}, "normalized intermediate pen pressure");
    check.sample(samples[2], {260, 135, 1.f}, "maximum pen pressure");
    check.expect(samples[0].tiltX == 16 && samples[0].tiltY == -38 && !samples[1].tiltX && !samples[2].tiltY,
                 "Ink axes travel with their own pressure and do not persist after a vertical sample");
    check.expect(samples[0].eraser && !samples[1].eraser && !samples[2].eraser, "Ink eraser follows its packet");
    check.expect(samples[0].rotation == 177 && !samples[1].rotation && !samples[2].rotation,
                 "Ink barrel rotation follows only its own pressure");
    check.expect(samples[0].ageMs == 3 && samples[1].ageMs == 2 && samples[2].ageMs == 1,
                 "Ink age stays ordered across DWORD wrap");
    check.expect(!queue.read(samples, 4, 2, 1), "no duplicate WinTab samples");
    check.expect(!queue.handle(stylus(WM_POINTERUP, 3)), "up passes through");
    check.expect(queue.read(samples, 4, 4, 1) == 1 && !samples[0].pressure, "lift resets pressure");
    check.expect(!queue.read(samples, 4, 5, 1), "late WinTab copy suppressed");
    samples[0] = {41, 45, .25f};
    check.expect(queue.read(samples, 4, 68, 1) == 1 && samples[0].x == 41, "WinTab fallback after lift");
    queue.handle(stylus(WM_POINTERDOWN, 70, 0));
    check.expect(queue.read(samples, 4, 71, 1) == 1 && samples[0].x == 41, "no fabricated half-pressure on zero down");
    queue.handle(stylus(WM_POINTERUPDATE, 72, 256));
    queue.handle(stylus(WM_POINTERUP, 73));
    check.expect(queue.read(samples, 4, 74, 0) == 2 && samples[0].pressure == .25f && !samples[1].pressure,
                 "a measured move and its immediate up stay in order");
    check.expect(samples[0].ageMs == 2 && samples[1].ageMs == 1, "real up bounds an earlier pressure");
    queue.handle(stylus(WM_POINTERDOWN, 100));
    for (int i = 0; i < 130; ++i) queue.handle(stylus(WM_POINTERUPDATE, 101, 700 + i));
    check.expect(queue.read(samples, 3, 102, 0) == 3 && samples[0].pressure == 827.f / 1024 &&
                 samples[2].pressure == 829.f / 1024, "bounded ring keeps the newest samples in order");
    queue.handle(stylus(WM_POINTERUPDATE, 130, 768));
    check.expect(!queue.read(samples, 4, 195, 0), "stale packets dropped after stalled EDT");
}

void checkInkPressureGaps(Checks &check)
{
    Pen queue;
    Sample batch[4]{{11, 43, .8f}};
    queue.handle(stylus(WM_POINTERDOWN, 100, 256));
    auto missing = stylus(WM_POINTERUPDATE, 106);
    missing.hasPressure = false;
    queue.handle(missing);
    check.expect(queue.read(batch, 4, 109, 1) == 1 && batch[0].pressure == .25f && batch[0].ageMs == 9,
                 "a missing pressure field preserves an earlier press without duplicating WinTab");
    queue.handle(stylus(WM_POINTERUPDATE, 112, 768));
    missing.info.dwTime = missing.tick = 116;
    queue.handle(missing);
    queue.handle(stylus(WM_POINTERUP, 121));
    check.expect(queue.read(batch, 4, 125, 0) == 2 && batch[0].pressure == .75f && batch[0].ageMs == 13 &&
                 !batch[1].pressure && batch[1].ageMs == 4, "an up still bounds the contact after a gap");

    queue.handle(stylus(WM_POINTERDOWN, 200, 128));
    auto zero = stylus(WM_POINTERUPDATE, 206, 0);
    zero.tick = 214;
    queue.handle(zero);
    queue.handle(stylus(WM_POINTERUPDATE, 215, 640));
    queue.handle(stylus(WM_POINTERUP, 218));
    check.expect(queue.read(batch, 4, 220, 1) == 4 && batch[0].pressure == .125f && batch[0].ageMs == 20 &&
                 !batch[1].pressure && batch[1].ageMs == 14 && batch[2].pressure == .625f &&
                 !batch[3].pressure && batch[3].ageMs == 2, "zero uses the event time, then pressure may return");

    queue.handle(stylus(WM_POINTERDOWN, 250));
    queue.handle(stylus(WM_POINTERUPDATE, 252, 0));
    check.expect(queue.read(batch, 4, 253, 0) == 2 && batch[1].ageMs == 1,
                 "a measured zero reaches the EDT before cancellation");
    queue.handle(stylus(WM_POINTERCAPTURECHANGED, 254));
    check.expect(queue.read(batch, 4, 255, 0) == 1 && !batch[0].pressure && batch[0].ageMs < 0,
                 "capture loss after a measured zero invalidates even packets already on the EDT");

    queue.handle(stylus(WM_POINTERDOWN, 300));
    missing.info.dwTime = missing.tick = 304;
    queue.handle(missing);
    queue.cancel(305);
    check.expect(queue.read(batch, 4, 306, 1) == 1 && !batch[0].pressure && batch[0].ageMs < 0,
                 "focus loss during a pressure gap discards the press");
    queue.handle(stylus(WM_POINTERDOWN, 400));
    queue.handle(stylus(WM_POINTERUPDATE, 404, 1025));
    check.expect(queue.read(batch, 4, 405, 1) == 2 && !batch[1].pressure && batch[1].ageMs < 0,
                 "out-of-range pressure still invalidates queued samples");
}

void checkRapidPenSwitch(Checks &check)
{
    auto contact = [](Pen &queue, DWORD tick, bool mask = false, int x = 510) {
        queue.handle(stylus(WM_POINTERDOWN, tick - 30, 512));
        queue.handle(stylus(WM_POINTERUP, tick - 20));
        auto next = stylus(WM_POINTERDOWN, tick, 0, 7);
        next.info.ptPixelLocation.x = next.surface.origin.x + x;
        next.hasPressure = mask;
        queue.handle(next);
    };
    for (bool mask : {false, true}) {
        Pen queue;
        contact(queue, 1030, mask);
        Sample samples[6]{{260, 135, .5f, 31, 1000}, {510, 135, .875f, 2, 1030}};
        check.expect(queue.read(samples, 6, 1032, 2) == 3 &&
                     samples[0].pressure == .5f && samples[0].ageMs == 32 &&
                     !samples[1].pressure && samples[1].ageMs == 22 &&
                     samples[2].pressure == .875f && samples[2].ageMs == 2 && samples[2].x == 510,
                     "previous tap stays ordered when a rapid unmeasured Ink down falls back to WinTab");
        samples[0] = {531, 144, .75f, 1};
        check.expect(queue.read(samples, 6, 1035, 1) == 1 && samples[0].pressure == .75f,
                     "WinTab continues the second contact");
        queue.handle(stylus(WM_POINTERUPDATE, 1037, 256, 7));
        check.expect(queue.read(samples, 6, 1038, 1) == 1 && samples[0].pressure == .25f,
                     "a later real Ink measurement resumes priority without duplicates");
    }
    Pen same;
    contact(same, 1030, false, 260);
    Sample samples[4]{{260, 135, .5f, 0}, {260, 135, .625f, 0, 1029}, {264, 135, .75f, 0, 1031}};
    check.expect(same.read(samples, 4, 1032, 3) == 2 && !samples[1].pressure,
                 "ambiguous receipt, stale driver time and off-pixel packets stay suppressed");
    samples[0] = {260, 135, .375f, 2, 1032};
    samples[1] = {260, 135, 0.f, 1, 1033};
    same.handle(stylus(WM_POINTERUP, 1033, 0, 7));
    check.expect(same.read(samples, 4, 1034, 2) == 2 && samples[0].pressure == .375f && !samples[1].pressure,
                 "same-pixel WinTab tap with a fresh device time and a lift");
    Pen ended;
    contact(ended, 1030);
    check.expect(ended.read(samples, 4, 1031, 0) == 2, "earlier tap drained before driver delivery");
    ended.handle(stylus(WM_POINTERUP, 1033, 0, 7));
    samples[0] = {510, 135, .625f, 3};
    samples[1] = {510, 135, .5f, 2, 1033};
    samples[2] = {510, 135, .875f, 1, 1034};
    check.expect(!ended.read(samples, 4, 1035, 3), "no untimed or post-lift pressure after Ink up");
    samples[0] = {510, 135, .375f, 1, 1032};
    check.expect(ended.read(samples, 4, 1036, 1) == 2 && samples[0].pressure == .375f && samples[0].ageMs == 4 &&
                 !samples[1].pressure && samples[1].ageMs == 3, "bound an isolated in-contact sample by the real up");
    Pen active;
    contact(active, 1030);
    samples[0] = {510, 135, .625f, 0, 1031};
    check.expect(active.read(samples, 4, 1031, 1) == 3 && samples[2].pressure == .625f,
                 "unmeasured down forwarded before the up");
    active.handle(stylus(WM_POINTERUPDATE, 1032, 0, 7));
    check.expect(!active.read(samples, 4, 1032, 0), "zero Ink updates do not interrupt valid driver pressure");
    active.handle(stylus(WM_POINTERUP, 1033, 0, 7));
    check.expect(active.read(samples, 4, 1036, 0) == 1 && !samples[0].pressure && samples[0].ageMs == 3,
                 "a real Ink up also ends an earlier WinTab handoff");
    Pen legacy;
    contact(legacy, 3);
    samples[0] = {511, 136, .25f, 1};
    check.expect(legacy.read(samples, 4, 4, 1) == 3 && samples[2].pressure == .25f,
                 "distinct legacy contact across DWORD wrap");
    Pen cancelled;
    contact(cancelled, 1130);
    cancelled.cancel(1131);
    samples[0] = {510, 135, .875f, 1, 1130};
    check.expect(cancelled.read(samples, 4, 1132, 1) == 1 && !samples[0].pressure && samples[0].ageMs < 0,
                 "cancel cannot revive driver input waiting at a fresh down");
}

void checkIgnored(Checks &check)
{
    const auto ignored = [&](Message message, const char *description) {
        Pen queue;
        Sample sample{11, 10, .75f};
        check.expect(!queue.handle(message) && queue.read(&sample, 1, message.tick, 1) == 1 &&
                     sample.x == 11 && sample.pressure == .75f, description);
    };
    const auto down = stylus(WM_POINTERDOWN, 100);
    for (const auto type : {PT_MOUSE, PT_TOUCH, PT_TOUCHPAD}) {
        auto other = down;
        other.type = other.info.pointerType = type;
        ignored(other, "other pointer kinds ignored");
    }
    auto invalid = down;
    invalid.hasPressure = false;
    ignored(invalid, "PEN_MASK_PRESSURE absent");
    ignored(stylus(WM_POINTERDOWN, 100, 1025), "pressure out of range");
    ignored(stylus(WM_POINTERUPDATE, 100), "existing contact when switching backends");
    invalid = down;
    invalid.info.pointerFlags &= ~POINTER_FLAG_PRIMARY;
    ignored(invalid, "secondary pen ignored");
    invalid = down;
    invalid.info.pointerFlags &= ~POINTER_FLAG_INCONTACT;
    ignored(invalid, "hover ignored");
    invalid = down;
    invalid.info.ptPixelLocation.x = -800;
    ignored(invalid, "client right edge excluded");
    invalid.info.ptPixelLocation.x = INT_MAX;
    ignored(invalid, "64-bit client subtraction cannot wrap");
    invalid = down;
    invalid.valid = false;
    ignored(invalid, "invalid target or DPI");
    invalid = down;
    invalid.info.pointerId++;
    ignored(invalid, "crossed pointer ids");
    invalid = down;
    invalid.info.dwTime = 35;
    ignored(invalid, "old queued Windows message");
}

void checkCancellation(Checks &check)
{
    auto interrupted = [&](Message event, const char *description) {
        Pen queue;
        Sample batch[2]{};
        queue.handle(stylus(WM_POINTERDOWN, 100));
        check.expect(!queue.handle(event) && queue.read(batch, 2, 102, 1) == 1 && !batch[0].pressure, description);
        queue.handle(stylus(WM_POINTERUPDATE, 103));
        check.expect(!queue.read(batch, 2, 104, 1), "abandoned contact cannot resume");
        queue.handle(stylus(WM_POINTERDOWN, 105));
        check.expect(queue.read(batch, 2, 106, 0) == 1 && batch[0].pressure == .5f, "fresh down restores input");
    };
    interrupted(stylus(WM_POINTERCAPTURECHANGED, 101), "capture changed");
    interrupted(stylus(WM_POINTERLEAVE, 101), "pointer left");
    auto cancel = stylus(WM_POINTERUPDATE, 101);
    cancel.info.pointerFlags |= POINTER_FLAG_CANCELED;
    interrupted(cancel, "canceled pen");
    auto invalid = stylus(WM_POINTERUPDATE, 101);
    invalid.info.dwTime = 99;
    interrupted(invalid, "timestamp reversal");
    invalid = stylus(WM_POINTERUPDATE, 101);
    invalid.type = {};
    interrupted(invalid, "GetPointerInfo unavailable during contact");
    Pen queue;
    Sample batch[2]{};
    queue.handle(stylus(WM_POINTERDOWN, 100));
    queue.handle(stylus(WM_POINTERLEAVE, 101, 0, 6));
    check.expect(queue.read(batch, 2, 102, 0) == 1 && batch[0].pressure == .5f, "other pen cannot end contact");
    queue.cancel(103);
    check.expect(queue.read(batch, 2, 104, 0) == 1 && !batch[0].pressure && batch[0].ageMs < 0,
                 "focus loss after delivery is a hard reset");
    queue.lost = true;
    check.expect(queue.read(batch, 2, 105, 1) == -1, "destroyed source cannot use WinTab fallback");

    for (bool driverFirst : {false, true}) {
        Pen fallback;
        auto down = stylus(WM_POINTERDOWN, 200);
        down.hasPressure = false;
        if (!driverFirst) fallback.handle(down);
        batch[0] = {260, 135, .875f, 0, 200};
        check.expect(fallback.read(batch, 2, 201, 1) == 1 && batch[0].pressure == .875f,
                     "Ink without a pressure field uses the driver");
        if (driverFirst) fallback.handle(down);
        fallback.handle(stylus(WM_POINTERCAPTURECHANGED, 202, 0, 6));
        fallback.handle(stylus(WM_POINTERCAPTURECHANGED, 203));
        batch[0] = {};
        check.expect(fallback.read(batch, 2, 205, driverFirst ? 0 : 1) == 1 &&
                     !batch[0].pressure && batch[0].ageMs < 0,
                     "capture loss on the child resets the forwarded WinTab press without an owner cancel");
    }
}

WNDPROC original = nullptr;
LRESULT CALLBACK observe(HWND window, UINT code, WPARAM wp, LPARAM lp)
{
    if (code == WM_POINTERDOWN || code == WM_POINTERUPDATE || code == WM_POINTERUP || code == WM_MOUSEMOVE) {
        return 42;
    }
    return CallWindowProcW(original, window, code, wp, lp);
}

void checkWinTabInfo(Checks &check)
{
    static UINT reported = 0;
    static int calls = 0;
    Info query = [](UINT category, UINT index, void *out) -> UINT {
        ++calls;
        if (!out) return 0; // A null probe would crash some drivers.
        if (category == 4 && index == 0) {
            const auto context = monitor(-1920);
            std::memcpy(out, &context, sizeof(context));
        } else if (category == 103 && index == 15) {
            std::memcpy(out, &pen, sizeof(pen));
        } else return 0;
        if (reported == 512) std::memset(out, 0xab, reported);
        return reported;
    };
    LogContext context{};
    reported = sizeof(context);
    check.expect(readWinTabInfo(query, defaultSystemContext, 0, context) && calls == 1 &&
                 context.sysOrgX == -1920 && context.sysExtX == 1920, "one buffered WTI_DEFSYSCTX query");
    Axis pressure{};
    reported = sizeof(pressure);
    check.expect(readWinTabInfo(query, devices + 3, normalPressure, pressure) && calls == 2 &&
                 pressure.maximum == pen.maximum, "one buffered DVC_NPRESSURE query for the selected device");
    for (UINT size : {0u, 15u, 17u, 512u, UINT_MAX}) {
        reported = size;
        pressure = {12, 2048, 0, 0};
        const int before = calls;
        check.expect(!readWinTabInfo(query, devices + 3, normalPressure, pressure) && calls == before + 1 &&
                     pressure.minimum == 12 && pressure.maximum == 2048, "invalid pressure reply leaves output intact");
    }
    reported = sizeof(context) - 1;
    context.sysOrgX = 42;
    check.expect(!readWinTabInfo(query, defaultSystemContext, 0, context) && context.sysOrgX == 42,
                 "a short default context cannot replace the mapping");
}

void checkWinTabNegotiation(Checks &check)
{
    // A driver may advertise PK_TIME but silently omit it, reject opening, or rewrite the request.
    static DWORD mask = 0x0584;
    static UINT size = sizeof(mask);
    static int queries = 0;
    static bool nullOutput = false;
    Info query = [](UINT category, UINT index, void *out) -> UINT {
        ++queries;
        if (!out) {
            nullOutput = true;
            return 0;
        }
        if (category != 103 || index != 6) return 0;
        std::memcpy(out, &mask, sizeof(mask));
        return size;
    };
    auto config = monitor();
    config.device = 3;
    int calls = 0;
    const auto legacy = [&](const LogContext &request) {
        ++calls;
        return request.device == 3 && request.pktData == 0x0580 && request.moveMask == 0x0580;
    };
    size = 0;
    check.expect(openPackets(query, config, legacy), "missing DVC_PKTDATA uses original request");
    size = 8;
    check.expect(openPackets(query, config, legacy), "unexpected capability record size");
    size = sizeof(mask);
    mask = 0x0580;
    check.expect(openPackets(query, config, legacy) && calls == 3, "no extra opens on a legacy tablet");
    check.expect(!nullOutput && queries == 3, "one non-null WTInfoA call per packet capability query");
    mask = 0x0584;
    calls = 0;
    check.expect(openPackets(query, config, [&](LogContext &request) {
        if (calls) return legacy(request);
        ++calls;
        check.expect(request.pktData == 0x0584 && request.moveMask == 0x0580, "time never triggers a move");
        request.device = 99;
        request.moveMask = 0;
        return false;
    }) && calls == 2, "a failed time negotiation retries once with the unmodified context");
    check.expect(queries == 4 && !nullOutput, "a timed retry reuses the capability query");
    check.expect(!optionalPacketFields(query, 100) && queries == 4, "out-of-range devices never reach the driver");
    config.pktData = 0x0584;
    config.moveMask = 0x0580;
    check.expect(validPacketLayout(config, 0x0584) && !validPacketLayout(config), "confirmed 16-byte record only");
    config.pktMode = 0x0004;
    check.expect(!validPacketLayout(config, 0x0584), "relative time field rejected");
    config.pktMode = 0;
    config.moveMask = config.pktData;
    check.expect(!validPacketLayout(config, 0x0584), "reject a driver enabling time-only notifications");
    config.moveMask = 0x0580;
    config.pktData |= 0x0001;
    check.expect(!validPacketLayout(config, 0x0584), "unknown fields change timed stride");
    config.pktData = 0x0580;
    check.expect(validPacketLayout(config, 0x0584), "silent rejection keeps the 12-byte stride");
    config.moveMask |= packetTime;
    check.expect(validPacketLayout(config), "a legacy driver may retain move flags for absent fields");
}

void checkWinTabTilt(Checks &check)
{
    static DWORD mask = 0x1584;
    static UINT size = 48;
    static DWORD resolution = 3600u << 16;
    static Axis twist{};
    static bool nullOutput = false;
    Info query = [](UINT category, UINT index, void *out) -> UINT {
        if (!out) { nullOutput = true; return 0; }
        if (category != 103) return 0;
        if (index == 6) {
            std::memcpy(out, &mask, sizeof(mask));
            return sizeof(mask);
        }
        if (index == 17) {
            const Axis axes[3] = {{0, 3599, 3, resolution}, {-900, 900, 3, resolution}, twist};
            std::memcpy(out, axes, sizeof(axes));
            return size;
        }
        return 0;
    };
    auto config = monitor();
    config.device = 3;
    check.expect(optionalPacketFields(query, 3) == 0x1004, "optional axes and timestamp");
    check.expect(!TwistAxis::read(query, 103).degrees(90), "no twist calibration");
    twist = {-1800, 1799, 3, resolution};
    const auto rotation = TwistAxis::read(query, 103);
    Sample upright{1, 1, .8f};
    applyOrientation(upright, {0, 900, -435}, rotation);
    check.expect(upright.rotation == -43.5f && !upright.tiltX && !upright.tiltY,
                 "twist on an upright pen uses the reported signed circular units");
    check.expect(!rotation.degrees(1800) && !rotation.degrees(INT_MIN), "invalid twist is ignored");
    twist = {0, 359, 3, 360u << 16};
    check.expect(TwistAxis::read(query, 103).degrees(270) == 270, "one unit per degree");
    twist.units = 0;
    check.expect(!TwistAxis::read(query, 103).degrees(270), "uncalibrated axis must not invent rotation");
    twist = {};
    int calls = 0;
    const DWORD attempts[] = {0x1584, 0x0584, 0x1580, 0x0580};
    check.expect(openPackets(query, config, [&](LogContext &request) {
        const int index = calls++;
        check.expect(index < 4 && request.device == 3 && request.pktData == attempts[index] &&
                     request.moveMask == (request.pktData & ~packetTime), "clean retry without time-only moves");
        request.device = 30;
        return index == 3;
    }) && calls == 4, "extended layout rejected down to the legacy pressure request");
    mask |= 0x0002; // PK_STATUS
    calls = 0;
    check.expect(openPackets(query, config, [&](LogContext &request) {
        const int index = calls++;
        check.expect(index < 8 && request.device == 3 && request.pktData == (attempts[index / 2] |
                     (index % 2 ? 0 : 2)) && request.moveMask == (attempts[index / 2] & ~4u),
                     "optional status before falling back to each original layout");
        request.device = 30;
        return index == 7;
    }) && calls == 8, "a driver refusing status still delivers pressure");
    mask &= ~0x0002u;
    size = 32;
    check.expect(optionalPacketFields(query, 3) == 4, "partial orientation record ignored");
    size = 48;
    resolution = 0;
    check.expect(optionalPacketFields(query, 3) == 4, "tablet without tilt remains timed");
    resolution = 3600u << 16;
    mask = 0x1580;
    check.expect(optionalPacketFields(query, 3) == 0x1000 && !nullOutput, "safe queries without PK_TIME");
    config.pktData = 0x1584;
    config.moveMask = 0x1580;
    check.expect(validPacketLayout(config, 0x1584) && !validPacketLayout(config, 0x0584),
                 "only request a confirmed 28-byte layout");
    config.pktData = 0x1580;
    check.expect(validPacketLayout(config, 0x1580) && validPacketLayout(config, 0x1584),
                 "driver can omit time and retain tilt");
    config.pktMode = 0x1000;
    check.expect(!validPacketLayout(config, 0x1580), "reject relative orientation");
    for (bool timed : {false, true}) {
        PacketBuffer buffer(timed ? 0x1584 : 0x1580);
        auto *bytes = static_cast<uint8_t*>(buffer.prepare(2));
        const int raw[] = {4096, 1024, 2048, 900, -450, 0};
        const size_t stride = timed ? 28 : 24;
        for (int i = 0; i < 2; ++i) {
            const DWORD tick = 1010 + i;
            if (timed) std::memcpy(bytes + i * stride, &tick, 4);
            std::memcpy(bytes + i * stride + (timed ? 4 : 0), raw, sizeof(raw));
        }
        const auto packet = buffer.at(1);
        check.expect(buffer.eraser(packet), "negative altitude fallback when status is unavailable");
        check.expect(buffer.complete(2) && packet.point.pressure == 2048 &&
                     packet.time == (timed ? 1011u : 0u), "second oriented packet, with or without a clock");
        Sample sample = mapPacket(packet.point, monitor(), pen, {}, screen).value_or(Sample{});
        applyOrientation(sample, packet.orientation);
        check.expect(sample.pressure == .25f && sample.tiltX == 45 && std::abs(sample.tiltY) < .0001f,
                     "east with inverted pen");
        std::memcpy(buffer.prepare(2), raw, sizeof(raw));
        check.expect(!buffer.complete(2), "truncated extended layout");
    }
    Sample sample{1, 2, .5f};
    applyOrientation(sample, {0, 600, 0});
    check.expect(sample.tiltX == 0 && sample.tiltY == -30, "north is negative screen y");
    applyOrientation(sample, {2250, 450, 0});
    check.expect(std::abs(sample.tiltX + 35.2644f) < .001f && std::abs(sample.tiltY - 35.2644f) < .001f,
                 "southwest tilt projected onto both axes");
    for (auto pen : {Orientation{0, 0, 0}, {2700, 900, 0}, {3601, 210, 0}, {0, INT_MIN, 0}}) {
        sample = {1, 2, .1f};
        applyOrientation(sample, pen);
        check.expect(!sample.tiltX && !sample.tiltY && sample.pressure == .1f,
                     "ignore malformed or upright orientation without losing pressure");
    }
}

void checkWinTabStatus(Checks &check)
{
    auto config = monitor();
    for (const DWORD data : {0x0582u, 0x0586u, 0x1582u, 0x1586u}) {
        config.pktData = data;
        config.moveMask = data & ~6u;
        check.expect(validPacketLayout(config, data) && !validPacketLayout(config, data & ~2u),
                     "status allowed only when requested");
        config.pktMode = 2;
        check.expect(!validPacketLayout(config, data), "relative status rejected");
        config.pktMode = 0;
        PacketBuffer buffer(data);
        DWORD raw[packetLimit * 8]{};
        int count = 0;
        for (int i = 0; i < packetLimit; ++i) {
            raw[count++] = i % 2 ? 0x12 : 0x02;
            if (data & 4) raw[count++] = 520 + i;
            raw[count++] = 400 + i;
            raw[count++] = 100 + i;
            raw[count++] = 200 + i;
            if (data & 0x1000) {
                raw[count++] = 160;
                raw[count++] = DWORD(-520);
                raw[count++] = 0;
            }
        }
        const auto size = sizeof(DWORD) * count;
        std::memcpy(buffer.prepare(packetLimit), raw, size - 4);
        check.expect(!buffer.complete(packetLimit), "status layout requires the last word");
        std::memcpy(buffer.prepare(packetLimit), raw, size);
        check.expect(buffer.complete(packetLimit), "full status buffer accepted");
        for (int i = 0; i < packetLimit; ++i) {
            const auto packet = buffer.at(i);
            check.expect(packet.point.x == 400 + i && packet.point.y == 100 + i &&
                         packet.point.pressure == DWORD(200 + i) &&
                         packet.time == ((data & 4) ? DWORD(520 + i) : 0) &&
                         packet.orientation.altitude == ((data & 0x1000) ? -520 : 0) &&
                         buffer.eraser(packet) == bool(i % 2), "TPS_INVERT wins over tilt without shifting other fields");
        }
    }
    PacketBuffer tiltOnly(0x1580);
    DecodedPacket packet{};
    for (auto axis : {Orientation{0, 0, 0}, {0, 200, 0}, {-1, -900, 0}, {0, -901, 0}, {0, INT_MIN, 0}}) {
        packet.orientation = axis;
        check.expect(!tiltOnly.eraser(packet), "invalid or normal orientation must not erase");
    }
}

void checkWinTabTime(Checks &check)
{
    PacketBuffer legacy(fields), buffer(fields | packetTime);
    const DWORD plain[] = {0, 4096, 2048, 8192, 2048, 4096};
    std::memcpy(legacy.prepare(2), plain, sizeof(plain));
    const auto second = legacy.at(1);
    check.sample(mapPacket(second.point, monitor(), pen, {}, screen), {1919, 540, .5f}, "legacy packet stride");

    const DWORD wire[] = {1002, 4096, 2048, 2048, 1015, 4096, 2048, 0};
    std::memcpy(buffer.prepare(2), wire, sizeof(wire));
    check.expect(buffer.complete(2), "complete 16-byte records");
    DWORD times[2]{};
    Sample tap[2]{};
    for (int i = 0; i < 2; ++i) {
        const auto packet = buffer.at(i);
        times[i] = packet.time;
        tap[i] = mapPacket(packet.point, monitor(), pen, {}, screen).value_or(Sample{});
    }
    std::memcpy(buffer.prepare(2), plain, sizeof(plain));
    check.expect(!buffer.complete(2), "a short write cannot reuse the previous packet tail");

    PacketClock clock(1000);
    check.expect(clock.apply(tap, times, 2, 1020) == 2 && tap[0].pressure == .25f && tap[0].x == 960 &&
                 !tap[1].pressure && tap[0].ageMs == 18 && tap[1].ageMs == 5, "13 ms tap in one WTPacketsGet");
    check.expect(tap[0].deviceTick == 1002 && tap[1].deviceTick == 1015, "preserve validated packet stamps");
    WinTabPackets queue;
    queue.publish(tap, 2, 1300);
    check.expect(queue.read(nullptr, tap, 2, [] { return DWORD(1317); }) == 2 &&
                 tap[0].ageMs == 35 && tap[1].ageMs == 22, "EDT delay preserves the tap interval");

    const DWORD motion[] = {1020, 1024, 1028, 1032};
    Sample samples[4]{{1, 3, .1f}, {2, 3, .3f}, {3, 3, .6f}, {4, 3, .9f}};
    check.expect(clock.apply(samples, motion, 4, 1036) == 4 && samples[0].ageMs == 16 &&
                 samples[1].ageMs == 12 && samples[2].ageMs == 8 && samples[3].ageMs == 4,
                 "coalesced motion keeps the time of each pressure");
    queue.publish(samples, 4, 2048);
    check.expect(queue.read(nullptr, samples, 4, [] { return DWORD(2104); }) == 2 &&
                 samples[0].x == 3 && samples[0].ageMs == 64 && samples[1].x == 4 && samples[1].ageMs == 60,
                 "driver and mailbox share the 64 ms expiry budget");

    PacketClock wrap(0xfffffff0);
    const DWORD ticks[] = {0xfffffffe, 0, 4};
    check.expect(wrap.apply(samples, ticks, 3, 5) == 3 && samples[0].ageMs == 7 &&
                 samples[1].ageMs == 5 && samples[2].ageMs == 1, "driver time wraps through zero");
    const DWORD coarse[] = {10};
    check.expect(wrap.apply(tap, coarse, 1, 10) == 1 && wrap.apply(tap + 1, coarse, 1, 10) == 1,
                 "separate pumps may share a coarse Windows tick");
    queue.publish(tap, 1, 0xfffffffc);
    queue.publish(tap + 1, 1, 9);
    check.expect(queue.read(nullptr, tap, 2, [] { return DWORD(13); }) == 2 &&
                 tap[0].ageMs == 17 && tap[1].ageMs == 4, "separate deliveries retain actual steady-clock spacing");

    // A single GetTickCount step during two deliveries of the same raw tick must not
    // place the up before a down already handed off to the EDT.
    check.expect(wrap.apply(tap, coarse, 1, 10) == 1 && wrap.apply(tap + 1, coarse, 1, 26) == 1,
                 "driver-reported tick stays still as system uptime advances");
    queue.publish(tap, 1, 2000);
    check.expect(queue.read(nullptr, samples, 1, [] { return DWORD(2002); }) == 1 && samples[0].ageMs == 2,
                 "first pressure leaves the mailbox");
    queue.publish(tap + 1, 1, 2013);
    check.expect(queue.read(nullptr, samples, 1, [] { return DWORD(2017); }) == 1 && samples[0].ageMs == 4,
                 "a timer step cannot reverse separate pressure and release deliveries");
    queue.publish(tap, 1, 2050);
    check.expect(queue.read(nullptr, samples, 1, [] { return DWORD(2050); }) == 1, "fresh press");
    queue.publish(tap + 1, 1, 2063);
    check.expect(queue.read(nullptr, samples, 1, [] { return DWORD(2112); }) == 0,
                 "an expired lift cannot bypass the original age budget");
    const DWORD tied[] = {30, 30};
    check.expect(wrap.apply(tap, tied, 2, 32) == 2, "same-tick tap");
    queue.publish(tap, 2, 2120);
    check.expect(queue.read(nullptr, samples, 2, [] { return DWORD(2122); }) == 2 &&
                 samples[0].ageMs == samples[1].ageMs, "one delivery cannot invent a missing interval");
}

void checkDelayedTaps(Checks &check)
{
    // Recorded under Wine after switching back to Auto. The 14 ms pen tap and a
    // following mouse click at the same pixel both waited behind a busy EDT.
    PacketClock clock(1000);
    Sample tap[2]{{482, 256, .405f}, {482, 256, 0}};
    tap[0].eraser = true;
    tap[0].rotation = 90;
    const DWORD ticks[] = {1020, 1034};
    check.expect(clock.apply(tap, ticks, 2, 1089) == 2 && tap[0].ageMs == 69 && tap[1].ageMs == 55,
                 "driver can deliver a complete timestamped tap behind the normal age limit");
    Sample batch[4]{};
    WinTabPackets queue;
    tap[0].deviceTick = 1020;
    tap[1].deviceTick = 1034;
    tap[0].ageMs = 1;
    tap[1].ageMs = 27;
    queue.publish(tap, 1, 1021);
    queue.publish(tap + 1, 1, 1061);
    check.expect(queue.read(nullptr, batch, 4, [] { return DWORD(1089); }) == 2 &&
                 batch[0].ageMs == 69 && batch[1].ageMs == 55 && batch[0].eraser && batch[0].rotation == 90,
                 "two peer deliveries keep the original press, lift and axes");
    queue.publish(tap, 1, 1021);
    check.expect(!queue.read(nullptr, batch, 4, [] { return DWORD(1089); }), "no extension for a lone stale press");
    tap[1].ageMs = 0;
    tap[0].ageMs = 14;
    queue.publish(tap, 2, 1034);
    check.expect(!queue.read(nullptr, batch, 4, [] { return DWORD(1180); }), "bounded tap history");
    queue.publish(tap, 2, 1034);
    check.expect(!queue.read(nullptr, batch, 1, [] { return DWORD(1120); }), "never return half an expired pair");
    tap[0].deviceTick.reset();
    tap[1].deviceTick.reset();
    queue.publish(tap, 2, 1034);
    check.expect(!queue.read(nullptr, batch, 4, [] { return DWORD(1120); }), "receipt time cannot prove a tap");
    Pen ink;
    ink.handle(stylus(WM_POINTERDOWN, 1020, 512));
    ink.handle(stylus(WM_POINTERUP, 1034));
    check.expect(ink.read(batch, 4, 1100, 0) == 2 && batch[0].ageMs == 80 && batch[1].ageMs == 66 &&
                 batch[0].pressure == .5f && batch[1].pressure == 0, "a complete Ink tap survives EDT lag");
    ink.handle(stylus(WM_POINTERDOWN, 1200, 512));
    ink.cancel(1214);
    check.expect(!ink.read(batch, 4, 1280, 0), "capture loss is not a timed lift");
}

void checkDelayedWinTabStart(Checks &check)
{
    // In a cold Compose window the first AWT press arrived after the next WinTab delivery.
    Sample start{192, 142, .390f, 2, 1020};
    start.eraser = true;
    start.tiltX = 15;
    Sample drag{245, 142, .498f, 1, 1096};
    drag.eraser = true;
    Sample out[4]{};
    auto poll = [] { return DWORD(1098); };
    WinTabPackets queue;
    queue.publish(&start, 1, 1022);
    queue.publish(&drag, 1, 1097);
    check.expect(queue.read(nullptr, out, 4, poll) == 2 && out[0].ageMs == 78 && out[1].ageMs == 2 &&
                 out[0].pressure == .390f && out[0].eraser && out[0].tiltX == 15 && out[1].pressure == .498f,
                 "a fresh WinTab drag can confirm the original timestamped press after EDT lag");
    check.expect(!queue.read(nullptr, out, 4, poll), "the press is never replayed");
    queue.publish(&start, 1, 1022);
    queue.publish(&drag, 1, 1097);
    check.expect(queue.read(nullptr, out, 4, poll) == 1 && out[0].x == 245, "never extend a mid-stroke move");
    // High-rate drivers can send several positions while the application is still processing the press.
    for (int variant = 0; variant < 5; ++variant) {
        WinTabPackets q;
        auto middle = start;
        middle.deviceTick = 1028;
        middle.pressure = .425f;
        if (variant == 1) middle.deviceTick.reset();
        if (variant == 2) middle.eraser = false;
        if (variant == 3) middle.deviceTick = 1019;
        if (variant == 4) middle.deviceTick = 1100;
        q.publish(&start, 1, 1022);
        q.publish(&middle, 1, 1030);
        q.publish(&drag, 1, 1097);
        const int n = q.read(nullptr, out, 4, poll);
        check.expect(variant ? n == 1 && out[0].x == 245 :
                              n == 2 && out[0].pressure == .390f && out[1].pressure == .498f,
                     "only a continuous timed prefix may connect the fresh drag to the initial pressure");
    }
    for (int variant = 0; variant < 8; ++variant) {
        WinTabPackets q;
        auto first = start;
        auto second = drag;
        if (variant == 0) first.deviceTick.reset();
        if (variant == 1) second.deviceTick.reset();
        if (variant == 2) second.deviceTick = 1019;
        if (variant == 3) second.eraser = false;
        q.publish(&first, 1, variant == 4 ? 960 : 1022);
        if (variant == 5) q.cancel(1040);
        q.publish(&second, 1, variant == 6 ? 1030 : 1097);
        const int n = q.read(nullptr, out, variant == 7 ? 1 : 4, poll);
        check.expect(n == (variant == 6 ? 0 : 1) && (!n || out[0].x == 245),
                     "no start across clock, eraser, expiry, cancellation or queue boundaries");
    }
}

void checkSplitTaps(Checks &check)
{
    // A timer drained the press before the promoted mouse event stalled for 96 ms.
    // The lift is the next packet, but arrives at the consumer in a different read.
    const DWORD ticks[] = {1020, 1034};
    Sample tap[2]{{482, 256, .405f}, {482, 256, 0}};
    tap[0].eraser = true;
    PacketClock clock(1000);
    check.expect(clock.apply(tap, ticks, 1, 1021) == 1 && tap[0].ageMs == 1, "driver starts a short tap");
    clock.apply(tap, ticks, 0, 1028);
    check.expect(clock.apply(tap + 1, ticks + 1, 1, 1116) == 1 && tap[1].ageMs == 82,
                 "the driver preserves a late lift after a previous drain");
    check.expect(!clock.apply(tap + 1, ticks + 1, 1, 1117), "a second late lift has no matching press");
    PacketClock interrupted(1000);
    interrupted.apply(tap, ticks, 1, 1021);
    interrupted.breakContact();
    check.expect(!interrupted.apply(tap + 1, ticks + 1, 1, 1116), "driver overflow breaks adjacency");
    PacketClock reversed(1000);
    reversed.apply(tap, ticks, 1, 1021);
    const DWORD invalidTick = 1019;
    reversed.apply(tap, &invalidTick, 1, 1026);
    check.expect(!reversed.apply(tap + 1, ticks + 1, 1, 1116), "a clock reversal invalidates the press");
    PacketClock wrap(0xfffffff0);
    const DWORD rollover[] = {0xfffffffc, 10};
    Sample copy[2]{tap[0], tap[1]};
    check.expect(wrap.apply(copy, rollover, 1, 1) == 1 && wrap.apply(copy + 1, rollover + 1, 1, 92) == 1 &&
                 copy[1].ageMs == 82, "a split tap can cross a tick wrap");

    Sample batch[4]{};
    WinTabPackets queue;
    tap[1].deviceTick = ticks[1];
    tap[1].ageMs = 0;
    queue.publish(tap, 1, 1021);
    check.expect(queue.read(nullptr, batch, 4, [] { return DWORD(1023); }) == 1 &&
                 batch[0].eraser && batch[0].ageMs == 3, "the timer moves the eraser to the AWT queue");
    check.expect(!queue.read(nullptr, batch, 4, [] { return DWORD(1026); }), "empty timer poll");
    queue.publish(tap + 1, 1, 1034);
    check.expect(queue.read(nullptr, batch, 4, [] { return DWORD(1116); }) == 1 &&
                 !batch[0].pressure && batch[0].ageMs == 82, "a split WinTab tap retains its original lift");
    queue.publish(tap + 1, 1, 1035);
    check.expect(!queue.read(nullptr, batch, 4, [] { return DWORD(1117); }), "hover cannot extend the tap");

    enum class Fault { UntimedDown, Cancelled, Truncated, UntimedUp, Expired };
    for (const auto fault : {Fault::UntimedDown, Fault::Cancelled, Fault::Truncated,
                             Fault::UntimedUp, Fault::Expired}) {
        WinTabPackets invalid;
        Sample down = tap[0];
        if (fault == Fault::UntimedDown) down.deviceTick.reset();
        invalid.publish(&down, 1, 1021);
        invalid.read(nullptr, batch, 4, [] { return DWORD(1023); });
        if (fault == Fault::Cancelled) {
            invalid.cancel(1025);
            invalid.read(nullptr, batch, 4, [] { return DWORD(1026); });
        }
        if (fault == Fault::Truncated) invalid.publish(&down, 1, 1026);
        Sample up = tap[1];
        if (fault == Fault::UntimedUp) up.deviceTick.reset();
        invalid.publish(&up, 1, 1034);
        const int count = fault == Fault::Expired ?
            invalid.read(nullptr, batch, 1, [] { return DWORD(1149); }) :
            invalid.read(nullptr, batch, 1, [] { return DWORD(1116); });
        check.expect(!count, "no cross-read tap after untimed input, cancellation, truncation or expiry");
    }

    Pen ink;
    ink.handle(stylus(WM_POINTERDOWN, 1020, 512));
    check.expect(ink.read(batch, 4, 1021, 0) == 1 && batch[0].pressure == .5f, "Ink pressure drained early");
    ink.handle(stylus(WM_POINTERUP, 1034));
    check.expect(ink.read(batch, 4, 1116, 0) == 1 && !batch[0].pressure && batch[0].ageMs == 82,
                 "a split Ink tap survives EDT lag");
    ink.handle(stylus(WM_POINTERDOWN, 1200, 512));
    ink.read(batch, 4, 1201, 0);
    ink.cancel(1214);
    check.expect(!ink.read(batch, 4, 1296, 0), "Ink cancellation is never a split tap");
    ink.handle(stylus(WM_POINTERDOWN, 1400, 512));
    ink.read(batch, 4, 1401, 0);
    ink.handle(stylus(WM_POINTERUP, 1414));
    batch[0] = {482, 256, .75f, 2};
    check.expect(ink.read(batch, 4, 1496, 1) == 1 && batch[0].pressure == .75f,
                 "late Ink lift does not hide fresh WinTab input");
}

void checkWinTabClockErrors(Checks &check)
{
    PacketClock clock(1000);
    Sample samples[3]{{1, 3, .1f}, {2, 3, .5f}, {3, 3, .8f}};
    const DWORD relative[] = {2, 6, 10};
    check.expect(!clock.apply(samples, relative, 3, 1020), "do not re-date a batch with an ambiguous clock");
    const DWORD next[] = {16, 20, 24};
    check.expect(clock.apply(samples, next, 3, 1034) == 3 && samples[1].ageMs < 0 && samples[1].pressure == .5f,
                 "a relative clock retains pressure through the original receipt-time path");
    check.expect(!clock.apply(samples, next, 3, 1200), "never refresh relative packets after a stalled pump");
    const DWORD oldBurst[] = {31, 120};
    check.expect(!clock.apply(samples, oldBurst, 2, 1203), "relative fallback cannot revive an old burst");
    const DWORD stale[] = {1100, 1110};
    check.expect(!clock.apply(samples, stale, 2, 1210), "old system packets do not become new contacts");
    const DWORD reverse[] = {1211, 1210};
    check.expect(!clock.apply(samples, reverse, 2, 1215), "reversed time is not a contact");
    const DWORD future[] = {1220, 1230};
    check.expect(!clock.apply(samples, future, 2, 1225), "do not publish a partially future batch");
    const DWORD recover[] = {1110, 1224, 1228};
    check.expect(clock.apply(samples, recover, 3, 1230) == 2 && samples[0].x == 2 &&
                 samples[0].ageMs == 6 && samples[1].x == 3 && samples[1].ageMs == 2,
                 "healthy input resumes and stale prefixes cannot shift the pressure");
}

void checkWinTabQueue(Checks &check)
{
    WinTabPackets packets;
    Sample batch[3]{};
    check.expect(!packets.available() && !packets.read(nullptr, batch, 3), "waiting for peer is not failure");
    const Sample sample{7, 8, .625f};
    packets.publish(&sample, 1, WinTabPackets::clockMs() - 65);
    check.expect(packets.available() && !packets.read(nullptr, batch, 3), "old peer samples expire");
    Sample burst[70]{};
    for (int i = 0; i < 70; ++i) burst[i] = {i, 8, i / 100.f};
    packets.publish(burst, 70);
    check.expect(packets.read(nullptr, batch, 3) == 3 && batch[0].x == 67 && batch[2].x == 69,
                 "newest driver samples survive overflow in timestamp order");
    check.expect(batch[0].ageMs >= 0 && batch[0].ageMs == batch[2].ageMs, "WinTab ages each driver batch");
    check.expect(!packets.read(nullptr, batch, 3), "no duplicate on second read");
    packets.publish(&sample, 1);
    packets.cancel(GetTickCount());
    check.expect(packets.read(nullptr, batch, 3) == 1 && !batch[0].pressure && batch[0].ageMs < 0,
                 "cancel clears pending data and invalidates the burst already handed to AWT");
    check.expect(!packets.read(nullptr, batch, 3), "the cancellation is delivered only once");
    packets.publish(nullptr, 0);
    check.expect(!packets.available() && packets.read(nullptr, batch, 3) < 0, "bad driver is unavailable");
    packets.publish(&sample, 1);
    check.expect(!packets.available(), "late event cannot revive a failed context");
}

void checkWinTabCancellation(Checks &check)
{
    WinTabPackets packets;
    Sample batch[4]{};
    const Sample down{20, 30, .625f, 0};
    const Sample fresh{20, 30, .875f, 0};
    const Sample up{20, 30, 0, 0};
    packets.publish(&down, 1, 990);
    packets.cancel(991);
    check.expect(!packets.read(nullptr, batch, 4, [] { return DWORD(992); }),
                 "cancellation before delivery only drops pending pressure");
    packets.publish(&down, 1, 1000);
    check.expect(packets.read(nullptr, batch, 4, [] { return DWORD(1003); }) == 1 &&
                 batch[0].pressure == .625f, "timer drains a press before AWT dispatch");
    packets.cancel(1005);
    packets.cancel(1006);
    packets.publish(&fresh, 1, 1008);
    packets.publish(&up, 1, 1021);
    const int fallback = packets.read(nullptr, batch, 4, [] { return DWORD(1024); });
    Pen ink;
    check.expect(fallback == 3 && ink.read(batch, 4, 1024, fallback) == 3 &&
                 !batch[0].pressure && batch[0].ageMs < 0 &&
                 batch[1].pressure == .875f && batch[1].ageMs == 16 && !batch[2].pressure && batch[2].ageMs == 3,
                 "automatic fallback clears the cancelled press before a fresh 13 ms tap");
    packets.cancel(1025);
    check.expect(!packets.read(nullptr, batch, 4, [] { return DWORD(1026); }),
                 "an ordinary delivered lift preserves the delayed tap");

    packets.publish(&down, 1, 1100);
    const int pressure = packets.read(nullptr, batch, 4, [] { return DWORD(1101); });
    check.expect(ink.read(batch, 4, 1101, pressure) == 1 && batch[0].pressure == .625f,
                 "WinTab press delivered in automatic mode");
    packets.cancel(1102);
    ink.handle(stylus(WM_POINTERDOWN, 1103, 768));
    const int reset = packets.read(nullptr, batch, 4, [] { return DWORD(1104); });
    check.expect(reset == 1 && ink.read(batch, 4, 1104, reset) == 2 &&
                 !batch[0].pressure && batch[0].ageMs < 0 &&
                 batch[1].pressure == .75f && batch[1].ageMs == 1,
                 "Ink takes over after clearing the cancelled WinTab contact");
    packets.publish(&fresh, 1, 1105);
    const int duplicate = packets.read(nullptr, batch, 4, [] { return DWORD(1106); });
    check.expect(duplicate == 1 && !ink.read(batch, 4, 1106, duplicate), "active Ink suppresses WinTab");
    packets.cancel(1107);
    ink.handle(stylus(WM_POINTERUP, 1116));
    const int ignored = packets.read(nullptr, batch, 4, [] { return DWORD(1117); });
    check.expect(ignored == 1 && ink.read(batch, 4, 1117, ignored) == 1 &&
                 !batch[0].pressure && batch[0].ageMs == 1,
                 "cancelling a suppressed WinTab duplicate preserves the pending Ink tap");

    packets.publish(&down, 1, 1200);
    const int first = packets.read(nullptr, batch, 1, [] { return DWORD(1201); });
    check.expect(ink.read(batch, 1, 1201, first) == 1 && batch[0].pressure == .625f,
                 "WinTab resumes after Ink expires");
    packets.cancel(1202);
    packets.publish(&fresh, 1, 1203);
    ink.handle(stylus(WM_POINTERDOWN, 1203, 256));
    const int single = packets.read(nullptr, batch, 1, [] { return DWORD(1204); });
    check.expect(single == 1 && ink.read(batch, 1, 1204, single) == 1 &&
                 !batch[0].pressure && batch[0].ageMs < 0, "one slot carries the reset first");
    const int next = packets.read(nullptr, batch, 1, [] { return DWORD(1205); });
    check.expect(next == 1 && batch[0].pressure == .875f &&
                 ink.read(batch, 1, 1205, next) == 1 && batch[0].pressure == .25f && batch[0].ageMs == 2,
                 "both new pressures remain available for the next read");
}

struct Calls {
    DWORD thread = 0, released = 0;
    int polls = 0;
};

class Probe final : public desktop::pointer::PeerInput {
public:
    Probe(HWND window, Calls &calls) : m_window(window), m_calls(calls) {}
    ~Probe() override { m_calls.released = GetCurrentThreadId(); }

    void pump() noexcept override
    {
        m_calls.thread = GetCurrentThreadId();
        ++m_calls.polls;
        // A real driver can make nested User32 calls. This must not deadlock.
        SendMessageW(m_window, WM_GETTEXTLENGTH, 0, 0);
    }

private:
    HWND m_window;
    Calls &m_calls;
};

void checkPeer(Checks &check)
{
    using namespace desktop::pointer;
    const DWORD owner = GetCurrentThreadId();
    const HWND hwnd = CreateWindowExW(0, L"STATIC", L"", 0, 0, 0, 100, 100,
                                      nullptr, nullptr, GetModuleHandleW(nullptr), nullptr);
    if (!hwnd) return check.expect(false, "create WinTab test window");
    WinTabPackets queue, replacement;
    std::unique_ptr<Subscription> driver;
    const auto fromEdt = [](auto task) {
        std::atomic_bool done{false};
        std::thread edt([&] { task(); done = true; });
        while (!done) {
            MSG message{};
            // Keep posted wakeups pending until the simulated EDT finishes.
            PeekMessageW(&message, nullptr, 0, 0, PM_NOREMOVE | PM_QS_SENDMESSAGE);
            Sleep(1);
        }
        edt.join();
    };
    const auto wake = [&] {
        MSG message{};
        while (PeekMessageW(&message, hwnd, api().wake, api().wake, PM_REMOVE)) DispatchMessageW(&message);
    };
    Calls first, second;
    bool attached = false;
    fromEdt([&] {
        driver = std::make_unique<Subscription>(hwnd, Channel::Driver, queue);
        attached = driver->attach(std::make_shared<Probe>(hwnd, first));
    });
    check.expect(attached && !first.polls, "attaching on EDT does not initialize driver on EDT");
    wake();
    check.expect(first.thread == owner && first.polls > 0, "registered wake-up initializes driver on peer");
    const int before = first.polls;
    SendMessageW(hwnd, tabletPacket, 0, 0);
    check.expect(first.polls == before + 1, "WT_PACKET is drained before posting a mouse event");
    check.expect(!recipients(hwnd).pen, "manual WinTab never enables the Ink reader");
    Pen pen;
    {
        Subscription ink(hwnd, Channel::Pen, pen);
        check.expect(ink.attach() && recipients(hwnd).contains(pen), "Ink and WinTab can share one peer");
        fromEdt([&] {
            driver.reset();
            driver = std::make_unique<Subscription>(hwnd, Channel::Driver, replacement);
            attached = driver->attach(std::make_shared<Probe>(hwnd, second));
        });
        check.expect(attached && !first.released && !second.polls, "EDT switch never closes a live driver");
        wake();
        check.expect(first.released == owner && second.thread == owner, "peer replaces driver safely");
        check.expect(recipients(hwnd).contains(pen), "switching WinTab leaves Ink intact");
    }
    wake();
    check.expect(onTop(hwnd) && !second.released, "closing Ink leaves WinTab active");
    DestroyWindow(hwnd);
    check.expect(replacement.lost && second.released == owner, "destroy closes active driver on peer");
    fromEdt([&] { driver.reset(); });
}

void checkWindow(Checks &check)
{
    using namespace desktop::pointer;
    const HWND hwnd = CreateWindowExW(0, L"STATIC", L"", 0, 0, 0, 100, 100,
                                      nullptr, nullptr, GetModuleHandleW(nullptr), nullptr);
    if (!hwnd) return check.expect(false, "private test peer");
    original = reinterpret_cast<WNDPROC>(SetWindowLongPtrW(hwnd, GWLP_WNDPROC, reinterpret_cast<LONG_PTR>(observe)));
    check.expect(original != nullptr, "install peer observer");
    if (original) {
        Pen first, second;
        Recipients pending;
        {
            Subscription ink(hwnd, Channel::Pen, first);
            Subscription duplicate(hwnd, Channel::Pen, second);
            check.expect(ink.attach() && !duplicate.attach(), "one listener per surface and channel");
            pending = recipients(hwnd);
            check.expect(pending.contains(first), "listener receives its own queued messages");
            for (UINT code : {WM_POINTERDOWN, WM_POINTERUPDATE, WM_POINTERUP, WM_MOUSEMOVE}) {
                check.expect(SendMessageW(hwnd, code, 0, 0) == 42, "pen and native mouse forwarding");
            }
            const auto tick = GetTickCount();
            first.handle(stylus(WM_POINTERDOWN, tick));
            SendMessageW(hwnd, WM_CANCELMODE, 0, 0);
            Sample sample{};
            check.expect(first.read(&sample, 1, GetTickCount(), 0) == 1 && !sample.pressure, "window cancellation");
        }
        {
            Subscription next(hwnd, Channel::Pen, second);
            check.expect(next.attach(), "reopen before pending detach message");
            SendMessageW(hwnd, WM_NULL, 0, 0);
            check.expect(onTop(hwnd), "stale detach cannot close replacement");
            check.expect(!pending.contains(second), "an in-flight packet cannot enter a replacement stream");
            Sample sample{};
            check.expect(second.read(&sample, 1, GetTickCount(), 0) == 0, "no cross-protocol pressure");
        }
        SendMessageW(hwnd, WM_NULL, 0, 0);
        check.expect(GetWindowLongPtrW(hwnd, GWLP_WNDPROC) == reinterpret_cast<LONG_PTR>(observe), "restore peer");
        SetWindowLongPtrW(hwnd, GWLP_WNDPROC, reinterpret_cast<LONG_PTR>(original));
    }
    DestroyWindow(hwnd);
}

} // namespace

int main(int argc, char **argv)
{
    Checks check;
    checkMapping(check);
    checkPressure(check);
    checkInvalidInputs(check);
    checkLookup(check);
    checkInk(check);
    checkInkPressureGaps(check);
    checkRapidPenSwitch(check);
    checkIgnored(check);
    checkCancellation(check);
    checkWinTabInfo(check);
    checkWinTabNegotiation(check);
    checkWinTabTilt(check);
    checkWinTabStatus(check);
    checkWinTabTime(check);
    checkDelayedTaps(check);
    checkDelayedWinTabStart(check);
    checkSplitTaps(check);
    checkWinTabClockErrors(check);
    checkWinTabQueue(check);
    checkWinTabCancellation(check);
    if (argc == 2 && !std::strcmp(argv[1], "--window")) {
        checkWindow(check);
        checkPeer(check);
    }
    std::printf("DesktopTabletWindows: %d checks, %d failed\n", check.total, check.failed);
    return check.failed ? 1 : 0;
}
