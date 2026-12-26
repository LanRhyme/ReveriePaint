// SPDX-License-Identifier: GPL-3.0-or-later
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <shellapi.h>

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

// JDK 17 decodes Windows command-line arguments in the system code page, even with UTF-8 file.encoding.
// Carry the first document as UTF-16 in the child's environment, resolving it before changing directory.
int WINAPI wWinMain(HINSTANCE, HINSTANCE, PWSTR, int)
{
    std::vector<wchar_t> buffer(32768);
    const DWORD count = GetModuleFileNameW(nullptr, buffer.data(), static_cast<DWORD>(buffer.size()));
    if (!count || count >= buffer.size()) return failure();
    const std::wstring self(buffer.data(), count);
    const auto parent = self.substr(0, self.find_last_of(L"\\/"));
    const auto java = parent + L"\\runtime\\bin\\javaw.exe";
    std::wstring command = L"javaw.exe -Dfile.encoding=UTF-8 -cp \"lib\\*\" com.reverie.paint.desktop.MainKt";
    int argc = 0;
    auto argv = CommandLineToArgvW(GetCommandLineW(), &argc);
    if (!argv) return failure();
    const std::wstring document = argc > 1 ? argv[1] : L"";
    LocalFree(argv);
    if (!document.empty()) {
        const DWORD length = GetFullPathNameW(document.c_str(), static_cast<DWORD>(buffer.size()),
                                                     buffer.data(), nullptr);
        if (!length || length >= buffer.size() ||
            !SetEnvironmentVariableW(L"REVERIEPAINT_OPEN_DOCUMENT", buffer.data())) {
            return failure();
        }
        command += L" --windows-launcher";
    }
    STARTUPINFOW startup{};
    startup.cb = sizeof(startup);
    PROCESS_INFORMATION child{};
    if (!CreateProcessW(java.c_str(), command.data(), nullptr, nullptr, FALSE, 0,
                        nullptr, parent.c_str(), &startup, &child)) {
        return failure();
    }
    CloseHandle(child.hThread);
    CloseHandle(child.hProcess);
    return 0;
}
