/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PaintViewModelPluginPixels.kt - 脚本插件像素级读写与几何变换 Host API 实现 (ViewModel partial)
 *
 * 像素写回复用滤镜三步协议 (beginFilterPreviewMulti 备份 → pluginShaderWritePreview 选区混合
 * → commitFilterMulti 单步撤销), 不新增 JNI; 暴露给脚本的像素为**预乘** RGBA8 (与引擎 8bit
 * 预乘 BGRA 仅差通道序, 行优先, 原点在画布左上), 与 shader 插件 uInput/输出约定一致。几何变换直接走
 * 引擎自带事务 (自带撤销步)
 */
package com.reverie.paint.core

import android.graphics.Bitmap
import android.util.Base64
import com.reverie.paint.core.plugin.PluginHostBridge
import com.reverie.paint.model.plugin.validatePluginPixelRegion
import org.json.JSONObject
import java.nio.ByteBuffer

private const val PIXEL_OP_TIMEOUT_MS = 8_000L

/** 像素/几何操作前置门: 滤镜会话或变换预览在途时引擎状态不可叠加 (读主线程快照, 不在工作线程读 Compose 状态) */
internal fun pluginGeometryBlockReason(snap: PluginDispatchSnapshot): String? = when {
    snap.pluginFilterSessionActive -> "plugin filter session active"
    snap.filterAdjustActive -> "filter session active"
    snap.transformPreviewActive -> "transform preview active"
    else -> null
}

/**
 * pixels.read: 读图层区域像素 → {width, height, format:"rgba8_premul", data:<base64>}
 *
 * 区域缺省为整幅文档; 单次上限见 PluginPixelRegion (1M 像素), 文档上限 4M 像素
 */
internal fun PaintViewModel.pluginPixelsRead(snap: PluginDispatchSnapshot, index: Int, args: JSONObject): String {
    pluginGeometryBlockReason(snap)?.let { return PluginHostBridge.error(it) }
    val w = snap.docWidth
    val h = snap.docHeight
    val x = args.optInt("x", 0)
    val y = args.optInt("y", 0)
    val rw = args.optInt("width", w - x)
    val rh = args.optInt("height", h - y)
    validatePluginPixelRegion(w, h, x, y, rw, rh)?.let { return PluginHostBridge.error(it) }
    var full: Bitmap? = null
    // 引擎超时后仍在读该位图: 放弃 recycle, 交由 GC, 避免与引擎线程 use-after-free
    var recycle = true
    return try {
        val src = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        full = src
        val read = engineSync(timeoutMs = PIXEL_OP_TIMEOUT_MS) {
            ReverieCoreBridge.pluginShaderReadSource(index, src)
        }
        if (read == null) {
            recycle = false
            return pluginSyncFailure("engine timeout")
        }
        if (!read) return PluginHostBridge.error("cannot read layer pixels")
        // 裸字节行拷贝: 不用 Bitmap.createBitmap(src,x,y,w,h) 裁剪, 避免经 Skia 语义通道
        // (预乘/色彩空间) 改写 JNI 写入的预乘 RGBA 字节
        val buf = ByteBuffer.allocate(w * h * 4)
        src.copyPixelsToBuffer(buf)
        val pixels = buf.array()
        val rowBytes = rw * 4
        // 整幅读取时不必再拷一份区域数组
        val region = if (x == 0 && y == 0 && rw == w && rh == h) {
            pixels
        } else {
            ByteArray(rw * rh * 4).also { out ->
                for (row in 0 until rh) {
                    System.arraycopy(pixels, ((y + row) * w + x) * 4, out, row * rowBytes, rowBytes)
                }
            }
        }
        val data = Base64.encodeToString(region, Base64.NO_WRAP)
        PluginHostBridge.ok(
            JSONObject()
                .put("width", rw)
                .put("height", rh)
                .put("format", "rgba8_premul")
                .put("data", data),
        )
    } catch (_: OutOfMemoryError) {
        PluginHostBridge.error("out of memory")
    } finally {
        if (recycle) full?.recycle()
    }
}

/**
 * pixels.write: 把 base64 预乘 RGBA8 区域写回图层 (选区存在时只写选区内), 包成单步撤销
 *
 * data 长度必须恰为 width*height*4; 预乘不变式 (颜色通道 ≤ alpha) 由插件自行保证, 宿主不逐像素校验;
 * 区域外像素保持不变
 */
internal fun PaintViewModel.pluginPixelsWrite(snap: PluginDispatchSnapshot, index: Int, label: String, args: JSONObject): String {
    pluginGeometryBlockReason(snap)?.let { return PluginHostBridge.error(it) }
    val w = snap.docWidth
    val h = snap.docHeight
    val x = args.optInt("x", 0)
    val y = args.optInt("y", 0)
    val rw = args.optInt("width", 0)
    val rh = args.optInt("height", 0)
    validatePluginPixelRegion(w, h, x, y, rw, rh)?.let { return PluginHostBridge.error(it) }
    val encoded = args.optString("data", "")
    if (encoded.isEmpty()) return PluginHostBridge.error("data required (base64 rgba8_premul)")
    // 先按区域应有长度卡住再解码: base64 上限 = ceil(raw/3)*4 + 换行冗余, 避免超大字符串直接进解码器
    val rawBytes = rw.toLong() * rh * 4
    if (encoded.length > (rawBytes + 2) / 3 * 4 + 4096) {
        return PluginHostBridge.error("data too large for region")
    }
    val patch = try {
        Base64.decode(encoded, Base64.DEFAULT)
    } catch (_: IllegalArgumentException) {
        return PluginHostBridge.error("data is not valid base64")
    } catch (_: OutOfMemoryError) {
        return PluginHostBridge.error("out of memory")
    }
    if (patch.size != rw * rh * 4) return PluginHostBridge.error("data length must be width*height*4")
    var full: Bitmap? = null
    var recycle = true
    return try {
        val dst = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        full = dst
        val buf = ByteBuffer.allocate(w * h * 4)
        var failure: String? = null
        var committed = false
        val done = engineSync(notify = true, timeoutMs = PIXEL_OP_TIMEOUT_MS) {
            val targets = intArrayOf(index)
            // 引擎真身复核: beginFilterPreviewMulti 第一行会 clear() 备份表, 若 UI 滤镜会话在途,
            // 这里 begin 会抹掉它的备份导致用户无法撤销。两个 op 都在引擎线程串行, 查到在途就整条放弃。
            if (ReverieCoreBridge.filterPreviewActive()) {
                failure = "filter session active"
                return@engineSync false
            }
            ReverieCoreBridge.beginFilterPreviewMulti(targets)
            try {
                if (!ReverieCoreBridge.pluginShaderReadSource(index, dst)) {
                    failure = "cannot read layer pixels"
                    return@engineSync false
                }
                dst.copyPixelsToBuffer(buf)
                val pixels = buf.array()
                val rowBytes = rw * 4
                for (row in 0 until rh) {
                    System.arraycopy(patch, row * rowBytes, pixels, ((y + row) * w + x) * 4, rowBytes)
                }
                buf.rewind()
                dst.copyPixelsFromBuffer(buf)
                if (!ReverieCoreBridge.pluginShaderWritePreview(targets, dst)) {
                    failure = "cannot write layer pixels"
                    return@engineSync false
                }
                ReverieCoreBridge.commitFilterMulti(targets, label)
                committed = true
                true
            } finally {
                // 只要没走到提交 (任何失败或异常) 就回滚备份, 否则引擎残留半提交的滤镜会话
                if (!committed) ReverieCoreBridge.cancelFilterMulti(targets)
            }
        }
        if (done == null) {
            recycle = false
            return pluginSyncFailure("engine timeout")
        }
        val err = failure
        if (err != null) return PluginHostBridge.error(err)
        PluginHostBridge.ok(true)
    } catch (_: OutOfMemoryError) {
        PluginHostBridge.error("out of memory")
    } finally {
        if (recycle) full?.recycle()
    }
}

/** layers.flip: 图层内容水平/垂直翻转 (引擎自带撤销事务) */
internal fun PaintViewModel.pluginLayersFlip(snap: PluginDispatchSnapshot, index: Int, horizontal: Boolean): String {
    pluginGeometryBlockReason(snap)?.let { return PluginHostBridge.error(it) }
    val done = engineSync(notify = true, timeoutMs = PIXEL_OP_TIMEOUT_MS) {
        if (horizontal) ReverieCoreBridge.flipLayerHorizontal(index) else ReverieCoreBridge.flipLayerVertical(index)
        true
    } ?: return pluginSyncFailure("engine timeout")
    return PluginHostBridge.ok(done)
}

/**
 * layers.transform: 缩放/错切/旋转/平移图层内容 (引擎按目标内容并集中心为轴, 或用显式 origin),
 * 引擎自带单步复合撤销; 返回 false 表示这次变换没写出任何像素
 */
internal fun PaintViewModel.pluginLayersTransform(snap: PluginDispatchSnapshot, index: Int, args: JSONObject): String {
    pluginGeometryBlockReason(snap)?.let { return PluginHostBridge.error(it) }
    val sx = args.optDouble("scaleX", 1.0)
    val sy = args.optDouble("scaleY", 1.0)
    val shx = args.optDouble("shearX", 0.0)
    val shy = args.optDouble("shearY", 0.0)
    val rotDeg = args.optDouble("rotationDeg", 0.0)
    val tx = args.optDouble("translateX", 0.0)
    val ty = args.optDouble("translateY", 0.0)
    val ox = args.optDouble("originX", -1.0)
    val oy = args.optDouble("originY", -1.0)
    val values = doubleArrayOf(sx, sy, shx, shy, rotDeg, tx, ty, ox, oy)
    if (values.any { !it.isFinite() }) return PluginHostBridge.error("invalid transform values")
    if (sx == 0.0 || sy == 0.0) return PluginHostBridge.error("scale must be non-zero")
    if (kotlin.math.abs(sx) > 64.0 || kotlin.math.abs(sy) > 64.0 ||
        kotlin.math.abs(shx) > 64.0 || kotlin.math.abs(shy) > 64.0
    ) {
        return PluginHostBridge.error("transform magnitude too large")
    }
    if (kotlin.math.abs(rotDeg) > 36000.0 || kotlin.math.abs(tx) > 1.0e6 || kotlin.math.abs(ty) > 1.0e6) {
        return PluginHostBridge.error("transform magnitude too large")
    }
    val rad = Math.toRadians(rotDeg)
    val applied = engineSync(notify = true, timeoutMs = PIXEL_OP_TIMEOUT_MS) {
        ReverieCoreBridge.applyTransformLayers(intArrayOf(index), sx, sy, shx, shy, rad, tx, ty, ox, oy)
    } ?: return pluginSyncFailure("engine timeout")
    return PluginHostBridge.ok(applied)
}

/**
 * layers.fill: 用不透明 #rrggbb 填充图层
 *
 * 引擎只对填充图层生效, 且按整幅文档矩形填充 (不看选区); 非填充层返回 false
 */
internal fun PaintViewModel.pluginLayersFill(snap: PluginDispatchSnapshot, index: Int, hexColor: String): String {
    pluginGeometryBlockReason(snap)?.let { return PluginHostBridge.error(it) }
    val argb = (0xFF000000L or java.lang.Long.parseLong(hexColor.substring(1), 16)).toInt()
    val applied = engineSync(notify = true, timeoutMs = PIXEL_OP_TIMEOUT_MS) {
        ReverieCoreBridge.setFillLayerColor(index, argb)
    } ?: return pluginSyncFailure("engine timeout")
    return PluginHostBridge.ok(applied)
}

/** canvas.flip: 整幅画布水平/垂直翻转 */
internal fun PaintViewModel.pluginCanvasFlip(snap: PluginDispatchSnapshot, horizontal: Boolean): String {
    pluginGeometryBlockReason(snap)?.let { return PluginHostBridge.error(it) }
    val done = engineSync(notify = true, timeoutMs = PIXEL_OP_TIMEOUT_MS) {
        if (horizontal) ReverieCoreBridge.flipCanvasHorizontal() else ReverieCoreBridge.flipCanvasVertical()
        true
    } ?: return pluginSyncFailure("engine timeout")
    return PluginHostBridge.ok(done)
}

/** canvas.crop: 裁剪画布 (尺寸镜像/渲染尺寸/延时摄影与 cropCanvas 保持一致) */
internal fun PaintViewModel.pluginCanvasCrop(snap: PluginDispatchSnapshot, x: Int, y: Int, w: Int, h: Int): String {
    pluginGeometryBlockReason(snap)?.let { return PluginHostBridge.error(it) }
    var newSize: Pair<Int, Int>? = null
    val done = engineSync(
        notify = false,
        timeoutMs = PIXEL_OP_TIMEOUT_MS,
        afterMain = {
            val sz = newSize
            if (sz != null && sz.first > 0 && sz.second > 0) {
                coreW = sz.first
                coreH = sz.second
                if (sz.first != docWidth || sz.second != docHeight) {
                    docWidth = sz.first
                    docHeight = sz.second
                    checkBrushSizeLimit()
                    triggerTimelapseCapture(isChanged = true, force = true)
                }
            }
            renderW = -1
            renderH = -1
            syncLayersFromNative()
            notifyLayerChanged(pixelChanged = true)
        },
    ) {
        ReverieCoreBridge.cropCanvas(x, y, w, h)
        newSize = ReverieCoreBridge.docWidth() to ReverieCoreBridge.docHeight()
        true
    } ?: return pluginSyncFailure("engine timeout")
    return PluginHostBridge.ok(done)
}
