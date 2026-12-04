/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

/* ============================================================
 * ReverieCorePluginWasm.cpp - WASM 像素沙盒 (与 Krita 解耦, 可 host 单测)
 * ============================================================ */
#include "ReverieCorePlugin.h"
#include <wasm3.h>
#include <cstring>
#include "m3_env.h" // ResizeMemory: wasm3 0.5.0 未公开导出, 用内部头扩容

namespace reverie_plugin {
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
    // 宿主侧硬上限: 模块自身 memory.grow 与宿主扩容都不得越过 (防 OOM)
    runtime->memoryLimit = static_cast<u32>(kWasmRuntimeMemoryLimit);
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
        // 模块初始内存通常仅 1~2 页 (64KB/页), 装不下整幅像素缓冲:
        // 按所需字节计算页数并扩容 (ResizeMemory 为总页数语义, 保留旧内容),
        // 页数上限受 kWasmRuntimeMemoryLimit 约束, 超限优雅报错而非 OOM
        const uint64_t needed = pixelBytes + paramsJson.size();
        if (static_cast<uint64_t>(memSize) < needed) {
            const uint64_t pages = (needed + 65535ull) / 65536ull;
            if (pages * 65536ull > kWasmRuntimeMemoryLimit) {
                error = "pixel buffer exceeds wasm memory limit";
                break;
            }
            r = ResizeMemory(runtime, static_cast<u32>(pages));
            if (r) {
                error = std::string("memory grow: ") + r;
                break;
            }
            mem = m3_GetMemory(runtime, &memSize, 0);
            if (!mem || static_cast<uint64_t>(memSize) < needed) {
                error = "module memory too small after grow";
                break;
            }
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
