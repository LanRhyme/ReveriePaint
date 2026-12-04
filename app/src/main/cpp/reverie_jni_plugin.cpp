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

static std::string jstringToStd(JNIEnv *env, jstring s)
{
    if (!s) return std::string();
    const jsize len = env->GetStringLength(s);
    if (len <= 0) return std::string();
    const jchar *chars = env->GetStringChars(s, nullptr);
    if (!chars) return std::string();
    // 必须走 UTF-16: GetStringUTFChars 返回 modified UTF-8 (补充平面字符被拆成 CESU-8 代理对),
    // 直接喂给 QuickJS 或回给 Java 会把 emoji 之类的图层名/脚本文本弄坏。
    // 孤立代理会被 Qt 规范化为 U+FFFD (与 JS 侧行为一致, 不做无损往返保证)。
    const QString q = QString::fromUtf16(reinterpret_cast<const char16_t *>(chars), static_cast<int>(len));
    env->ReleaseStringChars(s, chars);
    const QByteArray utf8 = q.toUtf8();
    return std::string(utf8.constData(), static_cast<size_t>(utf8.size()));
}

static jstring stdToJstring(JNIEnv *env, const std::string &s)
{
    // NewStringUTF 期望 modified UTF-8, 标准 UTF-8 的 4 字节序列会被解成乱码; 统一转 UTF-16 后用 NewString
    const QString q = QString::fromUtf8(s.data(), static_cast<int>(s.size()));
    if (q.isEmpty()) return env->NewString(reinterpret_cast<const jchar *>(u""), 0);
    return env->NewString(reinterpret_cast<const jchar *>(q.utf16()), static_cast<jsize>(q.size()));
}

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
    jstring jPlugin = stdToJstring(env, pluginId);
    jstring jMethod = stdToJstring(env, method);
    jstring jArgs = stdToJstring(env, args);
    auto jResult = static_cast<jstring>(
        env->CallStaticObjectMethod(g_hostBridgeClass, g_hostInvokeMethod, jPlugin, jMethod, jArgs));
    std::string out;
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        out = R"({"ok":false,"error":"host exception"})";
    } else if (jResult) {
        out = jstringToStd(env, jResult);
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
    // call_once: 多个插件 JS 线程可能并发首次调用; 失败时清理全局引用避免悬垂 jclass
    static std::once_flag once;
    std::call_once(once, [env] {
        env->GetJavaVM(&g_pluginVm);
        jclass local = env->FindClass("com/reverie/paint/core/plugin/PluginHostBridge");
        if (!local) {
            env->ExceptionClear();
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
            return;
        }
        g_hostBridgeClass = global;
        g_hostInvokeMethod = method;
        reverie_plugin::jsSetHostInvoker(pluginHostUpcall);
    });
}

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_pluginJsCreate(
    JNIEnv *env, jobject, jstring pluginId, jlong memoryLimit, jlong stackLimit)
{
    ensureHostBridge(env);
    return reverie_plugin::jsCreate(jstringToStd(env, pluginId),
                                    static_cast<uint64_t>(memoryLimit),
                                    static_cast<uint64_t>(stackLimit));
}

JNIEXPORT jstring JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_pluginJsEval(
    JNIEnv *env, jobject, jlong handle, jstring code, jstring filename, jlong timeoutMs)
{
    const std::string err = reverie_plugin::jsEval(
        handle, jstringToStd(env, code), jstringToStd(env, filename), timeoutMs);
    return stdToJstring(env, err);
}

JNIEXPORT jstring JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_pluginJsCall(
    JNIEnv *env, jobject, jlong handle, jstring fnName, jstring argsJson, jlong timeoutMs)
{
    const std::string result = reverie_plugin::jsCall(
        handle, jstringToStd(env, fnName), jstringToStd(env, argsJson), timeoutMs);
    return stdToJstring(env, result);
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
    if (!wasmBytes || !bitmap) return stdToJstring(env, "invalid wasm input");
    const jsize wasmLen = env->GetArrayLength(wasmBytes);
    if (wasmLen <= 0 || wasmLen > 16 * 1024 * 1024) return stdToJstring(env, "wasm module size invalid");
    jbyte *wasm = env->GetByteArrayElements(wasmBytes, nullptr);
    if (!wasm) return stdToJstring(env, "cannot read wasm bytes");

    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
        info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || info.stride != info.width * 4) {
        env->ReleaseByteArrayElements(wasmBytes, wasm, JNI_ABORT);
        return stdToJstring(env, "invalid pixel bitmap");
    }
    void *pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) {
        env->ReleaseByteArrayElements(wasmBytes, wasm, JNI_ABORT);
        return stdToJstring(env, "cannot lock pixel bitmap");
    }
    const std::string err = reverie_plugin::wasmProcess(
        reinterpret_cast<const uint8_t *>(wasm), static_cast<size_t>(wasmLen),
        jstringToStd(env, entryFunc), static_cast<uint8_t *>(pixels),
        static_cast<int>(info.width), static_cast<int>(info.height),
        jstringToStd(env, paramsJson), static_cast<uint64_t>(maxPixels));
    AndroidBitmap_unlockPixels(env, bitmap);
    env->ReleaseByteArrayElements(wasmBytes, wasm, JNI_ABORT);
    return stdToJstring(env, err);
}

} // extern "C"