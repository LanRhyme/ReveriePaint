/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

/* ============================================================
 * reverie_jni_plugin.cpp - 插件系统 JNI 薄层 (只做参数搬运, 业务在 ReverieCorePlugin.cpp)
 * ============================================================ */
#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <QVector>
#include <QString>
#include <mutex>
#include "ReverieCore.h"
#include "ReverieCorePlugin.h"
#include "reverie_jni_common.h"

static QVector<int> toIntVector(JNIEnv *env, jintArray arr)
{
    QVector<int> out;
    if (!arr) return out;
    const jsize n = env->GetArrayLength(arr);
    if (n <= 0) return out;
    jint *elems = env->GetIntArrayElements(arr, nullptr);
    if (!elems) return out;
    out.reserve(n);
    for (jsize i = 0; i < n; ++i) out.append(elems[i]);
    env->ReleaseIntArrayElements(arr, elems, JNI_ABORT);
    return out;
}

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_pluginShaderReadSource(
    JNIEnv *env, jobject, jint index, jobject bitmap)
{
    if (!bitmap) return JNI_FALSE;
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) return JNI_FALSE;
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || info.stride != info.width * 4) return JNI_FALSE;
    void *pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) return JNI_FALSE;
    const bool ok = core()->pluginShaderReadSource(
        index, static_cast<quint8 *>(pixels), static_cast<int>(info.width), static_cast<int>(info.height));
    AndroidBitmap_unlockPixels(env, bitmap);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_pluginShaderWritePreview(
    JNIEnv *env, jobject, jintArray indices, jobject bitmap)
{
    if (!bitmap || !indices) return JNI_FALSE;
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) return JNI_FALSE;
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || info.stride != info.width * 4) return JNI_FALSE;
    void *pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) return JNI_FALSE;
    const QVector<int> idx = toIntVector(env, indices);
    const bool ok = core()->pluginShaderWritePreview(
        idx, static_cast<const quint8 *>(pixels), static_cast<int>(info.width), static_cast<int>(info.height));
    AndroidBitmap_unlockPixels(env, bitmap);
    return ok ? JNI_TRUE : JNI_FALSE;
}

} // extern "C"

// ---------------------------------------------------------------- Phase 3: QuickJS 沙盒

static JavaVM *g_pluginVm = nullptr;
static jclass g_hostBridgeClass = nullptr;
static jmethodID g_hostInvokeMethod = nullptr;

// 字符串转换统一走 reverie_jni_common.h 的 UTF-16 辅助 (禁止 GetStringUTFChars / NewStringUTF:
// modified UTF-8 会把补充平面字符拆成 CESU-8 代理对而损坏), 本文件不再保留私有实现

/** 沙盒 host.invoke 向上调用 Java 白名单 API (在插件 JS 工作线程上执行) */
static std::string pluginHostUpcall(const std::string &pluginId, const std::string &method, const std::string &args)
{
    if (!g_pluginVm || !g_hostBridgeClass || !g_hostInvokeMethod) {
        return R"({"ok":false,"error":"host bridge not initialized"})";
    }
    JNIEnv *env = nullptr;
    bool attached = false;
    if (g_pluginVm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) {
        if (g_pluginVm->AttachCurrentThread(&env, nullptr) != JNI_OK || !env) {
            return R"({"ok":false,"error":"cannot attach thread"})";
        }
        attached = true;
    }
    jstring jPlugin = reverieStdToJstring(env, pluginId);
    jstring jMethod = reverieStdToJstring(env, method);
    jstring jArgs = reverieStdToJstring(env, args);
    auto jResult = static_cast<jstring>(
        env->CallStaticObjectMethod(g_hostBridgeClass, g_hostInvokeMethod, jPlugin, jMethod, jArgs));
    std::string out;
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        out = R"({"ok":false,"error":"host exception"})";
    } else if (jResult) {
        out = reverieJstringToStd(env, jResult);
    }
    if (jResult) env->DeleteLocalRef(jResult);
    env->DeleteLocalRef(jPlugin);
    env->DeleteLocalRef(jMethod);
    env->DeleteLocalRef(jArgs);
    if (attached) g_pluginVm->DetachCurrentThread();
    return out;
}

static void ensureHostBridge(JNIEnv *env)
{
    // 失败必须可重试: call_once 一旦置位, 之后所有 host.invoke 永久返回 "host bridge not initialized"
    static std::mutex mu;
    static bool ready = false;
    std::lock_guard<std::mutex> lock(mu);
    if (ready) return;
    env->GetJavaVM(&g_pluginVm);
    jclass local = env->FindClass("com/reverie/paint/core/plugin/PluginHostBridge");
    if (!local) {
        env->ExceptionClear();
        __android_log_print(ANDROID_LOG_WARN, "ReveriePlugin", "host bridge class not found");
        return;
    }
    jclass global = static_cast<jclass>(env->NewGlobalRef(local));
    env->DeleteLocalRef(local);
    jmethodID method = env->GetStaticMethodID(
        global, "invoke",
        "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;");
    if (!method) {
        env->ExceptionClear();
        env->DeleteGlobalRef(global);
        __android_log_print(ANDROID_LOG_WARN, "ReveriePlugin", "host bridge invoke method not found");
        return;
    }
    g_hostBridgeClass = global;
    g_hostInvokeMethod = method;
    reverie_plugin::jsSetHostInvoker(pluginHostUpcall);
    reverie_plugin::wasmSetLogCallback([](const std::string &pluginId, const std::string &msg) {
        if (pluginId.empty()) return;
        pluginHostUpcall(pluginId, "__log", msg);
    });
    ready = true;
}

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_pluginJsCreate(
    JNIEnv *env, jobject, jstring pluginId, jlong memoryLimit, jlong stackLimit)
{
    ensureHostBridge(env);
    std::string id;
    if (!reverieJstringToStdChecked(env, pluginId, id)) return 0; // 取字符失败 (OOM) 不能当空 id 建沙盒
    return reverie_plugin::jsCreate(id, static_cast<uint64_t>(memoryLimit), static_cast<uint64_t>(stackLimit));
}

JNIEXPORT jstring JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_pluginJsEval(
    JNIEnv *env, jobject, jlong handle, jstring code, jstring filename, jlong timeoutMs)
{
    std::string src, name;
    if (!reverieJstringToStdChecked(env, code, src) || !reverieJstringToStdChecked(env, filename, name)) {
        return reverieStdToJstring(env, "cannot read script source");
    }
    const std::string err = reverie_plugin::jsEval(handle, src, name, timeoutMs);
    return reverieStdToJstring(env, err);
}

JNIEXPORT jstring JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_pluginJsCall(
    JNIEnv *env, jobject, jlong handle, jstring fnName, jstring argsJson, jlong timeoutMs)
{
    std::string fn, args;
    if (!reverieJstringToStdChecked(env, fnName, fn) || !reverieJstringToStdChecked(env, argsJson, args)) {
        return reverieStdToJstring(env, R"({"ok":false,"error":"cannot read call arguments"})");
    }
    const std::string result = reverie_plugin::jsCall(handle, fn, args, timeoutMs);
    return reverieStdToJstring(env, result);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_pluginJsDestroy(JNIEnv *, jobject, jlong handle)
{
    reverie_plugin::jsDestroy(handle);
}

// ---------------------------------------------------------------- Phase 4: WASM 像素沙盒

JNIEXPORT jstring JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_pluginWasmProcess(
    JNIEnv *env, jobject, jbyteArray wasmBytes, jstring entryFunc, jobject bitmap,
    jstring paramsJson, jlong maxPixels)
{
    if (!wasmBytes || !bitmap) return reverieStdToJstring(env, "invalid wasm input");
    const jsize wasmLen = env->GetArrayLength(wasmBytes);
    if (wasmLen <= 0 || wasmLen > 16 * 1024 * 1024) return reverieStdToJstring(env, "wasm module size invalid");
    jbyte *wasm = env->GetByteArrayElements(wasmBytes, nullptr);
    if (!wasm) return reverieStdToJstring(env, "cannot read wasm bytes");

    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
        info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || info.stride != info.width * 4) {
        env->ReleaseByteArrayElements(wasmBytes, wasm, JNI_ABORT);
        return reverieStdToJstring(env, "invalid pixel bitmap");
    }
    void *pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) {
        env->ReleaseByteArrayElements(wasmBytes, wasm, JNI_ABORT);
        return reverieStdToJstring(env, "cannot lock pixel bitmap");
    }
    std::string entry, params;
    if (!reverieJstringToStdChecked(env, entryFunc, entry) || !reverieJstringToStdChecked(env, paramsJson, params)) {
        AndroidBitmap_unlockPixels(env, bitmap);
        env->ReleaseByteArrayElements(wasmBytes, wasm, JNI_ABORT);
        return reverieStdToJstring(env, "cannot read wasm arguments");
    }
    const std::string err = reverie_plugin::wasmProcess(
        reinterpret_cast<const uint8_t *>(wasm), static_cast<size_t>(wasmLen),
        entry, static_cast<uint8_t *>(pixels),
        static_cast<int>(info.width), static_cast<int>(info.height),
        params, static_cast<uint64_t>(maxPixels));
    AndroidBitmap_unlockPixels(env, bitmap);
    env->ReleaseByteArrayElements(wasmBytes, wasm, JNI_ABORT);
    return reverieStdToJstring(env, err);
}

JNIEXPORT jstring JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_pluginWasmProcessBytes(
    JNIEnv *env, jobject, jstring pluginId, jbyteArray wasmBytes, jstring entryFunc,
    jbyteArray rgbaBytes, jint width, jint height, jstring paramsJson, jlong maxPixels, jlong timeoutMs)
{
    ensureHostBridge(env);
    if (!wasmBytes || !rgbaBytes) return reverieStdToJstring(env, "invalid wasm input");
    if (width <= 0 || height <= 0) return reverieStdToJstring(env, "invalid image dimensions");
    const jsize wasmLen = env->GetArrayLength(wasmBytes);
    if (wasmLen <= 0 || wasmLen > 16 * 1024 * 1024) return reverieStdToJstring(env, "wasm module size invalid");

    const uint64_t expectedBytes = static_cast<uint64_t>(width) * static_cast<uint64_t>(height) * 4ull;
    const jsize rgbaLen = env->GetArrayLength(rgbaBytes);
    if (rgbaLen <= 0 || static_cast<uint64_t>(rgbaLen) != expectedBytes) {
        return reverieStdToJstring(env, "rgba buffer size mismatch");
    }

    std::string pid, entry, params;
    if (!reverieJstringToStdChecked(env, pluginId, pid) ||
        !reverieJstringToStdChecked(env, entryFunc, entry) ||
        !reverieJstringToStdChecked(env, paramsJson, params)) {
        return reverieStdToJstring(env, "cannot read wasm arguments");
    }
    if (entry.empty()) entry = "process";

    jbyte *wasm = env->GetByteArrayElements(wasmBytes, nullptr);
    if (!wasm) return reverieStdToJstring(env, "cannot read wasm bytes");
    jbyte *rgba = env->GetByteArrayElements(rgbaBytes, nullptr);
    if (!rgba) {
        env->ReleaseByteArrayElements(wasmBytes, wasm, JNI_ABORT);
        return reverieStdToJstring(env, "cannot read rgba bytes");
    }

    const uint64_t maxPx = maxPixels > 0 ? static_cast<uint64_t>(maxPixels) : 0ull;
    int64_t effTimeout = 4000;
    if (timeoutMs > 0) {
        effTimeout = timeoutMs > 60000 ? 60000 : static_cast<int64_t>(timeoutMs);
    }

    const std::string err = reverie_plugin::wasmProcessWithTimeout(
        pid,
        reinterpret_cast<const uint8_t *>(wasm), static_cast<size_t>(wasmLen),
        entry, reinterpret_cast<uint8_t *>(rgba),
        static_cast<int>(width), static_cast<int>(height),
        params, maxPx, effTimeout);

    env->ReleaseByteArrayElements(rgbaBytes, rgba, err.empty() ? 0 : JNI_ABORT);
    env->ReleaseByteArrayElements(wasmBytes, wasm, JNI_ABORT);
    return reverieStdToJstring(env, err);
}

} // extern "C"