/*
 * JNI bridge: comic panel (分格) entry points
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

#include <jni.h>
#include <string.h>

#include <QString>

#include "ReverieCore.h"

#include "reverie_jni_common.h"

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_panelMeta(JNIEnv *env, jobject, jint index)
{
    const QString json = core()->panelMeta(index);
    // 约定: 无/非分格返回 null (Kotlin 侧 String?), 有元数据返回非空串
    if (json.isEmpty()) return nullptr;
    return reverieQStringToJstring(env, json);
}

JNIEXPORT void JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_setPanelMeta(JNIEnv *env, jobject, jint index, jstring json)
{
    if (!json) {
        core()->setPanelMeta(index, QString());
        return;
    }
    const std::string utf8 = reverieJstringToStd(env, json);
    core()->setPanelMeta(index, QString::fromUtf8(utf8.data(), static_cast<int>(utf8.size())));
}

JNIEXPORT jboolean JNICALL
Java_com_reverie_paint_core_ReverieCoreBridge_paintPanelQuad(JNIEnv *env, jobject, jint layerIndex,
                                                             jfloatArray cornersXY, jint argb,
                                                             jboolean eraseFill, jboolean antiAlias)
{
    if (!cornersXY) return JNI_FALSE;
    const jsize len = env->GetArrayLength(cornersXY);
    if (len < 6) return JNI_FALSE; // 至少一个三角形: x0,y0,x1,y1,x2,y2 (切分/合并可产出多边形)
    jfloat *xy = env->GetFloatArrayElements(cornersXY, nullptr);
    QVector<QPointF> corners;
    corners.reserve(len / 2);
    for (int i = 0; i + 1 < len; i += 2) {
        corners.append(QPointF(qreal(xy[i]), qreal(xy[i + 1])));
    }
    env->ReleaseFloatArrayElements(cornersXY, xy, JNI_ABORT);
    const bool painted = core()->paintPanelQuad(layerIndex, corners,
                                                quint32(argb), eraseFill == JNI_TRUE,
                                                antiAlias == JNI_TRUE);
    return painted ? JNI_TRUE : JNI_FALSE;
}

} // extern "C"
