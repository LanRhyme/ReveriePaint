/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

/* ============================================================
 * ReverieCorePluginJs.cpp - QuickJS 脚本沙盒 (与 Krita 解耦, 可 host 单测)
 * ============================================================ */
#include "ReverieCorePlugin.h"
#include <quickjs.h>
#include <chrono>
#include <memory>
#include <mutex>
#include <unordered_map>

namespace {

struct JsSandbox {
    JSRuntime *rt = nullptr;
    JSContext *ctx = nullptr;
    std::string pluginId;
    int64_t deadlineMs = 0;
    bool timedOut = false;
    // 串行化本沙盒的 eval / call / destroy; 不同沙盒互不阻塞
    std::mutex mu;
};

// 沙盒必须在创建它的线程上求值: QuickJS 的栈上限按创建时的栈基址记录, 跨线程求值会误报栈溢出。
// 宿主侧每个运行时独占一条 HandlerThread, 创建/求值/销毁都排在同一线程上。

// 只保护沙盒表、句柄分配与 host invoker; 锁顺序恒为 mu → registry (host.invoke 在持 mu 时取注册表锁),
// 任何路径都不得在持注册表锁时去拿 mu
std::mutex g_jsRegistryMutex;
std::unordered_map<int64_t, std::shared_ptr<JsSandbox>> g_jsSandboxes;
int64_t g_jsNextHandle = 1;
reverie_plugin::HostInvoker g_hostInvoker;

int64_t nowMs()
{
    return std::chrono::duration_cast<std::chrono::milliseconds>(
               std::chrono::steady_clock::now().time_since_epoch())
        .count();
}

int jsInterruptHandler(JSRuntime *, void *opaque)
{
    auto *sb = static_cast<JsSandbox *>(opaque);
    if (sb->deadlineMs > 0 && nowMs() > sb->deadlineMs) {
        sb->timedOut = true;
        return 1;
    }
    return 0;
}

/**
 * 入口函数名白名单: 只允许标识符形态, 且拒绝能构造/执行代码的内建全局。
 * manifest 声明的 entry 只应是插件脚本自己定义的函数, 不该拿到 eval/Function 这类宿主能力。
 */
bool isSafeEntryName(const std::string &name)
{
    if (name.empty() || name.size() > 128) return false;
    for (size_t i = 0; i < name.size(); ++i) {
        const char c = name[i];
        const bool alpha = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_' || c == '$';
        const bool digit = (c >= '0' && c <= '9');
        if (i == 0 ? !alpha : !(alpha || digit)) return false;
    }
    static const char *kDenied[] = {
        "eval", "Function", "AsyncFunction", "GeneratorFunction", "AsyncGeneratorFunction",
        "globalThis", "host", "WebAssembly", "import", "Proxy", "Reflect",
    };
    for (const char *d : kDenied) {
        if (name == d) return false;
    }
    return true;
}

void clearJsException(JSContext *ctx)
{
    JSValue exc = JS_GetException(ctx);
    JS_FreeValue(ctx, exc);
}

std::string jsValueToStdString(JSContext *ctx, JSValueConst v)
{
    const char *s = JS_ToCString(ctx, v);
    if (!s) {
        // Symbol 等无法隐式转字符串的值会留下挂起异常, 清掉防止泄漏到常驻上下文的下一次调用
        clearJsException(ctx);
        return std::string();
    }
    std::string out(s);
    JS_FreeCString(ctx, s);
    return out;
}

std::string jsExceptionDescription(JSContext *ctx)
{
    JSValue exc = JS_GetException(ctx);
    std::string desc = jsValueToStdString(ctx, exc);
    JSValue stack = JS_GetPropertyStr(ctx, exc, "stack");
    if (JS_IsException(stack)) {
        clearJsException(ctx);
    } else if (!JS_IsUndefined(stack)) {
        const std::string st = jsValueToStdString(ctx, stack);
        if (!st.empty()) desc += "\n" + st;
    }
    JS_FreeValue(ctx, stack);
    JS_FreeValue(ctx, exc);
    return desc;
}

std::string jsErrorEnvelope(JSContext *ctx, const std::string &err)
{
    JSValue obj = JS_NewObject(ctx);
    JS_SetPropertyStr(ctx, obj, "ok", JS_FALSE);
    JS_SetPropertyStr(ctx, obj, "error", JS_NewString(ctx, err.c_str()));
    JSValue json = JS_JSONStringify(ctx, obj, JS_UNDEFINED, JS_UNDEFINED);
    std::string out = R"({"ok":false,"error":"script error"})";
    if (JS_IsException(json)) {
        clearJsException(ctx);
    } else if (!JS_IsUndefined(json)) {
        out = jsValueToStdString(ctx, json);
    }
    JS_FreeValue(ctx, json);
    JS_FreeValue(ctx, obj);
    return out;
}

JSValue jsHostInvoke(JSContext *ctx, JSValueConst, int argc, JSValueConst *argv)
{
    auto *sb = static_cast<JsSandbox *>(JS_GetContextOpaque(ctx));
    if (argc < 1 || !sb) return JS_ThrowTypeError(ctx, "host.invoke(method[, argsJson])");
    const std::string method = jsValueToStdString(ctx, argv[0]);
    std::string args = "{}";
    if (argc >= 2 && !JS_IsUndefined(argv[1])) {
        JSValue json = JS_JSONStringify(ctx, argv[1], JS_UNDEFINED, JS_UNDEFINED);
        if (JS_IsException(json)) {
            JS_FreeValue(ctx, json);
            // 循环引用 / BigInt 等不可序列化参数直接把 JS 异常抛给脚本捕获, 不拿空 "{}" 调宿主
            return JS_EXCEPTION;
        }
        if (!JS_IsUndefined(json)) {
            args = jsValueToStdString(ctx, json);
        }
        JS_FreeValue(ctx, json);
    }
    // invoker 只在注册表锁内拷贝; 本沙盒的 mu 由 eval/call 持有, 两把锁不同时持有
    reverie_plugin::HostInvoker invoker;
    {
        std::lock_guard<std::mutex> lock(g_jsRegistryMutex);
        invoker = g_hostInvoker;
    }
    if (!invoker) return JS_ThrowInternalError(ctx, "host bridge unavailable");
    // 中断 handler 在 JS 阻塞于宿主调用期间不生效: 超时后不再向上调用, 否则卡死的沙盒会一直占着线程
    if (sb->deadlineMs > 0 && nowMs() > sb->deadlineMs) {
        sb->timedOut = true;
        return JS_ThrowInternalError(ctx, "script timed out");
    }
    const std::string result = invoker(sb->pluginId, method, args);
    return JS_NewString(ctx, result.c_str());
}

JSValue jsHostLog(JSContext *ctx, JSValueConst, int argc, JSValueConst *argv)
{
    auto *sb = static_cast<JsSandbox *>(JS_GetContextOpaque(ctx));
    std::string msg;
    for (int i = 0; i < argc; ++i) {
        if (i) msg += " ";
        msg += jsValueToStdString(ctx, argv[i]);
    }
    reverie_plugin::HostInvoker invoker;
    {
        std::lock_guard<std::mutex> lock(g_jsRegistryMutex);
        invoker = g_hostInvoker;
    }
    if (invoker && sb) {
        invoker(sb->pluginId, "__log", msg);
    }
    return JS_UNDEFINED;
}

void jsInstallHostObject(JSContext *ctx)
{
    JSValue global = JS_GetGlobalObject(ctx);
    JSValue host = JS_NewObject(ctx);
    JS_SetPropertyStr(ctx, host, "invoke", JS_NewCFunction(ctx, jsHostInvoke, "invoke", 2));
    JS_SetPropertyStr(ctx, host, "log", JS_NewCFunction(ctx, jsHostLog, "log", 1));
    JS_SetPropertyStr(ctx, global, "host", host);

    // 提供标准 console.{log,info,warn,error} 全局对象, 复用宿主 __log 通道
    JSValue console = JS_NewObject(ctx);
    static const char *kConsoleMethods[] = {"log", "info", "warn", "error"};
    for (const char *name : kConsoleMethods) {
        JS_SetPropertyStr(ctx, console, name, JS_NewCFunction(ctx, jsHostLog, name, 1));
    }
    JS_SetPropertyStr(ctx, global, "console", console);

    JS_FreeValue(ctx, global);
}

/** 按句柄取沙盒 (只持注册表锁); 调用方再自行锁 sb->mu */
std::shared_ptr<JsSandbox> findSandbox(int64_t handle)
{
    std::lock_guard<std::mutex> lock(g_jsRegistryMutex);
    auto it = g_jsSandboxes.find(handle);
    return it == g_jsSandboxes.end() ? nullptr : it->second;
}

} // namespace

namespace reverie_plugin {

void jsSetHostInvoker(HostInvoker invoker)
{
    std::lock_guard<std::mutex> lock(g_jsRegistryMutex);
    g_hostInvoker = std::move(invoker);
}

int64_t jsCreate(const std::string &pluginId, uint64_t memoryLimit, uint64_t stackLimit)
{
    // 运行时与上下文在锁外创建 (互不依赖), 只在注册时短暂持锁
    JSRuntime *rt = JS_NewRuntime();
    if (!rt) return 0;
    JS_SetMemoryLimit(rt, static_cast<size_t>(memoryLimit));
    JS_SetMaxStackSize(rt, static_cast<size_t>(stackLimit));
    JSContext *ctx = JS_NewContext(rt);
    if (!ctx) {
        JS_FreeRuntime(rt);
        return 0;
    }
    auto sb = std::make_shared<JsSandbox>();
    sb->rt = rt;
    sb->ctx = ctx;
    sb->pluginId = pluginId;
    JS_SetContextOpaque(ctx, sb.get());
    JS_SetInterruptHandler(rt, jsInterruptHandler, sb.get());
    jsInstallHostObject(ctx);
    std::lock_guard<std::mutex> lock(g_jsRegistryMutex);
    const int64_t handle = g_jsNextHandle++;
    g_jsSandboxes[handle] = std::move(sb);
    return handle;
}

std::string jsEval(int64_t handle, const std::string &code, const std::string &filename, int64_t timeoutMs)
{
    std::shared_ptr<JsSandbox> sb = findSandbox(handle);
    if (!sb) return "invalid sandbox handle";
    std::lock_guard<std::mutex> sbLock(sb->mu);
    // 拿到沙盒锁后必须复检: destroy 可能先拿到锁并已释放 ctx/rt (shared_ptr 只保活结构体)
    if (!sb->ctx || !sb->rt) return "invalid sandbox handle";
    JS_UpdateStackTop(sb->rt);
    sb->timedOut = false;
    sb->deadlineMs = timeoutMs > 0 ? nowMs() + timeoutMs : 0;
    JSValue ret = JS_Eval(sb->ctx, code.c_str(), code.size(), filename.c_str(), JS_EVAL_TYPE_GLOBAL);
    sb->deadlineMs = 0;
    if (JS_IsException(ret)) {
        JS_FreeValue(sb->ctx, ret);
        if (sb->timedOut) {
            clearJsException(sb->ctx);
            return "script timed out";
        }
        return jsExceptionDescription(sb->ctx);
    }
    JS_FreeValue(sb->ctx, ret);
    JS_RunGC(sb->rt);
    return std::string();
}

std::string jsCall(int64_t handle, const std::string &fnName, const std::string &argsJson, int64_t timeoutMs)
{
    std::shared_ptr<JsSandbox> sb = findSandbox(handle);
    if (!sb) return R"({"ok":false,"error":"invalid sandbox handle"})";
    std::lock_guard<std::mutex> sbLock(sb->mu);
    if (!sb->ctx || !sb->rt) return R"({"ok":false,"error":"invalid sandbox handle"})";
    JS_UpdateStackTop(sb->rt);
    sb->timedOut = false;
    sb->deadlineMs = timeoutMs > 0 ? nowMs() + timeoutMs : 0;

    if (!isSafeEntryName(fnName)) {
        sb->deadlineMs = 0;
        return R"({"ok":false,"error":"entry function name not allowed"})";
    }

    JSValue global = JS_GetGlobalObject(sb->ctx);
    JSValue fn = JS_GetPropertyStr(sb->ctx, global, fnName.c_str());
    if (!JS_IsFunction(sb->ctx, fn)) {
        if (JS_IsException(fn)) clearJsException(sb->ctx);
        JS_FreeValue(sb->ctx, fn);
        JS_FreeValue(sb->ctx, global);
        sb->deadlineMs = 0;
        return R"({"ok":false,"error":"function not found: )" + fnName + R"("})";
    }
    JSValue arg = JS_ParseJSON(sb->ctx, argsJson.c_str(), argsJson.size(), "<args>");
    if (JS_IsException(arg)) {
        clearJsException(sb->ctx);
        JS_FreeValue(sb->ctx, fn);
        JS_FreeValue(sb->ctx, global);
        sb->deadlineMs = 0;
        return R"({"ok":false,"error":"invalid args json"})";
    }
    JSValue ret = JS_Call(sb->ctx, fn, global, 1, &arg);
    sb->deadlineMs = 0;
    JS_FreeValue(sb->ctx, arg);
    JS_FreeValue(sb->ctx, fn);
    JS_FreeValue(sb->ctx, global);
    if (JS_IsException(ret)) {
        JS_FreeValue(sb->ctx, ret);
        std::string err;
        if (sb->timedOut) {
            clearJsException(sb->ctx);
            err = "script timed out";
        } else {
            err = jsExceptionDescription(sb->ctx);
        }
        return jsErrorEnvelope(sb->ctx, err);
    }
    JSValue json = JS_JSONStringify(sb->ctx, ret, JS_UNDEFINED, JS_UNDEFINED);
    JS_FreeValue(sb->ctx, ret);
    if (JS_IsException(json)) {
        JS_FreeValue(sb->ctx, json);
        const std::string out = jsErrorEnvelope(sb->ctx, jsExceptionDescription(sb->ctx));
        JS_RunGC(sb->rt);
        return out;
    }
    // 函数显式或隐式返回 undefined (或函数/Symbol) 时 JS_JSONStringify 返回 JS_UNDEFINED: 按 null 收口成合法 JSON
    std::string value = "null";
    if (!JS_IsUndefined(json)) value = jsValueToStdString(sb->ctx, json);
    JS_FreeValue(sb->ctx, json);
    JS_RunGC(sb->rt);
    return R"({"ok":true,"value":)" + value + "}";
}

void jsDestroy(int64_t handle)
{
    std::shared_ptr<JsSandbox> sb;
    {
        std::lock_guard<std::mutex> lock(g_jsRegistryMutex);
        auto it = g_jsSandboxes.find(handle);
        if (it == g_jsSandboxes.end()) return;
        sb = std::move(it->second);
        g_jsSandboxes.erase(it);
    }
    // 先从表里摘掉 (新调用拿不到), 再等在途 eval/call 结束才真正释放
    std::lock_guard<std::mutex> sbLock(sb->mu);
    JS_FreeContext(sb->ctx);
    JS_FreeRuntime(sb->rt);
    sb->ctx = nullptr;
    sb->rt = nullptr;
}
} // namespace reverie_plugin
