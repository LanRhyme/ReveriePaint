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

} // namespace reverie_plugin