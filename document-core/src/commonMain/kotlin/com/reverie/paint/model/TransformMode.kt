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
