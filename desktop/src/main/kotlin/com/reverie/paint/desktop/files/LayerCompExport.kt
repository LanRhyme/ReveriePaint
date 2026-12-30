// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.AuthorProfile
import com.reverie.paint.model.LayerComp
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.File
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Engine queue only. A cancelled or failed batch must never publish even the first complete entry. */
internal fun exportLayerComps(
    file: File,
    destination: FileVersion?,
    items: List<LayerComp>,
    archive: Boolean,
    dpi: Int,
    author: AuthorProfile?,
    progress: (Int) -> Unit,
    cancelled: () -> Boolean,
): Boolean {
    val extension = if (archive) "zip" else "png"
    if (!file.extension.equals(extension, ignoreCase = true)) fail(FileError.EXTENSION)
    if (items.isEmpty() || !archive && items.size != 1) fail(FileError.TRANSFER)
    if (cancelled()) return false
    val info = Core.info()
    checkCanvas(info.width, info.height, info.planeCount)
    val snapshots = items.toList()
    fun checkActive() {
        if (cancelled()) throw CompExportCancelled()
    }
    try {
        atomicWrite(file, destination) { output ->
            val image = BufferedImage(info.width, info.height, BufferedImage.TYPE_INT_ARGB)
            val pixels = (image.raster.dataBuffer as DataBufferInt).data
            fun encode(out: OutputStream, comp: LayerComp, number: Int) {
                checkActive()
                progress(number)
                checkActive()
                transfer(Core.renderLayerComp(comp, pixels))
                checkActive()
                writePng(out, image, dpi, author)
            }

            if (archive) {
                ZipOutputStream(output).use { zip ->
                    zip.setLevel(Deflater.NO_COMPRESSION)
                    snapshots.forEachIndexed { index, comp ->
                        zip.putNextEntry(ZipEntry(comp.entryName(index + 1)))
                        encode(zip, comp, index + 1)
                        zip.closeEntry()
                    }
                }
            } else {
                encode(output, snapshots.single(), 1)
            }
            checkActive()
        }
    } catch (failure: FileFailure) {
        // atomicWrite wraps exceptions raised by the encoder. Do not mask a real I/O or render failure.
        if (failure.cause is CompExportCancelled) return false
        throw failure
    }
    return true
}

private class CompExportCancelled : Exception()

private val windowsDevice = Regex("""(?i)(CON|CONIN[$]|CONOUT[$]|PRN|AUX|NUL|(COM|LPT)[1-9¹²³])""")

internal fun LayerComp.suggestedPngName(): String {
    val file = fileName()
    val reserved = windowsDevice.matches(file.substringBefore('.').trimEnd())
    return boundedPngName(if (reserved) "_" else "", file)
}

/** The numbered prefix disambiguates repeated names and Windows devices such as CON or AUX. */
private fun LayerComp.entryName(number: Int) =
    boundedPngName(number.toString().padStart(3, '0') + "_", fileName())

private fun boundedPngName(prefix: String, file: String): String {
    val bytes = file.encodeToByteArray()
    if (prefix.length + bytes.size <= 255) return prefix + file
    // Fit one filesystem component after extraction, without splitting a UTF-8 code point.
    var end = 255 - prefix.length - ".png".length
    while (bytes[end].toInt() and 0xc0 == 0x80) end--
    val name = bytes.decodeToString(0, end).trimEnd(' ', '.')
    return prefix + name + ".png"
}
