// SPDX-License-Identifier: GPL-3.0-or-later
// Use the SDK declarations, but resolve post-Windows-7 entry points at runtime.
#if !defined(_WIN32_WINNT) || _WIN32_WINNT < 0x0a00
#undef _WIN32_WINNT
#define _WIN32_WINNT 0x0a00
#endif
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>

#include "DesktopTouch.h"
#include <array>
#include <climits>
#include <mutex>
#include <unordered_map>

namespace desktop::touch {
namespace {

constexpr unsigned maxContacts = 32;
constexpr unsigned bufferSize = 256;

bool touchDigitizer(int flags)
{
    return (flags & NID_READY) && (flags & (NID_INTEGRATED_TOUCH | NID_EXTERNAL_TOUCH));
}

struct Surface {
    POINT origin{};
    RECT client{};
};

struct Message {
    UINT code;
    UINT32 id;
    DWORD tick;
    POINTER_INPUT_TYPE type{};
    POINTER_INFO info{};
    Surface surface{};
    bool valid = false;
};

// Only consume a sequence that starts on this surface. A dropped transition invalidates
// the entire group: a later one-finger update cannot turn the remaining pinch into a stroke.
class Contacts {
public:
    void cancel(DWORD tick)
    {
        if (!m_count && !m_size) return;
        m_waitForPrimary = true;
        m_count = m_head = 0;
        m_size = 1;
        m_samples[0] = {0, 0, 0, tick, Cancel};
    }

    bool handle(const Message &message)
    {
        const auto &p = message.info;
        unsigned slot = 0;
        while (slot < m_count && m_ids[slot] != message.id) ++slot;
        const bool known = slot < m_count;
        if (message.code == WM_POINTERCAPTURECHANGED || message.code == WM_POINTERLEAVE) {
            if (known) cancel(message.tick);
            return known;
        }
        if (message.type != PT_TOUCH) {
            // GetPointerInfo can fail after capture loss. Never consume a real pen or mouse.
            if (known) cancel(message.tick);
            return known && !message.type;
        }
        const bool down = message.code == WM_POINTERDOWN;
        const bool up = message.code == WM_POINTERUP;
        if (!down && !up && message.code != WM_POINTERUPDATE) return false;
        if (!message.valid || p.pointerId != message.id || p.pointerType != PT_TOUCH) {
            if (!m_count && !m_waitForPrimary) return false;
            cancel(message.tick);
            return true;
        }

        const bool primary = (p.pointerFlags & POINTER_FLAG_PRIMARY) != 0;
        if (m_waitForPrimary) {
            if (!down || !primary) return true;
            m_waitForPrimary = false;
        }
        // Ignore a drag already owned by AWT before this listener was attached.
        if (!m_count && (!down || !primary)) return false;

        const auto flags = p.pointerFlags;
        const bool contact = (flags & POINTER_FLAG_INCONTACT) != 0;
        const auto required = down ? POINTER_FLAG_DOWN : up ? POINTER_FLAG_UP : POINTER_FLAG_UPDATE;
        const auto &surface = message.surface;
        const std::int64_t x = std::int64_t(p.ptPixelLocation.x) - surface.origin.x;
        const std::int64_t y = std::int64_t(p.ptPixelLocation.y) - surface.origin.y;
        const bool outside = x < 0 || y < 0 || x >= surface.client.right || y >= surface.client.bottom;
        if (down && !m_count && outside) return false;
        // A new primary cannot join a live group. Its presence implies a missed terminal message.
        const bool broken = down ? known || (m_count && primary) : !known;
        if (broken || (flags & (POINTER_FLAG_CANCELED | POINTER_FLAG_CAPTURECHANGED)) ||
            !(flags & required) || (up ? contact : !contact) || (down && (outside || m_count == maxContacts)) ||
            x < INT_MIN || x > INT_MAX || y < INT_MIN || y > INT_MAX ||
            (m_count && DWORD(p.dwTime - m_lastTick) > INT_MAX) || m_size == bufferSize) {
            cancel(message.tick);
            return true;
        }
        if (down) m_ids[m_count++] = p.pointerId;
        if (up) m_ids[slot] = m_ids[--m_count];
        m_lastTick = p.dwTime;
        m_samples[(m_head + m_size++) % bufferSize] = {
            p.pointerId, int(x), int(y), p.dwTime, down ? Down : up ? Up : Move,
        };
        return true;
    }

    int read(Sample *out, int capacity)
    {
        int n = 0;
        while (out && n < capacity && m_size) {
            out[n++] = m_samples[m_head];
            if (++m_head == bufferSize) m_head = 0;
            --m_size;
        }
        return n;
    }

private:
    std::array<UINT32, maxContacts> m_ids{};
    std::array<Sample, bufferSize> m_samples{};
    unsigned m_count = 0, m_head = 0, m_size = 0;
    DWORD m_lastTick = 0;
    bool m_waitForPrimary = false;
};

template<typename T>
T resolve(HMODULE module, const char *name)
{
    return module ? reinterpret_cast<T>(GetProcAddress(module, name)) : nullptr;
}

// Windows 8.0 has one desktop scale. 8.1 added per-monitor process awareness;
// newer systems also allow per-thread overrides. Never change the host's DPI context.
bool legacyDpi(HMODULE user)
{
    const auto aware = resolve<decltype(&IsProcessDPIAware)>(user, "IsProcessDPIAware");
    if (!aware || !aware()) return false;
    if (!GetProcAddress(user, "LogicalToPhysicalPointForPerMonitorDPI")) return true;
    const HMODULE shcore = LoadLibraryExW(L"shcore.dll", nullptr, LOAD_LIBRARY_SEARCH_SYSTEM32);
    if (!shcore) return false;
    const auto query = resolve<HRESULT (WINAPI *)(HANDLE, int *)>(shcore, "GetProcessDpiAwareness");
    int awareness = 0;
    const bool valid = query && SUCCEEDED(query(nullptr, &awareness)) && awareness == 2;
    FreeLibrary(shcore);
    return valid;
}

struct UserApi {
    HMODULE user = GetModuleHandleW(L"user32.dll");
    // Keep the headless document engine independent of USER32 imports.
    decltype(&CallWindowProcW) callWindowProcW = resolve<decltype(callWindowProcW)>(user, "CallWindowProcW");
    decltype(&ClientToScreen) clientToScreen = resolve<decltype(clientToScreen)>(user, "ClientToScreen");
    decltype(&DefWindowProcW) defWindowProcW = resolve<decltype(defWindowProcW)>(user, "DefWindowProcW");
    decltype(&GetAncestor) getAncestor = resolve<decltype(getAncestor)>(user, "GetAncestor");
    decltype(&GetClientRect) getClientRect = resolve<decltype(getClientRect)>(user, "GetClientRect");
    decltype(&GetForegroundWindow) getForegroundWindow = resolve<decltype(getForegroundWindow)>(user, "GetForegroundWindow");
    decltype(&GetSystemMetrics) getSystemMetrics = resolve<decltype(getSystemMetrics)>(user, "GetSystemMetrics");
    decltype(&GetWindowLongPtrW) getWindowLongPtrW = resolve<decltype(getWindowLongPtrW)>(user, "GetWindowLongPtrW");
    decltype(&GetWindowThreadProcessId) getWindowThreadProcessId = resolve<decltype(getWindowThreadProcessId)>(user, "GetWindowThreadProcessId");
    decltype(&IsIconic) isIconic = resolve<decltype(isIconic)>(user, "IsIconic");
    decltype(&IsWindowEnabled) isWindowEnabled = resolve<decltype(isWindowEnabled)>(user, "IsWindowEnabled");
    decltype(&IsWindowVisible) isWindowVisible = resolve<decltype(isWindowVisible)>(user, "IsWindowVisible");
    decltype(&PostMessageW) postMessageW = resolve<decltype(postMessageW)>(user, "PostMessageW");
    decltype(&SetWindowLongPtrW) setWindowLongPtrW = resolve<decltype(setWindowLongPtrW)>(user, "SetWindowLongPtrW");
    bool ready = callWindowProcW && clientToScreen && defWindowProcW &&
        getAncestor && getClientRect && getForegroundWindow &&
        getSystemMetrics && getWindowLongPtrW && getWindowThreadProcessId &&
        isIconic && isWindowEnabled && isWindowVisible &&
        postMessageW && setWindowLongPtrW;
    decltype(&GetPointerInfo) info = resolve<decltype(info)>(user, "GetPointerInfo");
    decltype(&GetPointerType) type = resolve<decltype(type)>(user, "GetPointerType");
    decltype(&GetThreadDpiAwarenessContext) threadDpi =
        resolve<decltype(threadDpi)>(user, "GetThreadDpiAwarenessContext");
    decltype(&GetWindowDpiAwarenessContext) windowDpi =
        resolve<decltype(windowDpi)>(user, "GetWindowDpiAwarenessContext");
    decltype(&GetAwarenessFromDpiAwarenessContext) awareness =
        resolve<decltype(awareness)>(user, "GetAwarenessFromDpiAwarenessContext");
    bool legacy = user && !threadDpi && !windowDpi && !awareness && legacyDpi(user);

    bool surface(HWND window, Surface &out) const
    {
        if (!legacy && (!threadDpi || !windowDpi || !awareness ||
            awareness(threadDpi()) != DPI_AWARENESS_PER_MONITOR_AWARE ||
            awareness(windowDpi(window)) != DPI_AWARENESS_PER_MONITOR_AWARE)) return false;
        const HWND root = getAncestor(window, GA_ROOT);
        return root && root == getForegroundWindow() && isWindowEnabled(root) && isWindowVisible(window) &&
               !isIconic(root) && getClientRect(window, &out.client) && out.client.right > 0 &&
               out.client.bottom > 0 && clientToScreen(window, &out.origin);
    }
};

const UserApi &api()
{
    static const UserApi instance;
    return instance;
}

DWORD localOwner(HWND window)
{
    if (!api().ready) return 0;
    DWORD pid = 0;
    const DWORD thread = api().getWindowThreadProcessId(window, &pid);
    return pid == GetCurrentProcessId() ? thread : 0;
}

struct Stream {
    Contacts contacts;
    bool lost = false;
};

struct Binding {
    DWORD owner;
    WNDPROC previous;
    Stream *stream;
};

struct Windows {
    std::mutex mutex;
    std::unordered_map<HWND, Binding> bindings;
};

Windows &windows()
{
    // An intervening subclass may keep the forwarding procedure until WM_NCDESTROY,
    // beyond the lifetime of the JNI source. The registry never owns a stream.
    static auto *registry = new Windows;
    return *registry;
}

LRESULT CALLBACK surfaceProc(HWND window, UINT code, WPARAM wParam, LPARAM lParam);

bool onTop(HWND window)
{
    return api().getWindowLongPtrW(window, GWLP_WNDPROC) == reinterpret_cast<LONG_PTR>(surfaceProc);
}

LRESULT CALLBACK surfaceProc(HWND window, UINT code, WPARAM wParam, LPARAM lParam)
{
    // Query the current message on its receiving thread, before any nested dispatch.
    const bool pointer = code == WM_POINTERDOWN || code == WM_POINTERUPDATE || code == WM_POINTERUP ||
                         code == WM_POINTERCAPTURECHANGED || code == WM_POINTERLEAVE;
    Message message{code, GET_POINTERID_WPARAM(wParam), GetTickCount()};
    if (code == WM_POINTERDOWN || code == WM_POINTERUPDATE || code == WM_POINTERUP) {
        const auto &user = api();
        if (user.info && user.info(message.id, &message.info)) {
            message.type = message.info.pointerType;
            if (IS_POINTER_CANCELED_WPARAM(wParam)) message.info.pointerFlags |= POINTER_FLAG_CANCELED;
            message.valid = message.type == PT_TOUCH && message.info.hwndTarget == window &&
                            user.surface(window, message.surface);
        } else if (user.type) {
            user.type(message.id, &message.type);
        }
    }
    WNDPROC previous = nullptr;
    bool consume = false;
    auto &registry = windows();
    {
        const std::lock_guard<std::mutex> guard(registry.mutex);
        const auto it = registry.bindings.find(window);
        if (it != registry.bindings.end() && it->second.owner == GetCurrentThreadId()) {
            auto &binding = it->second;
            previous = binding.previous;
            const bool destroy = code == WM_NCDESTROY;
            if (auto *stream = binding.stream) {
                if (destroy || code == WM_DESTROY) stream->lost = true;
                if (stream->lost || code == WM_CANCELMODE || code == WM_KILLFOCUS ||
                    (code == WM_ACTIVATEAPP && !wParam) || (code == WM_SHOWWINDOW && !wParam)) {
                    stream->contacts.cancel(message.tick);
                } else if (pointer) {
                    consume = stream->contacts.handle(message);
                }
            }
            // Only the window owner restores its prior procedure. If another subclass
            // sits above us, keep forwarding rather than dismantling its chain.
            if (destroy || !binding.stream) {
                const bool restored = onTop(window) &&
                    api().setWindowLongPtrW(window, GWLP_WNDPROC, reinterpret_cast<LONG_PTR>(previous));
                if (destroy || restored) registry.bindings.erase(it);
            }
        }
    }
    // Returning zero for handled PT_TOUCH messages prevents DefWindowProc from
    // promoting them to a second mouse stroke. Never call AWT under the registry lock.
    if (consume) return 0;
    return previous ? api().callWindowProcW(previous, window, code, wParam, lParam)
                    : api().defWindowProcW(window, code, wParam, lParam);
}

class WindowsTouch final : public Source {
public:
    explicit WindowsTouch(HWND window) : m_window(window) {}

    bool attach()
    {
        const DWORD owner = localOwner(m_window);
        if (!owner) return false;
        auto &registry = windows();
        const std::lock_guard<std::mutex> guard(registry.mutex);
        if (localOwner(m_window) != owner) return false;
        auto [it, inserted] = registry.bindings.try_emplace(m_window, Binding{owner, nullptr, &m_stream});
        auto &binding = it->second;
        if (!inserted) {
            if (binding.owner != owner || binding.stream || !onTop(m_window)) return false;
            binding.stream = &m_stream;
            return true;
        }
        // Same process, potentially different thread (EDT vs AWT peer). Publish the
        // predecessor returned by the actual swap before the callback can access it.
        const auto old = onTop(m_window) ? 0 :
            api().setWindowLongPtrW(m_window, GWLP_WNDPROC, reinterpret_cast<LONG_PTR>(surfaceProc));
        if (!old) {
            registry.bindings.erase(it);
            return false;
        }
        binding.previous = reinterpret_cast<WNDPROC>(old);
        return true;
    }

    ~WindowsTouch() override
    {
        DWORD owner = 0;
        auto &registry = windows();
        {
            const std::lock_guard<std::mutex> guard(registry.mutex);
            const auto it = registry.bindings.find(m_window);
            if (it != registry.bindings.end() && it->second.stream == &m_stream) {
                it->second.stream = nullptr;
                owner = it->second.owner;
            }
        }
        // No synchronous send or wait from the EDT. A re-open before WM_NULL is harmless.
        if (owner && localOwner(m_window) == owner) api().postMessageW(m_window, WM_NULL, 0, 0);
    }

    int read(Sample *out, int capacity) override
    {
        auto &registry = windows();
        const std::lock_guard<std::mutex> guard(registry.mutex);
        const int n = m_stream.contacts.read(out, capacity);
        return n || !m_stream.lost ? n : -1;
    }

private:
    HWND m_window;
    Stream m_stream;
};
} // namespace

std::unique_ptr<Source> open(std::uint64_t window)
{
    const auto hwnd = reinterpret_cast<HWND>(window);
    if (!hwnd || !localOwner(hwnd) || !touchDigitizer(api().getSystemMetrics(SM_DIGITIZER))) return nullptr;
    const auto &user = api();
    Surface surface;
    if (!user.info || !user.type || !user.surface(hwnd, surface)) return nullptr;
    // A subclass installed later can retain our procedure even after close. Keep the
    // callback code mapped for this process, without retaining an input source.
    static const bool pinned = [] {
        HMODULE module = nullptr;
        return GetModuleHandleExW(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS | GET_MODULE_HANDLE_EX_FLAG_PIN,
                                  reinterpret_cast<LPCWSTR>(surfaceProc), &module) != FALSE;
    }();
    if (!pinned) return nullptr;
    auto source = std::make_unique<WindowsTouch>(hwnd);
    if (!source->attach()) return nullptr;
    return source;
}

} // namespace desktop::touch
