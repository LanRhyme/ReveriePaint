// SPDX-License-Identifier: GPL-3.0-or-later
#define WIN32_LEAN_AND_MEAN
#include <windows.h>

#include <string>
#include <vector>

namespace {
int failure()
{
    MessageBoxW(nullptr, L"Could not start the bundled Java runtime. Extract the complete ZIP and try again.",
                L"ReveriePaint", MB_OK | MB_ICONERROR);
    return 1;
}
} // namespace

// Keep both the executable and its class path relative to the extracted folder. WinMain supplies
// the original quoted argument tail, including a document selected with Windows' Open With.
int WINAPI wWinMain(HINSTANCE, HINSTANCE, PWSTR arguments, int)
{
    std::vector<wchar_t> buffer(32768);
    const DWORD count = GetModuleFileNameW(nullptr, buffer.data(), static_cast<DWORD>(buffer.size()));
    if (!count || count >= buffer.size()) return failure();
    const std::wstring self(buffer.data(), count);
    const auto parent = self.substr(0, self.find_last_of(L"\\/"));
    const auto java = parent + L"\\runtime\\bin\\javaw.exe";
    auto command = L"\"" + java + L"\" -Dfile.encoding=UTF-8 -cp \"" + parent +
                   L"\\lib\\*\" com.reverie.paint.desktop.MainKt " + arguments;
    STARTUPINFOW startup{};
    startup.cb = sizeof(startup);
    PROCESS_INFORMATION child{};
    if (!CreateProcessW(java.c_str(), command.data(), nullptr, nullptr, FALSE, 0, nullptr, nullptr, &startup, &child)) {
        return failure();
    }
    CloseHandle(child.hThread);
    CloseHandle(child.hProcess);
    return 0;
}
