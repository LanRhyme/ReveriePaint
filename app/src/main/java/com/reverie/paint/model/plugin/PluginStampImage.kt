/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginStampImage.kt - layers.stampImage 的纯逻辑校验 (无 Android 依赖, 可单测)
 */
package com.reverie.paint.model.plugin

/** 单张局部贴图的边长上限 (2048x2048)；只限制贴图自身, 不限制文档总像素 */
const val PLUGIN_STAMP_IMAGE_MAX_EDGE: Int = 2048

/** 局部贴图编码字节上限 (PNG/WebP 原始字节) */
const val PLUGIN_STAMP_IMAGE_MAX_BYTES: Int = 16 * 1024 * 1024

/** base64 字符上限: 解码前先挡住超长输入, 给换行/空白留少量余量 */
const val PLUGIN_STAMP_IMAGE_BASE64_MAX_CHARS: Int =
    ((PLUGIN_STAMP_IMAGE_MAX_BYTES + 2) / 3) * 4 + 4096

/** 校验单张贴图尺寸；宽度或高度任一超过 2048 直接拒绝 */
fun validatePluginStampImageDimensions(width: Int, height: Int): String? {
    if (width <= 0 || height <= 0) return "image has invalid dimensions"
    if (width > PLUGIN_STAMP_IMAGE_MAX_EDGE || height > PLUGIN_STAMP_IMAGE_MAX_EDGE) {
        return "image too large (${width}x${height}, max " +
            "${PLUGIN_STAMP_IMAGE_MAX_EDGE}x${PLUGIN_STAMP_IMAGE_MAX_EDGE})"
    }
    return null
}

/** PNG/WebP 文件头校验；只接受这两种编码, 不接受任意 BitmapFactory 可解码格式 */
fun isPluginStampImagePngOrWebp(bytes: ByteArray): Boolean {
    if (bytes.size >= 8 &&
        bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
        bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
        bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()
    ) {
        return true
    }
    return bytes.size >= 12 &&
        bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
        bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
        bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
}

/** 校验贴图编码字节: 非空、不超 16 MiB、必须是 PNG/WebP */
fun validatePluginStampImageBytes(bytes: ByteArray): String? {
    if (bytes.isEmpty()) return "image data is empty"
    if (bytes.size > PLUGIN_STAMP_IMAGE_MAX_BYTES) {
        return "image data too large (${bytes.size} bytes, max ${PLUGIN_STAMP_IMAGE_MAX_BYTES})"
    }
    if (!isPluginStampImagePngOrWebp(bytes)) return "image must be PNG or WebP"
    return null
}

/** 贴图矩形与文档是否相交；允许部分出画, 但至少要有像素落在文档内 */
fun pluginStampImageIntersectsCanvas(
    docWidth: Int,
    docHeight: Int,
    x: Int,
    y: Int,
    width: Int,
    height: Int,
): Boolean {
    if (docWidth <= 0 || docHeight <= 0 || width <= 0 || height <= 0) return false
    return x.toLong() < docWidth && y.toLong() < docHeight &&
        x.toLong() + width > 0 && y.toLong() + height > 0
}
