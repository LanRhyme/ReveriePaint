// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.MAX_CANVAS_DPI
import com.reverie.paint.model.MIN_CANVAS_DPI
import kotlin.io.encoding.Base64
import kotlin.math.abs
import kotlin.math.roundToInt
import org.w3c.dom.Element
import org.xml.sax.SAXException

internal const val KRA_NAMESPACE = "http://www.calligra.org/DTD/krita"
internal const val KRA_DTD = "<!DOCTYPE DOC PUBLIC '-//KDE//DTD krita 2.0//EN' '$KRA_NAMESPACE-2.0.dtd'>"
private val kraFile = Regex("layer[0-9]+")
private val kraImageKeys = setOf(
    "name", "width", "height", "mime", "colorspacename", "profile", "description", "x-res", "y-res",
)
private val kraLayerKeys = setOf(
    "name", "filename", "nodetype", "colorspacename", "opacity", "compositeop", "visible", "locked",
    "lockalpha", "clipping", "inherit-alpha", "channelflags", "channellockflags", "selected", "uuid",
    "colorlabel", "color_label", "x", "y", "collapsed", "intimeline", "onionskin", "reverie-background",
)

private val kraCloneKeys = kraLayerKeys + setOf("clonefrom", "clonefromuuid", "clonetype")
private val kraGroupKeys = kraLayerKeys + "passthrough"
private val kraMaskFile = Regex("(?:mask|layer)[0-9]+")
private val kraMaskKeys = setOf(
    "name", "filename", "nodetype", "opacity", "visible", "locked", "selected", "uuid", "colorlabel",
    "color_label", "x", "y", "collapsed", "intimeline", "compositeop", "channelflags",
)

/** Local selection devices follow the document selection order, independent of transparency masks. */
// Krita preserves the original PSD active layer index as a two-byte annotation.
// It does not override Krita's own current selection when importing the KRA.
internal const val KRA_PSD_LAYER_STATE = "PSD Resource Block: 1024"

internal data class KraManifest(
    val project: RasterProject, val selectionSources: List<LayerSource>, val hasPsdLayerState: Boolean,
)

private data class KraClone(val source: String, val projection: Boolean)

/** Import static RGBA8 paint layers, linked clones and isolated groups as an independent document. */
internal fun readKraManifest(bytes: ByteArray, limits: RasterLimits, xml: ManifestXml): KraManifest {
    val doc = xml.kraRoot(bytes)
    supported(doc.attr("xmlns", KRA_NAMESPACE) == KRA_NAMESPACE)
    supported(doc.getAttribute("syntaxVersion") in setOf("2", "2.0"))
    val image = doc.children("IMAGE").singleOrNull() ?: fail(ProjectIssue.DAMAGED)
    supported(image.onlyAttributes(kraImageKeys) && image.getAttribute("mime") == "application/x-kra")
    supported(image.getAttribute("colorspacename") == "RGBA")
    supported(!image.hasAttribute("profile") || image.getAttribute("profile") in supportedSrgbProfiles)
    val directory = image.getAttribute("name")
    valid(directory.isNotBlank() && directory != "." && directory != "..")
    valid(directory.none { it == '/' || it == '\\' || it == ':' || it.isISOControl() })
    // Bound the shared directory before concatenating it with every layer name.
    if (directory.length > 256) fail(ProjectIssue.LIMIT)
    val width = image.int("width")
    val height = image.int("height")
    val layers = mutableListOf<RasterLayer>()
    val sources = mutableListOf<LayerSource>()
    val filenames = mutableSetOf<String>()
    val clones = mutableMapOf<Int, KraClone>()
    val selections = mutableListOf<RasterSelection>()
    val selectionSources = mutableListOf<LayerSource>()

    fun maskPath(mask: Element): String {
        val name = mask.getAttribute("filename")
        if (name.length > 256) fail(ProjectIssue.LIMIT)
        valid(kraMaskFile.matches(name) && filenames.add(name))
        return "$directory/layers/$name.pixelselection"
    }

    var selected: Int? = null
    var count = 0

    // Like OpenRaster, KRA lists the top layer first. Emit children before their parent.
    fun readStack(entries: List<Element>, depth: Int) {
        for (entry in entries.asReversed()) {
            count++
            if (depth > LayerNode.MAX_DEPTH || !limits.fits(width, height, count)) fail(ProjectIssue.LIMIT)
            val kind = when (entry.getAttribute("nodetype")) {
                "grouplayer" -> LayerKind.Group
                "paintlayer" -> LayerKind.Paint
                "clonelayer" -> LayerKind.Clone
                else -> fail(ProjectIssue.FEATURES)
            }
            val group = kind == LayerKind.Group
            // Android writes <layers> and <masks> as siblings. Krita puts a group mask
            // directly among its children. Both layouts share one mask budget and validation.
            val parts = when (kind) {
                LayerKind.Group -> entry.children("layers", 2, "masks", "mask")
                LayerKind.Paint -> entry.children("masks", 2, "mask")
                else -> entry.children()
            }
            val children = if (group) {
                val stack = parts.singleOrNull { it.tagName == "layers" } ?: fail(ProjectIssue.FEATURES)
                // Local selection devices have a separate budget from layers and transparency masks.
                stack.children("layer", limits.maxLayers + MAX_STORED_SELECTIONS, "mask")
            } else emptyList()
            val attachments = parts.filterNot { it.tagName == "layers" }
            val masks = attachments.kraMasks(children.filter { it.tagName == "mask" })
            val transparency = masks.filter { it.getAttribute("nodetype") == "transparencymask" }
            supported(transparency.size <= 1)
            val mask = transparency.singleOrNull()
            if (mask != null) {
                // Only a transparency mask can suppress pass-through in other renderers.
                if (group) supported(!entry.kraFlag("passthrough"))
                count++
                if (!limits.fits(width, height, count)) fail(ProjectIssue.LIMIT)
            }
            val layer = entry.kraLayer(depth, kind, mask)
            val file = entry.getAttribute("filename")
            // Krita numbers groups too. Android omits their filename. Neither stores group pixels.
            if (!group || entry.hasAttribute("filename")) {
                if (file.length > 256) fail(ProjectIssue.LIMIT)
                valid(kraFile.matches(file) && filenames.add(file))
            }
            val x = entry.int("x", 0)
            val y = entry.int("y", 0)
            if (kind == LayerKind.Clone) {
                supported(x == 0 && y == 0)
                val type = entry.getAttribute("clonetype")
                supported(type == "0" || type == "1")
                // A name alone is ambiguous, even across different groups.
                supported(entry.hasAttribute("clonefromuuid"))
                val id = canonicalLayerUuid(entry.getAttribute("clonefromuuid")) ?: fail(ProjectIssue.DAMAGED)
                clones[layers.size] = KraClone(id, projection = type == "0")
            } else if (group) {
                supported(x == 0 && y == 0)
                readStack(children.filter { it.tagName == "layer" }, depth + 1)
            }
            // Group indices are final only once all their descendants have been emitted.
            for (selection in masks) {
                if (selection === mask) continue
                if (selections.size >= MAX_STORED_SELECTIONS) fail(ProjectIssue.LIMIT)
                val path = maskPath(selection)
                val id = selection.getAttributeNode("uuid")?.let {
                    canonicalLayerUuid(it.value) ?: fail(ProjectIssue.DAMAGED)
                } ?: selection.getAttribute("filename")
                selections.add(RasterSelection(id, selection.getAttribute("name"), layers.size))
                selectionSources.add(LayerSource(path, selection.int("x", 0), selection.int("y", 0)))
            }
            val path = if (kind == LayerKind.Paint) "$directory/layers/$file" else ""
            sources.add(LayerSource(
                path, x, y, mask?.let(::maskPath),
                maskX = mask?.int("x", 0) ?: 0, maskY = mask?.int("y", 0) ?: 0,
            ))
            val hostSelected = entry.kraFlag("selected")
            val selectedMasks = masks.count { it.kraFlag("selected") }
            if (hostSelected || selectedMasks > 0) {
                valid(selected == null && selectedMasks <= 1 && !(hostSelected && selectedMasks > 0))
                selected = layers.size
            }
            layers.add(layer)
        }
    }

    val sections = image.kraSections()
    val stack = sections.singleOrNull { it.tagName == "layers" } ?: fail(ProjectIssue.DAMAGED)
    readStack(stack.children("layer", limits.maxLayers), 0)
    valid(layers.isNotEmpty())
    // A clone may precede its source in the bottom-first transfer. Resolve only after reading the tree.
    if (clones.isNotEmpty()) {
        val byId = mutableMapOf<String, Int>()
        for ((index, layer) in layers.withIndex()) {
            val id = canonicalLayerUuid(layer.uuid ?: continue) ?: fail(ProjectIssue.DAMAGED)
            valid(byId.put(id, index) == null)
        }
        for ((index, link) in clones) {
            val source = byId[link.source] ?: fail(ProjectIssue.DAMAGED)
            val node = layers[source].node
            // Desktop clones alias the paint device, not the output of a transparency mask.
            supported(node.paint && !(link.projection && node.hasMask))
            val clone = layers[index]
            layers[index] = clone.copy(node = clone.node.copy(argument = source))
        }
    }
    supported(layers.any { it.node.paint })
    val document = RasterDocument(width, height, layers, selected ?: layers.lastIndex, selections)
    val project = RasterProject(document, sources, editable = false, metadata = RasterMetadata(dpi = image.kraDpi()))
    return KraManifest(project, selectionSources, sections.any { it.tagName == "Annotations" })
}

/** Remove only the known prolog. The shared XML parser continues to forbid DTDs and external resources. */
private fun ManifestXml.kraRoot(bytes: ByteArray): Element {
    if (bytes.size > MAX_MANIFEST_BYTES) fail(ProjectIssue.LIMIT)
    val text = try {
        bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
    } catch (_: java.nio.charset.CharacterCodingException) {
        fail(ProjectIssue.DAMAGED)
    }
    val start = if (text.startsWith("<?xml ")) {
        val end = text.indexOf("?>")
        valid(end >= 0)
        end + 2
    } else 0
    val body = text.substring(start).trimStart()
    val cleaned = when {
        body.startsWith(KRA_DTD) -> body.substring(KRA_DTD.length)
        body.startsWith(KRA_DTD.replace('\'', '"')) -> body.substring(KRA_DTD.length)
        else -> body
    }
    val document = text.take(start) + cleaned
    supported("<!DOCTYPE" !in document && "<!ENTITY" !in document)
    return try {
        read(document.encodeToByteArray(), "DOC")
    } catch (_: SAXException) {
        fail(ProjectIssue.DAMAGED)
    }
}

private fun Element.kraSections(): List<Element> {
    val sections = children(
        "layers", 12, "ProjectionBackgroundColor", "GlobalAssistantsColor", "MirrorAxis",
        "ColorHistory", "Palettes", "resources", "animation", "Annotations",
    )
    valid(sections.distinctBy { it.tagName }.size == sections.size)
    for (section in sections) when (section.tagName) {
        // Krita writes playback preferences even for a static document. Animated layers have keyframes.
        "animation" -> section.children("framerate", 3, "range", "currentTime")
        "Annotations" -> {
            val entry = section.children("Annotation").singleOrNull() ?: fail(ProjectIssue.FEATURES)
            supported(section.attributes.length == 0 && entry.onlyAttributes(setOf("type", "description")))
            supported(entry.getAttribute("type") == KRA_PSD_LAYER_STATE)
            entry.children()
        }
        "ProjectionBackgroundColor" -> {
            val encoded = section.getAttribute("ColorData")
            valid(encoded.length == 8)
            val pixel = try {
                Base64.decode(encoded)
            } catch (_: IllegalArgumentException) {
                fail(ProjectIssue.DAMAGED)
            }
            valid(pixel.size == 4)
            supported(pixel[3].toInt() == 0)
        }
    }
    return sections
}

/** Accept a single storage layout per host, even when a group has several local selections. */
private fun List<Element>.kraMasks(groupMasks: List<Element>): List<Element> {
    val masks = if (groupMasks.isNotEmpty()) {
        supported(isEmpty())
        if (groupMasks.size > MAX_STORED_SELECTIONS + 1) fail(ProjectIssue.LIMIT)
        groupMasks
    } else {
        if (isEmpty()) return emptyList()
        val child = singleOrNull() ?: fail(ProjectIssue.FEATURES)
        if (child.tagName == "mask") listOf(child) else child.children("mask", MAX_STORED_SELECTIONS + 1)
    }
    valid(masks.isNotEmpty())
    for (mask in masks) {
        val keys = when (mask.getAttribute("nodetype")) {
            "transparencymask" -> kraMaskKeys
            "selectionmask" -> {
                // Import the saved coverage. Never turn a saved mask into a live editing constraint.
                mask.kraFlag("active")
                supported(!mask.kraFlag("locked") && mask.int("opacity", 255) == 255)
                kraMaskKeys + "active"
            }
            else -> fail(ProjectIssue.FEATURES)
        }
        supported(mask.onlyAttributes(keys) && mask.attr("compositeop", "normal") == "normal")
        supported(mask.getAttribute("channelflags").isEmpty())
        mask.children()
    }
    return masks
}

private fun Element.kraLayer(depth: Int, kind: LayerKind, mask: Element?): RasterLayer {
    val keys = when (kind) {
        LayerKind.Group -> kraGroupKeys
        LayerKind.Clone -> kraCloneKeys
        else -> kraLayerKeys
    }
    supported(onlyAttributes(keys))
    supported(attr("colorspacename", "RGBA") == "RGBA" && !kraFlag("onionskin"))
    val inherit = kraAlphaOff("channelflags", "inherit-alpha")
    val alpha = when {
        kraFlag("clipping") -> LayerAlpha.Clip
        inherit -> LayerAlpha.Inherit
        else -> LayerAlpha.Normal
    }
    return RasterLayer(
        name = getAttribute("name"), visible = kraFlag("visible", true), opacity = int("opacity", 255),
        locked = kraFlag("locked"), blendMode = blendMode(attr("compositeop", "normal")),
        alphaLocked = kraAlphaOff("channellockflags", "lockalpha"),
        node = LayerNode(
            kind, depth, alpha = alpha, passThrough = kraFlag("passthrough"),
            maskEnabled = mask?.kraFlag("visible", true), maskLocked = mask?.kraFlag("locked") ?: false,
            maskName = mask?.getAttribute("name").orEmpty(), maskOpacity = mask?.int("opacity", 255) ?: 255,
            maskSelected = mask?.kraFlag("selected") ?: false,
        ),
        isBackground = kraFlag("reverie-background"),
        uuid = getAttributeNode("uuid")?.value, colorLabel = layerColorLabel(),
    )
}

/** Krita stores alpha state in the last channel bit. Android additionally writes explicit flags. */
private fun Element.kraAlphaOff(channels: String, flag: String): Boolean {
    val bits = getAttribute(channels)
    val disabled = when (bits) {
        "" -> return kraFlag(flag)
        "1111" -> false
        "1110" -> true
        else -> fail(ProjectIssue.FEATURES)
    }
    valid(!hasAttribute(flag) || kraFlag(flag) == disabled)
    return disabled
}

private fun Element.kraFlag(flag: String, default: Boolean = false) = when (getAttributeNode(flag)?.value) {
    null -> default
    "1", "true" -> true
    "0", "false" -> false
    else -> fail(ProjectIssue.DAMAGED)
}

private fun Element.kraDpi(): Int? {
    val x = getAttribute("x-res").toDoubleOrNull() ?: return null
    val y = getAttribute("y-res").toDoubleOrNull() ?: return null
    if (!x.isFinite() || !y.isFinite()) return null
    val dpi = x.roundToInt()
    // Krita can serialize an integral resolution as 72.0000000000058.
    return dpi.takeIf { it in MIN_CANVAS_DPI..MAX_CANVAS_DPI && abs(x - it) < 1e-4 && abs(y - it) < 1e-4 }
}
