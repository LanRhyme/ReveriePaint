/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

/* ============================================================
 * ReverieCorePlugin.cpp - 插件系统引擎域
 *
 * Phase 2: Shader 滤镜像素桥。宿主侧 GLES 运行时负责编译/执行插件 fragment shader,
 * 引擎只负责像素出入与选区混合/投影刷新, 会话生命周期复用滤镜三步协议
 * (beginFilterPreviewMulti 备份 -> pluginShaderWritePreview 预览 -> commitFilterMulti 单步撤销)
 *
 * 像素格式约定: 设备内存为直通 BGRA; 与 GL 交换一律直通 RGBA (R/B 互换, 无预乘数学)
 * ============================================================ */
#include "ReverieCoreInternal.h"

bool ReverieCore::pluginShaderReadSource(int index, quint8 *rgbaOut, int w, int h)
{
    if (!rgbaOut || w <= 0 || h <= 0) return false;
    if (w != m_docWidth || h != m_docHeight) return false;
    if (index < 0 || index >= m_layers.size()) return false;

    KisPaintDeviceSP backup = findFilterBackup(index);
    KisPaintDeviceSP src = backup ? backup : layerPaintDeviceFor(m_layers[index]);
    if (!src) return false;

    ensureFilterBuffers(w, h);
    quint8 *orig = m_filterOrigBuffer.data();
    if (!orig) return false;
    src->readBytes(orig, 0, 0, w, h);
    blitBgraToRgbaFast(orig, w * 4, rgbaOut, w * 4, w, h);
    return true;
}

bool ReverieCore::pluginShaderWritePreview(const QVector<int> &indices, const quint8 *rgbaIn, int w, int h)
{
    if (!rgbaIn || w <= 0 || h <= 0) return false;
    if (w != m_docWidth || h != m_docHeight) return false;
    if (m_filterBackups.isEmpty()) return false;

    ensureFilterBuffers(w, h);
    quint8 *work = m_filterWorkBuffer.data();
    quint8 *orig = m_filterOrigBuffer.data();
    if (!work || !orig) return false;

    bool any = false;
    for (int index : indices) {
        if (!isLayerEditable(index) || !collabCanEditLayerIndex(index)) continue;
        KisPaintDeviceSP dev = layerPaintDeviceFor(m_layers[index]);
        KisPaintDeviceSP backup = findFilterBackup(index);
        if (!dev || !backup) continue;

        // 每层重新从 shader 结果转换, 避免上一层的选区混合污染 work 缓冲
        blitBgraToRgbaFast(rgbaIn, w * 4, work, w * 4, w, h);
        QImage img(work, w, h, w * 4, QImage::Format_ARGB32_Premultiplied);
        backup->readBytes(orig, 0, 0, w, h);
        const QImage origImg(orig, w, h, w * 4, QImage::Format_ARGB32_Premultiplied);
        if (hasSelection()) {
            blendWithSelectionMask(img, origImg, m_selection, 0, 0, w, h);
        }
        dev->writeBytes(img.constBits(), 0, 0, w, h);
        dev->setDirty(QRect(0, 0, w, h));
        any = true;
    }
    if (!any) return false;
    recompositeProjection();
    markDirty();
    return true;
}

/* ============================================================
 * Phase 3: QuickJS 脚本沙盒
 *
 * 每个插件脚本一个独立 JSRuntime/JSContext: 内存上限 (JS_SetMemoryLimit) +
 * 栈上限 (JS_SetMaxStackSize) + 中断handler 超时 (JS_SetInterruptHandler)。
 * 沙盒内唯一对外通道是 host.invoke(method, argsJson) → HostInvoker → Java 白名单 API。
 * 不向沙盒暴露任何文件系统/网络/eval 之外的能力 (不链接 quickjs-libc)。
 * ============================================================ */
#include "ReverieCorePlugin.h"
#include <quickjs.h>
#include <chrono>
#include <mutex>
#include <unordered_map>

namespace {

struct JsSandbox {
    JSRuntime *rt = nullptr;
    JSContext *ctx = nullptr;
    std::string pluginId;
    int64_t deadlineMs = 0;
    bool timedOut = false;
};

std::mutex g_jsMutex;
std::unordered_map<int64_t, JsSandbox *> g_jsSandboxes;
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

std::string jsValueToStdString(JSContext *ctx, JSValueConst v)
{
    const char *s = JS_ToCString(ctx, v);
    if (!s) return std::string();
    std::string out(s);
    JS_FreeCString(ctx, s);
    return out;
}

std::string jsExceptionDescription(JSContext *ctx)
{
    JSValue exc = JS_GetException(ctx);
    std::string desc = jsValueToStdString(ctx, exc);
    JSValue stack = JS_GetPropertyStr(ctx, exc, "stack");
    if (!JS_IsUndefined(stack)) {
        const std::string st = jsValueToStdString(ctx, stack);
        if (!st.empty()) desc += "\n" + st;
    }
    JS_FreeValue(ctx, stack);
    JS_FreeValue(ctx, exc);
    return desc;
}

JSValue jsHostInvoke(JSContext *ctx, JSValueConst, int argc, JSValueConst *argv)
{
    auto *sb = static_cast<JsSandbox *>(JS_GetContextOpaque(ctx));
    if (argc < 1 || !sb) return JS_ThrowTypeError(ctx, "host.invoke(method[, argsJson])");
    const std::string method = jsValueToStdString(ctx, argv[0]);
    std::string args = "{}";
    if (argc >= 2) {
        JSValue json = JS_JSONStringify(ctx, argv[1], JS_UNDEFINED, JS_UNDEFINED);
        if (!JS_IsException(json)) {
            args = jsValueToStdString(ctx, json);
        }
        JS_FreeValue(ctx, json);
    }
    if (!g_hostInvoker) return JS_ThrowInternalError(ctx, "host bridge unavailable");
    const std::string result = g_hostInvoker(sb->pluginId, method, args);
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
    if (g_hostInvoker && sb) {
        g_hostInvoker(sb->pluginId, "__log", msg);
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
    JS_FreeValue(ctx, global);
}

} // namespace

namespace reverie_plugin {

void jsSetHostInvoker(HostInvoker invoker)
{
    std::lock_guard<std::mutex> lock(g_jsMutex);
    g_hostInvoker = std::move(invoker);
}

int64_t jsCreate(const std::string &pluginId, uint64_t memoryLimit, uint64_t stackLimit)
{
    std::lock_guard<std::mutex> lock(g_jsMutex);
    JSRuntime *rt = JS_NewRuntime();
    if (!rt) return 0;
    JS_SetMemoryLimit(rt, static_cast<size_t>(memoryLimit));
    JS_SetMaxStackSize(rt, static_cast<size_t>(stackLimit));
    JSContext *ctx = JS_NewContext(rt);
    if (!ctx) {
        JS_FreeRuntime(rt);
        return 0;
    }
    auto *sb = new JsSandbox();
    sb->rt = rt;
    sb->ctx = ctx;
    sb->pluginId = pluginId;
    JS_SetContextOpaque(ctx, sb);
    JS_SetInterruptHandler(rt, jsInterruptHandler, sb);
    jsInstallHostObject(ctx);
    const int64_t handle = g_jsNextHandle++;
    g_jsSandboxes[handle] = sb;
    return handle;
}

std::string jsEval(int64_t handle, const std::string &code, const std::string &filename, int64_t timeoutMs)
{
    std::lock_guard<std::mutex> lock(g_jsMutex);
    auto it = g_jsSandboxes.find(handle);
    if (it == g_jsSandboxes.end()) return "invalid sandbox handle";
    JsSandbox *sb = it->second;
    sb->timedOut = false;
    sb->deadlineMs = timeoutMs > 0 ? nowMs() + timeoutMs : 0;
    JSValue ret = JS_Eval(sb->ctx, code.c_str(), code.size(), filename.c_str(), JS_EVAL_TYPE_GLOBAL);
    sb->deadlineMs = 0;
    if (JS_IsException(ret)) {
        JS_FreeValue(sb->ctx, ret);
        if (sb->timedOut) return "script timed out";
        return jsExceptionDescription(sb->ctx);
    }
    JS_FreeValue(sb->ctx, ret);
    JS_RunGC(sb->rt);
    return std::string();
}

std::string jsCall(int64_t handle, const std::string &fnName, const std::string &argsJson, int64_t timeoutMs)
{
    std::lock_guard<std::mutex> lock(g_jsMutex);
    auto it = g_jsSandboxes.find(handle);
    if (it == g_jsSandboxes.end()) return R"({"ok":false,"error":"invalid sandbox handle"})";
    JsSandbox *sb = it->second;
    sb->timedOut = false;
    sb->deadlineMs = timeoutMs > 0 ? nowMs() + timeoutMs : 0;

    JSValue global = JS_GetGlobalObject(sb->ctx);
    JSValue fn = JS_GetPropertyStr(sb->ctx, global, fnName.c_str());
    if (!JS_IsFunction(sb->ctx, fn)) {
        JS_FreeValue(sb->ctx, fn);
        JS_FreeValue(sb->ctx, global);
        sb->deadlineMs = 0;
        return R"({"ok":false,"error":"function not found: )" + fnName + R"("})";
    }
    JSValue arg = JS_ParseJSON(sb->ctx, argsJson.c_str(), argsJson.size(), "<args>");
    if (JS_IsException(arg)) {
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
        const std::string err = sb->timedOut ? "script timed out" : jsExceptionDescription(sb->ctx);
        JSValue obj = JS_NewObject(sb->ctx);
        JS_SetPropertyStr(sb->ctx, obj, "ok", JS_FALSE);
        JS_SetPropertyStr(sb->ctx, obj, "error", JS_NewString(sb->ctx, err.c_str()));
        JSValue json = JS_JSONStringify(sb->ctx, obj, JS_UNDEFINED, JS_UNDEFINED);
        const std::string out = jsValueToStdString(sb->ctx, json);
        JS_FreeValue(sb->ctx, json);
        JS_FreeValue(sb->ctx, obj);
        return out;
    }
    JSValue json = JS_JSONStringify(sb->ctx, ret, JS_UNDEFINED, JS_UNDEFINED);
    JS_FreeValue(sb->ctx, ret);
    std::string value = "null";
    if (!JS_IsException(json)) value = jsValueToStdString(sb->ctx, json);
    JS_FreeValue(sb->ctx, json);
    JS_RunGC(sb->rt);
    return R"({"ok":true,"value":)" + value + "}";
}

void jsDestroy(int64_t handle)
{
    std::lock_guard<std::mutex> lock(g_jsMutex);
    auto it = g_jsSandboxes.find(handle);
    if (it == g_jsSandboxes.end()) return;
    JsSandbox *sb = it->second;
    g_jsSandboxes.erase(it);
    JS_FreeContext(sb->ctx);
    JS_FreeRuntime(sb->rt);
    delete sb;
}

/* ============================================================
 * Phase 4: WASM 像素算法沙盒 (wasm3 纯解释器, 无 JIT / 无 W^X 问题)
 *
 * 调用方 (Kotlin 专用 wasm 工作线程) 串行调用; 像素预算 + 运行时内存上限防 OOM。
 * 注意: wasm3 无指令 fuel 机制, 死循环模块会占住该工作线程 (宿主 UI/引擎不受影响),
 * Kotlin 侧有界等待超时后隔离标记该插件, 见 docs/PLUGIN-SYSTEM.md 安全边界
 * ============================================================ */
#include <wasm3.h>
#include <cstring>

namespace {
constexpr uint64_t kWasmRuntimeMemoryLimit = 64ull * 1024 * 1024;
constexpr uint32_t kWasmStackSize = 512 * 1024;
} // namespace

std::string wasmProcess(const uint8_t *wasmBytes, size_t wasmLen, const std::string &entryFunc,
                        uint8_t *rgba, int w, int h, const std::string &paramsJson, uint64_t maxPixels)
{
    if (!wasmBytes || wasmLen == 0 || !rgba || w <= 0 || h <= 0) return "invalid wasm input";
    const uint64_t pixels = static_cast<uint64_t>(w) * h;
    if (pixels > maxPixels) return "pixel budget exceeded";
    const size_t pixelBytes = static_cast<size_t>(pixels) * 4;
    if (pixelBytes + paramsJson.size() > kWasmRuntimeMemoryLimit) return "payload exceeds memory limit";

    IM3Environment env = m3_NewEnvironment();
    if (!env) return "cannot create wasm environment";
    IM3Runtime runtime = m3_NewRuntime(env, kWasmStackSize, nullptr);
    if (!runtime) {
        m3_FreeEnvironment(env);
        return "cannot create wasm runtime";
    }
    std::string error;
    do {
        IM3Module module = nullptr;
        M3Result r = m3_ParseModule(env, &module, wasmBytes, static_cast<uint32_t>(wasmLen));
        if (r) {
            error = std::string("parse: ") + r;
            break;
        }
        r = m3_LoadModule(runtime, module);
        if (r) {
            error = std::string("load: ") + r;
            break;
        }
        uint32_t memSize = 0;
        uint8_t *mem = m3_GetMemory(runtime, &memSize, 0);
        if (!mem) {
            error = "module must export memory";
            break;
        }
        if (static_cast<uint64_t>(memSize) < pixelBytes + paramsJson.size()) {
            error = "module memory too small for pixel buffer";
            break;
        }
        IM3Function fn = nullptr;
        r = m3_FindFunction(&fn, runtime, entryFunc.c_str());
        if (r || !fn) {
            error = std::string("entry function not found: ") + entryFunc;
            break;
        }
        std::memcpy(mem, rgba, pixelBytes);
        if (!paramsJson.empty()) {
            std::memcpy(mem + pixelBytes, paramsJson.data(), paramsJson.size());
        }
        r = m3_CallV(fn, static_cast<uint32_t>(w), static_cast<uint32_t>(h),
                     static_cast<uint32_t>(pixelBytes), static_cast<uint32_t>(paramsJson.size()));
        if (r) {
            error = std::string("trap: ") + r;
            break;
        }
        uint32_t ret = 1;
        r = m3_GetResultsV(fn, &ret);
        if (r) {
            error = std::string("result: ") + r;
            break;
        }
        if (ret != 0) {
            error = "module returned error code " + std::to_string(ret);
            break;
        }
        std::memcpy(rgba, mem, pixelBytes);
    } while (false);
    m3_FreeRuntime(runtime);
    m3_FreeEnvironment(env);
    return error;
}

} // namespace reverie_plugin