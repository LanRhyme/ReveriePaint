/*
 * JNI bridge: Kotlin/Compose UI <-> ReverieCore C++ engine
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

#include <jni.h>
#include <dlfcn.h>
#include <string.h>
#include <android/bitmap.h>
#include <android/log.h>

#include <QCoreApplication>
#include <QPainter>
#include <QString>
#include <QByteArray>

#include "ReverieCore.h"
#include "VectorInk.h"

#include <QScopeGuard>
#include "reverie_jni_common.h"

extern "C" {

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_addLayer(JNIEnv *env, jobject, jstring name)
{
    const std::string utf8 = reverieJstringToStd(env, name);
    core()->addLayer(QString::fromUtf8(utf8.data(), static_cast<int>(utf8.size())));
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_removeLayer(JNIEnv *, jobject, jint index)
{
    core()->removeLayer(index);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setCurrentLayer(JNIEnv *, jobject, jint index)
{
    core()->setCurrentLayer(index);
}

JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_layerCount(JNIEnv *, jobject)
{
    return core()->layerCount();
}

JNIEXPORT jstring JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_layerName(JNIEnv *env, jobject, jint index)
{
    return reverieQStringToJstring(env, core()->layerName(index));
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setLayerBlendMode(JNIEnv *env, jobject, jint index, jstring opId)
{
    const std::string utf8 = reverieJstringToStd(env, opId);
    core()->setLayerBlendMode(index, QString::fromUtf8(utf8.data(), static_cast<int>(utf8.size())));
}

JNIEXPORT jstring JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_layerBlendMode(JNIEnv *env, jobject, jint index)
{
    std::lock_guard<std::mutex> lock(core()->layerMirrorMutex());
    return reverieQStringToJstring(env, core()->layerBlendMode(index));
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setLayerVisible(JNIEnv *, jobject, jint index, jboolean visible)
{
    core()->setLayerVisible(index, visible == JNI_TRUE);
}

JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_applyLayerComp(JNIEnv *env, jobject, jstring states, jstring label)
{
    std::string json, text;
    if (!reverieJstringToStdChecked(env, states, json) || !reverieJstringToStdChecked(env, label, text)) return -1;
    return core()->applyLayerComp(QString::fromStdString(json), QString::fromStdString(text));
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_renderLayerCompPng(
    JNIEnv *env, jobject, jstring states, jstring path, jint maxEdge)
{
    std::string json, file;
    if (!reverieJstringToStdChecked(env, states, json) || !reverieJstringToStdChecked(env, path, file)) return JNI_FALSE;
    try {
        return core()->renderLayerCompPng(QString::fromStdString(json), QString::fromStdString(file), maxEdge)
            ? JNI_TRUE : JNI_FALSE;
    } catch (...) {
        __android_log_print(ANDROID_LOG_ERROR, "ReverieCore", "Failed to render layer comp");
        return JNI_FALSE;
    }
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_layerVisible(JNIEnv *, jobject, jint index)
{
    std::lock_guard<std::mutex> lock(core()->layerMirrorMutex());
    return core()->layerVisible(index) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_currentLayerIndex(JNIEnv *, jobject)
{
    return core()->currentLayerIndex();
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_layerId(JNIEnv *, jobject, jint index)
{
    return static_cast<jlong>(core()->layerId(index));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_addGroupLayer(JNIEnv *env, jobject, jstring name)
{
    const std::string utf8 = reverieJstringToStd(env, name);
    const jint r = core()->addGroupLayer(QString::fromUtf8(utf8.data(), static_cast<int>(utf8.size())));
    return r;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_copyLayer(JNIEnv *, jobject, jint index)
{
    return core()->copyLayer(index);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_clearLayer(JNIEnv *, jobject, jint index)
{
    return core()->clearLayer(index) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_clearLayerToTransparent(JNIEnv *, jobject, jint index)
{
    core()->clearLayerToTransparent(index);
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setLayerName(JNIEnv *env, jobject, jint index, jstring name)
{
    const std::string utf8 = reverieJstringToStd(env, name);
    core()->setLayerName(index, QString::fromUtf8(utf8.data(), static_cast<int>(utf8.size())));
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setLayerOpacity(JNIEnv *, jobject, jint index, jdouble opacity)
{
    core()->setLayerOpacity(index, opacity);
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setLayerOpacityDirect(JNIEnv *, jobject, jint index, jdouble opacity)
{
    core()->setLayerOpacityDirect(index, opacity);
}

extern "C" JNIEXPORT jdouble JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_layerOpacity(JNIEnv *, jobject, jint index)
{
    std::lock_guard<std::mutex> lock(core()->layerMirrorMutex());
    return core()->layerOpacity(index);
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setLayerLocked(JNIEnv *, jobject, jint index, jboolean locked)
{
    core()->setLayerLocked(index, locked);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setReferenceLayer(JNIEnv *, jobject, jlong layerId, jboolean enabled)
{
    return core()->setReferenceLayer(quint64(layerId), enabled == JNI_TRUE) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_layerLocked(JNIEnv *, jobject, jint index)
{
    return core()->layerLocked(index);
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setLayerAlphaLocked(JNIEnv *, jobject, jint index, jboolean locked)
{
    core()->setLayerAlphaLocked(index, locked);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_layerAlphaLocked(JNIEnv *, jobject, jint index)
{
    return core()->layerAlphaLocked(index);
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setLayerColorLabel(JNIEnv *, jobject, jint index, jint label)
{
    core()->setLayerColorLabel(index, label);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_layerColorLabel(JNIEnv *, jobject, jint index)
{
    return core()->layerColorLabel(index);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_layerIsGroup(JNIEnv *, jobject, jint index)
{
    return core()->layerIsGroup(index);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_layerDepth(JNIEnv *, jobject, jint index)
{
    return core()->layerDepth(index);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_layerBackground(JNIEnv *, jobject, jint index)
{
    return core()->layerBackground(index);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_layerClipped(JNIEnv *, jobject, jint index)
{
    return core()->layerClipped(index);
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setLayerClipped(JNIEnv *, jobject, jint index, jboolean clipped)
{
    core()->setLayerClipped(index, clipped);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_layerAlphaInherited(JNIEnv *, jobject, jint index)
{
    return core()->layerAlphaInherited(index) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setLayerAlphaInherited(JNIEnv *, jobject, jint index, jboolean enable)
{
    core()->setLayerAlphaInherited(index, enable == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_flipLayerHorizontal(JNIEnv *, jobject, jint index)
{
    core()->flipLayerHorizontal(index);
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_flipLayerVertical(JNIEnv *, jobject, jint index)
{
    core()->flipLayerVertical(index);
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_flipCanvasHorizontal(JNIEnv *, jobject)
{
    core()->flipCanvasHorizontal();
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_flipCanvasVertical(JNIEnv *, jobject)
{
    core()->flipCanvasVertical();
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_fillLayer(JNIEnv *, jobject, jint index)
{
    core()->fillLayer(index);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_moveLayer(JNIEnv *, jobject, jint from, jint to)
{
    return core()->moveLayer(from, to);
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_moveLayerAbove(
    JNIEnv *env, jobject, jint fromIndex, jint aboveIndex)
{
    return core()->moveLayerAbove(fromIndex, aboveIndex) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_moveLayerToGroup(JNIEnv *, jobject, jint from, jint group)
{
    return core()->moveLayerToGroup(from, group);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_moveLayersToGroup(
    JNIEnv *env, jobject, jintArray fromIndicesArr, jint group)
{
    if (!core() || !fromIndicesArr) return JNI_FALSE;
    jsize len = env->GetArrayLength(fromIndicesArr);
    if (len <= 0) return JNI_FALSE;
    jint *elems = env->GetIntArrayElements(fromIndicesArr, nullptr);
    if (!elems) return JNI_FALSE;
    QVector<int> indices;
    indices.reserve(len);
    for (int i = 0; i < len; ++i) {
        indices.append(elems[i]);
    }
    env->ReleaseIntArrayElements(fromIndicesArr, elems, JNI_ABORT);
    return core()->moveLayersToGroup(indices, group) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_moveLayerRelative(JNIEnv *, jobject, jint from, jint target, jboolean placeAbove)
{
    return core()->moveLayerRelative(from, target, placeAbove == JNI_TRUE);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_moveLayersRelative(
    JNIEnv *env, jobject, jintArray fromIndicesArr, jint target, jboolean placeAbove)
{
    if (!core() || !fromIndicesArr) return JNI_FALSE;
    jsize len = env->GetArrayLength(fromIndicesArr);
    if (len <= 0) return JNI_FALSE;
    jint *elems = env->GetIntArrayElements(fromIndicesArr, nullptr);
    if (!elems) return JNI_FALSE;
    QVector<int> indices;
    indices.reserve(len);
    for (int i = 0; i < len; ++i) {
        indices.append(elems[i]);
    }
    env->ReleaseIntArrayElements(fromIndicesArr, elems, JNI_ABORT);
    return core()->moveLayersRelative(indices, target, placeAbove == JNI_TRUE) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL Java_com_reverie_paint_core_ReverieCoreBridge_mergeDown(JNIEnv *, jobject, jint index)
{
    return core()->mergeDown(index);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_stampVisibleLayers(JNIEnv *, jobject)
{
    return core()->stampVisibleLayers();
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_soloLayer(JNIEnv *, jobject, jint index)
{
    core()->soloLayer(index);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_layerSoloed(JNIEnv *, jobject, jint index)
{
    return core()->layerSoloed(index);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_soloActive(JNIEnv *, jobject)
{
    return core()->soloActive();
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_layerSoloRawMode(JNIEnv *, jobject)
{
    return core()->soloRawMode();
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_toggleLayerSoloRawMode(JNIEnv *, jobject)
{
    core()->toggleSoloRawMode();
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_moveLayerUp(JNIEnv *, jobject, jint index)
{
    return core()->moveLayerUp(index);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_moveLayerDown(JNIEnv *, jobject, jint index)
{
    return core()->moveLayerDown(index);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_moveLayerOut(JNIEnv *, jobject, jint index)
{
    return core()->moveLayerOut(index);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_addMaskToLayer(JNIEnv *, jobject, jint layerIndex, jint maskType)
{
    return core()->addMaskToLayer(layerIndex, maskType);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_removeMask(JNIEnv *, jobject, jint layerIndex)
{
    return core()->removeMask(layerIndex);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_invertMask(JNIEnv *, jobject, jint layerIndex)
{
    return core()->invertMask(layerIndex);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_applyMask(JNIEnv *, jobject, jint layerIndex)
{
    return core()->applyMask(layerIndex);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_rasterizeLayer(JNIEnv *, jobject, jint index)
{
    return core()->rasterizeLayer(index);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_flattenGroup(JNIEnv *, jobject, jint index)
{
    return core()->flattenGroup(index);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setGroupPassThrough(JNIEnv *, jobject, jint index, jboolean passThrough)
{
    return core()->setGroupPassThrough(index, passThrough == JNI_TRUE);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_previewVectorInk(
    JNIEnv *env, jobject, jlong layer, jlong gesture, jfloatArray data, jint offset, jint count,
    jfloat size, jint color, jint action, jfloat radius)
{
    if (!core() || !gesture) return JNI_FALSE;
    constexpr int stride = reverie::ink::SampleStride;
    constexpr int batch = 64;
    try {
        if (data && count > 0 && count <= batch && offset >= 0 && offset <= reverie::ink::MaxSamples - count &&
            env->GetArrayLength(data) >= count * stride) {
            float samples[batch * stride];
            env->GetFloatArrayRegion(data, 0, count * stride, samples);
            if (!env->ExceptionCheck() &&
                core()->previewVectorInk(layer, gesture, samples, offset, count, size, quint32(color), action, radius)) {
                return JNI_TRUE;
            }
        }
    } catch (...) {
        // Drop incomplete paint jobs and invalidate only this preview.
    }
    core()->cancelVectorPreview(gesture);
    return JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_editVectorInk(
    JNIEnv *env, jobject, jlong id, jlong gesture, jint action, jfloatArray xyz, jfloat size, jint color, jfloat radius)
{
    if (!core()) return JNI_FALSE;
    const auto cleanup = qScopeGuard([gesture] { if (gesture) core()->cancelVectorPreview(gesture); });
    if (!xyz || action < reverie::ink::Draw || action > reverie::ink::Erase) return JNI_FALSE;
    const int index = core()->currentLayerIndex();
    if (index < 0 || core()->layerId(index) != quint64(id)) return JNI_FALSE;
    const int len = env->GetArrayLength(xyz);
    constexpr int stride = reverie::ink::SampleStride;
    if (len < stride || len % stride || len > stride * reverie::ink::MaxSamples) return JNI_FALSE;
    try {
        QVector<float> samples(len);
        env->GetFloatArrayRegion(xyz, 0, len, samples.data());
        if (env->ExceptionCheck()) return JNI_FALSE;
        return core()->editVectorInk(index, action, samples.constData(), len / stride, size, quint32(color), radius, gesture);
    } catch (...) {
        return JNI_FALSE;
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_addLayerWithType(
    JNIEnv *env, jobject, jstring name, jint type, jint fillColor, jlong groupId, jboolean aboveGroup)
{
    QString n;
    if (name) {
        const std::string utf8 = reverieJstringToStd(env, name);
        n = QString::fromUtf8(utf8.data(), static_cast<int>(utf8.size()));
    }
    return core()->addLayerWithType(n, type, static_cast<quint32>(fillColor),
                                    {static_cast<quint64>(groupId), aboveGroup == JNI_TRUE});
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_selectionFromLayer(JNIEnv *, jobject, jint index, jint mode)
{
    return core()->selectionFromLayer(index, mode);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_selectionFromLayer__II(JNIEnv *, jobject, jint index, jint mode)
{
    return core()->selectionFromLayer(index, mode);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_selectionFromLayer__I(JNIEnv *, jobject, jint index)
{
    return core()->selectionFromLayer(index, 0);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_renderLayerThumb(JNIEnv *env, jobject, jint index, jobject bitmap)
{
    if (!bitmap) {
        return JNI_FALSE;
    }
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return JNI_FALSE;
    }
    if (info.width <= 0 || info.height <= 0 || info.stride < (info.width * 4)) {
        return JNI_FALSE;
    }
    void *pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return JNI_FALSE;
    }
    bool ok = false;
    try {
        ok = core()->renderLayerThumb(index, info.width, info.height, pixels, info.stride);
    } catch (...) {
        __android_log_print(ANDROID_LOG_ERROR, "ReverieCore", "renderLayerThumb threw exception for layer %d", (int)index);
        ok = false;
    }
    AndroidBitmap_unlockPixels(env, bitmap);
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_renderLayerCanvas(JNIEnv *env, jobject, jint index, jobject bitmap)
{
    if (!bitmap) {
        return JNI_FALSE;
    }
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return JNI_FALSE;
    }
    if (info.width <= 0 || info.height <= 0 || info.stride < (info.width * 4)) {
        return JNI_FALSE;
    }
    void *pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return JNI_FALSE;
    }
    bool ok = false;
    try {
        ok = core()->renderLayerCanvas(index, info.width, info.height, pixels, info.stride);
    } catch (...) {
        __android_log_print(ANDROID_LOG_ERROR, "ReverieCore", "renderLayerCanvas threw exception for layer %d", (int)index);
        ok = false;
    }
    AndroidBitmap_unlockPixels(env, bitmap);
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_createAdjustmentLayer(
    JNIEnv *env, jobject, jstring name, jint filterType,
    jdouble p1, jdouble p2, jdouble p3, jdouble p4, jbyteArray lut, jlong groupId, jboolean aboveGroup)
{
    if (!name) {
        return JNI_FALSE;
    }
    const std::string nameUtf8 = reverieJstringToStd(env, name);
    QByteArray lutBytes;
    if (lut) {
        const jsize len = env->GetArrayLength(lut);
        jbyte *bytes = env->GetByteArrayElements(lut, nullptr);
        lutBytes = QByteArray(reinterpret_cast<const char *>(bytes), len);
        env->ReleaseByteArrayElements(lut, bytes, JNI_ABORT);
    }
    const bool ok = core()->createAdjustmentLayer(
        QString::fromUtf8(nameUtf8.data(), static_cast<int>(nameUtf8.size())),
        filterType, p1, p2, p3, p4, lutBytes, {static_cast<quint64>(groupId), aboveGroup == JNI_TRUE});
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_previewAdjustmentLayerConfig(
    JNIEnv *env, jobject, jint index, jint filterType,
    jdouble p1, jdouble p2, jdouble p3, jdouble p4, jbyteArray lut)
{
    QByteArray lutBytes;
    if (lut) {
        const jsize len = env->GetArrayLength(lut);
        jbyte *bytes = env->GetByteArrayElements(lut, nullptr);
        lutBytes = QByteArray(reinterpret_cast<const char *>(bytes), len);
        env->ReleaseByteArrayElements(lut, bytes, JNI_ABORT);
    }
    const bool ok = core()->previewAdjustmentLayerConfig(
        index, filterType, p1, p2, p3, p4, lutBytes);
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setAdjustmentLayerConfig(
    JNIEnv *env, jobject, jint index, jint filterType,
    jdouble p1, jdouble p2, jdouble p3, jdouble p4, jbyteArray lut,
    jstring origConfigJson)
{
    QByteArray lutBytes;
    if (lut) {
        const jsize len = env->GetArrayLength(lut);
        jbyte *bytes = env->GetByteArrayElements(lut, nullptr);
        lutBytes = QByteArray(reinterpret_cast<const char *>(bytes), len);
        env->ReleaseByteArrayElements(lut, bytes, JNI_ABORT);
    }
    QString origJson;
    if (origConfigJson) {
        const std::string utf8 = reverieJstringToStd(env, origConfigJson);
        origJson = QString::fromUtf8(utf8.data(), static_cast<int>(utf8.size()));
    }
    const bool ok = core()->setAdjustmentLayerConfig(
        index, filterType, p1, p2, p3, p4, lutBytes, true, origJson);
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_getAdjustmentLayerConfig(
    JNIEnv *env, jobject, jint index)
{
    const QString json = core()->getAdjustmentLayerConfig(index);
    return reverieQStringToJstring(env, json);
}
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setFillLayerColor(JNIEnv *env, jobject, jint index, jint colorArgb)
{
    return core()->setFillLayerColor(index, static_cast<quint32>(colorArgb)) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_copySelectionToNewLayer(JNIEnv *, jobject, jboolean cut)
{
    return core()->copySelectionToNewLayer(cut == JNI_TRUE);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_canvasClipboardCapabilities(JNIEnv *, jobject)
{
    return core()->canvasClipboardCapabilities();
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_copyCanvasToClipboard(JNIEnv *, jobject, jboolean cut)
{
    return core()->copyCanvasToClipboard(cut == JNI_TRUE) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_pasteCanvasClipboard(JNIEnv *, jobject)
{
    return core()->pasteCanvasClipboard();
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setLayerStrokeParams(
    JNIEnv *, jobject, jint index, jint size, jint color, jint position, jint opacity)
{
    return core()->setLayerStrokeParams(index, size, static_cast<quint32>(color), position, opacity) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setLayerStrokeParamsDirect(
    JNIEnv *, jobject, jint index, jint size, jint color, jint position, jint opacity)
{
    return core()->setLayerStrokeParamsDirect(index, size, static_cast<quint32>(color), position, opacity) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_rasterizeLayerStroke(JNIEnv *, jobject, jint index)
{
    return core()->rasterizeLayerStroke(index) ? JNI_TRUE : JNI_FALSE;
}



extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setFillLayerPattern(JNIEnv *env, jobject, jint index, jbyteArray data)
{
    if (!data) return JNI_FALSE;
    const jsize length = env->GetArrayLength(data);
    if (length <= 0 || length > 16 * 1024 * 1024) return JNI_FALSE;
    QByteArray png(length, Qt::Uninitialized);
    env->GetByteArrayRegion(data, 0, length, reinterpret_cast<jbyte *>(png.data()));
    if (env->ExceptionCheck()) return JNI_FALSE;
    return core()->setFillLayerPattern(index, png) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_findLayersAtPoint(
    JNIEnv *env, jobject, jint x, jint y, jint radius)
{
    const QVector<int> layers = core()->findLayersAtPoint(x, y, radius);
    jintArray arr = env->NewIntArray(layers.size());
    if (!arr) return nullptr;
    if (!layers.isEmpty()) {
        env->SetIntArrayRegion(arr, 0, layers.size(), reinterpret_cast<const jint *>(layers.constData()));
    }
    return arr;
}

