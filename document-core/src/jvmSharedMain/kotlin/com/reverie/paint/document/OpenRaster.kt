// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.document.RasterFormat.ORA
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.XMLConstants
import kotlin.math.roundToInt

// OpenRaster specifies full edit locking. A namespaced hint keeps the independent alpha lock
// without changing how other readers composite this layer.
private val layerAttributes = setOf(
    "src", "name", "x", "y", "opacity", "visibility", "composite-op", "edit-locked", "selected",
    "reverie:alpha-locked",
)

/** OpenRaster serializes the topmost layer first. The engine indexes layers from the bottom. */
internal fun ProjectArchiveCodec.readOra(zip: ZipFile): RasterProject {
    val image = xml.read(zip.readEntry("stack.xml"), "image")
    val stack = image.children("stack").singleOrNull() ?: fail(ProjectIssue.FEATURES)
    supported(stack.attr("composite-op", "svg:src-over") == "svg:src-over")
    supported(stack.attr("opacity", "1").toDoubleOrNull() == 1.0 && stack.attr("visibility", "visible") == "visible")
    // A container lock is independent of the individual layers' edit locks.
    supported(stack.attr("edit-locked", "false") == "false")
    supported(stack.int("x", 0) == 0 && stack.int("y", 0) == 0)
    val metadata = image.properties()
    var editable = image.onlyAttributes(oraImageAttributes) && metadata.completeFor(image) &&
        image.attr("xmlns:reverie", EXTENSION) == EXTENSION &&
        image.getAttribute("version") == "0.0.3" && !stack.hasAttributes()
    var selected = -1
    val sources = mutableListOf<LayerSource>()
    val layers = stack.children("layer", limits.maxLayers).asReversed().mapIndexed { index, element ->
        element.children()
        val mode = blendModes[element.attr("composite-op", "svg:src-over")] ?: fail(ProjectIssue.FEATURES)
        val visible = when (element.attr("visibility", "visible")) {
            "visible" -> true
            "hidden" -> false
            else -> fail(ProjectIssue.DAMAGED)
        }
        val locked = element.attr("edit-locked", "false").toBooleanStrictOrNull() ?: fail(ProjectIssue.DAMAGED)
        val alphaLocked = if (element.hasAttributeNS(EXTENSION, "alpha-locked")) {
            element.getAttributeNS(EXTENSION, "alpha-locked").toBooleanStrictOrNull() ?: fail(ProjectIssue.DAMAGED)
        } else false
        val opacity = element.attr("opacity", "1").toDoubleOrNull() ?: fail(ProjectIssue.DAMAGED)
        valid(opacity in 0.0..1.0)
        val alpha = (opacity * 255).roundToInt()
        if (element.attr("selected", "false").toBooleanStrictOrNull() ?: fail(ProjectIssue.DAMAGED)) {
            valid(selected == -1)
            selected = index
        }
        val path = element.getAttribute("src")
        val x = element.int("x", 0)
        val y = element.int("y", 0)
        editable = editable && path == ORA.layerPath(index) && element.onlyAttributes(layerAttributes) &&
            x == 0 && y == 0 && opacity == alpha / 255.0
        sources.add(LayerSource(path, x, y))
        RasterLayer(element.getAttribute("name"), visible, alpha, locked, mode, alphaLocked)
    }
    val active = if (selected == -1) layers.lastIndex else selected
    val document = RasterDocument(image.int("w"), image.int("h"), layers, active)
    return RasterProject(document, sources, editable, metadata = metadata)
}

internal fun ProjectArchiveCodec.writeOra(zip: ZipOutputStream, info: RasterDocument, metadata: RasterMetadata) {
    zip.metadata("stack.xml", xml.write("image") {
        setAttribute("version", "0.0.3")
        setAttribute("w", info.width.toString())
        setAttribute("h", info.height.toString())
        if (metadata.createdTime != null || metadata.strokeCount != null || metadata.elapsedSeconds != null ||
            info.layers.any { it.alphaLocked }
        ) {
            setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns:reverie", EXTENSION)
        }
        putStats(metadata)
        child("stack") {
            for (index in info.layers.indices.reversed()) {
                val layer = info.layers[index]
                child("layer") {
                    setAttribute("src", ORA.layerPath(index))
                    setLayerName(layer.name)
                    setAttribute("x", "0")
                    setAttribute("y", "0")
                    setAttribute("opacity", (layer.opacity / 255.0).toString())
                    setAttribute("visibility", if (layer.visible) "visible" else "hidden")
                    setAttribute("edit-locked", layer.locked.toString())
                    if (layer.alphaLocked) setAttributeNS(EXTENSION, "reverie:alpha-locked", "true")
                    setAttribute("composite-op", compositeOps[layer.blendMode] ?: fail(ProjectIssue.FEATURES))
                    if (index == info.active) setAttribute("selected", "true")
                }
            }
        }
    })
}
