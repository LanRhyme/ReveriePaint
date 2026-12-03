/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * plugin_sandbox_test.cpp - 插件沙盒 host 单测 (QuickJS + wasm3, 不依赖 Krita/Android)
 *
 * 跑法: ./scripts/test_plugin_sandbox.sh
 * 重点: sample-wasm-invert 在 1080x1920 真实画布尺寸下必须通过 (内存自动扩容)
 */
#include "ReverieCorePlugin.h"

#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

static int g_failures = 0;

#define CHECK(cond, msg)                                                       \
    do {                                                                       \
        if (!(cond)) {                                                         \
            std::printf("FAIL: %s (%s:%d)\n", msg, __FILE__, __LINE__);        \
            ++g_failures;                                                      \
        }                                                                      \
    } while (0)

static std::vector<uint8_t> readFile(const char *path)
{
    FILE *f = std::fopen(path, "rb");
    if (!f) {
        std::printf("cannot open %s\n", path);
        std::exit(2);
    }
    std::fseek(f, 0, SEEK_END);
    const long n = std::ftell(f);
    std::fseek(f, 0, SEEK_SET);
    std::vector<uint8_t> buf(static_cast<size_t>(n));
    if (std::fread(buf.data(), 1, buf.size(), f) != buf.size()) std::exit(2);
    std::fclose(f);
    return buf;
}

static void testWasmRealCanvas()
{
    const auto wasm = readFile("plugin-samples/sample-wasm-invert/wasm/main.wasm");
    const int w = 1080, h = 1920;
    std::vector<uint8_t> px(static_cast<size_t>(w) * h * 4);
    for (size_t i = 0; i < px.size(); i += 4) {
        px[i + 0] = 10;  // R
        px[i + 1] = 20;  // G
        px[i + 2] = 30;  // B
        px[i + 3] = 128; // A 保留
    }
    const std::string err = reverie_plugin::wasmProcess(
        wasm.data(), wasm.size(), "process", px.data(), w, h, "{}", 16000000ull);
    CHECK(err.empty(), ("1080x1920 wasm process must succeed, got: " + err).c_str());
    CHECK(px[0] == 245 && px[1] == 235 && px[2] == 225, "rgb inverted");
    CHECK(px[3] == 128, "alpha preserved");
    const size_t last = px.size() - 4;
    CHECK(px[last] == 245 && px[last + 3] == 128, "last pixel inverted");
}

static void testWasmSmallAndBudget()
{
    const auto wasm = readFile("plugin-samples/sample-wasm-invert/wasm/main.wasm");
    uint8_t px[16] = {1, 2, 3, 255, 4, 5, 6, 255, 7, 8, 9, 255, 10, 11, 12, 255};
    std::string err = reverie_plugin::wasmProcess(
        wasm.data(), wasm.size(), "process", px, 2, 2, "{\"k\":1}", 16000000ull);
    CHECK(err.empty(), "2x2 wasm process");
    CHECK(px[0] == 254 && px[3] == 255, "2x2 invert");

    std::vector<uint8_t> big(static_cast<size_t>(64) * 64 * 4);
    err = reverie_plugin::wasmProcess(
        wasm.data(), wasm.size(), "process", big.data(), 64, 64, "{}", 100ull);
    CHECK(err == "pixel budget exceeded", "pixel budget enforced");

    err = reverie_plugin::wasmProcess(
        wasm.data(), wasm.size(), "missing_fn", px, 2, 2, "{}", 16000000ull);
    CHECK(!err.empty(), "missing entry reported");
}

static void testJsCallAndHost()
{
    reverie_plugin::jsSetHostInvoker(
        [](const std::string &pluginId, const std::string &method, const std::string &args) {
            if (pluginId != "test.plugin") return std::string("{\"ok\":false,\"error\":\"bad id\"}");
            if (method == "echo") return "{\"ok\":true,\"value\":" + args + "}";
            return std::string("{\"ok\":false,\"error\":\"unknown\"}");
        });
    const int64_t h = reverie_plugin::jsCreate("test.plugin", 8ull * 1024 * 1024, 512 * 1024);
    CHECK(h != 0, "js create");
    std::string err = reverie_plugin::jsEval(
        h,
        "function main(p) { const e = JSON.parse(host.invoke('echo', {n: p.a + p.b}));"
        "  return {sum: p.a + p.b, echoed: e.value.n}; }",
        "test.js", 2000);
    CHECK(err.empty(), ("js eval: " + err).c_str());
    const std::string result = reverie_plugin::jsCall(h, "main", "{\"a\":1,\"b\":2}", 2000);
    CHECK(result.find("\"ok\":true") != std::string::npos, "js call ok");
    CHECK(result.find("\"sum\":3") != std::string::npos, "js sum");
    CHECK(result.find("\"echoed\":3") != std::string::npos, "host bridge roundtrip");
    const std::string missing = reverie_plugin::jsCall(h, "nope", "{}", 2000);
    CHECK(missing.find("\"ok\":false") != std::string::npos, "missing fn envelope");
    reverie_plugin::jsDestroy(h);
}

static void testJsTimeoutAndMemory()
{
    const int64_t h = reverie_plugin::jsCreate("test.timeout", 1024 * 1024, 256 * 1024);
    CHECK(h != 0, "js create for timeout");
    const std::string err = reverie_plugin::jsEval(h, "while (true) {}", "loop.js", 200);
    CHECK(err.find("timed out") != std::string::npos, ("interrupt timeout: " + err).c_str());
    // 超时后沙盒仍可用 (中断只终止当次求值)
    const std::string ok = reverie_plugin::jsEval(h, "var x = 1;", "ok.js", 1000);
    CHECK(ok.empty(), "sandbox reusable after timeout");
    const std::string mem = reverie_plugin::jsEval(
        h, "var s = 'x'; for (var i = 0; i < 40; i++) { s = s + s; }", "mem.js", 3000);
    CHECK(!mem.empty(), "memory limit enforced");
    reverie_plugin::jsDestroy(h);
}

int main()
{
    testWasmRealCanvas();
    testWasmSmallAndBudget();
    testJsCallAndHost();
    testJsTimeoutAndMemory();
    if (g_failures == 0) {
        std::printf("plugin sandbox host tests: ALL PASS\n");
        return 0;
    }
    std::printf("plugin sandbox host tests: %d FAILURES\n", g_failures);
    return 1;
}