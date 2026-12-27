// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import java.io.DataInputStream

internal actual fun readSphereLightingMap(size: Int): ByteArray {
    val stream = SphereShading::class.java.getResourceAsStream("/render_orb_gray.bin")
        ?: SphereShading::class.java.classLoader?.getResourceAsStream("render_orb_gray.bin")
        ?: error("render_orb_gray.bin resource not found")
    return DataInputStream(stream).use { input -> ByteArray(size).also { input.readFully(it) } }
}
