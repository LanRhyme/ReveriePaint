// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.AuthorProfile
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.w3c.dom.Element

private const val ARTWORK = "Artwork"
private const val PROFILE = "sRGB built-in"

// The same 588-byte Little CMS sRGB profile as Android's ReverieCoreIccData.cpp.
// Krita expects the IMAGE profile name to match the ICC embedded for each paint device.
private val srgb by lazy {
    checkNotNull(ProjectArchiveCodec::class.java.getResourceAsStream("srgb-built-in.icc")).use { it.readBytes() }
}

fun RasterDocument.canExportKra(): Boolean =
    selections.all { selection ->
        val host = selection.hostIndex?.let(layers::getOrNull)
        host != null && !host.isBackground && host.node.canHostKraSelection
    } && layers.any { it.node.paint } && layers.all {
        !it.isReference && LayerBlend.fromId(it.blendMode)?.canWriteKra(it.node) == true
    }

/**
 * Write an independent static KRA. The host owns the ZIP, appends the preview PNGs and
 * provides one reusable, full-canvas straight ARGB buffer. No projection replaces a layer.
 */
fun ProjectArchiveCodec.writeKra(
    zip: ZipOutputStream, document: RasterDocument, metadata: RasterMetadata, buffer: IntArray,
    readSelection: ((id: String) -> ByteArray)? = null,
    readLayer: (index: Int, mask: Boolean, destination: IntArray) -> Unit,
) {
    supported(document.canExportKra() && (document.selections.isEmpty() || readSelection != null))
    limits.validate(document)
    valid(buffer.size == document.width * document.height)
    val manifest = xml.kraDocument(document, metadata.dpi ?: 300)
    zip.writeMimeType("application/x-krita")
    zip.metadata("maindoc.xml", manifest)
    zip.metadata("documentinfo.xml", xml.documentInfo(metadata.author))
    for ((index, layer) in document.layers.withIndex()) {
        if (layer.node.paint) {
            val path = "$ARTWORK/layers/layer$index"
            readLayer(index, false, buffer)
            zip.putNextEntry(ZipEntry(path))
            writeKraTiles(zip, document.width, document.height, buffer, KraDevice.Paint)
            zip.closeEntry()
            zip.metadata("$path.defaultpixel", ByteArray(4))
            zip.metadata("$path.icc", srgb)
        }
        if (layer.node.hasMask) {
            readLayer(index, true, buffer)
            val mask = "$ARTWORK/layers/mask$index.pixelselection"
            zip.putNextEntry(ZipEntry(mask))
            writeKraTiles(zip, document.width, document.height, buffer, KraDevice.Alpha8)
            zip.closeEntry()
            // Krita 5.2 defaults missing mask tiles to black when this file is absent.
            zip.metadata("$mask.defaultpixel", byteArrayOf(-1))
        }
    }
    document.selections.forEachIndexed { index, selection ->
        val path = "$ARTWORK/layers/${document.selectionFile(index)}.pixelselection"
        val coverage = checkNotNull(readSelection)(selection.id)
        zip.putNextEntry(ZipEntry(path))
        writeKraSelectionTiles(zip, document.width, document.height, coverage)
        zip.closeEntry()
        zip.metadata("$path.defaultpixel", byteArrayOf(0))
    }
}

// Lower mask numbers are reserved for the host layers' transparency masks.
private fun RasterDocument.selectionFile(index: Int) = "mask${layers.size + index}"

private fun ManifestXml.kraDocument(document: RasterDocument, dpi: Int): ByteArray {
    val bytes = write("DOC") {
        setAttribute("xmlns", KRA_NAMESPACE)
        setAttribute("syntaxVersion", "2.0")
        setAttribute("editor", "ReveriePaint")
        setAttribute("kritaVersion", "5.0.0")
        child("IMAGE") {
            setAttribute("name", ARTWORK)
            setAttribute("width", document.width.toString())
            setAttribute("height", document.height.toString())
            setAttribute("mime", "application/x-kra")
            setAttribute("colorspacename", "RGBA")
            setAttribute("profile", PROFILE)
            setAttribute("x-res", dpi.toString())
            setAttribute("y-res", dpi.toString())
            child("layers") { writeKraLayers(document) }
        }
    }
    // Keep Android's fixed public identifier. No external resource is read when writing it.
    return bytes.decodeToString().replaceFirst("<DOC", "$KRA_DTD\n<DOC").encodeToByteArray()
}

private fun Element.writeKraLayers(document: RasterDocument) {
    // Allocate once: either the clone or its source can appear first in Krita's top-first tree.
    val ids = document.layers.map { it.uuid ?: newUuid() }
    // The validated tree is bottom-first. In reverse each group precedes its children.
    val parents = mutableListOf(this)
    for (index in document.layers.indices.reversed()) {
        val layer = document.layers[index]
        val node = layer.node
        while (parents.lastIndex > node.depth) parents.removeAt(parents.lastIndex)
        parents.last().child("layer") {
            setLayerName(layer.name)
            setAttribute("filename", "layer$index")
            setAttribute("nodetype", when (node.kind) {
                LayerKind.Group -> "grouplayer"
                LayerKind.Clone -> "clonelayer"
                else -> "paintlayer"
            })
            setAttribute("colorspacename", "RGBA")
            setAttribute("compositeop", layer.blendMode)
            setAttribute("uuid", ids[index])
            setAttribute("colorlabel", layer.colorLabel.toString())
            setAttribute("channelflags", if (node.alpha == LayerAlpha.Inherit) "1110" else "1111")
            flag("inherit-alpha", node.alpha == LayerAlpha.Inherit)
            if (layer.isBackground) flag("reverie-background", true)
            properties(layer.visible, layer.locked, layer.opacity, index == document.active && !node.maskSelected)
            if (node.kind == LayerKind.Clone) {
                setAttribute("clonefromuuid", ids[node.argument])
                setAttribute("clonefrom", document.layers[node.argument].name)
                setAttribute("clonetype", "1") // Original paint device, independent of the source mask.
            } else if (node.group) {
                flag("passthrough", node.passThrough)
                child("layers") { parents.add(this) }
            } else {
                flag("lockalpha", layer.alphaLocked)
                setAttribute("channellockflags", if (layer.alphaLocked) "1110" else "1111")
            }
            val local = document.selections.indices.filter { document.selections[it].hostIndex == index }
            val writeMasks: Element.() -> Unit = {
                node.maskEnabled?.let { enabled ->
                    child("mask") {
                        setLayerName(node.maskName)
                        setAttribute("nodetype", "transparencymask")
                        setAttribute("filename", "mask$index")
                        setAttribute("uuid", newUuid())
                        properties(enabled, node.maskLocked, node.maskOpacity, node.maskSelected)
                    }
                }
                for (slot in local) child("mask") {
                    setLayerName(document.selections[slot].name)
                    setAttribute("nodetype", "selectionmask")
                    setAttribute("filename", document.selectionFile(slot))
                    setAttribute("uuid", newUuid())
                    flag("active", false)
                    properties(visible = true, locked = false, opacity = 255, selected = false)
                }
            }
            // Krita 5.2 ignores a sibling <masks> block on a group. Its own writer
            // puts the mask inside the group's <layers>, before the child layers.
            if (node.hasMask || local.isNotEmpty()) {
                if (node.group) parents.last().writeMasks() else child("masks", writeMasks)
            }
        }
    }
}

private fun newUuid() = "{${UUID.randomUUID()}}"

private fun Element.flag(key: String, value: Boolean) = setAttribute(key, if (value) "1" else "0")

private fun Element.properties(visible: Boolean, locked: Boolean, opacity: Int, selected: Boolean) {
    flag("visible", visible)
    flag("locked", locked)
    setAttribute("opacity", opacity.toString())
    setAttribute("x", "0")
    setAttribute("y", "0")
    if (selected) setAttribute("selected", "true")
}

private fun ManifestXml.documentInfo(author: AuthorProfile?): ByteArray = write("document-info") {
    setAttribute("xmlns", "http://www.calligra.org/DTD/document-info")
    val creator = author?.nickname?.takeIf { it.isNotBlank() } ?: author?.name ?: "ReveriePaint"
    child("about") {
        field("title", ARTWORK)
        field("initial-creator", creator)
        field("license", author?.copyright)
    }
    child("author") {
        field("full-name", author?.name ?: "ReveriePaint")
        field("creator", creator)
        field("company", author?.organization)
        field("email", author?.email)
        field("contact", author?.website)
    }
}

private fun Element.field(name: String, value: String?) {
    if (value.isNullOrBlank()) return
    checkXmlText(value)
    child(name) { textContent = value }
}
