// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.document.RasterFormat.ORA
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.XMLConstants
import kotlin.math.roundToInt
import org.w3c.dom.Element

private val commonAttributes = setOf(
    "name", "x", "y", "opacity", "visibility", "composite-op", "edit-locked", "selected",
    "reverie:clipped", "reverie:inherit-alpha", "reverie:uuid", "reverie:color-label",
    "reverie:mask-src", "reverie:mask-enabled", "reverie:mask-locked", "reverie:mask-name",
    "reverie:mask-default-black", "reverie:mask-opacity", "reverie:mask-selected", "reverie:mask-uuid",
)
private val groupAttributes = commonAttributes + setOf(
    "isolation", "reverie:group-opacity", "reverie:group-composite-op", "reverie:panel", ORA_SELECTION_HOST,
    "reverie:collapsed",
)
private val layerAttributes = commonAttributes + setOf(
    "reverie:mapping", "reverie:reference", "reverie:background",
    "reverie:text-items", "reverie:pattern-src", "reverie:pattern-width", "reverie:pattern-height",
    "src", "reverie:alpha-locked", "reverie:fill-argb", "reverie:paint-fill-argb", "reverie:clone-of",
    "reverie:adjustment", "reverie:stroke", "reverie:ink-src",
)
private val checkedExtensions = listOf(
    "stroke", "reference", "background", "uuid", "color-label", "mask-src", "mask-enabled", "mask-locked", "mask-name",
    "mask-default-black", "mask-opacity", "text-items", "pattern-src", "pattern-width", "pattern-height", "ink-src",
    "fill-argb", "paint-fill-argb", "mask-selected", "mask-uuid", "group-opacity", "group-composite-op", "collapsed",
)

/** ORA serializes the topmost layer first. Children precede their parent in our bottom-first order. */
internal fun ProjectArchiveCodec.readOra(zip: ZipFile): RasterProject {
    val image = xml.read(zip.readEntry("stack.xml"), "image")
    val stack = image.children("stack").singleOrNull() ?: fail(ProjectIssue.FEATURES)
    valid(!image.hasAttributeNS(EXTENSION, "ink-src") && !stack.hasAttributeNS(EXTENSION, "ink-src"))
    valid(image.panelAttribute("panel") == null && stack.panelAttribute("panel") == null)
    valid(stack.panelAttribute("panel-defaults") == null && stack.panelAttribute("collapsed-panels") == null)
    val anchor = ORA_SELECTION_HOST.substringAfter(':')
    valid(!image.hasAttributeNS(EXTENSION, anchor) && !stack.hasAttributeNS(EXTENSION, anchor))
    supported(stack.attr("composite-op", "svg:src-over") == "svg:src-over")
    supported(stack.attr("opacity", "1").toDoubleOrNull() == 1.0 && stack.attr("visibility", "visible") == "visible")
    supported(stack.attr("edit-locked", "false") == "false")
    supported(stack.int("x", 0) == 0 && stack.int("y", 0) == 0)
    val metadata = image.properties()
    var editable = image.onlyAttributes(oraImageAttributes) && metadata.completeFor(image) &&
        image.attr("xmlns:reverie", EXTENSION) == EXTENSION &&
        image.getAttribute("version") == "0.0.3" && !stack.hasAttributes()
    var selected = -1
    var count = 0
    val sources = mutableListOf<LayerSource>()
    val layers = mutableListOf<RasterLayer>()
    val clones = mutableMapOf<Int, String>()
    val selectionGroups = mutableMapOf<Int, String>()
    val collapsedGroups = mutableSetOf<Int>()

    fun readStack(parent: Element, depth: Int) {
        for (element in parent.children("layer", limits.maxLayers, "stack").asReversed()) {
            if (++count > limits.maxLayers || depth > LayerNode.MAX_DEPTH) fail(ProjectIssue.LIMIT)
            val group = element.tagName == "stack"
            if (group) {
                supported(!element.hasAttribute("src"))
                // Legacy stacks lack an explicit isolation marker. Import them as isolated copies.
                if (!element.hasAttribute("isolation")) editable = false
                readStack(element, depth + 1)
            } else {
                element.children()
            }
            val index = layers.size
            if (group) {
                when (element.getAttributeNodeNS(EXTENSION, "collapsed")?.value) {
                    "true" -> collapsedGroups.add(index)
                    "false", null -> Unit
                    else -> editable = false
                }
            }
            element.getAttributeNode(ORA_SELECTION_HOST)?.let { supported(it.namespaceURI == EXTENSION) }
            element.getAttributeNodeNS(EXTENSION, anchor)?.let {
                valid(group)
                selectionGroups[index] = it.value
            }
            val node = element.layerNode(depth, group, index) { clones[index] = it }
            val layer = element.rasterLayer(node)
            if (element.flag("selected")) {
                valid(selected == -1)
                selected = index
            } else {
                // A missing host selection must not redirect the first stroke to the top layer's mask.
                valid(!layer.node.maskSelected)
            }
            val mask = if (layer.node.hasMask) element.getAttributeNS(EXTENSION, "mask-src") else null
            val source = LayerSource(
                element.getAttribute("src"), element.int("x", 0), element.int("y", 0), mask,
                inkPath = element.getAttributeNodeNS(EXTENSION, "ink-src")?.value,
            )
            if (mask != null && mask != oraMaskPath(index)) editable = false
            val expected = if (group) groupAttributes else layerAttributes
            editable = editable && (group || source.path == ORA.layerPath(index)) && element.onlyAttributes(expected) &&
                source.x == 0 && source.y == 0 &&
                (node.passThrough || element.attr("opacity", "1").toDouble() == layer.opacity / 255.0)
            sources.add(source)
            layers.add(layer)
        }
    }

    readStack(stack, 0)
    // A clone can precede its source after reordering. Resolve references only once the tree is complete.
    for ((index, path) in clones) {
        val source = sources.indexOfFirst { it.path == path }
        val layer = layers[index]
        layers[index] = layer.copy(node = layer.node.copy(argument = source))
    }
    val active = if (selected == -1) layers.lastIndex else selected
    val selections = image.readSelections(sources, selectionGroups)
    val document = RasterDocument(image.int("w"), image.int("h"), layers, active, selections)
    val view = metadata.view.copy(collapsedGroups = collapsedGroups)
    return RasterProject(document, sources, editable, metadata = metadata.copy(view = view))
}

private fun String.readOraStroke(): LayerStroke {
    valid(length in 14..18)
    val parts = split(',')
    valid(parts.size == 4 && parts[1].length == 8 && parts[1].all { it in "0123456789abcdefABCDEF" })
    fun decimal(index: Int): Int {
        val value = parts[index]
        valid(value.length in 1..3 && value.all { it in '0'..'9' })
        return value.toInt()
    }
    return LayerStroke(decimal(0), parts[1].toUInt(16).toInt(), decimal(2), decimal(3))
}

private fun Element.layerNode(depth: Int, group: Boolean, index: Int, clone: (String) -> Unit): LayerNode {
    val panel = panelAttribute("panel")
    valid(panelAttribute("panel-defaults") == null && panelAttribute("collapsed-panels") == null)
    valid(group || !hasAttribute("isolation") && panel == null)
    val fill = hasAttributeNS(EXTENSION, "fill-argb")
    val paintedFill = hasAttributeNS(EXTENSION, "paint-fill-argb")
    val pattern = hasAttributeNS(EXTENSION, "pattern-src")
    valid(pattern == hasAttributeNS(EXTENSION, "pattern-width"))
    valid(pattern == hasAttributeNS(EXTENSION, "pattern-height"))
    val linked = hasAttributeNS(EXTENSION, "clone-of")
    val adjustment = hasAttributeNS(EXTENSION, "adjustment")
    val stroke = getAttributeNodeNS(EXTENSION, "stroke")?.value
    val ink = getAttributeNodeNS(EXTENSION, "ink-src")?.value
    valid(adjustment || !hasAttributeNS(EXTENSION, "mapping"))
    valid(listOf(fill, paintedFill, pattern, linked, group, adjustment, stroke != null, ink != null).count { it } <= 1)
    return when {
        group -> {
            val pass = when (attr("isolation", "isolate")) {
                "isolate" -> false
                "auto" -> true
                else -> fail(ProjectIssue.FEATURES)
            }
            LayerNode(LayerKind.Group, depth, passThrough = pass, panelJson = panel)
        }
        ink != null -> {
            valid(ink == oraInkPath(index))
            LayerNode(LayerKind.Vector, depth)
        }
        fill || paintedFill -> {
            val color = getAttributeNS(EXTENSION, if (fill) "fill-argb" else "paint-fill-argb")
            valid(color.length == 8 && color.all { it in "0123456789abcdefABCDEF" })
            LayerNode(if (fill) LayerKind.Fill else LayerKind.PaintedFill, depth, color.toUInt(16).toInt())
        }
        pattern -> {
            valid(getAttributeNS(EXTENSION, "pattern-src") == oraPatternPath(index))
            // Reject values that would overflow or change the other field before packing.
            fun dimension(name: String): Int {
                val raw = getAttributeNS(EXTENSION, name)
                valid(raw.length in 1..5 && raw.all { it in '0'..'9' })
                return raw.toInt().also { valid(it in 1..0xffff) }
            }
            val size = (dimension("pattern-width") shl 16) or dimension("pattern-height")
            LayerNode(LayerKind.Pattern, depth, size)
        }
        adjustment -> {
            val code = getAttributeNS(EXTENSION, "adjustment")
            valid(code.length == 8 && code.all { it.digitToIntOrNull(16) != null })
            val argument = code.toUInt(16).toInt()
            val filter = LayerAdjustment.decode(argument) ?: fail(ProjectIssue.FEATURES)
            val mapping = if (hasAttributeNS(EXTENSION, "mapping")) {
                val raw = getAttributeNS(EXTENSION, "mapping")
                valid(raw.length in 8..8 * LayerMapping.MAX_WORDS && raw.length % 8 == 0)
                valid(raw.all { it.digitToIntOrNull(16) != null })
                val controls = IntArray(raw.length / 8) { raw.substring(8 * it, 8 * it + 8).toUInt(16).toInt() }
                LayerMapping.decode(filter, controls) ?: fail(ProjectIssue.DAMAGED)
            } else null
            LayerNode(LayerKind.Adjustment, depth, argument, mapping = mapping)
        }
        linked -> {
            clone(getAttributeNS(EXTENSION, "clone-of"))
            LayerNode(LayerKind.Clone, depth)
        }
        else -> LayerNode(depth = depth, stroke = stroke?.readOraStroke())
    }
}

private fun Element.flag(name: String): Boolean =
    attr(name, "false").toBooleanStrictOrNull() ?: fail(ProjectIssue.DAMAGED)

private fun Element.rasterLayer(node: LayerNode): RasterLayer {
    val mode = attr("composite-op", "svg:src-over")
    val visible = when (attr("visibility", "visible")) {
        "visible" -> true
        "hidden" -> false
        else -> fail(ProjectIssue.DAMAGED)
    }
    fun extensionFlag(name: String) = if (hasAttributeNS(EXTENSION, name)) {
        getAttributeNS(EXTENSION, name).toBooleanStrictOrNull() ?: fail(ProjectIssue.DAMAGED)
    } else false
    for (name in checkedExtensions) {
        getAttributeNode("reverie:$name")?.let { supported(it.namespaceURI == EXTENSION) }
    }
    val hasMask = hasAttributeNS(EXTENSION, "mask-src")
    valid(hasMask == hasAttributeNS(EXTENSION, "mask-enabled"))
    val maskName = getAttributeNodeNS(EXTENSION, "mask-name")?.value
    valid(hasMask || (maskName == null && !hasAttributeNS(EXTENSION, "mask-locked")))
    valid(hasMask || !hasAttributeNS(EXTENSION, "mask-default-black"))
    valid(hasMask || !hasAttributeNS(EXTENSION, "mask-selected"))
    valid(maskName == null || maskName.isNotEmpty())
    val maskOpacity = getAttributeNodeNS(EXTENSION, "mask-opacity")?.value?.let { value ->
        valid(hasMask && value.length in 1..3 && value.all { it in '0'..'9' })
        value.toInt()
    } ?: 255
    val maskEnabled = if (hasMask) extensionFlag("mask-enabled") else null
    val alphaLocked = extensionFlag("alpha-locked")
    val clipped = extensionFlag("clipped")
    val inherited = extensionFlag("inherit-alpha")
    valid(!clipped || !inherited)
    val alpha = when {
        clipped -> LayerAlpha.Clip
        inherited -> LayerAlpha.Inherit
        else -> LayerAlpha.Normal
    }
    val opacity = attr("opacity", "1").toDoubleOrNull() ?: fail(ProjectIssue.DAMAGED)
    valid(opacity in 0.0..1.0)
    // ORA auto only passes through at full opacity with normal blending. Keep the values used
    // after switching back to isolation separate from the standard, visible ORA attributes.
    if (node.passThrough) supported(mode == "svg:src-over" && opacity == 1.0)
    val savedMode = getAttributeNodeNS(EXTENSION, "group-composite-op")?.value
    val savedOpacity = getAttributeNodeNS(EXTENSION, "group-opacity")?.value
    valid((savedMode == null) == (savedOpacity == null))
    valid(node.passThrough || savedMode == null)
    val blend = blendModes[savedMode ?: mode] ?: fail(ProjectIssue.FEATURES)
    val value = savedOpacity?.let {
        valid(it.length in 1..3 && it.all { digit -> digit in '0'..'9' })
        it.toInt()
    } ?: (opacity * 255).roundToInt()
    return RasterLayer(
        getAttribute("name"), visible, value, flag("edit-locked"), blend, alphaLocked,
        node.copy(
            alpha = alpha, maskEnabled = maskEnabled, maskLocked = extensionFlag("mask-locked"),
            maskSelected = extensionFlag("mask-selected"),
            maskName = maskName.orEmpty(), maskDefaultBlack = extensionFlag("mask-default-black"),
            maskOpacity = maskOpacity, maskUuid = getAttributeNodeNS(EXTENSION, "mask-uuid")?.value,
            textItems = getAttributeNodeNS(EXTENSION, "text-items")?.let {
                valid(it.value.isNotEmpty())
                decodeLayerText(it.value)
            }.orEmpty(),
        ),
        isReference = extensionFlag("reference"), isBackground = extensionFlag("background"),
        uuid = getAttributeNodeNS(EXTENSION, "uuid")?.value,
        colorLabel = layerColorLabel(),
    )
}

internal fun ProjectArchiveCodec.writeOra(zip: ZipOutputStream, info: RasterDocument, metadata: RasterMetadata) {
    zip.metadata("stack.xml", xml.write("image") {
        setAttribute("version", "0.0.3")
        setAttribute("w", info.width.toString())
        setAttribute("h", info.height.toString())
        if (metadata.hasLayerComps || metadata.pigmentMixing != null || metadata.author != null ||
            metadata.view.canvasOrientation != null || metadata.view.collapsedGroups.isNotEmpty() ||
            metadata.panelDefaults != null || metadata.collapsedPanels != null || metadata.createdTime != null ||
            metadata.strokeCount != null || metadata.elapsedSeconds != null || info.selections.isNotEmpty() ||
            info.layers.any { it.isReference || it.isBackground || it.uuid != null || it.colorLabel != 0 } ||
            info.layers.any { it.alphaLocked || it.node.hasText || it.node.hasMask || it.node.alpha != LayerAlpha.Normal ||
                it.node.stroke != null || it.node.panelJson != null || it.node.passThrough || it.node.fill ||
                it.node.kind == LayerKind.Clone || it.node.adjustment || it.node.vector }
        ) {
            setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns:reverie", EXTENSION)
        }
        putStats(metadata)
        val selectionGroups = info.selections.oraGroupSelections { info.layers[it].node.group }
        putSelections(info.selections, selectionGroups)
        child("stack") { writeStack(info, info.layers.lastIndex, 0, selectionGroups, metadata.view.collapsedGroups) }
    })
}

/** Returns the first unconsumed index, i.e. the next sibling of the owning group. */
private fun Element.writeStack(
    info: RasterDocument, start: Int, depth: Int, selectionGroups: Map<Int, String>, collapsedGroups: Set<Int>,
): Int {
    var next = start
    while (next >= 0 && info.layers[next].node.depth == depth) {
        val index = next--
        val layer = info.layers[index]
        val node = layer.node
        child(if (node.group) "stack" else "layer") {
            setLayerName(layer.name)
            setAttribute("x", "0")
            setAttribute("y", "0")
            setAttribute("opacity", if (node.passThrough) "1" else (layer.opacity / 255.0).toString())
            setAttribute("visibility", if (layer.visible) "visible" else "hidden")
            setAttribute("edit-locked", layer.locked.toString())
            if (layer.colorLabel != 0) setAttributeNS(EXTENSION, "reverie:color-label", layer.colorLabel.toString())
            if (layer.isReference) setAttributeNS(EXTENSION, "reverie:reference", "true")
            if (layer.isBackground) setAttributeNS(EXTENSION, "reverie:background", "true")
            layer.uuid?.let { setAttributeNS(EXTENSION, "reverie:uuid", it) }
            if (node.hasText) setAttributeNS(EXTENSION, "reverie:text-items", encodeLayerText(node.textItems))
            node.stroke?.let {
                val color = it.color.toUInt().toString(16).padStart(8, '0')
                setAttributeNS(EXTENSION, "reverie:stroke", "${it.size},$color,${it.position},${it.opacity}")
            }
            if (layer.alphaLocked) setAttributeNS(EXTENSION, "reverie:alpha-locked", "true")
            node.maskEnabled?.let { enabled ->
                setAttributeNS(EXTENSION, "reverie:mask-src", oraMaskPath(index))
                node.maskUuid?.let { setAttributeNS(EXTENSION, "reverie:mask-uuid", it) }
                setAttributeNS(EXTENSION, "reverie:mask-enabled", enabled.toString())
                if (node.maskSelected) setAttributeNS(EXTENSION, "reverie:mask-selected", "true")
                if (node.maskLocked) setAttributeNS(EXTENSION, "reverie:mask-locked", "true")
                if (node.maskDefaultBlack) setAttributeNS(EXTENSION, "reverie:mask-default-black", "true")
                if (node.maskOpacity != 255) {
                    setAttributeNS(EXTENSION, "reverie:mask-opacity", node.maskOpacity.toString())
                }
                if (node.maskName.isNotEmpty()) setAttributeNS(EXTENSION, "reverie:mask-name", node.maskName)
            }
            when (node.alpha) {
                LayerAlpha.Clip -> setAttributeNS(EXTENSION, "reverie:clipped", "true")
                LayerAlpha.Inherit -> setAttributeNS(EXTENSION, "reverie:inherit-alpha", "true")
                LayerAlpha.Normal -> Unit
            }
            val mode = compositeOps[layer.blendMode] ?: fail(ProjectIssue.FEATURES)
            setAttribute("composite-op", if (node.passThrough) "svg:src-over" else mode)
            if (index == info.active) setAttribute("selected", "true")
            if (!node.group) setAttribute("src", ORA.layerPath(index))
            // Preserve raw layers. Readers without Reverie alpha extensions can use mergedimage.png.
            when (node.kind) {
                LayerKind.Group -> {
                    setAttribute("isolation", if (node.passThrough) "auto" else "isolate")
                    if (index in collapsedGroups) setAttributeNS(EXTENSION, "reverie:collapsed", "true")
                    node.panelJson?.let { setAttributeNS(EXTENSION, "reverie:panel", it) }
                    if (node.passThrough && (layer.opacity != 255 || layer.blendMode != "normal")) {
                        setAttributeNS(EXTENSION, "reverie:group-opacity", layer.opacity.toString())
                        setAttributeNS(EXTENSION, "reverie:group-composite-op", mode)
                    }
                    selectionGroups[index]?.let { setAttributeNS(EXTENSION, ORA_SELECTION_HOST, it) }
                    next = writeStack(info, next, depth + 1, selectionGroups, collapsedGroups)
                }
                LayerKind.Fill, LayerKind.PaintedFill -> {
                    val color = node.argument.toUInt().toString(16).padStart(8, '0')
                    val name = if (node.kind == LayerKind.Fill) "reverie:fill-argb" else "reverie:paint-fill-argb"
                    setAttributeNS(EXTENSION, name, color)
                }
                LayerKind.Pattern -> {
                    setAttributeNS(EXTENSION, "reverie:pattern-src", oraPatternPath(index))
                    setAttributeNS(EXTENSION, "reverie:pattern-width", node.patternWidth.toString())
                    setAttributeNS(EXTENSION, "reverie:pattern-height", node.patternHeight.toString())
                }
                LayerKind.Adjustment -> {
                    val code = node.argument.toUInt().toString(16).padStart(8, '0')
                    setAttributeNS(EXTENSION, "reverie:adjustment", code)
                    node.mapping?.let { mapping ->
                        val data = mapping.controls().joinToString("") { it.toUInt().toString(16).padStart(8, '0') }
                        setAttributeNS(EXTENSION, "reverie:mapping", data)
                    }
                }
                LayerKind.Clone -> setAttributeNS(EXTENSION, "reverie:clone-of", ORA.layerPath(node.argument))
                LayerKind.Vector -> setAttributeNS(EXTENSION, "reverie:ink-src", oraInkPath(index))
                LayerKind.Paint -> Unit
            }
        }
    }
    return next
}
