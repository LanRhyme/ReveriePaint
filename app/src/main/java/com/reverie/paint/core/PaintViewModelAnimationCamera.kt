/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import com.reverie.paint.model.AnimationCameraModel
import com.reverie.paint.model.CameraKey

/**
 * 摄影机关键帧 (播放与导出级 animatics): 参数存 REVP 资源 [AnimationCameraModel.ASSET_NAME],
 * 内存镜像 [AnimationState.cameraKeys]。只影响播放预览与导出成片, 不改文档像素。
 */

/** 在当前帧落一个摄影机关键帧 (覆盖同时间旧键) */
internal fun PaintViewModel.animationSetCameraKey(
    tx: Float,
    ty: Float,
    scale: Float,
    rotDeg: Float,
) {
    runCore(after = { syncAnimationFromNativeAfter() }) {
        val key = CameraKey(anim.currentTime, tx, ty, scale, rotDeg)
        val keys = AnimationCameraModel.normalize(anim.cameraKeys + key)
        anim.cameraKeys = keys
        anim.cameraEnabled = true
        ReverieCoreBridge.storeRevAsset(
            AnimationCameraModel.ASSET_NAME,
            AnimationCameraModel.encode(keys).toByteArray(),
        )
    }
}

internal fun PaintViewModel.animationRemoveCameraKey(time: Int) {
    runCore(after = { syncAnimationFromNativeAfter() }) {
        val keys = anim.cameraKeys.filterNot { it.time == time }
        anim.cameraKeys = keys
        ReverieCoreBridge.storeRevAsset(
            AnimationCameraModel.ASSET_NAME,
            AnimationCameraModel.encode(keys).toByteArray(),
        )
    }
}

internal fun PaintViewModel.animationClearCamera() {
    runCore(after = { syncAnimationFromNativeAfter() }) {
        anim.cameraKeys = emptyList()
        anim.cameraEnabled = false
        ReverieCoreBridge.storeRevAsset(AnimationCameraModel.ASSET_NAME, ByteArray(0))
    }
}

/** 引擎同步后回读摄影机资源 (首次), 渲染线程调用 */
internal fun PaintViewModel.syncAnimationCamera() {
    if (anim.cameraProbeDone) return
    val saved = runCatching {
        ReverieCoreBridge.revAssetBytes(AnimationCameraModel.ASSET_NAME)?.decodeToString()
    }.getOrNull()
    anim.cameraKeys = AnimationCameraModel.decode(saved)
    anim.cameraEnabled = anim.cameraKeys.isNotEmpty()
    anim.cameraProbeDone = true
}

/** 当前播放/导出帧的摄影机参数; 未启用或无键时返回 null */
internal fun PaintViewModel.cameraAtFrame(frame: Int): CameraKey? {
    if (!anim.cameraEnabled || anim.cameraKeys.isEmpty()) return null
    val k = AnimationCameraModel.interpolate(anim.cameraKeys, frame)
    return if (AnimationCameraModel.isIdentity(k)) null else k
}

/** Mutable display data stays local to the canvas. Camera keys in saved and undo snapshots are immutable. */
internal class DrawCameraScratch {
    var tx = 0f
    var ty = 0f
    var scale = 1f
    var rotDeg = 0f
}

/** Draw the viewfinder even for an enabled camera with an identity transform. */
internal fun PaintViewModel.fillDrawCamera(frame: Int): Boolean {
    if (!anim.cameraEnabled) return false
    // 启用即显示取景框: 无键/单位变换时框 = 整幅文档 (导出画面 = 全画布)
    val out = anim.drawCameraScratch
    AnimationCameraModel.sample(anim.cameraKeys, frame) { tx, ty, scale, rotDeg ->
        out.tx = tx
        out.ty = ty
        out.scale = scale
        out.rotDeg = rotDeg
    }
    return true
}
/** 滑杆松手时: 当前帧已有关键帧则立即更新 (实时反馈), 没有则不动 (等落键) */
internal fun PaintViewModel.animationUpdateCameraKeyAtCurrent(tx: Float, ty: Float, scale: Float, rotDeg: Float) {
    if (anim.cameraKeys.none { it.time == anim.currentTime }) return
    runCore(after = { syncAnimationFromNativeAfter() }) {
        val keys = AnimationCameraModel.normalize(
            anim.cameraKeys.filterNot { it.time == anim.currentTime } +
                CameraKey(anim.currentTime, tx, ty, scale, rotDeg),
        )
        anim.cameraKeys = keys
        ReverieCoreBridge.storeRevAsset(
            AnimationCameraModel.ASSET_NAME,
            AnimationCameraModel.encode(keys).toByteArray(),
        )
    }
}
