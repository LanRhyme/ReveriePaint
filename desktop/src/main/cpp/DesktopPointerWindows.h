// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

// Use the SDK declarations, but resolve post-Windows-7 entry points at runtime.
#if !defined(_WIN32_WINNT) || _WIN32_WINNT < 0x0a00
#undef _WIN32_WINNT
#define _WIN32_WINNT 0x0a00
#endif
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>

#include <cstdint>
#include <memory>
#include <mutex>
#include <utility>
#include <unordered_map>

// AWT uses one window for stylus input and touch. Share its forwarding procedure even when
// the two JNI sources are opened, switched or disposed independently on the event thread.
namespace desktop::pointer {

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
    bool hasPressure = false;
    UINT32 pressure = 0;
    INT32 tiltX = 0, tiltY = 0;
    bool eraser = false;
    UINT32 rotation = 0;
};

template<typename T>
T resolve(HMODULE module, const char *name)
{
    return module ? reinterpret_cast<T>(GetProcAddress(module, name)) : nullptr;
}

// Windows 8.0 has one desktop scale. 8.1 added per-monitor process awareness;
// newer systems also allow per-thread overrides. Never change the host's DPI context.
inline bool legacyDpi(HMODULE user)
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
    decltype(&GetForegroundWindow) getForegroundWindow =
        resolve<decltype(getForegroundWindow)>(user, "GetForegroundWindow");
    decltype(&GetSystemMetrics) getSystemMetrics = resolve<decltype(getSystemMetrics)>(user, "GetSystemMetrics");
    decltype(&GetWindowLongPtrW) getWindowLongPtrW = resolve<decltype(getWindowLongPtrW)>(user, "GetWindowLongPtrW");
    decltype(&GetWindowThreadProcessId) getWindowThreadProcessId =
        resolve<decltype(getWindowThreadProcessId)>(user, "GetWindowThreadProcessId");
    decltype(&IsIconic) isIconic = resolve<decltype(isIconic)>(user, "IsIconic");
    decltype(&IsWindowEnabled) isWindowEnabled = resolve<decltype(isWindowEnabled)>(user, "IsWindowEnabled");
    decltype(&IsWindowVisible) isWindowVisible = resolve<decltype(isWindowVisible)>(user, "IsWindowVisible");
    decltype(&PostMessageW) postMessageW = resolve<decltype(postMessageW)>(user, "PostMessageW");
    // AWT's message pump may discard WM_NULL before it reaches a subclassed window.
    decltype(&RegisterWindowMessageW) registerMessage =
        resolve<decltype(registerMessage)>(user, "RegisterWindowMessageW");
    UINT wake = registerMessage ? registerMessage(L"ReveriePaint.DesktopPointer.Wake") : 0;
    decltype(&SetWindowLongPtrW) setWindowLongPtrW = resolve<decltype(setWindowLongPtrW)>(user, "SetWindowLongPtrW");
    bool ready = callWindowProcW && clientToScreen && defWindowProcW &&
        getAncestor && getClientRect && getForegroundWindow &&
        getSystemMetrics && getWindowLongPtrW && getWindowThreadProcessId &&
        isIconic && isWindowEnabled && isWindowVisible &&
        postMessageW && wake && setWindowLongPtrW;
    decltype(&GetPointerInfo) info = resolve<decltype(info)>(user, "GetPointerInfo");
    decltype(&GetPointerPenInfo) pen = resolve<decltype(pen)>(user, "GetPointerPenInfo");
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

inline const UserApi &api()
{
    static const UserApi instance;
    return instance;
}

inline DWORD localOwner(HWND window)
{
    if (!api().ready) return 0;
    DWORD pid = 0;
    const DWORD thread = api().getWindowThreadProcessId(window, &pid);
    return pid == GetCurrentProcessId() ? thread : 0;
}

enum class Channel { Touch, Pen, Driver };
constexpr UINT tabletPacket = 0x7ff0; // WinTab WT_DEFBASE + WT_PACKET

// Called only under the registry lock. Implementations update bounded queues, never call AWT.
struct Listener {
    virtual bool handle(const Message &message) = 0;
    virtual void cancel(DWORD tick) = 0;
    bool lost = false;
    std::uint64_t generation = 0;

protected:
    ~Listener() = default;
};

// Optional pen driver which has to live on the native peer thread, distinct from the
// Java EDT. Construction is inert. Only the window procedure starts and retires it.
struct PeerInput {
    virtual ~PeerInput() = default;
    virtual void pump() noexcept = 0;
};

struct Binding {
    DWORD owner;
    WNDPROC previous;
    Listener *touch = nullptr;
    Listener *pen = nullptr;
    Listener *driver = nullptr;
    std::shared_ptr<PeerInput> requested{};
    std::shared_ptr<PeerInput> active{};

    Listener *&slot(Channel channel)
    {
        return channel == Channel::Touch ? touch : channel == Channel::Pen ? pen : driver;
    }

    bool empty() const { return !touch && !pen && !driver; }
};

struct Windows {
    std::mutex mutex;
    std::unordered_map<HWND, Binding> bindings;
    std::uint64_t generation = 0;
};

inline Windows &windows()
{
    // An intervening subclass may keep the forwarding procedure until WM_NCDESTROY,
    // beyond the lifetime of the JNI source. The registry never owns a stream.
    static auto *registry = new Windows;
    return *registry;
}

inline LRESULT CALLBACK surfaceProc(HWND window, UINT code, WPARAM wParam, LPARAM lParam);

inline bool onTop(HWND window)
{
    return api().getWindowLongPtrW(window, GWLP_WNDPROC) == reinterpret_cast<LONG_PTR>(surfaceProc);
}

// Snapshot identities without retaining a queue or holding the mutex over User32 calls.
// A protocol switch on the EDT can replace a listener while the peer is reading the message.
struct Recipients {
    std::uint64_t touch = 0, pen = 0;

    bool contains(const Listener &listener) const
    {
        return listener.generation && (listener.generation == touch || listener.generation == pen);
    }
};

inline Recipients recipients(HWND window)
{
    auto &registry = windows();
    const std::lock_guard<std::mutex> guard(registry.mutex);
    const auto it = registry.bindings.find(window);
    if (it == registry.bindings.end() || it->second.owner != GetCurrentThreadId()) return {};
    const auto &binding = it->second;
    return {binding.touch ? binding.touch->generation : 0, binding.pen ? binding.pen->generation : 0};
}

// Query this pointer on the receiving thread before any nested dispatch or DPI/window calls.
// A pressure-less pen is still a pen; it must never be claimed by the touch stream.
inline Message currentMessage(const UserApi &user, HWND window, UINT code, WPARAM wParam, bool readPen)
{
    Message message{code, GET_POINTERID_WPARAM(wParam), GetTickCount()};
    if (code != WM_POINTERDOWN && code != WM_POINTERUPDATE && code != WM_POINTERUP) return message;
    auto &p = message.info;
    if (!user.info || !user.info(message.id, &p)) {
        if (user.type) user.type(message.id, &message.type);
        return message;
    }
    message.type = p.pointerType;
    if (readPen && message.type == PT_PEN && user.pen) {
        POINTER_PEN_INFO detail{};
        const auto &pen = detail.pointerInfo;
        if (user.pen(message.id, &detail) && pen.pointerType == PT_PEN && pen.pointerId == p.pointerId &&
            pen.hwndTarget == window && pen.frameId == p.frameId && pen.dwTime == p.dwTime &&
            (detail.penMask & PEN_MASK_PRESSURE)) {
            message.hasPressure = true;
            message.pressure = detail.pressure;
            message.eraser = (detail.penFlags & (PEN_FLAG_ERASER | PEN_FLAG_INVERTED)) != 0;
            if ((detail.penMask & PEN_MASK_TILT_X) && detail.tiltX >= -90 && detail.tiltX <= 90)
                message.tiltX = detail.tiltX;
            if ((detail.penMask & PEN_MASK_TILT_Y) && detail.tiltY >= -90 && detail.tiltY <= 90)
                message.tiltY = detail.tiltY;
            if ((detail.penMask & PEN_MASK_ROTATION) && detail.rotation < 360)
                message.rotation = detail.rotation;
        }
    }
    if (IS_POINTER_CANCELED_WPARAM(wParam)) p.pointerFlags |= POINTER_FLAG_CANCELED;
    message.valid = (message.type == PT_TOUCH || (readPen && message.type == PT_PEN)) &&
                    p.hwndTarget == window && user.surface(window, message.surface);
    return message;
}

inline LRESULT CALLBACK surfaceProc(HWND window, UINT code, WPARAM wParam, LPARAM lParam)
{
    const bool pointer = code == WM_POINTERDOWN || code == WM_POINTERUPDATE || code == WM_POINTERUP ||
                         code == WM_POINTERCAPTURECHANGED || code == WM_POINTERLEAVE;
    const auto receivers = pointer ? recipients(window) : Recipients{};
    const Message message = currentMessage(api(), window, code, wParam, receivers.pen != 0);
    WNDPROC previous = nullptr;
    bool consume = false;
    std::shared_ptr<PeerInput> retired, input;
    auto &registry = windows();
    {
        const std::lock_guard<std::mutex> guard(registry.mutex);
        const auto it = registry.bindings.find(window);
        if (it != registry.bindings.end() && it->second.owner == GetCurrentThreadId()) {
            auto &binding = it->second;
            previous = binding.previous;
            const bool destroy = code == WM_NCDESTROY;
            for (auto *stream : {binding.touch, binding.pen, binding.driver}) {
                if (!stream) continue;
                if (destroy || code == WM_DESTROY) stream->lost = true;
                if (stream->lost || code == WM_CANCELMODE || code == WM_KILLFOCUS ||
                    (code == WM_ACTIVATEAPP && !wParam) || (code == WM_SHOWWINDOW && !wParam)) {
                    stream->cancel(message.tick);
                } else if (pointer && receivers.contains(*stream)) {
                    const bool handled = stream->handle(message);
                    // Pen pressure only annotates AWT's own mouse events. Preserve mouse promotion.
                    if (stream == binding.touch && message.type != PT_PEN && handled) consume = true;
                }
            }
            // The EDT may have switched protocols more than once since it posted the wake-up.
            // The binding retains the active object until this thread can close it.
            if (destroy || code == WM_DESTROY) binding.requested.reset();
            if (binding.active != binding.requested) {
                retired = std::exchange(binding.active, binding.requested);
                input = binding.active;
            } else if (code == api().wake || (code >= WM_MOUSEFIRST && code <= WM_MOUSELAST) ||
                       code == tabletPacket) {
                input = binding.active;
            }
            // Only the window owner restores its prior procedure. If another subclass
            // sits above us, keep forwarding rather than dismantling its chain.
            if (destroy || binding.empty()) {
                const bool restored = onTop(window) &&
                    api().setWindowLongPtrW(window, GWLP_WNDPROC, reinterpret_cast<LONG_PTR>(previous));
                if (destroy || restored) registry.bindings.erase(it);
            }
        }
    }
    // Driver calls can dispatch nested messages. Never hold the registry lock across
    // open, close or reads. Collect pressure before AWT handles the corresponding mouse.
    retired.reset();
    if (input) input->pump();
    // Returning zero for handled PT_TOUCH messages prevents DefWindowProc from
    // promoting them to a second mouse stroke. Never call AWT under the registry lock.
    if (consume) return 0;
    return previous ? api().callWindowProcW(previous, window, code, wParam, lParam)
                    : api().defWindowProcW(window, code, wParam, lParam);
}

class Subscription {
public:
    Subscription(HWND window, Channel channel, Listener &listener)
        : m_window(window), m_channel(channel), m_listener(listener) {}
    Subscription(const Subscription &) = delete;
    Subscription &operator=(const Subscription &) = delete;

    bool attach(std::shared_ptr<PeerInput> input = {})
    {
        if ((m_channel == Channel::Driver) != bool(input)) return false;
        const DWORD owner = localOwner(m_window);
        if (!owner) return false;
        // A later subclass may retain our procedure after close. Keep only callback code
        // and the forwarding table alive, never a JNI source or a reference to its queue.
        static const bool pinned = [] {
            HMODULE module = nullptr;
            return GetModuleHandleExW(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS | GET_MODULE_HANDLE_EX_FLAG_PIN,
                                      reinterpret_cast<LPCWSTR>(surfaceProc), &module) != FALSE;
        }();
        if (!pinned) return false;
        auto &registry = windows();
        const std::lock_guard<std::mutex> guard(registry.mutex);
        if (localOwner(m_window) != owner) return false;
        auto [it, inserted] = registry.bindings.try_emplace(m_window, Binding{owner, nullptr});
        auto &binding = it->second;
        auto &slot = binding.slot(m_channel);
        if (!inserted) {
            if (binding.owner != owner || slot || !onTop(m_window)) return false;
        } else {
            // Same process, potentially different thread (EDT vs AWT peer). Publish the
            // predecessor returned by the actual swap before the callback can access it.
            const auto old = onTop(m_window) ? 0 :
                api().setWindowLongPtrW(m_window, GWLP_WNDPROC, reinterpret_cast<LONG_PTR>(surfaceProc));
            if (!old) {
                registry.bindings.erase(it);
                return false;
            }
            binding.previous = reinterpret_cast<WNDPROC>(old);
        }
        if (!++registry.generation) ++registry.generation;
        m_listener.generation = registry.generation;
        slot = &m_listener;
        m_attached = true;
        if (!input) return true;
        binding.requested = std::move(input);
        return api().postMessageW(m_window, api().wake, 0, 0);
    }

    ~Subscription()
    {
        if (!m_attached) return;
        DWORD owner = 0;
        auto &registry = windows();
        {
            const std::lock_guard<std::mutex> guard(registry.mutex);
            const auto it = registry.bindings.find(m_window);
            if (it != registry.bindings.end()) {
                auto &binding = it->second;
                auto &slot = binding.slot(m_channel);
                if (slot == &m_listener) {
                    slot = nullptr;
                    if (m_channel == Channel::Driver) binding.requested.reset();
                    if (binding.empty() || binding.active != binding.requested) owner = binding.owner;
                }
            }
        }
        // A re-open before the peer wakes is harmless. Never wait for the peer on the EDT.
        if (owner && localOwner(m_window) == owner) api().postMessageW(m_window, api().wake, 0, 0);
    }

private:
    HWND m_window;
    Channel m_channel;
    Listener &m_listener;
    bool m_attached = false;
};

} // namespace desktop::pointer
