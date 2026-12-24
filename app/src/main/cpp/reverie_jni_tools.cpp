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

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_drawPolygon(JNIEnv *env, jobject, jintArray xs, jintArray ys, jint count, jboolean closed)
{
    if (count < 2) return;
    jint *px = env->GetIntArrayElements(xs, nullptr);
    jint *py = env->GetIntArrayElements(ys, nullptr);
    QVector<QPoint> pts;
    for (int i = 0; i < count; ++i) pts.append(QPoint(px[i], py[i]));
    env->ReleaseIntArrayElements(xs, px, JNI_ABORT);
    env->ReleaseIntArrayElements(ys, py, JNI_ABORT);
    core()->drawPolygon(pts, closed);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_gradientFill(
    JNIEnv *, jobject, jint x1, jint y1, jint x2, jint y2,
    jint type, jint repeat, jboolean reverse, jfloat opacity)
{
    core()->gradientFill(x1, y1, x2, y2, type, repeat, reverse, opacity);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_gradientFillV3(
    JNIEnv *env, jobject,
    jint x1, jint y1, jint x2, jint y2,
    jint type, jint repeat, jboolean reverse,
    jfloat opacity, jstring jBlendMode, jboolean dither,
    jfloatArray jStopPositions, jintArray jStopColors)
{
    const std::string bmUtf8 = reverieJstringToStd(env, jBlendMode);
    QString blendMode = jBlendMode ? QString::fromUtf8(bmUtf8.data(), static_cast<int>(bmUtf8.size())) : QString();

    QVector<QPair<qreal, QColor>> stops;
    if (jStopPositions && jStopColors) {
        jsize count = env->GetArrayLength(jStopPositions);
        jfloat *pos = env->GetFloatArrayElements(jStopPositions, nullptr);
        jint *cols = env->GetIntArrayElements(jStopColors, nullptr);
        stops.reserve(count);
        for (jsize i = 0; i < count; ++i) {
            stops.append(qMakePair((qreal)pos[i], QColor::fromRgba((QRgb)cols[i])));
        }
        env->ReleaseFloatArrayElements(jStopPositions, pos, JNI_ABORT);
        env->ReleaseIntArrayElements(jStopColors, cols, JNI_ABORT);
    }
    core()->gradientFillV3(x1, y1, x2, y2, type, repeat, reverse, opacity, blendMode, dither, stops);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_moveLayerContent(JNIEnv *, jobject, jint dx, jint dy)
{
    core()->moveLayerContent(dx, dy);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_moveLayerContentLayers(
    JNIEnv *env, jobject, jintArray layers, jint dx, jint dy, jboolean ignoreSelection)
{
    QVector<int> list;
    if (layers != nullptr) {
        const jsize n = env->GetArrayLength(layers);
        jint *elems = env->GetIntArrayElements(layers, nullptr);
        for (int i = 0; i < n; ++i) {
            list.append(int(elems[i]));
        }
        env->ReleaseIntArrayElements(layers, elems, JNI_ABORT);
    }
    core()->moveLayerContentLayers(list, dx, dy, ignoreSelection == JNI_TRUE);
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_contentBounds(JNIEnv *env, jobject)
{
    const QRect b = core()->contentBounds();
    jintArray arr = env->NewIntArray(4);
    if (arr) {
        jint v[4] = {b.x(), b.y(), b.width(), b.height()};
        env->SetIntArrayRegion(arr, 0, 4, v);
    }
    return arr;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_contentBoundsLayers(JNIEnv *env, jobject, jintArray layers)
{
    QVector<int> list;
    if (layers != nullptr) {
        const jsize n = env->GetArrayLength(layers);
        jint *elems = env->GetIntArrayElements(layers, nullptr);
        for (int i = 0; i < n; ++i) {
            list.append(int(elems[i]));
        }
        env->ReleaseIntArrayElements(layers, elems, JNI_ABORT);
    }
    const QRect b = core()->contentBounds(list);
    jintArray arr = env->NewIntArray(4);
    if (arr) {
        jint v[4] = {b.x(), b.y(), b.width(), b.height()};
        env->SetIntArrayRegion(arr, 0, 4, v);
    }
    return arr;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_applyTransform(JNIEnv *env, jobject,
                                                             jdouble xscale, jdouble yscale,
                                                             jdouble xshear, jdouble yshear,
                                                             jdouble rotationRad,
                                                             jdouble xtranslate, jdouble ytranslate,
                                                             jdouble originX, jdouble originY)
{
    return core()->applyTransform(xscale, yscale, xshear, yshear,
                                  rotationRad, xtranslate, ytranslate,
                                  originX, originY)
        ? JNI_TRUE
        : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_applyTransformLayers(
    JNIEnv *env, jobject, jintArray layers,
    jdouble xscale, jdouble yscale, jdouble xshear, jdouble yshear,
    jdouble rotationRad, jdouble xtranslate, jdouble ytranslate,
    jdouble originX, jdouble originY)
{
    QVector<int> list;
    if (layers != nullptr) {
        const jsize n = env->GetArrayLength(layers);
        jint *elems = env->GetIntArrayElements(layers, nullptr);
        for (int i = 0; i < n; ++i) {
            list.append(int(elems[i]));
        }
        env->ReleaseIntArrayElements(layers, elems, JNI_ABORT);
    }
    return core()->applyTransformLayers(list, xscale, yscale, xshear, yshear,
                                        rotationRad, xtranslate, ytranslate,
                                        originX, originY)
        ? JNI_TRUE
        : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_applyTransformLayersEx(
    JNIEnv *env, jobject, jintArray layers,
    jdouble xscale, jdouble yscale, jdouble xshear, jdouble yshear,
    jdouble rotationRad, jdouble xtranslate, jdouble ytranslate,
    jdouble originX, jdouble originY, jboolean copyOnly)
{
    QVector<int> list;
    if (layers != nullptr) {
        const jsize n = env->GetArrayLength(layers);
        jint *elems = env->GetIntArrayElements(layers, nullptr);
        for (int i = 0; i < n; ++i) {
            list.append(int(elems[i]));
        }
        env->ReleaseIntArrayElements(layers, elems, JNI_ABORT);
    }
    return core()->applyTransformLayers(list, xscale, yscale, xshear, yshear,
                                        rotationRad, xtranslate, ytranslate,
                                        originX, originY, copyOnly == JNI_TRUE)
        ? JNI_TRUE
        : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_applyPerspectiveTransform(JNIEnv *env, jobject,
                                                                        jdouble x0, jdouble y0,
                                                                        jdouble x1, jdouble y1,
                                                                        jdouble x2, jdouble y2,
                                                                        jdouble x3, jdouble y3,
                                                                        jdouble origX, jdouble origY,
                                                                        jdouble origW, jdouble origH)
{
    return core()->applyPerspectiveTransform(x0, y0, x1, y1, x2, y2, x3, y3,
                                             origX, origY, origW, origH)
        ? JNI_TRUE
        : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_applyPerspectiveTransformLayers(JNIEnv *env, jobject,
                                                                              jintArray layers,
                                                                              jdouble x0, jdouble y0,
                                                                              jdouble x1, jdouble y1,
                                                                              jdouble x2, jdouble y2,
                                                                              jdouble x3, jdouble y3,
                                                                              jdouble origX, jdouble origY,
                                                                              jdouble origW, jdouble origH)
{
    QVector<int> list;
    if (layers != nullptr) {
        const jsize n = env->GetArrayLength(layers);
        jint *elems = env->GetIntArrayElements(layers, nullptr);
        for (int i = 0; i < n; ++i) {
            list.append(int(elems[i]));
        }
        env->ReleaseIntArrayElements(layers, elems, JNI_ABORT);
    }
    return core()->applyPerspectiveTransformLayers(list, x0, y0, x1, y1, x2, y2, x3, y3,
                                                   origX, origY, origW, origH)
        ? JNI_TRUE
        : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_applyWarpMeshTransform(JNIEnv *env, jobject,
                                                                     jdoubleArray origXs, jdoubleArray origYs,
                                                                     jdoubleArray transfXs, jdoubleArray transfYs,
                                                                     jint count,
                                                                     jdouble origX, jdouble origY,
                                                                     jdouble origW, jdouble origH)
{
    if (count <= 0) return JNI_FALSE;
    jdouble *ox = env->GetDoubleArrayElements(origXs, nullptr);
    jdouble *oy = env->GetDoubleArrayElements(origYs, nullptr);
    jdouble *tx = env->GetDoubleArrayElements(transfXs, nullptr);
    jdouble *ty = env->GetDoubleArrayElements(transfYs, nullptr);

    QVector<QPointF> origPoints;
    QVector<QPointF> transfPoints;
    origPoints.reserve(count);
    transfPoints.reserve(count);
    for (int i = 0; i < count; ++i) {
        origPoints.append(QPointF(ox[i], oy[i]));
        transfPoints.append(QPointF(tx[i], ty[i]));
    }

    env->ReleaseDoubleArrayElements(origXs, ox, JNI_ABORT);
    env->ReleaseDoubleArrayElements(origYs, oy, JNI_ABORT);
    env->ReleaseDoubleArrayElements(transfXs, tx, JNI_ABORT);
    env->ReleaseDoubleArrayElements(transfYs, ty, JNI_ABORT);

    return core()->applyWarpMeshTransform(origPoints, transfPoints, origX, origY, origW, origH)
        ? JNI_TRUE
        : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_applyWarpMeshTransformLayers(JNIEnv *env, jobject,
                                                                           jintArray layers,
                                                                           jdoubleArray origXs, jdoubleArray origYs,
                                                                           jdoubleArray transfXs, jdoubleArray transfYs,
                                                                           jint count,
                                                                           jdouble origX, jdouble origY,
                                                                           jdouble origW, jdouble origH)
{
    if (count <= 0) return JNI_FALSE;
    QVector<int> list;
    if (layers != nullptr) {
        const jsize n = env->GetArrayLength(layers);
        jint *elems = env->GetIntArrayElements(layers, nullptr);
        for (int i = 0; i < n; ++i) {
            list.append(int(elems[i]));
        }
        env->ReleaseIntArrayElements(layers, elems, JNI_ABORT);
    }
    jdouble *ox = env->GetDoubleArrayElements(origXs, nullptr);
    jdouble *oy = env->GetDoubleArrayElements(origYs, nullptr);
    jdouble *tx = env->GetDoubleArrayElements(transfXs, nullptr);
    jdouble *ty = env->GetDoubleArrayElements(transfYs, nullptr);

    QVector<QPointF> origPoints;
    QVector<QPointF> transfPoints;
    origPoints.reserve(count);
    transfPoints.reserve(count);
    for (int i = 0; i < count; ++i) {
        origPoints.append(QPointF(ox[i], oy[i]));
        transfPoints.append(QPointF(tx[i], ty[i]));
    }

    env->ReleaseDoubleArrayElements(origXs, ox, JNI_ABORT);
    env->ReleaseDoubleArrayElements(origYs, oy, JNI_ABORT);
    env->ReleaseDoubleArrayElements(transfXs, tx, JNI_ABORT);
    env->ReleaseDoubleArrayElements(transfYs, ty, JNI_ABORT);

    return core()->applyWarpMeshTransformLayers(list, origPoints, transfPoints, origX, origY, origW, origH)
        ? JNI_TRUE
        : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_cropCanvas(JNIEnv *, jobject, jint x, jint y, jint w, jint h)
{
    core()->cropCanvas(x, y, w, h);
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_scaleImage(JNIEnv *, jobject, jint w, jint h, jint filterType)
{
    core()->scaleImage(w, h, filterType);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setNextFillViewport(
    JNIEnv *, jobject, jint x, jint y, jint width, jint height)
{
    if (width <= 0 || height <= 0 || width > 262144 || height > 262144 ||
        x < -131072 || x >= 131072 || y < -131072 || y >= 131072) {
        core()->setNextFillViewport({});
        return;
    }
    core()->setNextFillViewport(QRect(x, y, width, height));
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_floodFillAt(
    JNIEnv *, jobject, jint x, jint y, jint tolerance, jint sampleLayers,
    jint expand, jint feather, jint closeGap, jdouble opacity)
{
    core()->floodFillAt(x, y, tolerance, sampleLayers, expand, feather, closeGap, opacity);
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_beginFillPreview(
    JNIEnv *, jobject, jint x, jint y, jint tolerance, jint sampleLayers,
    jint expand, jint feather, jint closeGap, jdouble opacity)
{
    return core()->beginFillPreview(x, y, tolerance, sampleLayers, expand, feather, closeGap, opacity)
        ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_updateFillPreview(
    JNIEnv *, jobject, jint tolerance)
{
    core()->updateFillPreview(tolerance);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_commitFillPreview(JNIEnv *, jobject)
{
    core()->commitFillPreview();
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_cancelFillPreview(JNIEnv *, jobject)
{
    core()->cancelFillPreview();
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_encloseAndFill(
    JNIEnv *env, jobject, jintArray xs, jintArray ys, jint count,
    jint tolerance, jint sampleLayers, jint expand, jint feather, jint closeGap,
    jint regionSelectionMethod, jint regionColorArgb, jboolean includeContourRegions, jboolean erase)
{
    if (count < 3) return;
    jint *px = env->GetIntArrayElements(xs, nullptr);
    jint *py = env->GetIntArrayElements(ys, nullptr);
    QVector<QPoint> pts;
    pts.reserve(count);
    for (int i = 0; i < count; ++i) pts.append(QPoint(px[i], py[i]));
    env->ReleaseIntArrayElements(xs, px, JNI_ABORT);
    env->ReleaseIntArrayElements(ys, py, JNI_ABORT);
    core()->encloseAndFill(pts, tolerance, sampleLayers, expand, feather, closeGap,
                          regionSelectionMethod, quint32(regionColorArgb), includeContourRegions, erase);
}

JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_pickLayerArgb(JNIEnv *, jobject, jint x, jint y, jint sampleLayers)
{
    return jint(core()->pickLayerArgb(x, y, sampleLayers));
}

JNIEXPORT jstring JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_pickColorAt(JNIEnv *env, jobject, jint x, jint y, jboolean currentLayerOnly)
{
    const QString c = core()->pickColorAt(x, y, currentLayerOnly);
    return c.isEmpty() ? nullptr : reverieQStringToJstring(env, c);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_liquify(JNIEnv *, jobject, jint fx, jint fy, jint tx, jint ty, jdouble strength, jint mode)
{
    core()->liquify(fx, fy, tx, ty, strength, mode);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_liquifyAt(
    JNIEnv *, jobject, jfloat fx, jfloat fy, jfloat tx, jfloat ty, jdouble strength, jint mode)
{
    core()->liquifyAt(fx, fy, tx, ty, strength, mode);
}

// Phase 7(性能, test17 回归): **批量 dab 提交** —— 一次 JNI 调用提交整帧的补点。
//
// 旧路径每个补点一次 JNI(解冻后一帧最多 24 次), 跨语言边界的固定开销 + 每次调用都要
// 重新进入引擎的节流/预览判定, 快速长距离拖动时叠加成可见的帧时间抖动。
// 这里把"引擎线程内循环"搬进 native: Kotlin 只付一次边界成本。
//
// 布局: 每补点 6 个 float —— (fx, fy, tx, ty, strength, mode), 与 `liquify()` 参数同序。
JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_liquifyDabs(JNIEnv *env, jobject, jfloatArray params,
                                                          jint count)
{
    if (params == nullptr || count <= 0) return;
    const int stride = 6;
    if (count > env->GetArrayLength(params) / stride) return;
    jfloat *p = env->GetFloatArrayElements(params, nullptr);
    if (p == nullptr) return;
    core()->liquifyDabs(p, count);
    env->ReleaseFloatArrayElements(params, p, JNI_ABORT);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_liquifyBegin(JNIEnv *env, jobject, jintArray layers)
{
    // Signature must match the Kotlin declaration exactly: JNI resolves by
    // symbol name only and does NOT validate arity - an extra count param
    // read a garbage register and the layer list resolved to nothing
    QVector<int> list;
    if (layers != nullptr) {
        const jsize n = env->GetArrayLength(layers);
        jint *elems = env->GetIntArrayElements(layers, nullptr);
        if (!elems) return; // JNI allocation failure must not dereference a null array.
        for (int i = 0; i < n; ++i) {
            list.append(int(elems[i]));
        }
        env->ReleaseIntArrayElements(layers, elems, JNI_ABORT);
    }
    core()->liquifyBegin(list);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_liquifyEnd(JNIEnv *, jobject)
{
    core()->liquifyEnd();
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_liquifyCancel(JNIEnv *, jobject)
{
    core()->liquifyCancel();
}

// Phase 5 · C3-2 (docs/LIQUIFY-C3-FIELD-PLAN.md §3): 拖动期零引擎解算的两端。
// ① 取"未形变的源像素"给 GPU 场当源纹理 —— 只读图层, 不碰网格/不形变/不写回;
// ② 抬笔把 GPU 算好的像素结果一次性写回 —— 选区/Alpha 锁/脏区/撤销语义与经典路径一致。
JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_liquifyFieldSource(JNIEnv *, jobject, jint x, jint y,
                                                                 jint w, jint h)
{
    return core()->liquifyFieldSource(x, y, w, h) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_liquifyFieldCommit(JNIEnv *env, jobject, jint x,
                                                                 jint y, jint w, jint h,
                                                                 jbyteArray pixels,
                                                                 jboolean bottomUp)
{
    if (pixels == nullptr || w <= 0 || h <= 0) return JNI_FALSE;
    const qint64 need = qint64(w) * qint64(h) * 4;
    if (need <= 0 || qint64(env->GetArrayLength(pixels)) < need) return JNI_FALSE;
    // Krita writeback may lock tiles and composite layers. It must not run in
    // a JNI critical section (which would stall GC while waiting on those locks).
    jbyte *elems = env->GetByteArrayElements(pixels, nullptr);
    if (elems == nullptr) return JNI_FALSE;
    const bool committed = core()->liquifyFieldCommitPtr(
        x, y, w, h, reinterpret_cast<const quint8 *>(elems), bottomUp == JNI_TRUE);
    env->ReleaseByteArrayElements(pixels, elems, JNI_ABORT);
    return committed ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_liquifyFieldMode(JNIEnv *, jobject)
{
    return core()->liquifyFieldMode() ? JNI_TRUE : JNI_FALSE;
}

// Phase 6(稳定性 v2): 分帧物化推进 —— Kotlin 侧在拖动/渲染帧的空闲节奏里调用,
// 每次最多消费 "debug.reverie.lqmatbudget"(默认 4ms) 的落盘量, 把 126ms 的 rebase 尖峰摊开。
// 队列空时是一次空 QVector 检查, 开销可忽略。
JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_liquifyMaterializeTick(JNIEnv *, jobject)
{
    return core()->liquifyMaterializeTick() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jlongArray JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_liquifyStats(JNIEnv *env, jobject)
{
    // 上一次液化 apply 的分段耗时与规模:
    // [total, warp, seed, blit, composite, areaPx, targets, count, precision, cells]。
    // 只在标尺开启时读数 (每秒一次, 引擎线程调用); count 供 Kotlin 判断"是否有新数据"。
    qint64 stats[10] = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
    core()->liquifyStats(stats);
    jlongArray arr = env->NewLongArray(10);
    if (!arr) return nullptr;
    env->SetLongArrayRegion(arr, 0, 10, reinterpret_cast<const jlong *>(stats));
    return arr;
}

JNIEXPORT jlongArray JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_liquifyRebaseStats(JNIEnv *env, jobject)
{
    // Phase 3 埋点 (docs/LIQUIFY-REBASE-INVESTIGATION.md §8): rebase / materialize 生命周期
    // + 拖动热路径的单位成本。
    //   [rebaseCount, reason, flushMs, flushMaxMs, cloneMs, oldAreaPx, newAreaPx,
    //    innerOverflowPx, gridPoints, throttleCount, throttleMs, throttleMaxMs,
    //    callCount, callUs, callMaxUs]
    // 独立于 liquifyStats(不改动它的 10 元契约); rebaseCount / throttleCount / callCount
    // 单调递增, 供 Kotlin 侧算窗口增量。纯诊断, 不参与任何渲染/提交路径。
    qint64 stats[15] = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
    core()->liquifyRebaseStats(stats);
    jlongArray arr = env->NewLongArray(15);
    if (!arr) return nullptr;
    env->SetLongArrayRegion(arr, 0, 15, reinterpret_cast<const jlong *>(stats));
    return arr;
}

JNIEXPORT jfloatArray JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_liquifyGrid(JNIEnv *env, jobject)
{
    // 当前液化网格的只读导出:
    //   [bx, by, bw, bh, columns, rows, precision, count,
    //    (origX, origY, offsetX, offsetY) × count]
    // row-major, 点坐标为文档坐标; 无活动网格时 count = 0(只返回 8 个表头值)。
    // 仅供性能标尺的网格可视化与后续 Preview 原型使用, 不参与任何渲染/提交路径。
    const ReverieCore::LiquifyGridExport g = core()->liquifyGridExport();
    const int total = 8 + g.count * 4;
    QVector<float> buf(total, 0.0f);
    buf[0] = float(g.bounds.x());
    buf[1] = float(g.bounds.y());
    buf[2] = float(g.bounds.width());
    buf[3] = float(g.bounds.height());
    buf[4] = float(g.columns);
    buf[5] = float(g.rows);
    buf[6] = float(g.precision);
    buf[7] = float(g.count);
    for (int i = 0; i < g.count; ++i) {
        const int base = 8 + i * 4;
        buf[base + 0] = float(g.original[i].x());
        buf[base + 1] = float(g.original[i].y());
        buf[base + 2] = float(g.offset[i].x());
        buf[base + 3] = float(g.offset[i].y());
    }
    jfloatArray arr = env->NewFloatArray(total);
    if (!arr) return nullptr;
    env->SetFloatArrayRegion(arr, 0, total, reinterpret_cast<const jfloat *>(buf.constData()));
    return arr;
}

JNIEXPORT jintArray JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_liquifyPreviewMeta(JNIEnv *env, jobject)
{
    // Phase 2A-2 预览元信息: [w, h, docX, docY, docW, docH, seq] —— w = 0 表示当前没有预览。
    // 只有 `setprop debug.reverie.liquifyPreview 1` 且处于括号手势时才会有非零 w。
    jint meta[7] = {0, 0, 0, 0, 0, 0, 0};
    core()->liquifyPreviewMeta(reinterpret_cast<int *>(meta));
    jintArray arr = env->NewIntArray(7);
    if (!arr) return nullptr;
    env->SetIntArrayRegion(arr, 0, 7, meta);
    return arr;
}

JNIEXPORT jbyteArray JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_liquifyPreviewPixels(JNIEnv *env, jobject)
{
    // 预览像素 (RGBA8888, 自上而下)。调用方先取 meta 决定是否需要重新取(seq 变化)。
    jint meta[7] = {0, 0, 0, 0, 0, 0, 0};
    core()->liquifyPreviewMeta(reinterpret_cast<int *>(meta));
    const int bytes = meta[0] * meta[1] * 4;
    if (bytes <= 0) return nullptr;
    QVector<quint8> buf(bytes);
    core()->liquifyPreviewPixels(buf.data());
    jbyteArray arr = env->NewByteArray(bytes);
    if (!arr) return nullptr;
    env->SetByteArrayRegion(arr, 0, bytes, reinterpret_cast<const jbyte *>(buf.constData()));
    return arr;
}

JNIEXPORT jintArray JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_liquifyPreviewSourceMeta(JNIEnv *env, jobject)
{
    // Phase 2B 主机侧(AGSL)绘制的输入元信息: [cropW, cropH, docX, docY, docW, docH, seq]。
    // cropW = 0 表示当前没有可用源裁剪(不在预览态 / 非 8bit BGRA 文档 / 超出预算),
    // 调用方据此回退到引擎侧 CPU 预览。
    jint meta[7] = {0, 0, 0, 0, 0, 0, 0};
    core()->liquifyPreviewSourceMeta(reinterpret_cast<int *>(meta));
    jintArray arr = env->NewIntArray(7);
    if (!arr) return nullptr;
    env->SetIntArrayRegion(arr, 0, 7, meta);
    return arr;
}

// Phase 5 · C3-2 收尾: 与 liquifyPreviewSourcePixels 同一份数据, 但**填进调用方缓冲** ——
// Kotlin 侧因此可以复用同一块 ByteArray, 每段手势不再新分配一份 16MB(4M px 文档)。
// 直接写进 Java 数组(GetByteArrayElements), 中间不再多一次 QVector 拷贝。
JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_liquifyPreviewSourcePixelsInto(JNIEnv *env, jobject,
                                                                            jbyteArray out)
{
    if (out == nullptr) return;
    jint meta[7] = {0, 0, 0, 0, 0, 0, 0};
    core()->liquifyPreviewSourceMeta(reinterpret_cast<int *>(meta));
    const qint64 bytes = qint64(meta[0]) * qint64(meta[1]) * 4;
    if (bytes <= 0) return;
    if (qint64(env->GetArrayLength(out)) < bytes) return;
    jbyte *dst = env->GetByteArrayElements(out, nullptr);
    if (dst == nullptr) return;
    core()->liquifyPreviewSourcePixels(reinterpret_cast<quint8 *>(dst));
    // 0 = 回写并释放
    env->ReleaseByteArrayElements(out, dst, 0);
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_liquifyPreviewUnderlayPixelsInto(
    JNIEnv *env, jobject, jbyteArray out)
{
    if (!out) return JNI_FALSE;
    int meta[7] = {};
    core()->liquifyPreviewSourceMeta(meta);
    const qint64 bytes = qint64(meta[0]) * meta[1] * 4;
    if (bytes <= 0 || env->GetArrayLength(out) < bytes) return JNI_FALSE;
    jbyte *dst = env->GetByteArrayElements(out, nullptr);
    if (!dst) return JNI_FALSE;
    const bool ok = core()->liquifyPreviewUnderlayPixels(reinterpret_cast<quint8 *>(dst));
    env->ReleaseByteArrayElements(out, dst, ok ? 0 : JNI_ABORT);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setLiquifyProfile(JNIEnv *, jobject, jboolean professional,
                                                            jdouble hardness)
{
    core()->setLiquifyProfile(professional == JNI_TRUE, hardness);
}

JNIEXPORT jbyteArray JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_liquifyPreviewSourcePixels(JNIEnv *env, jobject)
{
    // 未形变的 bounds 裁剪(RGBA8888, 1 像素 = 1 文档像素)。只在 rebase 时变,
    // 调用方按 seq 缓存, 不必每个 dab 都取。
    jint meta[7] = {0, 0, 0, 0, 0, 0, 0};
    core()->liquifyPreviewSourceMeta(reinterpret_cast<int *>(meta));
    const int bytes = meta[0] * meta[1] * 4;
    if (bytes <= 0) return nullptr;
    QVector<quint8> buf(bytes);
    core()->liquifyPreviewSourcePixels(buf.data());
    jbyteArray arr = env->NewByteArray(bytes);
    if (!arr) return nullptr;
    env->SetByteArrayRegion(arr, 0, bytes, reinterpret_cast<const jbyte *>(buf.constData()));
    return arr;
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setLiquifyPreviewHostDrawMode(
    JNIEnv *, jobject, jint mode)
{
    // -1 跟随 system property / 0 强制引擎侧叠加(AGSL 初始化失败时的回退入口) / 1 强制主机侧绘制。
    core()->setLiquifyPreviewHostDrawMode(int(mode));
}

// 覆盖层上报"本帧预览真正覆盖的文档矩形"(场通路的裁剪是整篇文档, 真正出图的只有受影响矩形)。
// 引擎据此把这块区域的画布合成换成"不含液化目标图层"的底图, 修掉形变搬走原始像素后的残影。
// w/h <= 0 = 清空。只在引擎线程调用(调用方走 runCore)。
JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setLiquifyPreviewBaseRect(
    JNIEnv *, jobject, jint x, jint y, jint w, jint h)
{
    core()->setLiquifyPreviewBaseRect(int(x), int(y), int(w), int(h));
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setLiquifyBrushSize(JNIEnv *, jobject, jdouble size)
{
    core()->setLiquifyBrushSize(size);
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_drawText(JNIEnv *env, jobject, jint x, jint y, jstring text, jdouble fontSize)
{
    const std::string utf8 = reverieJstringToStd(env, text);
    core()->drawText(x, y, QString::fromUtf8(utf8.data(), static_cast<int>(utf8.size())), fontSize);
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_stampBitmap(
    JNIEnv *env, jobject, jint x, jint y, jobject bitmap)
{
    if (!bitmap) return;
    AndroidBitmapInfo info;
    void *pixels = nullptr;
    if (AndroidBitmap_getInfo(env, bitmap, &info) < 0 ||
        info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
        AndroidBitmap_lockPixels(env, bitmap, &pixels) < 0) {
        return;
    }
    core()->stampBitmap(x, y, (int)info.width, (int)info.height, pixels);
    AndroidBitmap_unlockPixels(env, bitmap);
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setShapeStrokeWidth(JNIEnv *, jobject, jdouble w)
{
    core()->setShapeStrokeWidth(w);
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setShapeFilled(JNIEnv *, jobject, jboolean f)
{
    core()->setShapeFilled(f == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_drawShape(JNIEnv *, jobject, jint kind, jint x1, jint y1, jint x2, jint y2, jboolean filled)
{
    core()->drawShape(kind, x1, y1, x2, y2, filled == JNI_TRUE);
}

static inline void copyTransformPreviewToBitmap(const QImage &outImage, void *pixels, const AndroidBitmapInfo &info)
{
    const QImage &src = (outImage.width() == (int)info.width && outImage.height() == (int)info.height)
        ? outImage
        : outImage.scaled(info.width, info.height, Qt::IgnoreAspectRatio, Qt::SmoothTransformation);
    if (info.stride == info.width * 4 && src.bytesPerLine() == (int)info.width * 4) {
        memcpy(pixels, src.constBits(), size_t(info.width) * info.height * 4);
    } else {
        for (uint32_t y = 0; y < info.height; ++y) {
            memcpy(static_cast<char *>(pixels) + size_t(y) * info.stride,
                   src.constScanLine(y),
                   size_t(info.width) * 4);
        }
    }
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_transformPreviewArea(
    JNIEnv *env, jobject, jintArray layers, jboolean clipboard)
{
    QVector<int> targets;
    if (layers) {
        const jsize n = env->GetArrayLength(layers);
        if (n < 0 || n > core()->layerCount()) return nullptr;
        targets.resize(n);
        if (n > 0) env->GetIntArrayRegion(layers, 0, n, targets.data());
        if (env->ExceptionCheck()) return nullptr;
    }
    const auto area = core()->transformPreviewArea(targets, clipboard == JNI_TRUE);
    if (area.isEmpty()) return nullptr;
    jintArray result = env->NewIntArray(4);
    if (!result) return nullptr;
    const jint values[4] = {area.x(), area.y(), area.width(), area.height()};
    env->SetIntArrayRegion(result, 0, 4, values);
    return env->ExceptionCheck() ? nullptr : result;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_startTransformPreview(JNIEnv *env, jobject, jobject bitmap)
{
    if (!bitmap) return JNI_FALSE;
    QImage outImage;
    bool res = core()->startTransformPreview(QVector<int>(), &outImage);
    if (res && !outImage.isNull()) {
        AndroidBitmapInfo info;
        void *pixels;
        if (AndroidBitmap_getInfo(env, bitmap, &info) >= 0 &&
            info.format == ANDROID_BITMAP_FORMAT_RGBA_8888 &&
            AndroidBitmap_lockPixels(env, bitmap, &pixels) >= 0) {

            copyTransformPreviewToBitmap(outImage, pixels, info);
            AndroidBitmap_unlockPixels(env, bitmap);
            return JNI_TRUE;
        }
    }
    return JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_startTransformPreviewLayers(
    JNIEnv *env, jobject, jintArray layers, jobject bitmap)
{
    if (!bitmap) return JNI_FALSE;
    QVector<int> list;
    if (layers != nullptr) {
        const jsize n = env->GetArrayLength(layers);
        jint *elems = env->GetIntArrayElements(layers, nullptr);
        for (int i = 0; i < n; ++i) {
            list.append(int(elems[i]));
        }
        env->ReleaseIntArrayElements(layers, elems, JNI_ABORT);
    }
    QImage outImage;
    bool res = core()->startTransformPreview(list, &outImage);
    if (res && !outImage.isNull()) {
        AndroidBitmapInfo info;
        void *pixels;
        if (AndroidBitmap_getInfo(env, bitmap, &info) >= 0 &&
            info.format == ANDROID_BITMAP_FORMAT_RGBA_8888 &&
            AndroidBitmap_lockPixels(env, bitmap, &pixels) >= 0) {

            copyTransformPreviewToBitmap(outImage, pixels, info);
            AndroidBitmap_unlockPixels(env, bitmap);
            return JNI_TRUE;
        }
    }
    return JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_startTransformPreviewLayersEx(
    JNIEnv *env, jobject, jintArray layers, jobject bitmap, jboolean copyOnly)
{
    if (!bitmap) return JNI_FALSE;
    QVector<int> list;
    if (layers != nullptr) {
        const jsize n = env->GetArrayLength(layers);
        jint *elems = env->GetIntArrayElements(layers, nullptr);
        for (int i = 0; i < n; ++i) {
            list.append(int(elems[i]));
        }
        env->ReleaseIntArrayElements(layers, elems, JNI_ABORT);
    }
    QImage outImage;
    bool res = core()->startTransformPreview(list, &outImage, copyOnly == JNI_TRUE);
    if (res && !outImage.isNull()) {
        AndroidBitmapInfo info;
        void *pixels;
        if (AndroidBitmap_getInfo(env, bitmap, &info) >= 0 &&
            info.format == ANDROID_BITMAP_FORMAT_RGBA_8888 &&
            AndroidBitmap_lockPixels(env, bitmap, &pixels) >= 0) {

            copyTransformPreviewToBitmap(outImage, pixels, info);
            AndroidBitmap_unlockPixels(env, bitmap);
            return JNI_TRUE;
        }
    }
    if (res) {
        core()->cancelTransformPreview();
    }
    return JNI_FALSE;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_startClipboardTransformPreview(
    JNIEnv *env, jobject, jobject bitmap)
{
    if (!bitmap) return nullptr;
    QImage outImage;
    QVector<int> outBounds;
    if (!core()->startClipboardTransformPreview(&outImage, &outBounds) ||
        outImage.isNull() || outBounds.size() != 4) {
        return nullptr;
    }
    AndroidBitmapInfo info;
    void *pixels;
    if (AndroidBitmap_getInfo(env, bitmap, &info) >= 0 &&
        info.format == ANDROID_BITMAP_FORMAT_RGBA_8888 &&
        AndroidBitmap_lockPixels(env, bitmap, &pixels) >= 0) {
        copyTransformPreviewToBitmap(outImage, pixels, info);
        AndroidBitmap_unlockPixels(env, bitmap);
        jintArray arr = env->NewIntArray(4);
        if (!arr) {
            core()->cancelTransformPreview();
            return nullptr;
        }
        jint buf[4] = { outBounds[0], outBounds[1], outBounds[2], outBounds[3] };
        env->SetIntArrayRegion(arr, 0, 4, buf);
        return arr;
    }
    core()->cancelTransformPreview();
    return nullptr;
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_cancelTransformPreview(JNIEnv *env, jobject)
{
    core()->cancelTransformPreview();
}
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_floodFillPatternAt(
    JNIEnv *env, jobject, jint x, jint y, jint tolerance, jint sampleLayers,
    jint expand, jint feather, jint closeGap, jdouble opacity, jstring operation, jbyteArray data)
{
    if (!data || !operation) return JNI_FALSE;
    const jsize length = env->GetArrayLength(data);
    if (length <= 0 || length > 16 * 1024 * 1024) return JNI_FALSE;
    QByteArray png(length, Qt::Uninitialized);
    env->GetByteArrayRegion(data, 0, length, reinterpret_cast<jbyte *>(png.data()));
    if (env->ExceptionCheck()) return JNI_FALSE;
    std::string opUtf8;
    // 取字符失败 (OOM) 时早退, 与原先 `if (!chars) return JNI_FALSE` 一致
    if (!reverieJstringToStdChecked(env, operation, opUtf8)) return JNI_FALSE;
    const QString op = QString::fromUtf8(opUtf8.data(), static_cast<int>(opUtf8.size()));
    return core()->floodFillPatternAt(x, y, tolerance, sampleLayers, expand, feather, closeGap,
                                     opacity, op, png) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_beginPatternFillPreview(
    JNIEnv *env, jobject, jint x, jint y, jint tolerance, jint sampleLayers,
    jint expand, jint feather, jint closeGap, jdouble opacity, jstring operation, jbyteArray data)
{
    if (!data || !operation) return JNI_FALSE;
    const jsize length = env->GetArrayLength(data);
    if (length <= 0 || length > 16 * 1024 * 1024) return JNI_FALSE;
    QByteArray png(length, Qt::Uninitialized);
    env->GetByteArrayRegion(data, 0, length, reinterpret_cast<jbyte *>(png.data()));
    if (env->ExceptionCheck()) return JNI_FALSE;
    std::string opUtf8;
    // 取字符失败 (OOM) 时早退, 与原先 `if (!chars) return JNI_FALSE` 一致
    if (!reverieJstringToStdChecked(env, operation, opUtf8)) return JNI_FALSE;
    const QString op = QString::fromUtf8(opUtf8.data(), static_cast<int>(opUtf8.size()));
    return core()->beginPatternFillPreview(x, y, tolerance, sampleLayers, expand, feather, closeGap,
                                           opacity, op, png) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_puppetWarpBuildMesh(
    JNIEnv *env, jobject, jint density, jfloat expansion)
{
    int numVerts = 0, numTris = 0;
    QVector<float> verts;
    QVector<int> tris;
    if (!core()->puppetWarpBuildMesh(density, expansion, numVerts, numTris, verts, tris) ||
        numVerts <= 0 || numTris <= 0) {
        return nullptr;
    }
    const int total = 2 + numVerts * 2 + numTris * 3;
    jfloatArray arr = env->NewFloatArray(total);
    if (!arr) return nullptr;
    QVector<float> packed(total);
    packed[0] = float(numVerts);
    packed[1] = float(numTris);
    for (int i = 0; i < numVerts * 2; ++i) {
        packed[2 + i] = verts[i];
    }
    const int triBase = 2 + numVerts * 2;
    for (int i = 0; i < numTris * 3; ++i) {
        packed[triBase + i] = float(tris[i]);
    }
    env->SetFloatArrayRegion(arr, 0, total, packed.constData());
    return arr;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_puppetWarpSolve(
    JNIEnv *env, jobject, jfloatArray pinsFlat, jint pinCount,
    jfloatArray outVerts, jintArray outTriOrder)
{
    if (!outVerts || !outTriOrder) return JNI_FALSE;
    QVector<float> pinsCopy;
    if (pinsFlat && pinCount > 0) {
        const jsize len = env->GetArrayLength(pinsFlat);
        if (len < pinCount * 7) return JNI_FALSE;
        pinsCopy.resize(pinCount * 7);
        env->GetFloatArrayRegion(pinsFlat, 0, pinCount * 7, pinsCopy.data());
    }
    QVector<float> defVerts;
    QVector<int> triOrder;
    if (!core()->puppetWarpSolve(pinsCopy.isEmpty() ? nullptr : pinsCopy.constData(),
                                 pinCount, defVerts, triOrder)) {
        return JNI_FALSE;
    }
    if (env->GetArrayLength(outVerts) < defVerts.size() ||
        env->GetArrayLength(outTriOrder) < triOrder.size()) {
        return JNI_FALSE;
    }
    env->SetFloatArrayRegion(outVerts, 0, defVerts.size(), defVerts.constData());
    env->SetIntArrayRegion(outTriOrder, 0, triOrder.size(), triOrder.constData());
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_puppetWarpCommitLayers(
    JNIEnv *env, jobject, jintArray layers, jfloatArray pinsFlat, jint pinCount)
{
    QVector<int> layerList;
    if (layers) {
        const jsize n = env->GetArrayLength(layers);
        layerList.resize(n);
        if (n > 0) {
            env->GetIntArrayRegion(layers, 0, n, layerList.data());
        }
    }
    QVector<float> pinsCopy;
    if (pinsFlat && pinCount > 0) {
        const jsize len = env->GetArrayLength(pinsFlat);
        if (len < pinCount * 7) return JNI_FALSE;
        pinsCopy.resize(pinCount * 7);
        env->GetFloatArrayRegion(pinsFlat, 0, pinCount * 7, pinsCopy.data());
    }
    return core()->puppetWarpCommitLayers(
        layerList, pinsCopy.isEmpty() ? nullptr : pinsCopy.constData(), pinCount)
        ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_puppetWarpClear(JNIEnv *, jobject)
{
    core()->puppetWarpClear();
}
