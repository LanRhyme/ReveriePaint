// SPDX-License-Identifier: GPL-3.0-or-later
// x86_64-w64-mingw32-clang++ -std=c++17 -static DesktopTouchWindowsTest.cpp -luser32 -o touch-test.exe
// Optional --window exercises subclass lifetime on a private, hidden test window.
#include "../../main/cpp/DesktopTouchWindows.cpp"

#include <atomic>
#include <cstdio>
#include <cstring>
#include <thread>

namespace {
using namespace desktop::touch;
using desktop::pointer::onTop;

struct Checks {
    int total = 0;
    int failed = 0;

    void expect(bool ok, const char *name)
    {
        ++total;
        if (!ok) {
            ++failed;
            std::fprintf(stderr, "FAILED: %s\n", name);
        }
    }
};

Message touch(UINT code, UINT32 id, DWORD time, bool primary = true)
{
    Message message{code, id, time};
    message.type = PT_TOUCH;
    message.info.pointerType = PT_TOUCH;
    message.info.pointerId = id;
    message.info.pointerFlags = code == WM_POINTERDOWN ? POINTER_FLAG_DOWN | POINTER_FLAG_INCONTACT :
        code == WM_POINTERUP ? POINTER_FLAG_UP : POINTER_FLAG_UPDATE | POINTER_FLAG_INCONTACT;
    if (primary) message.info.pointerFlags |= POINTER_FLAG_PRIMARY;
    message.info.ptPixelLocation = {-1057, -56};
    message.info.dwTime = time;
    message.surface = {{-1200, -100}, {0, 0, 900, 600}};
    message.valid = true;
    return message;
}

void eligibility(Checks &check)
{
    check.expect(!touchDigitizer(0) && !touchDigitizer(NID_READY | NID_EXTERNAL_PEN), "no touch hardware");
    check.expect(!touchDigitizer(NID_INTEGRATED_TOUCH), "not ready");
    check.expect(touchDigitizer(NID_READY | NID_INTEGRATED_TOUCH), "built-in screen");
    check.expect(touchDigitizer(NID_READY | NID_EXTERNAL_TOUCH), "external screen");
    Contacts queue;
    for (const auto type : {PT_PEN, PT_MOUSE, PT_TOUCHPAD}) {
        auto other = touch(WM_POINTERDOWN, 42, 20);
        other.type = other.info.pointerType = type;
        check.expect(!queue.handle(other), "other devices pass through");
    }
    check.expect(!queue.handle(touch(WM_POINTERUPDATE, 42, 30)), "pre-existing drag");
    check.expect(!queue.handle(touch(WM_POINTERDOWN, 42, 31, false)), "primary outside this window");
    auto outside = touch(WM_POINTERDOWN, 5, 32);
    outside.info.ptPixelLocation.x = -300;
    check.expect(!queue.handle(outside), "exclusive client edge");
    auto invalid = touch(WM_POINTERDOWN, 5, 33);
    invalid.valid = false;
    check.expect(!queue.handle(invalid), "wrong surface or invalid DPI");
    Sample result{};
    check.expect(queue.read(&result, 1) == 0, "ignored messages leave no contacts");
}

void orderedContacts(Checks &check)
{
    Contacts queue;
    auto start = touch(WM_POINTERDOWN, UINT32_MAX, 0xfffffffe);
    check.expect(queue.handle(start), "consume first finger");
    check.expect(queue.handle(touch(WM_POINTERDOWN, 0, 0xffffffff, false)), "consume second finger");
    auto move = touch(WM_POINTERUPDATE, UINT32_MAX, 0);
    move.info.ptPixelLocation = {-1204, -85};
    check.expect(queue.handle(move), "captured motion outside client");
    check.expect(queue.handle(touch(WM_POINTERUP, UINT32_MAX, 1)), "primary up");
    check.expect(queue.handle(touch(WM_POINTERUP, 0, 2, false)), "secondary up");
    Sample batch[3]{};
    check.expect(!queue.read(nullptr, 3) && !queue.read(batch, 0), "invalid output does not drain");
    check.expect(queue.read(batch, 2) == 2 && batch[0].kind == Down && batch[0].id == UINT32_MAX &&
                 batch[0].time == 0xfffffffe && batch[0].x == 143 && batch[0].y == 44 &&
                 batch[1].id == 0 && batch[1].kind == Down, "physical coordinates and full unsigned pointer ids");
    check.expect(queue.read(batch, 3) == 3 && batch[0].kind == Move && batch[0].time == 0 &&
                 batch[0].x == -4 && batch[0].y == 15 && batch[1].kind == Up && batch[1].id == UINT32_MAX &&
                 batch[2].kind == Up && batch[2].id == 0, "ordered continuation across DWORD wrap");
    check.expect(queue.read(batch, 3) == 0, "queue drained");
}

void cancellation(Checks &check)
{
    auto verify = [&](Message interruption, const char *name) {
        Contacts queue;
        Sample batch[3]{};
        queue.handle(touch(WM_POINTERDOWN, 7, 90));
        queue.handle(touch(WM_POINTERDOWN, 8, 91, false));
        check.expect(queue.read(batch, 1) == 1 && batch[0].kind == Down, "first contact exposed");
        check.expect(queue.handle(interruption), name);
        check.expect(queue.handle(touch(WM_POINTERUP, 8, 120, false)), "consume remaining fingers");
        check.expect(queue.read(batch, 3) == 1 && batch[0].kind == Cancel, "one cancellation replaces pending group");
        check.expect(queue.handle(touch(WM_POINTERDOWN, 1, 130)), "resume on fresh primary down");
        check.expect(queue.read(batch, 3) == 1 && batch[0].kind == Down && batch[0].id == 1, "new group");
    };
    verify(touch(WM_POINTERCAPTURECHANGED, 7, 100), "capture lost");
    verify(touch(WM_POINTERLEAVE, 7, 100), "left window without an up event");
    verify(touch(WM_POINTERDOWN, 7, 100), "duplicate down");
    verify(touch(WM_POINTERDOWN, 12, 100), "new primary after missing up");
    verify(touch(WM_POINTERUPDATE, 10, 100), "missing down");
    verify(touch(WM_POINTERUP, 7, 89), "time regression");
    auto missing = touch(WM_POINTERUPDATE, 7, 100);
    missing.valid = false;
    missing.type = {};
    verify(missing, "missing GetPointerInfo and GetPointerType");
    auto canceled = touch(WM_POINTERUP, 7, 100);
    canceled.info.pointerFlags |= POINTER_FLAG_CANCELED;
    verify(canceled, "driver cancelled");
    auto invalid = touch(WM_POINTERUPDATE, 7, 100);
    invalid.info.pointerFlags &= ~POINTER_FLAG_INCONTACT;
    verify(invalid, "contact lost without up");
    invalid = touch(WM_POINTERUPDATE, 7, 100);
    invalid.info.ptPixelLocation.x = INT_MAX;
    verify(invalid, "coordinate overflow");
}

void capacity(Checks &check)
{
    Contacts queue;
    Sample batch[3]{};
    for (unsigned i = 0; i <= maxContacts; ++i) {
        queue.handle(touch(WM_POINTERDOWN, i, 20, i == 0));
    }
    check.expect(queue.read(batch, 3) == 1 && batch[0].kind == Cancel, "too many fingers");
    queue.handle(touch(WM_POINTERDOWN, 1, 30));
    for (unsigned i = 0; i < bufferSize; ++i) queue.handle(touch(WM_POINTERUPDATE, 1, 31 + i));
    check.expect(queue.read(batch, 3) == 1 && batch[0].kind == Cancel, "queue overflow drops whole group");
    queue.handle(touch(WM_POINTERDOWN, 1, 400));
    check.expect(queue.read(batch, 3) == 1 && batch[0].kind == Down, "first read after overflow");
    for (unsigned i = 0; i < bufferSize * 2; ++i) {
        queue.handle(touch(WM_POINTERUPDATE, 1, 401 + i));
        check.expect(queue.read(batch, 3) == 1 && batch[0].time == 401 + i, "ring wraps in FIFO order");
    }
    queue.cancel(1000);
    check.expect(queue.read(batch, 3) == 1 && batch[0].kind == Cancel && batch[0].time == 1000,
                 "focus loss cancels even when all events have been delivered");
}

// No synthesized system input. Only these private test messages reach the hidden peer.
constexpr UINT probe = WM_APP + 42;
LRESULT CALLBACK original(HWND window, UINT code, WPARAM wParam, LPARAM lParam)
{
    if (code == probe) return wParam ? SendMessageW(window, probe, 0, 0) + 1 : 12;
    return DefWindowProcW(window, code, wParam, lParam);
}

WNDPROC predecessor = nullptr;
LRESULT CALLBACK laterSubclass(HWND window, UINT code, WPARAM wParam, LPARAM lParam)
{
    return CallWindowProcW(predecessor, window, code, wParam, lParam);
}

void pump()
{
    MSG message{};
    while (PeekMessageW(&message, nullptr, 0, 0, PM_REMOVE)) DispatchMessageW(&message);
}

template<class Task>
void fromEdt(Task task)
{
    std::atomic_bool done{false};
    std::thread edt([&] { task(); done = true; });
    while (!done) {
        pump();
        MsgWaitForMultipleObjectsEx(0, nullptr, 5, QS_ALLINPUT, MWMO_INPUTAVAILABLE);
    }
    edt.join();
    pump();
}

void windowLifetime(Checks &check)
{
    WNDCLASSW cls{};
    cls.lpfnWndProc = original;
    cls.hInstance = GetModuleHandleW(nullptr);
    cls.lpszClassName = L"ReverieTouchLifetimeTest";
    if (!RegisterClassW(&cls)) return check.expect(false, "register private class");
    HWND parent = CreateWindowExW(0, cls.lpszClassName, L"", 0, 0, 0, 200, 200,
                                  nullptr, nullptr, cls.hInstance, nullptr);
    HWND child = CreateWindowExW(0, cls.lpszClassName, L"", WS_CHILD, 0, 0, 100, 100,
                                 parent, nullptr, cls.hInstance, nullptr);
    check.expect(parent && child, "create hidden peer and child");
    if (parent && child) {
        const auto saved = GetWindowLongPtrW(child, GWLP_WNDPROC);
        std::unique_ptr<WindowsTouch> source;
        const auto attach = [&] {
            source = std::make_unique<WindowsTouch>(child);
            check.expect(source->attach(), "attach from another thread in the same process");
        };
        fromEdt(attach);
        check.expect(onTop(child), "installed on child only");
        check.expect(SendMessageW(child, probe, 1, 0) == 13, "reentrant forwarding without deadlock");
        fromEdt([&] { source.reset(); });
        check.expect(GetWindowLongPtrW(child, GWLP_WNDPROC) == saved, "original restored by window thread");

        fromEdt(attach);
        predecessor = reinterpret_cast<WNDPROC>(
            SetWindowLongPtrW(child, GWLP_WNDPROC, reinterpret_cast<LONG_PTR>(laterSubclass)));
        fromEdt([&] { source.reset(); });
        check.expect(GetWindowLongPtrW(child, GWLP_WNDPROC) == reinterpret_cast<LONG_PTR>(laterSubclass),
                     "later subclass left in place");
        check.expect(SendMessageW(child, probe, 1, 0) == 13, "inactive layer still forwards");
        SetWindowLongPtrW(child, GWLP_WNDPROC, reinterpret_cast<LONG_PTR>(predecessor));
        SendMessageW(child, WM_NULL, 0, 0);
        check.expect(GetWindowLongPtrW(child, GWLP_WNDPROC) == saved, "detached when top again");

        // Releasing one source on the EDT must leave the other on the same forwarding chain.
        using desktop::pointer::Channel;
        using desktop::pointer::Subscription;
        Contacts observer;
        std::unique_ptr<Subscription> pen;
        const auto attachPen = [&] {
            pen = std::make_unique<Subscription>(child, Channel::Pen, observer);
            check.expect(pen->attach(), "attach passive pen alongside touch");
        };
        fromEdt(attachPen);
        const auto shared = GetWindowLongPtrW(child, GWLP_WNDPROC);
        fromEdt(attach);
        check.expect(onTop(child) && GetWindowLongPtrW(child, GWLP_WNDPROC) == shared, "one window procedure");
        fromEdt([&] { pen.reset(); });
        check.expect(onTop(child) && SendMessageW(child, probe, 1, 0) == 13, "pen removed before touch");
        fromEdt(attachPen);
        fromEdt([&] { source.reset(); });
        check.expect(onTop(child) && SendMessageW(child, probe, 1, 0) == 13, "touch removed before pen");
        fromEdt(attach);
        DestroyWindow(child);
        check.expect(observer.lost, "pen notified on shared window destruction");
        fromEdt([&] { pen.reset(); });
        Sample event{};
        check.expect(source->read(&event, 1) < 0, "destroyed source cannot deliver packets");
        fromEdt([&] { source.reset(); });
    }
    if (parent) DestroyWindow(parent);
    UnregisterClassW(cls.lpszClassName, cls.hInstance);
}
} // namespace

int main(int argc, char **argv)
{
    Checks check;
    eligibility(check);
    orderedContacts(check);
    cancellation(check);
    capacity(check);
    if (argc == 2 && std::strcmp(argv[1], "--window") == 0) windowLifetime(check);
    std::printf("DesktopTouchWindows: %d checks, %d failures\n", check.total, check.failed);
    return check.failed ? 1 : 0;
}
