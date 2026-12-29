// SPDX-License-Identifier: GPL-3.0-or-later
// Standalone Windows test. Exercise the real converter without opening a window or loading a tablet driver.
#include "../../main/cpp/DesktopTabletWindows.cpp"

#include <cstdio>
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
} // namespace

int main()
{
    Checks check;
    checkMapping(check);
    checkPressure(check);
    checkInvalidInputs(check);
    std::printf("WinTab synthetic mapping: %d checks, %d failed\n", check.total, check.failed);
    return check.failed ? 1 : 0;
}
