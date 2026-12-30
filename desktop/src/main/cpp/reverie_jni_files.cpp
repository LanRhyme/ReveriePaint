// SPDX-License-Identifier: GPL-3.0-or-later
#ifdef REVERIE_WIN64_CROSS
#define JNIEXPORT __declspec(dllexport)
#endif
#include <jni.h>

#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>
#include <string>
#endif

#define BRIDGE(name) JNICALL Java_com_reverie_paint_desktop_core_ReverieCoreBridge_##name

// Windows' JDK fileKey() is normally null. Neither directory modification nor
// emulated creation times are stable when creating children. Query the entry
// itself, without following reparse points or retaining an open handle.
extern "C" JNIEXPORT jintArray BRIDGE(windowsFileIdentity)(JNIEnv *env, jobject, jstring path)
{
#ifdef _WIN32
    if (!path) return nullptr;
    static_assert(sizeof(wchar_t) == sizeof(jchar));
    const jsize length = env->GetStringLength(path);
    if (length < 1 || length > 32767) return nullptr;
    std::wstring name;
    try {
        name.resize(length);
    } catch (...) {
        return nullptr;
    }
    env->GetStringRegion(path, 0, length, reinterpret_cast<jchar *>(name.data()));
    if (env->ExceptionCheck() || name.find(L'\0') != std::wstring::npos) return nullptr;
    const HANDLE file = CreateFileW(
        name.c_str(), FILE_READ_ATTRIBUTES, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE,
        nullptr, OPEN_EXISTING, FILE_FLAG_BACKUP_SEMANTICS | FILE_FLAG_OPEN_REPARSE_POINT, nullptr
    );
    if (file == INVALID_HANDLE_VALUE) return nullptr;
    BY_HANDLE_FILE_INFORMATION info{};
    const BOOL valid = GetFileInformationByHandle(file, &info);
    CloseHandle(file);
    if (!valid || (info.dwFileAttributes & FILE_ATTRIBUTE_REPARSE_POINT)) return nullptr;
    const jint key[] = {jint(info.dwVolumeSerialNumber), jint(info.nFileIndexHigh), jint(info.nFileIndexLow)};
    auto result = env->NewIntArray(3);
    if (result) env->SetIntArrayRegion(result, 0, 3, key);
    return result;
#else
    (void)env;
    (void)path;
    return nullptr;
#endif
}
