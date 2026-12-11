/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

/* ============================================================
 * ReverieCorePluginWasm.cpp - WASM 像素沙盒 (与 Krita 解耦, 可 host 单测)
 * ============================================================ */
#include "ReverieCorePlugin.h"
#include <wasm3.h>
#include <atomic>
#include <chrono>
#include <cstring>
#include <mutex>
#include <vector>
#include "m3_env.h" // ResizeMemory: wasm3 0.5.0 未公开导出, 用内部头扩容

namespace reverie_plugin {
namespace {
constexpr uint64_t kWasmRuntimeMemoryLimit = 64ull * 1024 * 1024;
constexpr uint32_t kWasmStackSize = 512 * 1024;

// ---------------------------------------------------------------------------
// IM3Environment 进程级复用池
//
// env 本身不持有任何模块/实例状态: 只有 FuncType 去重表与"已释放代码页"回收链表
// (m3_FreeRuntime 把代码页还给 env, 下一次编译直接复用, 省掉 malloc/free)。
// 复用 env 不改变 "每次调用都是全新 runtime + 全新模块实例" 的语义。
// 池用互斥保护且每次调用独占一个 env, 因此多线程并发调用仍然互不干扰。
// ---------------------------------------------------------------------------
constexpr size_t kEnvPoolMax = 4;
std::mutex g_envMutex;
std::vector<IM3Environment> g_envPool;
std::atomic<bool> g_envReuse{true};

IM3Environment acquireEnv()
{
    if (!g_envReuse.load(std::memory_order_relaxed)) return m3_NewEnvironment();
    std::lock_guard<std::mutex> lock(g_envMutex);
    if (!g_envPool.empty()) {
        IM3Environment env = g_envPool.back();
        g_envPool.pop_back();
        return env;
    }
    return m3_NewEnvironment();
}

void releaseEnv(IM3Environment env)
{
    if (!env) return;
    if (!g_envReuse.load(std::memory_order_relaxed)) {
        m3_FreeEnvironment(env);
        return;
    }
    IM3Environment overflow = nullptr;
    {
        std::lock_guard<std::mutex> lock(g_envMutex);
        if (g_envPool.size() < kEnvPoolMax) {
            g_envPool.push_back(env);
            return;
        }
        overflow = env;
    }
    m3_FreeEnvironment(overflow); // 池满: 锁外释放 (该 env 已从池中摘除, 无共享)
}

using Clock = std::chrono::steady_clock;

inline uint64_t elapsedNs(Clock::time_point from, Clock::time_point to)
{
    return static_cast<uint64_t>(std::chrono::duration_cast<std::chrono::nanoseconds>(to - from).count());
}

/** 错误串拼接: 单次分配, 不产生临时 std::string */
inline std::string prefixedError(const char *prefix, const char *detail)
{
    std::string e;
    e.reserve(std::strlen(prefix) + std::strlen(detail));
    e.append(prefix).append(detail);
    return e;
}

std::string runWasm(const uint8_t *wasmBytes, size_t wasmLen, const std::string &entryFunc, uint8_t *rgba, int w,
                    int h, const std::string &paramsJson, uint64_t maxPixels, WasmPhaseTimings *timings)
{
    if (!wasmBytes || wasmLen == 0 || !rgba || w <= 0 || h <= 0) return "invalid wasm input";
    const uint64_t pixels = static_cast<uint64_t>(w) * h;
    // 宿主预算经 JNI jlong 传入, 0/负值会溢出成巨大值: 归一化到硬上限, 不能绕过预算检查
    constexpr uint64_t kWasmMaxPixels = kWasmRuntimeMemoryLimit / 4;
    const uint64_t budget = (maxPixels == 0 || maxPixels > kWasmMaxPixels) ? kWasmMaxPixels : maxPixels;
    if (pixels > budget) return "pixel budget exceeded";
    const size_t pixelBytes = static_cast<size_t>(pixels) * 4;
    if (pixelBytes + paramsJson.size() > kWasmRuntimeMemoryLimit) return "payload exceeds memory limit";

    WasmPhaseTimings local; // timings 为空时也用它占位, 采样开销仅在置位时发生
    WasmPhaseTimings &tm = timings ? *timings : local;
    tm = WasmPhaseTimings();

    const Clock::time_point t0 = Clock::now();
    IM3Environment env = acquireEnv();
    if (!env) return "cannot create wasm environment";
    const Clock::time_point tEnv = Clock::now();
    IM3Runtime runtime = m3_NewRuntime(env, kWasmStackSize, nullptr);
    if (!runtime) {
        releaseEnv(env);
        return "cannot create wasm runtime";
    }
    // 宿主侧硬上限: 模块自身 memory.grow 与宿主扩容都不得越过 (防 OOM)
    runtime->memoryLimit = static_cast<u32>(kWasmRuntimeMemoryLimit);
    const Clock::time_point tRuntime = Clock::now();
    tm.envNs = elapsedNs(t0, tEnv);
    tm.runtimeNs = elapsedNs(tEnv, tRuntime);

    std::string error;
    do {
        IM3Module module = nullptr;
        M3Result r = m3_ParseModule(env, &module, wasmBytes, static_cast<uint32_t>(wasmLen));
        const Clock::time_point tParse = Clock::now();
        tm.parseNs = elapsedNs(tRuntime, tParse);
        if (r) {
            error = prefixedError("parse: ", r);
            break;
        }
        r = m3_LoadModule(runtime, module);
        const Clock::time_point tLoad = Clock::now();
        tm.loadNs = elapsedNs(tParse, tLoad);
        if (r) {
            m3_FreeModule(module); // 加载失败时模块不归 runtime 所有, 不释放会每帧泄漏一次
            error = prefixedError("load: ", r);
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
        const Clock::time_point tGrowStart = Clock::now();
        const uint64_t needed = pixelBytes + paramsJson.size();
        if (static_cast<uint64_t>(memSize) < needed) {
            const uint64_t pages = (needed + 65535ull) / 65536ull;
            if (pages * 65536ull > kWasmRuntimeMemoryLimit) {
                error = "pixel buffer exceeds wasm memory limit";
                break;
            }
            r = ResizeMemory(runtime, static_cast<u32>(pages));
            if (r) {
                error = prefixedError("memory grow: ", r);
                break;
            }
            mem = m3_GetMemory(runtime, &memSize, 0); // 扩容会 realloc: 必须重新取指针
            if (!mem || static_cast<uint64_t>(memSize) < needed) {
                error = "module memory too small after grow";
                break;
            }
        }
        const Clock::time_point tGrowEnd = Clock::now();
        tm.growNs = elapsedNs(tGrowStart, tGrowEnd);

        IM3Function fn = nullptr;
        r = m3_FindFunction(&fn, runtime, entryFunc.c_str());
        if (r || !fn) {
            error = "entry function not found: " + entryFunc;
            break;
        }
        std::memcpy(mem, rgba, pixelBytes);
        if (!paramsJson.empty()) {
            std::memcpy(mem + pixelBytes, paramsJson.data(), paramsJson.size());
        }
        const Clock::time_point tCopyIn = Clock::now();
        tm.copyInNs = elapsedNs(tGrowEnd, tCopyIn);

        r = m3_CallV(fn, static_cast<uint32_t>(w), static_cast<uint32_t>(h),
                     static_cast<uint32_t>(pixelBytes), static_cast<uint32_t>(paramsJson.size()));
        if (r) {
            error = prefixedError("trap: ", r);
            break;
        }
        uint32_t ret = 1;
        r = m3_GetResultsV(fn, &ret);
        if (r) {
            error = prefixedError("result: ", r);
            break;
        }
        if (ret != 0) {
            error = "module returned error code " + std::to_string(ret);
            break;
        }
        const Clock::time_point tCall = Clock::now();
        tm.callNs = elapsedNs(tCopyIn, tCall);

        // 模块在 process() 内执行 memory.grow 会 realloc 移动线性内存: 回读前必须重新取指针,
        // 否则 memcpy 读的是已释放的旧缓冲区 (use-after-free)
        uint32_t outMemSize = 0;
        uint8_t *outMem = m3_GetMemory(runtime, &outMemSize, 0);
        if (!outMem || static_cast<uint64_t>(outMemSize) < pixelBytes) {
            error = "module memory too small after call";
            break;
        }
        std::memcpy(rgba, outMem, pixelBytes);
        const Clock::time_point tReadback = Clock::now();
        tm.readbackNs = elapsedNs(tCall, tReadback);
    } while (false);

    const Clock::time_point tTeardown = Clock::now();
    m3_FreeRuntime(runtime);
    releaseEnv(env);
    tm.teardownNs = elapsedNs(tTeardown, Clock::now());
    return error;
}

} // namespace

std::string wasmProcess(const uint8_t *wasmBytes, size_t wasmLen, const std::string &entryFunc, uint8_t *rgba, int w,
                        int h, const std::string &paramsJson, uint64_t maxPixels)
{
    return runWasm(wasmBytes, wasmLen, entryFunc, rgba, w, h, paramsJson, maxPixels, nullptr);
}

std::string wasmProcessTimed(const uint8_t *wasmBytes, size_t wasmLen, const std::string &entryFunc, uint8_t *rgba,
                             int w, int h, const std::string &paramsJson, uint64_t maxPixels,
                             WasmPhaseTimings *timings)
{
    return runWasm(wasmBytes, wasmLen, entryFunc, rgba, w, h, paramsJson, maxPixels, timings);
}

void wasmReleaseEnvPool()
{
    std::vector<IM3Environment> drained;
    {
        std::lock_guard<std::mutex> lock(g_envMutex);
        drained.swap(g_envPool);
    }
    for (IM3Environment env : drained) m3_FreeEnvironment(env);
}

void wasmSetEnvReuse(bool enabled)
{
    g_envReuse.store(enabled, std::memory_order_relaxed);
}

} // namespace reverie_plugin
