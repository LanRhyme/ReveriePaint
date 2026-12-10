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
Java_com_reverie_paint_core_ReverieCoreBridge_selectShape(JNIEnv *, jobject, jint kind, jint x1, jint y1, jint x2, jint y2)
{
    core()->selectShape(kind, x1, y1, x2, y2);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_selectPolygon(JNIEnv *env, jobject, jintArray xs, jintArray ys, jint count)
{
    if (count < 3) return;
    jint *px = env->GetIntArrayElements(xs, nullptr);
    jint *py = env->GetIntArrayElements(ys, nullptr);
    QVector<QPoint> pts;
    for (int i = 0; i < count; ++i) pts.append(QPoint(px[i], py[i]));
    env->ReleaseIntArrayElements(xs, px, JNI_ABORT);
    env->ReleaseIntArrayElements(ys, py, JNI_ABORT);
    core()->selectPolygon(pts);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_selectContiguousAt(
    JNIEnv *, jobject, jint x, jint y, jint tolerance, jboolean sampleMerged,
    jint expand, jint feather, jint closeGap, jint smooth)
{
    core()->selectContiguousAt(x, y, tolerance, sampleMerged, expand, feather, closeGap, smooth);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_selectSimilarAt(
    JNIEnv *, jobject, jint x, jint y, jint tolerance, jboolean sampleMerged,
    jint expand, jint feather, jint smooth)
{
    core()->selectSimilarAt(x, y, tolerance, sampleMerged, expand, feather, smooth);
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_beginSelectionPreview(
    JNIEnv *, jobject, jboolean isSimilar, jint x, jint y, jint tolerance, jboolean sampleMerged,
    jint expand, jint feather, jint closeGap, jint smooth)
{
    return core()->beginSelectionPreview(isSimilar, x, y, tolerance, sampleMerged, expand, feather, closeGap, smooth)
        ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_updateSelectionPreview(
    JNIEnv *, jobject, jint tolerance)
{
    core()->updateSelectionPreview(tolerance);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_commitSelectionPreview(JNIEnv *, jobject)
{
    core()->commitSelectionPreview();
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_cancelSelectionPreview(JNIEnv *, jobject)
{
    core()->cancelSelectionPreview();
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_lassoSelect(JNIEnv *env, jobject, jintArray xs, jintArray ys, jint count)
{
    if (count < 3) return;
    jint *px = env->GetIntArrayElements(xs, nullptr);
    jint *py = env->GetIntArrayElements(ys, nullptr);
    QVector<QPoint> pts;
    for (int i = 0; i < count; ++i) pts.append(QPoint(px[i], py[i]));
    env->ReleaseIntArrayElements(xs, px, JNI_ABORT);
    env->ReleaseIntArrayElements(ys, py, JNI_ABORT);
    core()->lassoSelect(pts);
}

JNIEXPORT jintArray JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_magneticLasso(JNIEnv *env, jobject,
                                                            jint fx, jint fy,
                                                            jint tx, jint ty,
                                                            jint radius)
{
    const QVector<QPoint> path = core()->magneticLasso(QPoint(fx, fy), QPoint(tx, ty), radius);
    jintArray arr = env->NewIntArray(jint(path.size() * 2));
    if (!arr) {
        return nullptr;
    }
    std::vector<jint> flat;
    flat.reserve(size_t(path.size()) * 2);
    for (const QPoint &pt : path) {
        flat.push_back(pt.x());
        flat.push_back(pt.y());
    }
    env->SetIntArrayRegion(arr, 0, jint(flat.size()), flat.data());
    return arr;
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_lassoFill(JNIEnv *env, jobject, jintArray xs, jintArray ys, jint count)
{
    jint *px = env->GetIntArrayElements(xs, nullptr);
    jint *py = env->GetIntArrayElements(ys, nullptr);
    QVector<QPoint> pts;
    for (int i = 0; i < count; ++i) {
        pts.append(QPoint(px[i], py[i]));
    }
    env->ReleaseIntArrayElements(xs, px, JNI_ABORT);
    env->ReleaseIntArrayElements(ys, py, JNI_ABORT);
    core()->lassoFill(pts);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_lassoClear(JNIEnv *env, jobject, jintArray xs, jintArray ys, jint count)
{
    jint *px = env->GetIntArrayElements(xs, nullptr);
    jint *py = env->GetIntArrayElements(ys, nullptr);
    QVector<QPoint> pts;
    for (int i = 0; i < count; ++i) {
        pts.append(QPoint(px[i], py[i]));
    }
    env->ReleaseIntArrayElements(xs, px, JNI_ABORT);
    env->ReleaseIntArrayElements(ys, py, JNI_ABORT);
    core()->lassoClear(pts);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_hasSelection(JNIEnv *, jobject)
{
    return core()->hasSelection();
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_selectionMask(JNIEnv *env, jobject)
{
    const QByteArray mask = core()->selectionMask();
    const int sz = mask.size();
    if (sz <= 0) {
        jbyteArray emptyArr = env->NewByteArray(0);
        if (env->ExceptionCheck()) env->ExceptionClear();
        return emptyArr;
    }
    jbyteArray arr = env->NewByteArray(sz);
    if (!arr || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return nullptr;
    }
    env->SetByteArrayRegion(arr, 0, sz,
                            reinterpret_cast<const jbyte *>(mask.constData()));
    return arr;
}

JNIEXPORT jintArray JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_previewLassoOverlay(JNIEnv *env, jobject, jintArray xs, jintArray ys, jint count, jint vw, jint vh)
{
    jsize n = env->GetArrayLength(xs);
    if (n < 3 || n != env->GetArrayLength(ys)) {
        return nullptr;
    }
    QVector<QPoint> pts;
    pts.reserve(int(n));
    jint *xbuf = env->GetIntArrayElements(xs, nullptr);
    jint *ybuf = env->GetIntArrayElements(ys, nullptr);
    for (int i = 0; i < int(qMin<jsize>(n, count)); ++i) {
        pts.append(QPoint(xbuf[i], ybuf[i]));
    }
    env->ReleaseIntArrayElements(xs, xbuf, JNI_ABORT);
    env->ReleaseIntArrayElements(ys, ybuf, JNI_ABORT);
    const QVector<quint32> px = core()->previewLassoOverlay(pts, vw, vh);
    if (px.isEmpty()) {
        return nullptr;
    }
    jintArray arr = env->NewIntArray(px.size());
    if (!arr) {
        return nullptr;
    }
    env->SetIntArrayRegion(arr, 0, px.size(), reinterpret_cast<const jint *>(px.constData()));
    return arr;
}

JNIEXPORT jintArray JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_selectionOverlayScaled(JNIEnv *env, jobject, jint vw, jint vh)
{
    const QVector<quint32> px = core()->selectionOverlayScaled(vw, vh);
    if (px.isEmpty()) {
        return nullptr;
    }
    jintArray arr = env->NewIntArray(px.size());
    if (!arr) {
        return nullptr;
    }
    env->SetIntArrayRegion(arr, 0, px.size(), reinterpret_cast<const jint *>(px.constData()));
    return arr;
}

JNIEXPORT jintArray JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_selectionOutline(JNIEnv *env, jobject)
{
    const QVector<qint32> pts = core()->selectionOutline();
    if (pts.isEmpty()) {
        return nullptr;
    }
    jintArray arr = env->NewIntArray(pts.size());
    if (!arr) {
        return nullptr;
    }
    env->SetIntArrayRegion(arr, 0, pts.size(), reinterpret_cast<const jint *>(pts.constData()));
    return arr;
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_selectAll(JNIEnv *, jobject)
{
    core()->selectAll();
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_invertSelection(JNIEnv *, jobject)
{
    core()->invertSelection();
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setSelectionMode(JNIEnv *, jobject, jint mode)
{
    core()->setSelectionMode(mode);
}

JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_selectionMode(JNIEnv *, jobject)
{
    return core()->selectionMode();
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_featherSelection(JNIEnv *, jobject, jint radius)
{
    core()->featherSelection(radius);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_expandSelection(JNIEnv *, jobject, jint px)
{
    core()->expandSelection(px);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_contractSelection(JNIEnv *, jobject, jint px)
{
    core()->contractSelection(px);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_applySelectionExpandContract(JNIEnv *, jobject, jint px)
{
    core()->applySelectionExpandContract(px);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_applySelectionModifiers(JNIEnv *, jobject, jint expandPx, jint smoothRadius, jint featherRadius)
{
    core()->applySelectionModifiers(expandPx, smoothRadius, featherRadius);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_smoothSelection(JNIEnv *, jobject, jint radius)
{
    core()->smoothSelection(radius);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_clearSelection(JNIEnv *, jobject)
{
    core()->clearSelection();
}

JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_saveCurrentSelection(JNIEnv *env, jobject, jstring name)
{
    QString n;
    if (name) {
        const char *utf = env->GetStringUTFChars(name, nullptr);
        if (utf) {
            n = QString::fromUtf8(utf);
            env->ReleaseStringUTFChars(name, utf);
        }
    }
    return core()->saveCurrentSelection(n);
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_loadStoredSelection(JNIEnv *, jobject, jint index, jint mode)
{
    return core()->loadStoredSelection(index, mode);
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_deleteStoredSelection(JNIEnv *, jobject, jint index)
{
    return core()->deleteStoredSelection(index);
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_updateStoredSelection(JNIEnv *, jobject, jint index)
{
    return core()->updateStoredSelection(index);
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_renameStoredSelection(JNIEnv *env, jobject, jint index, jstring name)
{
    QString n;
    if (name) {
        const char *utf = env->GetStringUTFChars(name, nullptr);
        if (utf) {
            n = QString::fromUtf8(utf);
            env->ReleaseStringUTFChars(name, utf);
        }
    }
    return core()->renameStoredSelection(index, n);
}

JNIEXPORT jint JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_storedSelectionCount(JNIEnv *, jobject)
{
    return core()->storedSelectionCount();
}

JNIEXPORT jstring JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_storedSelectionName(JNIEnv *env, jobject, jint index)
{
    const QString n = core()->storedSelectionName(index);
    return env->NewStringUTF(n.toUtf8().constData());
}

JNIEXPORT jstring JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_storedSelectionId(JNIEnv *env, jobject, jint index)
{
    const QString id = core()->storedSelectionId(index);
    return env->NewStringUTF(id.toUtf8().constData());
}

JNIEXPORT jintArray JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_storedSelectionThumbnail(JNIEnv *env, jobject, jint index, jint w, jint h)
{
    const QVector<quint32> px = core()->storedSelectionThumbnail(index, w, h);
    if (px.isEmpty()) {
        return nullptr;
    }
    jintArray arr = env->NewIntArray(px.size());
    if (!arr) {
        return nullptr;
    }
    env->SetIntArrayRegion(arr, 0, px.size(), reinterpret_cast<const jint *>(px.constData()));
    return arr;
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_clearStoredSelections(JNIEnv *, jobject)
{
    core()->clearStoredSelections();
}

}

