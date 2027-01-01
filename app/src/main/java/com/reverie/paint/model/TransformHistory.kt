/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

enum class TransformMode {
    STANDARD,    // 标准: 等比锁定缩放
    FREE,        // 自由: 自由拉伸缩放
    PERSPECTIVE, // 透视: 4点透视变形
    DISTORT,     // 扭曲: 操控变形-3x3网格(16控制点)
    PUPPET,      // 操控变形: 轮廓三角网格 + ARAP 人偶图钉
}

private const val GESTURE_UNDO_LIMIT = 50

/** Local coordinates before scaling, horizontal/vertical shear and rotation. */
internal data class TransformShape<P>(
    val pivot: P? = null,
    val corners: List<P>? = null,
    val shearX: Float = 0f,
    val shearY: Float = 0f,
)

/**
 * 单次变形手势抬笔前的参数快照。
 *
 * 模型对齐 Infinite Painter `TransformFrame.onUp` 的 downMatrix 模式, 以及 Procreate 的逐手势撤销:
 * 每次抬笔且参数确有变化时压入**手势前**状态, 会话内撤销弹栈还原, 不碰引擎历史栈。
 */
internal class TransformGestureSnapshot<P>(
    val scaleX: Float,
    val scaleY: Float,
    val rotation: Float,
    val tx: Float,
    val ty: Float,
    quadCorners: List<P>,
    meshPoints: List<P>,
    puppetPins: List<PuppetPin> = emptyList(),
    val selectedPuppetPin: Int = -1,
    val shape: TransformShape<P> = TransformShape(),
) {
    val quadCorners = quadCorners.toList()
    val meshPoints = meshPoints.toList()
    val puppetPins = puppetPins.toList()
}

/** 仅保存当前变换会话的手势。P 为不可变坐标，模型层不依赖 UI 的坐标类型。 */
internal class TransformHistory<P> {
    private val entries = ArrayDeque<TransformGestureSnapshot<P>>()

    fun push(snapshot: TransformGestureSnapshot<P>) {
        if (entries.size >= GESTURE_UNDO_LIMIT) entries.removeFirst()
        entries.addLast(snapshot)
    }

    fun pop(): TransformGestureSnapshot<P>? = entries.removeLastOrNull()

    fun clear() = entries.clear()
}
