// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <cstdio>

// Visible only to ReverieMaskingBrushRenderer.cpp, the Android renderer shared by both hosts.
enum { ANDROID_LOG_WARN };
template<typename... Args>
inline void __android_log_print(int, const char *tag, const char *format, Args... args)
{
    std::fprintf(stderr, "%s: ", tag);
    std::fprintf(stderr, format, args...);
    std::fputc('\n', stderr);
}
