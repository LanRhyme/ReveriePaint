/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

/* ============================================================
 * ReverieCorePlugin.cpp - 插件系统引擎域
 *
 * Phase 2: Shader 滤镜像素桥。宿主侧 GLES 运行时负责编译/执行插件 fragment shader,
 * 引擎只负责像素出入与选区混合/投影刷新, 会话生命周期复用滤镜三步协议
 * (beginFilterPreviewMulti 备份 -> pluginShaderWritePreview 预览 -> commitFilterMulti 单步撤销)
 *
 * 像素格式约定: 设备内存为 8bit 预乘 BGRA; 与 GL/脚本交换一律预乘 RGBA (仅 R/B 互换,
 * 宿主不做预乘数学, 插件须自行保证输出 rgb <= a, 否则引擎合成会出现亮边)
 * ============================================================ */
#include "ReverieCoreInternal.h"

bool ReverieCore::pluginShaderReadSource(int index, quint8 *rgbaOut, int w, int h)
{
    if (!rgbaOut || w <= 0 || h <= 0) return false;
    if (w != m_docWidth || h != m_docHeight) return false;
    if (index < 0 || index >= m_layers.size()) return false;

    KisPaintDeviceSP backup = findFilterBackup(index);
    KisPaintDeviceSP src = backup ? backup : layerPaintDeviceFor(m_layers[index]);
    if (!src) return false;

    ensureFilterBuffers(w, h);
    quint8 *orig = m_filterOrigBuffer.data();
    if (!orig) return false;
    src->readBytes(orig, 0, 0, w, h);
    blitBgraToRgbaFast(orig, w * 4, rgbaOut, w * 4, w, h);
    return true;
}

bool ReverieCore::pluginShaderWritePreview(const QVector<int> &indices, const quint8 *rgbaIn, int w, int h)
{
    if (!rgbaIn || w <= 0 || h <= 0) return false;
    if (w != m_docWidth || h != m_docHeight) return false;
    if (m_filterBackups.isEmpty()) return false;

    ensureFilterBuffers(w, h);
    quint8 *work = m_filterWorkBuffer.data();
    quint8 *orig = m_filterOrigBuffer.data();
    if (!work || !orig) return false;

    bool any = false;
    // 无选区时 work 缓冲不会被 blendWithSelectionMask 污染: 整幅只需转换一次, 不必每层重跑
    const bool selectionActive = hasSelection();
    if (!selectionActive) blitBgraToRgbaFast(rgbaIn, w * 4, work, w * 4, w, h);
    for (int index : indices) {
        if (!isLayerEditable(index) || !collabCanEditLayerIndex(index)) continue;
        KisPaintDeviceSP dev = layerPaintDeviceFor(m_layers[index]);
        KisPaintDeviceSP backup = findFilterBackup(index);
        if (!dev || !backup) continue;

        // 有选区时每层重新从 shader 结果转换, 避免上一层的选区混合污染 work 缓冲
        if (selectionActive) blitBgraToRgbaFast(rgbaIn, w * 4, work, w * 4, w, h);
        QImage img(work, w, h, w * 4, QImage::Format_ARGB32_Premultiplied);
        backup->readBytes(orig, 0, 0, w, h);
        const QImage origImg(orig, w, h, w * 4, QImage::Format_ARGB32_Premultiplied);
        if (selectionActive) {
            blendWithSelectionMask(img, origImg, m_selection, 0, 0, w, h);
        }
        dev->writeBytes(img.constBits(), 0, 0, w, h);
        dev->setDirty(QRect(0, 0, w, h));
        any = true;
    }
    if (!any) return false;
    recompositeProjection();
    markDirty();
    return true;
}
