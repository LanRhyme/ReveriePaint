// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <cstdint>

namespace reverie::desktop::stamp_random {

inline uint64_t mixBits(uint64_t bits)
{
    bits = (bits ^ (bits >> 30)) * 0xbf58476d1ce4e5b9ULL;
    bits = (bits ^ (bits >> 27)) * 0x94d049bb133111ebULL;
    return bits ^ (bits >> 31);
}

// Each 64-bit draw provides three independent unit intervals and one spare sign bit.
inline float unit(uint64_t bits, int shift)
{
    return float((bits >> shift) & 0x1fffff) / 2097152.f;
}

} // namespace reverie::desktop::stamp_random
