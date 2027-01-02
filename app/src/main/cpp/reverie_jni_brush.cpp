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

#include "reverie_jni_common.h"

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setPigmentMixing(JNIEnv *, jobject, jboolean enabled)
{
    return core()->setPigmentMixing(enabled == JNI_TRUE) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_pigmentMixing(JNIEnv *, jobject)
{
    return core()->pigmentMixing() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setBrushSecondaryColor(JNIEnv *env, jobject, jstring color)
{
    if (!color) return;
    std::string utf8;
    // 取字符失败 (OOM) 时跳过, 与原先 `if (c)` 一致
    if (!reverieJstringToStdChecked(env, color, utf8)) return;
    core()->setBrushSecondaryColor(QColor(QString::fromUtf8(utf8.data(), static_cast<int>(utf8.size()))));
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setBrushSize(JNIEnv *, jobject, jdouble size)
{
    core()->setBrushSize(size);
}

JNIEXPORT jfloat JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_brushPressureFraction(JNIEnv *, jobject, jfloat pressure)
{
    return core()->brushPressureFraction(pressure);
}

JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_loadBrushPresetsFromDir(JNIEnv *env, jobject, jstring dirPath)
{
    const std::string utf8 = reverieJstringToStd(env, dirPath);
    const int n = core()->loadBrushPresetsFromDir(QString::fromUtf8(utf8.data(), static_cast<int>(utf8.size())));
    return n;
}

JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_loadBrushResources(JNIEnv *env, jobject, jstring dirPath)
{
    const std::string utf8 = reverieJstringToStd(env, dirPath);
    const int n = core()->loadBrushResources(QString::fromUtf8(utf8.data(), static_cast<int>(utf8.size())));
    return n;
}

JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_loadPatternResources(JNIEnv *env, jobject, jstring dirPath)
{
    if (!dirPath) return 0;
    const std::string utf8 = reverieJstringToStd(env, dirPath);
    const int n = core()->loadPatternResources(QString::fromUtf8(utf8.data(), static_cast<int>(utf8.size())));
    return n;
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_loadBrushPreset(JNIEnv *, jobject, jint index)
{
    return core()->loadBrushPreset(index);
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_loadBrushPresetFile(JNIEnv *env, jobject, jstring path)
{
    if (!path) return JNI_FALSE;
    const std::string utf8 = reverieJstringToStd(env, path);
    const bool ok = core()->loadBrushPresetFile(QString::fromUtf8(utf8.data(), static_cast<int>(utf8.size())));
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_currentTipResolved(JNIEnv *, jobject)
{
    return core()->currentTipResolved() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_beginPresetOverrideSnapshot(JNIEnv *, jobject)
{
    return core()->beginPresetOverrideSnapshot() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_endPresetOverrideSnapshot(JNIEnv *, jobject)
{
    return core()->endPresetOverrideSnapshot() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jdoubleArray JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_brushPresetDefaults(JNIEnv *env, jobject, jint index)
{
    const QVector<double> d = core()->brushPresetDefaults(index);
    const int count = d.size();
    jdoubleArray arr = env->NewDoubleArray(count);
    env->SetDoubleArrayRegion(arr, 0, count, d.constData());
    return arr;
}

JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_brushPresetCount(JNIEnv *, jobject)
{
    return core()->brushPresetCount();
}

JNIEXPORT jstring JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_brushPresetName(JNIEnv *env, jobject, jint index)
{
    const QString name = core()->brushPresetName(index);
    return reverieQStringToJstring(env, name);
}

JNIEXPORT jstring JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_brushPresetPath(JNIEnv *env, jobject, jint index)
{
    const QString path = core()->brushPresetPath(index);
    return reverieQStringToJstring(env, path);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setBrushCacheBudgetMb(JNIEnv *, jobject, jint budgetMb)
{
    core()->setBrushCacheBudgetMb(static_cast<int>(budgetMb));
}

JNIEXPORT jstring JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_brushPresetPaintOpId(JNIEnv *env, jobject, jint index)
{
    const QString id = core()->brushPresetPaintOpId(index);
    return reverieQStringToJstring(env, id);
}

JNIEXPORT jstring JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_brushPresetCompositeOp(JNIEnv *env, jobject, jint index)
{
    const QString op = core()->brushPresetCompositeOp(index);
    return reverieQStringToJstring(env, op);
}

JNIEXPORT jstring JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_currentBrushPaintOpId(JNIEnv *env, jobject)
{
    const QString id = core()->currentBrushPaintOpId();
    return reverieQStringToJstring(env, id);
}

JNIEXPORT jstring JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_brushPresetTipFilename(JNIEnv *env, jobject, jint index)
{
    const QString tip = core()->brushPresetTipFilename(index);
    return reverieQStringToJstring(env, tip);
}

JNIEXPORT jbyteArray JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_brushPresetThumbData(JNIEnv *env, jobject, jint index)
{
    const QByteArray data = core()->brushPresetThumbData(index);
    const int sz = data.size();
    if (sz <= 0) {
        jbyteArray emptyArr = env->NewByteArray(0);
        if (env->ExceptionCheck()) env->ExceptionClear();
        return emptyArr;
    }
    jbyteArray arr = env->NewByteArray(sz);
    if (!arr || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        jbyteArray emptyArr = env->NewByteArray(0);
        if (env->ExceptionCheck()) env->ExceptionClear();
        return emptyArr;
    }
    env->SetByteArrayRegion(arr, 0, sz,
                            reinterpret_cast<const jbyte *>(data.constData()));
    return arr;
}

JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_currentBrushPreset(JNIEnv *, jobject)
{
    return core()->currentBrushPreset();
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setBrushFlow(JNIEnv *, jobject, jdouble flow)
{
    core()->setBrushFlow(flow);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setBrushSpacing(JNIEnv *, jobject, jdouble v)
{
    core()->setBrushSpacing(v);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setBrushAngle(JNIEnv *, jobject, jdouble v)
{
    core()->setBrushAngle(v);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setBrushScatter(JNIEnv *, jobject, jdouble v)
{
    core()->setBrushScatter(v);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setBrushFade(JNIEnv *, jobject, jdouble v)
{
    core()->setBrushFade(v);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setBrushSoftness(JNIEnv *, jobject, jdouble v)
{
    core()->setBrushSoftness(v);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setBrushRatio(JNIEnv *, jobject, jdouble v)
{
    core()->setBrushRatio(v);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setBrushSharpness(JNIEnv *, jobject, jdouble v)
{
    core()->setBrushSharpness(v);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setBrushRotation(JNIEnv *, jobject, jdouble v)
{
    core()->setBrushRotation(v);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setBrushSmudgeRate(JNIEnv *, jobject, jdouble v)
{
    core()->setBrushSmudgeRate(v);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setBrushSmudgeLength(JNIEnv *, jobject, jdouble v)
{
    core()->setBrushSmudgeLength(v);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setBrushAirbrush(JNIEnv *, jobject, jboolean enabled, jdouble rate)
{
    core()->setBrushAirbrush(enabled == JNI_TRUE, rate);
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_strokeAirbrushTick(JNIEnv *, jobject)
{
    return core()->strokeAirbrushTick() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setPresetIsEraser(JNIEnv *, jobject, jboolean eraser)
{
    core()->setPresetIsEraser(eraser == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setBrushCompositeOp(JNIEnv *env, jobject, jstring op)
{
    const std::string utf8 = reverieJstringToStd(env, op);
    core()->setBrushCompositeOp(QString::fromUtf8(utf8.data(), static_cast<int>(utf8.size())));
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setBrushMirror(JNIEnv *, jobject, jboolean flipX, jboolean flipY)
{
    core()->setBrushMirror(flipX == JNI_TRUE, flipY == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setMinDabStepEnabled(JNIEnv *, jobject, jboolean enabled)
{
    core()->setMinDabStepEnabled(enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setBrushColor(JNIEnv *env, jobject, jstring color)
{
    const std::string utf8 = reverieJstringToStd(env, color);
    core()->setBrushColorName(QString::fromUtf8(utf8.data(), static_cast<int>(utf8.size())));
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setBrushOpacity(JNIEnv *, jobject, jdouble opacity)
{
    core()->setBrushOpacity(opacity);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_touchStrokeStart(JNIEnv *, jobject, jdouble x, jdouble y, jdouble pressure)
{
    core()->touchStrokeStart(x, y, pressure);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_touchStrokeStartWithSensors(
    JNIEnv *, jobject, jdouble x, jdouble y, jdouble pressure,
    jdouble tiltX, jdouble tiltY, jdouble rotation)
{
    core()->touchStrokeStart(x, y, pressure, tiltX, tiltY, rotation);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_touchStrokeStartWithTime(
    JNIEnv *, jobject, jdouble x, jdouble y, jdouble pressure, jdouble timeSeconds)
{
    core()->touchStrokeStart(x, y, pressure, 0.0, 0.0, 0.0, timeSeconds);
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_touchStrokeMove(JNIEnv *, jobject, jdouble x, jdouble y, jdouble pressure)
{
    return core()->touchStrokeMove(x, y, pressure) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_touchStrokeMoveWithTime(
    JNIEnv *, jobject, jdouble x, jdouble y, jdouble pressure, jdouble timeSeconds)
{
    return core()->touchStrokeMove(x, y, pressure, 0.0, 0.0, 0.0, timeSeconds) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_resetStrokeCounter(JNIEnv *, jobject)
{
    core()->resetStrokeCounter();
}

// Batched stroke transport: drains all samples accumulated by the Kotlin UI
// thread in ONE JNI call. coords layout supports either [x,y,p,tiltX,tiltY,rotation]
// (stride 6) or [x,y,p] (stride 3) for backward compatibility. count is the sample count.
// Returns true when any flush painted new ink, so the caller only schedules a display refresh.
static jboolean submitMoveBatch(JNIEnv *env, jfloatArray coords, jint count, bool terminal)
{
    if (!coords || count <= 0) {
        return JNI_FALSE;
    }
    const jsize len = env->GetArrayLength(coords);
    if (count > len / 3) return JNI_FALSE;
    jfloat *c = env->GetFloatArrayElements(coords, nullptr);
    if (!c) {
        return JNI_FALSE;
    }
    const bool painted = core()->touchStrokeMoveBatchInternal(c, int(len), int(count), terminal);
    env->ReleaseFloatArrayElements(coords, c, JNI_ABORT);
    return painted ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_touchStrokeMoveBatch(JNIEnv *env, jobject, jfloatArray coords, jint count)
{
    return submitMoveBatch(env, coords, count, false);
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_touchStrokeMoveBatchWithTerminal(JNIEnv *env, jobject, jfloatArray coords, jint count)
{
    return submitMoveBatch(env, coords, count, true);
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_touchStrokeKickIdle(JNIEnv *, jobject)
{
    return core()->touchStrokeKickIdle() ? JNI_TRUE : JNI_FALSE;
}

// 对称实时镜像: 把一条镜像折线画进当前已经打开的原生笔触。
// 缓冲固定为 7 元 [x,y,p,tiltX,tiltY,rotation,timeSeconds], 长度必须精确等于
// count * 7, 避免和实时 6 元缓冲混用。
// s12-F1: strokeSeq 是这批点所属笔画的笔画号; 返回 1 = 接受, 0 = 拒绝 (Kotlin 走抬笔重放),
// -1 = 过期 (引擎当前没有打开这一笔)。参数非法时报 0 (与旧版 false 一致)。
static jint submitMirrorBatch(JNIEnv *env, jfloatArray coords, jint count, jint branchIndex, jint strokeSeq, bool terminal)
{
    if (!coords || count <= 0) {
        return 0;
    }
    const jsize len = env->GetArrayLength(coords);
    if (count > len / 7 || len != count * 7) {
        return 0;
    }
    jfloat *c = env->GetFloatArrayElements(coords, nullptr);
    if (!c) {
        return 0;
    }
    const reverie::MirrorBatchAction action = core()->paintMirrorPolyline(c, count, 7, branchIndex, strokeSeq, terminal);
    env->ReleaseFloatArrayElements(coords, c, JNI_ABORT);
    return reverie::mirrorBatchResultCode(action);
}

JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_touchStrokeMirrorBatch(
    JNIEnv *env, jobject, jfloatArray coords, jint count, jint branchIndex, jint strokeSeq)
{
    return submitMirrorBatch(env, coords, count, branchIndex, strokeSeq, false);
}

JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_touchStrokeMirrorBatchWithTerminal(
    JNIEnv *env, jobject, jfloatArray coords, jint count, jint branchIndex, jint strokeSeq)
{
    return submitMirrorBatch(env, coords, count, branchIndex, strokeSeq, true);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setMirrorStrokeSeq(JNIEnv *, jobject, jint strokeSeq)
{
    core()->setMirrorStrokeSeq(strokeSeq);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_touchStrokeEnd(JNIEnv *, jobject)
{
    core()->touchStrokeEnd();
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_touchStrokeCancel(JNIEnv *, jobject)
{
    core()->touchStrokeCancel();
}

// ---- 插件 dab 级笔迹会话 (只做参数搬运, 会话状态机在 ReverieCoreStroke.cpp) ----
// 返回码见 ReverieCore::PluginStrokeResult: 0 = 成功, 负数 = 失败码;
// pluginStrokeDab 返回本批实际落墨的 dab 数 (>= 0) 或负数失败码。

JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_pluginStrokeBegin(JNIEnv *, jobject)
{
    return core()->pluginStrokeBegin();
}

JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_pluginStrokeDab(
    JNIEnv *env, jobject, jfloatArray coords, jint count)
{
    if (!coords || count <= 0) {
        // 参数非法也必须回滚会话 (core 侧同样的失败分支都回滚), 否则会话停在半开
        core()->pluginStrokeCancel();
        return ReverieCore::kPluginStrokeErrBadArgs;
    }
    const jsize len = env->GetArrayLength(coords);
    jfloat *c = env->GetFloatArrayElements(coords, nullptr);
    if (!c) {
        core()->pluginStrokeCancel();
        return ReverieCore::kPluginStrokeErrBadArgs;
    }
    const int painted = core()->pluginStrokeDab(c, int(len), int(count));
    env->ReleaseFloatArrayElements(coords, c, JNI_ABORT);
    return painted;
}

JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_pluginStrokeEnd(JNIEnv *, jobject)
{
    return core()->pluginStrokeEnd();
}

JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_pluginStrokeCancel(JNIEnv *, jobject)
{
    return core()->pluginStrokeCancel();
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setStrokeReplayClock(JNIEnv *, jobject, jdouble pixelsPerSecond)
{
    core()->setStrokeReplayClock(pixelsPerSecond);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setStrokeReplaySeed(JNIEnv *, jobject, jint seed)
{
    core()->setStrokeReplaySeed(seed);
}

JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_currentStrokeSeed(JNIEnv *, jobject)
{
    return core()->currentStrokeSeed();
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_lastFlushHadInk(JNIEnv *, jobject)
{
    return core()->lastFlushHadInk() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_stashOpenStrokePatch(JNIEnv *, jobject)
{
    return core()->stashOpenStrokePatch() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_restoreStashedStrokePatchOpen(JNIEnv *, jobject)
{
    return core()->restoreStashedStrokePatchOpen() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_commitStashedStrokePatch(JNIEnv *, jobject)
{
    core()->commitStashedStrokePatch();
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_revertOpenRestorePatch(JNIEnv *, jobject)
{
    core()->revertOpenRestorePatch();
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_discardStashedStrokePatch(JNIEnv *, jobject)
{
    core()->discardStashedStrokePatch();
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_scratchpadStart(JNIEnv *, jobject, jint w, jint h)
{
    return core()->scratchpadStart(w, h) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_scratchpadStrokeStart(JNIEnv *, jobject, jdouble x, jdouble y, jdouble pressure, jdouble tiltX, jdouble tiltY, jdouble rotation)
{
    return core()->scratchpadStrokeStart(x, y, pressure, tiltX, tiltY, rotation) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_scratchpadStrokeMove(JNIEnv *, jobject, jdouble x, jdouble y, jdouble pressure, jdouble tiltX, jdouble tiltY, jdouble rotation)
{
    return core()->scratchpadStrokeMove(x, y, pressure, tiltX, tiltY, rotation) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_scratchpadStrokeEnd(JNIEnv *, jobject)
{
    core()->scratchpadStrokeEnd();
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_scratchpadClear(JNIEnv *, jobject)
{
    core()->scratchpadClear();
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_scratchpadRender(JNIEnv *env, jobject, jobject bitmap)
{
    if (!bitmap) return JNI_FALSE;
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
    bool ok = core()->scratchpadRender(static_cast<quint8 *>(pixels), info.width, info.height, info.stride);
    AndroidBitmap_unlockPixels(env, bitmap);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_scratchpadEnd(JNIEnv *, jobject)
{
    core()->scratchpadEnd();
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_renderBrushStrokePreview(JNIEnv *env, jobject, jint presetIndex, jobject bitmap)
{
    if (!bitmap) return JNI_FALSE;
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
    memset(pixels, 0, size_t(info.height) * size_t(info.stride));
    const bool ok = core()->renderBrushStrokePreview(presetIndex, static_cast<quint8 *>(pixels), info.width, info.height, info.stride);
    AndroidBitmap_unlockPixels(env, bitmap);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jfloatArray JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_getCurrentBrushOutline(JNIEnv *env, jobject)
{
    const QVector<float> pts = core()->currentBrushOutline();
    if (pts.isEmpty()) {
        return nullptr;
    }
    jfloatArray arr = env->NewFloatArray(pts.size());
    if (!arr) {
        return nullptr;
    }
    env->SetFloatArrayRegion(arr, 0, pts.size(), pts.constData());
    return arr;
}
}



