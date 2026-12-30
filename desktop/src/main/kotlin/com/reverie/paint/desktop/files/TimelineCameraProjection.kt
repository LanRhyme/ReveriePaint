// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.model.CameraKey
import java.awt.AlphaComposite
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage

/**
 * The source may be a cached, held exposure. A camera always samples that unmodified image,
 * even on consecutive frames and on the return leg of a ping-pong or cycle segment.
 */
internal class TimelineCameraProjection(
    width: Int, height: Int, documentWidth: Int, private val whitePaper: Boolean,
) {
    private val pixelsPerUnit = width.toDouble() / documentWidth
    private val output = BufferedImage(
        width, height, if (whitePaper) BufferedImage.TYPE_INT_RGB else BufferedImage.TYPE_INT_ARGB,
    )

    fun frame(input: BufferedImage, camera: CameraKey?): BufferedImage {
        if (camera == null && !whitePaper) return input
        val g = output.createGraphics()
        try {
            g.composite = AlphaComposite.Src
            g.color = if (whitePaper) Color.WHITE else Color(0, true)
            g.fillRect(0, 0, output.width, output.height)
            if (whitePaper) g.composite = AlphaComposite.SrcOver
            if (camera == null) {
                g.drawImage(input, 0, 0, null)
            } else {
                val cx = output.width / 2.0
                val cy = output.height / 2.0
                // Match Android's postScale/postTranslate order and pixel-space convention.
                val transform = AffineTransform().apply {
                    translate(cx - camera.tx * pixelsPerUnit, cy - camera.ty * pixelsPerUnit)
                    scale(camera.scale.toDouble(), camera.scale.toDouble())
                    rotate(Math.toRadians(camera.rotDeg.toDouble()))
                    translate(-cx, -cy)
                }
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                g.drawImage(input, transform, null)
            }
        } finally {
            g.dispose()
        }
        return output
    }
}
