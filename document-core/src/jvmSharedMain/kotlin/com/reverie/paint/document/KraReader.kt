// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipFile

// A paint device has a tile stream, default pixel and optional embedded profile.
private val ProjectArchiveCodec.kraEntryLimit get() = 3 * limits.maxLayers + 2 * MAX_STORED_SELECTIONS + 16

// Structural rows have no path. The manifest requires at least one paint device.
private val RasterProject.kraRoot get() = sources.first { it.path.isNotEmpty() }.path.substringBefore('/')

fun ProjectArchiveCodec.openKra(file: File): ZipFile = openBoundedZip(file, kraEntryLimit)

/** Metadata and previews never require decompressing any layer pixels. */
fun ProjectArchiveCodec.readKraManifest(zip: ZipFile): RasterProject = inspectKra(zip).project

private fun ProjectArchiveCodec.inspectKra(zip: ZipFile): KraManifest {
    val names = zip.checkedFileNames(kraEntryLimit)
    val mime = zip.getEntry("mimetype") ?: fail(ProjectIssue.DAMAGED)
    // Some Krita 2 templates leave the MIME entry empty. The IMAGE type is checked in all cases.
    if (mime.size != 0L) valid(zip.readEntry("mimetype", 64).decodeToString() == "application/x-krita")
    val (project, selectionSources) = readKraManifest(zip.readEntry("maindoc.xml"), limits, xml)
    limits.validate(project.document)
    val root = project.kraRoot
    val allowed = mutableSetOf(
        "mimetype", "maindoc.xml", "documentinfo.xml", "preview.png", "mergedimage.png",
        "$root/annotations/icc", "$root/animation/index.xml",
    )
    val layers = project.document.layers.toMutableList()
    for ((index, source) in project.sources.withIndex()) {
        val path = source.path
        if (path.isEmpty()) continue
        valid(path in names && "$path.defaultpixel" in names)
        allowed.add(path)
        allowed.add("$path.defaultpixel")
        allowed.add("$path.icc")
        source.maskPath?.let { mask ->
            valid(mask in names)
            allowed.add(mask)
            // Android omits the sidecar and initializes its mask white. Krita saves an explicit
            // byte. Other defaults would alter the coverage of an expanded canvas.
            val sidecar = "$mask.defaultpixel"
            if (sidecar in names) {
                allowed.add(sidecar)
                val value = zip.readEntry(sidecar, 1).single().toInt() and 255
                supported(value == 0 || value == 255)
                val layer = layers[index]
                layers[index] = layer.copy(node = layer.node.copy(maskDefaultBlack = value == 0))
            }
        }
    }
    for (source in selectionSources) {
        valid(source.path in names && "${source.path}.defaultpixel" in names)
        allowed.add(source.path)
        allowed.add("${source.path}.defaultpixel")
    }
    // In particular, never reduce keyframed channels or orphaned masks to the first frame.
    supported(allowed.containsAll(names))
    return KraManifest(project.copy(document = project.document.copy(layers = layers)), selectionSources)
}

/** Import-only. Complete every layer and close the archive before a host can install the document. */
fun ProjectArchiveCodec.readKra(file: File, beforeTransfer: (RasterDocument) -> Unit): RasterTransfer =
    openKra(file).use { zip ->
        val (project, selectionSources) = inspectKra(zip)
        val doc = project.document
        beforeTransfer(doc)
        zip.checkKraProfile(project.kraRoot + "/annotations/icc")
        val masks = arrayOfNulls<IntArray>(doc.layers.size)
        val pixels = Array(doc.layers.size) { index ->
            if (!doc.layers[index].node.paint) return@Array IntArray(0)
            val source = project.sources[index]
            zip.checkKraProfile(source.path + ".icc")
            val pixel = zip.readEntry(source.path + ".defaultpixel", 4)
            valid(pixel.size == 4)
            val default = ByteBuffer.wrap(pixel).order(ByteOrder.LITTLE_ENDIAN).int
            source.maskPath?.let { path ->
                val background = if (doc.layers[index].node.maskDefaultBlack) 0xff000000.toInt() else -1
                masks[index] = zip.readDevice(doc, path, source.maskX, source.maskY, background, KraDevice.Alpha8)
            }
            zip.readDevice(doc, source.path, source.x, source.y, default, KraDevice.Paint)
        }
        val selections = Array(selectionSources.size) { index ->
            val source = selectionSources[index]
            val default = zip.readEntry("${source.path}.defaultpixel", 1)
            valid(default.size == 1)
            val background = 0xff000000.toInt() or ((default[0].toInt() and 255) * 0x010101)
            val values = zip.readDevice(doc, source.path, source.x, source.y, background, KraDevice.Alpha8)
            supported(values.any { it.toByte() != 0.toByte() })
            ByteArray(values.size) { values[it].toByte() }
        }
        RasterTransfer(doc, pixels, project.metadata.dpi, masks, selections)
    }

private fun ZipFile.readDevice(
    doc: RasterDocument, path: String, x: Int, y: Int, default: Int, device: KraDevice,
): IntArray {
    val entry = getEntry(path)
    val crc = CRC32()
    // The tile reader bounds the count from canvas dimensions and reads through EOF.
    return CheckedInputStream(getInputStream(entry), crc).use {
        readKraTiles(it, doc.width, doc.height, default, x, y, device)
    }.also { valid(crc.value == entry.crc) }
}

// Krita can embed a different color space per layer. Only accept the sRGB descriptions
// emitted by the supported writers. Do not pass untrusted profiles to a native color engine.
private fun ZipFile.checkKraProfile(path: String) {
    if (getEntry(path) == null) return
    val data = readEntry(path, 256 * 1024)
    val fields = ByteBuffer.wrap(data)
    valid(data.size >= 132 && fields.int == data.size && data.decodeToString(36, 40) == "acsp")
    supported(data.decodeToString(16, 20) == "RGB ")
    val count = fields.getInt(128)
    valid(count in 1..(data.size - 132) / 12)
    val description = (0 until count).asSequence().map { 132 + it * 12 }.singleOrNull {
        data.decodeToString(it, it + 4) == "desc"
    } ?: fail(ProjectIssue.FEATURES)
    val start = fields.getInt(description + 4)
    val size = fields.getInt(description + 8)
    valid(start in 132..data.size && size in 12..(data.size - start))
    val text = when (data.decodeToString(start, start + 4)) {
        "desc" -> {
            val length = fields.getInt(start + 8)
            valid(length in 1..(size - 12))
            data.decodeToString(start + 12, start + 12 + length)
        }
        "mluc" -> {
            valid(size >= 28 && fields.getInt(start + 8) > 0 && fields.getInt(start + 12) == 12)
            val length = fields.getInt(start + 20)
            val offset = fields.getInt(start + 24)
            valid(offset in 28..size && length in 2..(size - offset) && length % 2 == 0)
            String(data, start + offset, length, Charsets.UTF_16BE)
        }
        else -> fail(ProjectIssue.FEATURES)
    }
    supported(text.trimEnd('\u0000') in kraProfiles)
}
