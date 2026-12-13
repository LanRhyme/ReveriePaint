/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * plugin_sandbox_test.cpp - 插件沙盒 host 单测 (QuickJS + wasm3, 不依赖 Krita/Android)
 *
 * 跑法: ./scripts/test_plugin_sandbox.sh
 * 重点: sample-wasm-invert 在 1080x1920 真实画布尺寸下必须通过 (内存自动扩容)
 */
#include "ReverieCorePlugin.h"

#include <atomic>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <thread>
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

    err = reverie_plugin::jsEval(
        h,
        "function retUndefined() {}"
        "function retCyclic() { const a = {}; a.self = a; return a; }"
        "function badHostArg() { host.invoke('echo', 1n); }"
        "function logSym() { host.log(Symbol('s')); return 42; }",
        "edge.js", 2000);
    CHECK(err.empty(), ("js edge eval: " + err).c_str());

    const std::string undefRes = reverie_plugin::jsCall(h, "retUndefined", "{}", 2000);
    CHECK(undefRes == R"({"ok":true,"value":null})", ("undefined must yield valid null envelope, got: " + undefRes).c_str());

    const std::string badArgsRes = reverie_plugin::jsCall(h, "main", "{bad json", 2000);
    CHECK(badArgsRes.find("\"ok\":false") != std::string::npos, "invalid args json fails");

    const std::string cyclicRes = reverie_plugin::jsCall(h, "retCyclic", "{}", 2000);
    CHECK(cyclicRes.find("\"ok\":false") != std::string::npos, ("cyclic return must yield error envelope, got: " + cyclicRes).c_str());

    const std::string hostArgRes = reverie_plugin::jsCall(h, "badHostArg", "{}", 2000);
    CHECK(hostArgRes.find("\"ok\":false") != std::string::npos, ("unserializable host args must error, got: " + hostArgRes).c_str());

    const std::string afterErr = reverie_plugin::jsCall(h, "logSym", "{}", 2000);
    CHECK(afterErr == R"({"ok":true,"value":42})", ("persistent ctx must stay clean after exceptions, got: " + afterErr).c_str());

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

/** 沙盒之间不得互相阻塞: 一个沙盒在跑长任务时, 另一个沙盒的创建/求值/销毁必须立即可用 */
static void testJsSandboxesDoNotBlockEachOther()
{
    // 由 JS 侧打点确认真的进入死循环后再计时, 否则慢机器上会"假通过" (测不出隔离性)
    std::atomic<bool> started{false};
    reverie_plugin::jsSetHostInvoker(
        [&started](const std::string &, const std::string &method, const std::string &args) {
            if (method == "__log" && args.find("busy-start") != std::string::npos) started.store(true);
            return std::string("{\"ok\":true,\"value\":null}");
        });
    // 沙盒必须在创建它的线程上求值 (QuickJS 的栈上限按创建时的栈基址记录, 跨线程求值会误报栈溢出);
    // 宿主侧每个运行时独占一条 HandlerThread, 创建/求值/销毁都排在同一线程上
    std::string busyErr;
    std::thread t([&] {
        const int64_t busy = reverie_plugin::jsCreate("test.busy", 1024 * 1024, 256 * 1024);
        // 死循环直到被中断 (900ms deadline)
        busyErr = reverie_plugin::jsEval(busy, "host.log('busy-start'); while (true) {}", "loop.js", 900);
        reverie_plugin::jsDestroy(busy);
    });
    const auto waitStart = std::chrono::steady_clock::now();
    while (!started.load() &&
           std::chrono::steady_clock::now() - waitStart < std::chrono::seconds(2)) {
        std::this_thread::sleep_for(std::chrono::milliseconds(5));
    }
    CHECK(started.load(), "busy sandbox must reach its loop before timing");

    const auto t0 = std::chrono::steady_clock::now();
    const int64_t other = reverie_plugin::jsCreate("test.other", 1024 * 1024, 256 * 1024);
    CHECK(other != 0, "other sandbox create");
    const std::string otherErr = reverie_plugin::jsEval(other, "var x = 1;", "ok.js", 500);
    const std::string otherCall = reverie_plugin::jsCall(other, "nope", "{}", 500);
    reverie_plugin::jsDestroy(other);
    const auto elapsedMs = std::chrono::duration_cast<std::chrono::milliseconds>(
                               std::chrono::steady_clock::now() - t0).count();

    CHECK(otherErr.empty(), ("other sandbox eval must succeed: " + otherErr).c_str());
    CHECK(otherCall.find("\"ok\":false") != std::string::npos, "other sandbox call envelope");
    std::printf("sandbox isolation: other sandbox ops took %lldms while busy eval runs\n",
                static_cast<long long>(elapsedMs));
    // 全局互斥下这些调用要等 busy 的 eval 跑完 (~800ms); 每沙盒锁下应远小于此
    CHECK(elapsedMs < 400, ("other sandbox must not wait on a running eval, took " +
                            std::to_string(elapsedMs) + "ms").c_str());

    t.join();
    CHECK(busyErr.find("timed out") != std::string::npos, ("busy sandbox still times out: " + busyErr).c_str());
}

/**
 * 基准: 同一模块 / 同一尺寸 (1080x1920) 连续 N 次 wasmProcess,
 * 分别统计 "env+runtime+parse+load(+grow)" 与 "拷入 + m3_CallV + 回读" 两段耗时。
 * 同时用 env 复用开关做 A/B (关闭 = 每次新建/销毁 env 的原始行为), 并逐次校验输出像素,
 * 确认 env 复用没有改变结果 (模块全局状态不跨调用保留)。
 */
static void benchWasmPerCallOverhead()
{
    const char *modulePath = std::getenv("REVERIE_WASM_BENCH_MODULE");
    if (!modulePath) modulePath = "plugin-samples/sample-wasm-invert/wasm/main.wasm";
    const auto wasm = readFile(modulePath);
    const int w = 1080, h = 1920;
    int iterations = 30;
    if (const char *envIters = std::getenv("REVERIE_WASM_BENCH_ITERS")) {
        const int v = std::atoi(envIters);
        if (v > 0) iterations = v;
    }
    const size_t pixelBytes = static_cast<size_t>(w) * h * 4;
    std::vector<uint8_t> px(pixelBytes);

    struct Variant {
        const char *label;
        bool reuse;
    };
    const Variant variants[] = {{"env-reuse OFF (原始)", false}, {"env-reuse ON  (优化)", true}};

    for (const Variant &variant : variants) {
        reverie_plugin::wasmSetEnvReuse(variant.reuse);
        double sumEnv = 0, sumRuntime = 0, sumParse = 0, sumLoad = 0, sumGrow = 0;
        double sumCopyIn = 0, sumCall = 0, sumReadback = 0, sumTeardown = 0;
        bool allOk = true;
        std::string lastErr;
        for (int i = 0; i < iterations; ++i) {
            // 每次调用前重置输入, 保证每轮都是同样的负载 (重置耗时在计时区间之外)
            for (size_t k = 0; k < pixelBytes; k += 4) {
                px[k + 0] = 10; px[k + 1] = 20; px[k + 2] = 30; px[k + 3] = 128;
            }
            reverie_plugin::WasmPhaseTimings tm;
            const std::string err = reverie_plugin::wasmProcessTimed(
                wasm.data(), wasm.size(), "process", px.data(), w, h, "{}", 16000000ull, &tm);
            if (!err.empty()) {
                allOk = false;
                lastErr = err;
                break;
            }
            if (!(px[0] == 245 && px[1] == 235 && px[2] == 225 && px[3] == 128)) allOk = false;
            const size_t last = pixelBytes - 4;
            if (!(px[last] == 245 && px[last + 3] == 128)) allOk = false;

            sumEnv += static_cast<double>(tm.envNs) / 1e6;
            sumRuntime += static_cast<double>(tm.runtimeNs) / 1e6;
            sumParse += static_cast<double>(tm.parseNs) / 1e6;
            sumLoad += static_cast<double>(tm.loadNs) / 1e6;
            sumGrow += static_cast<double>(tm.growNs) / 1e6;
            sumCopyIn += static_cast<double>(tm.copyInNs) / 1e6;
            sumCall += static_cast<double>(tm.callNs) / 1e6;
            sumReadback += static_cast<double>(tm.readbackNs) / 1e6;
            sumTeardown += static_cast<double>(tm.teardownNs) / 1e6;
        }
        CHECK(allOk, ("bench iteration must succeed: " + lastErr).c_str());
        reverie_plugin::wasmReleaseEnvPool();

        const double n = static_cast<double>(iterations);
        const double setup = (sumEnv + sumRuntime + sumParse + sumLoad + sumGrow) / n;
        const double run = (sumCopyIn + sumCall + sumReadback) / n;
        const double teardown = sumTeardown / n;
        const double total = setup + run + teardown;
        std::printf("[bench] %s  N=%d  %dx%d  module=%s (%zu bytes)\n", variant.label, iterations, w, h,
                    modulePath, wasm.size());
        std::printf("[bench]   env=%.4fms runtime=%.4fms parse=%.4fms load=%.4fms grow=%.4fms\n",
                    sumEnv / n, sumRuntime / n, sumParse / n, sumLoad / n, sumGrow / n);
        std::printf("[bench]   copyIn=%.4fms call=%.4fms readback=%.4fms teardown=%.4fms\n",
                    sumCopyIn / n, sumCall / n, sumReadback / n, teardown);
        std::printf("[bench]   setup=%.4fms run=%.4fms total=%.4fms | parse+load share=%.2f%% setup share=%.2f%%\n",
                    setup, run, total, total > 0 ? (sumParse + sumLoad) / n / total * 100.0 : 0.0,
                    total > 0 ? setup / total * 100.0 : 0.0);
    }
    reverie_plugin::wasmSetEnvReuse(true);
    reverie_plugin::wasmReleaseEnvPool();
}

int main()
{
    testWasmRealCanvas();
    testWasmSmallAndBudget();
    testJsCallAndHost();
    testJsTimeoutAndMemory();
    testJsSandboxesDoNotBlockEachOther();
    benchWasmPerCallOverhead();
    if (g_failures == 0) {
        std::printf("plugin sandbox host tests: ALL PASS\n");
        return 0;
    }
    std::printf("plugin sandbox host tests: %d FAILURES\n", g_failures);
    return 1;
}