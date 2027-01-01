// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** Local coordinates before scaling, horizontal/vertical shear and rotation. */
data class TransformShape<P>(
    val pivot: P? = null,
    val corners: List<P>? = null,
    val shearX: Float = 0f,
    val shearY: Float = 0f,
)
