/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * ReverieCorePlugin.h - 插件沙盒运行时接口 (QuickJS / WASM, 与 Krita 文档状态解耦)
 *
 * 沙盒不触碰 KisImage: 所有文档读写经 HostInvoker 回 Java 侧, 由 ViewModel 引擎线程串行派发
 */
#pragma once

#include <cstdint>
#include <functional>
#include <string>

namespace reverie_plugin {

/** 宿主桥: (pluginId, method, argsJson) -> resultJson; 由 JNI 层注入 (向上调用 Java) */
using HostInvoker = std::function<std::string(const std::string &, const std::string &, const std::string &)>;

void jsSetHostInvoker(HostInvoker invoker);

/** 创建独立 QuickJS 运行时 (内存/栈上限); 返回 handle, 0 = 失败 */
int64_t jsCreate(const std::string &pluginId, uint64_t memoryLimit, uint64_t stackLimit);

/** 执行全局脚本; 返回空串 = 成功, 否则错误描述 (超时/异常/内存) */
std::string jsEval(int64_t handle, const std::string &code, const std::string &filename, int64_t timeoutMs);

/** 调用全局函数 fnName(argsJsonObject); 返回 JSON 信封 {"ok":bool,"value":...|"error":...} */
std::string jsCall(int64_t handle, const std::string &fnName, const std::string &argsJson, int64_t timeoutMs);

void jsDestroy(int64_t handle);

/**
 * Phase 4: WASM 像素算法沙盒 (wasm3 解释器, 无 JIT)
 *
 * 模块约定: 导出 memory 与 `process(w:i32, h:i32, paramsOffset:i32, paramsLen:i32) -> i32`;
 * 宿主把直通 RGBA 像素写入 memory 偏移 0, params JSON 紧随其后; 模块原地处理, 返回 0 = 成功。
 * 像素预算 maxPixels 与运行时内存上限防 OOM; 返回空串 = 成功, 否则错误描述
 */
std::string wasmProcess(const uint8_t *wasmBytes, size_t wasmLen, const std::string &entryFunc,
                        uint8_t *rgba, int w, int h, const std::string &paramsJson, uint64_t maxPixels);

/**
 * 单次 wasmProcess 的阶段耗时 (纳秒); 仅供 host 基准/诊断
 * setup = envNs + runtimeNs + parseNs + loadNs + growNs; run = copyInNs + callNs + readbackNs
 * 正式路径 (wasmProcess) 传空指针: 阶段数据写入栈上占位结构, 只多几次 steady_clock 取样 (~0.2µs/次调用)
 */
struct WasmPhaseTimings {
    uint64_t envNs = 0;      // 取得 IM3Environment (新建或池中取出)
    uint64_t runtimeNs = 0;  // m3_NewRuntime
    uint64_t parseNs = 0;    // m3_ParseModule
    uint64_t loadNs = 0;     // m3_LoadModule
    uint64_t growNs = 0;     // 线性内存扩容 + 重新取指针
    uint64_t copyInNs = 0;   // 像素/参数拷入线性内存
    uint64_t callNs = 0;     // m3_CallV + m3_GetResultsV
    uint64_t readbackNs = 0; // 回读像素
    uint64_t teardownNs = 0; // m3_FreeRuntime + 归还/释放 env
};

/** 与 wasmProcess 完全同路径, 额外把阶段耗时写入 timings (可为空指针) */
std::string wasmProcessTimed(const uint8_t *wasmBytes, size_t wasmLen, const std::string &entryFunc,
                             uint8_t *rgba, int w, int h, const std::string &paramsJson, uint64_t maxPixels,
                             WasmPhaseTimings *timings);

/**
 * IM3Environment 进程级复用开关 (默认开): 关闭后每次调用都新建/销毁 env,
 * 仅供基准对照与极端排障; 两种模式对外行为 (返回值/错误串/内存上限) 完全一致
 */
void wasmSetEnvReuse(bool enabled);

/** 释放池中缓存的 IM3Environment (进程收尾/测试清理用) */
void wasmReleaseEnvPool();

} // namespace reverie_plugin