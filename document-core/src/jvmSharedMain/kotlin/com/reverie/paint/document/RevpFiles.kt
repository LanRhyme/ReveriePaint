// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.document.RasterFormat.REVP
import com.reverie.paint.model.CanvasOrientation
import java.util.UUID
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element

// Android protects index 0 unconditionally. If the document has no suitable paper of its own,
// reserve a hidden background so transparent and editable bottom layers stay editable in ReverieCore.
private const val DESKTOP_APP = "ReveriePaint Desktop"
private const val EXISTING_PAPER = "desktopWhiteBackground"
private val paper = RasterLayer("Background", false, 255, locked = true, alphaLocked = true)

/** The host must also verify the full-resolution pixels before choosing this representation. */
fun RasterDocument.canUseRevpBackground(): Boolean {
    val bottom = layers.firstOrNull() ?: return false
    if (bottom.isReference || layers.indexOfFirst { it.isBackground } > 0) return false
    // Android does not allow changing a paper's label. Keep a tagged ordinary paint layer editable.
    if (bottom.colorLabel != 0 && !bottom.isBackground) return false
    return active in 1..layers.lastIndex && bottom.visible && bottom.locked && bottom.alphaLocked &&
        bottom.opacity == 255 && bottom.blendMode == "normal" && bottom.node == LayerNode()
}

// Android NodeType values. LayerKind codes belong to the desktop engine only.
private const val GROUP = 1
private const val FILL = 2
private const val ADJUSTMENT = 3
private const val VECTOR = 4
private const val CLONE = 5
internal const val REVP_STROKE = 6
private const val CLONE_SOURCE = "desktopCloneSource"
private const val CLONE_PATH = "desktop_clone_of"
private const val TRANSPARENCY_MASK = 10
private const val SELECTION_MASK = 13
private const val MASK_DEFAULT_JSON = "desktopMaskDefault"
private const val MASK_DEFAULT_XML = "desktop_mask_default"

private val desktopFields = setOf(
    "appName", "version", "width", "height", "colorDepth", "colorMode", "createdTime", "modifiedTime",
    "selectedLayerIndex", "activeLayerIndex", "layerCount", "layers",
)
private val layerFields = setOf(
    "index", "name", "visible", "opacity", "blendMode", "locked", "alphaLocked", "clipped",
    "alphaInherited", "isGroup", "depth", "background", "isStrokeLayer", "nodeType",
)
private val labeledLayerFields = layerFields + "colorLabel"
private val nodeAttributes = setOf(
    "name", "filename", "visible", "opacity", "compositeop", "locked", "alpha_locked",
    "background", "x", "y", "clipped", "inherit_alpha",
)
private val nodeAttributesWithUuid = nodeAttributes + "uuid"
private val paintFillAttributes = setOf("is_fill", "fill_color")
private val inkAttributes = setOf("ink_id", "vector_ink")
private val strokeFields = setOf("strokeSize", "strokeColor", "strokePosition", "strokeOpacity")
private val strokeAttributes = setOf("is_stroke", "stroke_size", "stroke_color", "stroke_pos", "stroke_opacity")
private val androidPaperFields = labeledLayerFields + strokeFields

private fun JSONObject.number(key: String, default: Double? = null): Double {
    if (default != null && !has(key)) return default
    return (opt(key) as? Number)?.toDouble() ?: fail(ProjectIssue.DAMAGED)
}

private fun JSONObject.int(key: String, default: Int? = null): Int {
    val value = number(key, default?.toDouble())
    valid(value == value.toInt().toDouble())
    return value.toInt()
}

private fun JSONObject.flag(key: String, default: Boolean = false): Boolean =
    if (has(key)) opt(key) as? Boolean ?: fail(ProjectIssue.DAMAGED) else default

private fun JSONObject.emptyList(key: String) = !has(key) || getJSONArray(key).length() == 0

/** Legacy masks infer their padding from PNG pixels. Never accept a partial or misdirected override. */
private fun JSONObject.maskDefaultBlack(xml: Element?, desktop: Boolean): Boolean? {
    val raw = xml?.getAttributeNode(MASK_DEFAULT_XML)?.value
    if (!has(MASK_DEFAULT_JSON) && raw == null) return null
    valid(desktop && xml?.tagName == MASK_TAG)
    val value = opt(MASK_DEFAULT_JSON) as? Int ?: fail(ProjectIssue.DAMAGED)
    valid((value == 0 || value == 255) && raw == value.toString())
    return value == 0
}

/** A non-null result is the projection color of Android's unbounded paper, never an editable desktop file. */
private fun checkRasterProject(meta: JSONObject, allowTiles: Boolean): Int? {
    val version = meta.int("version")
    val infinite = meta.flag("infiniteCanvas")
    supported(if (infinite) allowTiles && version == 2 else version == 1)
    supported(meta.int("colorDepth", 8) == 8 && meta.optString("colorMode", "RGB") in setOf(
        "RGB", "RGB 8-bit", "RGB 8-bit (sRGB)",
    ))
    supported(!meta.flag("isCollab"))
    supported(meta.emptyList("active3DLayers"))
    if (!infinite) return null
    supported(meta.optString("appName") == "ReveriePaint")
    valid(meta.int("width") == 0 && meta.int("height") == 0)
    val color = meta.number("backgroundArgb")
    valid(color == color.toLong().toDouble() && color.toLong() in 0L..0xffffffffL)
    return color.toLong().toInt()
}

private fun Element.argb(key: String): Int {
    val raw = getAttribute(key)
    valid(raw.length in 1..10 && raw.all { it in '0'..'9' })
    return raw.toUIntOrNull()?.toInt() ?: fail(ProjectIssue.DAMAGED)
}

/** Android writes default style values on ordinary rows too. Only a tagged paint row owns a live stroke. */
private fun JSONObject.readStroke(
    type: Int, index: Int, xml: Element?, desktop: Boolean,
): LayerStroke? {
    val marked = flag("isStrokeLayer", type == REVP_STROKE)
    val xmlFlag = xml?.attr("is_stroke", "0") ?: "0"
    if (!marked) {
        valid(type != REVP_STROKE && xmlFlag == "0")
        valid(xml == null || strokeAttributes.none { it != "is_stroke" && xml.hasAttribute(it) })
        return null
    }
    // Android's old flat reader restores the style from isStrokeLayer even without layers.xml or nodeType.
    valid(index > 0 && (type == REVP_STROKE || !desktop && type == 0))
    if (desktop) {
        valid(xml != null && has("isStrokeLayer") && strokeFields.all { has(it) })
        valid(strokeAttributes.all { xml?.hasAttribute(it) == true })
    }
    val color = number("strokeColor", 0xff000000L.toDouble())
    valid(color == color.toLong().toDouble() && color.toLong() in Int.MIN_VALUE.toLong()..0xffffffffL)
    val style = LayerStroke(
        int("strokeSize", 6), color.toLong().toInt(), int("strokePosition", 0), int("strokeOpacity", 100),
    )
    if (xml != null) {
        valid(xml.tagName == "paintlayer" && xmlFlag == "1")
        valid(xml.int("stroke_size", 6) == style.size && xml.int("stroke_pos", 0) == style.position)
        valid(xml.int("stroke_opacity", 100) == style.opacity)
        val argb = if (xml.hasAttribute("stroke_color")) xml.argb("stroke_color") else 0xff000000.toInt()
        valid(argb == style.color)
    }
    return style
}

private fun readRevpLayer(
    layer: JSONObject, index: Int, xml: Element?, depth: Int, patternPng: ByteArray?, desktop: Boolean,
    legacySelection: Boolean,
): RasterLayer {
    valid(layer.int("index", index) == index)
    val type = layer.int("nodeType", 0)
    // The paint PNG is only a projection. Never fall back to it if the two manifests disagree.
    valid(inkAttributes.none(layer::has))
    val inkId = xml?.getAttributeNode("ink_id")?.value
    val inlineInk = xml?.hasAttribute("vector_ink") == true
    valid((type == VECTOR) == (inkId != null || inlineInk))
    if (type == VECTOR) {
        valid(index > 0 && xml?.tagName == "paintlayer")
        valid(if (inlineInk) !desktop && inkId == null else inkId == index.toString())
    }
    supported(!layer.has("panel") && !layer.has("panelDefaults") && !layer.has("collapsedPanels"))
    // Before native transparency, Android added an extra display level to real child selections too.
    val declaredDepth = layer.int("depth", 0)
    valid(declaredDepth == depth || legacySelection && declaredDepth == depth + 1)
    valid((type == GROUP) == (xml?.tagName == GROUP_TAG) && layer.flag("isGroup") == (type == GROUP))
    valid((type == CLONE) == (xml?.tagName == CLONE_TAG))
    val linked = type == CLONE && desktop
    valid(layer.has(CLONE_SOURCE) == linked && (xml?.hasAttribute(CLONE_PATH) == true) == linked)
    // Android's async writer stores this group flag only in layers.xml. For structured archives
    // readRevp has already restricted the writer to Android or Desktop. Explicit values must agree.
    val passThrough = layer.flag("passThrough", !desktop && type == GROUP && xml?.getAttribute("pass_through") == "1")
    if (type != GROUP) valid(!passThrough && xml?.hasAttribute("pass_through") != true)
    if (xml?.isRevpMask == true) {
        val expected = if (xml.tagName == MASK_TAG) TRANSPARENCY_MASK else SELECTION_MASK
        valid(type == expected && layer.int("index") == index)
        valid(!layer.has("uuid") || layer.opt("uuid") == xml.getAttributeNode("uuid")?.value)
        val marker = if (xml.legacyRevpMask) LEGACY_MASK_ATTRIBUTE else MASK_DEFAULT_XML
        supported(xml.onlyAttributes(nodeAttributesWithUuid + setOf("color_label", marker)))
        supported(xml.int("x", 0) == 0 && xml.int("y", 0) == 0 && !layer.flag("isReference"))
    } else {
        supported(type == 0 || type == FILL || type == ADJUSTMENT || type == GROUP ||
            type == VECTOR || type == CLONE || type == REVP_STROKE)
    }
    // The flat metadata lacks fill colors and filter parameters. Never infer either from the PNG.
    valid((type == ADJUSTMENT) == (xml?.tagName == ADJUSTMENT_TAG))
    if (xml?.tagName == GENERATOR_TAG) {
        valid(type == FILL && index > 0)
        val generator = xml
        valid(paintFillAttributes.none { generator.hasAttribute(it) })
        valid(revpAdjustmentAttributes.none { generator.hasAttribute(it) })
        supported(generator.int("x", 0) == 0 && generator.int("y", 0) == 0)
    } else if (xml != null) {
        supported(revpPatternAttributes.none { xml.hasAttribute(it) })
        valid(xml.attr("is_fill", "0") == (type == FILL).bit().toString())
        valid(xml.hasAttribute("fill_color") == (type == FILL))
    }
    val node = if (type == CLONE) {
        valid(index > 0)
        val clone = checkNotNull(xml)
        supported(clone.onlyAttributes(nodeAttributesWithUuid + setOf("color_label", CLONE_PATH)))
        if (linked) {
            val source = layer.int(CLONE_SOURCE)
            valid(source >= 0 && source != index && clone.getAttribute(CLONE_PATH) == REVP.layerPath(source))
            // Keep the physical row until the complete tree and synthetic paper are known.
            LayerNode(LayerKind.Clone, argument = source)
        } else {
            // ReverieCoreLayerIO v1 restores a clonelayer as a paint layer from its own PNG.
            LayerNode()
        }
    } else if (type == GROUP) {
        valid(index > 0 && xml != null && !xml.hasAttribute("filename"))
        val group = checkNotNull(xml)
        // Android restores the XML flag. A conflicting metadata row must never silently change the blend.
        valid(group.attr("pass_through", "0") == passThrough.bit().toString())
        val allowed = nodeAttributesWithUuid - "filename" + setOf("pass_through", "color_label", "panel")
        supported(group.onlyAttributes(allowed))
        LayerNode(LayerKind.Group, passThrough = passThrough, panelJson = group.getAttributeNode("panel")?.value)
    } else if (xml?.tagName == GENERATOR_TAG) {
        if (patternPng != null) LayerNode(LayerKind.Pattern, argument = patternPng.revpPatternSize())
        else LayerNode(LayerKind.Pattern, argument = LayerNode.SINGLE_PIXEL_TILE, generatorColor = xml.argb("color_argb"))
    } else if (type == ADJUSTMENT) {
        valid(index > 0 && xml != null && !xml.hasAttribute("filename"))
        checkNotNull(xml).readRevpAdjustment()
    } else {
        valid(xml == null || revpAdjustmentAttributes.none { xml.hasAttribute(it) })
        if (type == VECTOR) {
            LayerNode(LayerKind.Vector)
        } else if (type == FILL) {
            valid(index > 0 && xml?.tagName == "paintlayer")
            LayerNode(LayerKind.PaintedFill, argument = checkNotNull(xml).argb("fill_color"))
        } else LayerNode()
    }
    val mode = blendMode(layer.optString("blendMode", "normal"))
    val stroke = layer.readStroke(type, index, xml, desktop)
    val clipped = layer.flag("clipped")
    val inherited = layer.flag("alphaInherited")
    valid(!clipped || !inherited)
    // Legacy Android projects used "clipped" for inherit-alpha before the dedicated bit existed.
    val compositing = when {
        inherited || (clipped && !layer.has("alphaInherited")) -> LayerAlpha.Inherit
        clipped -> LayerAlpha.Clip
        else -> LayerAlpha.Normal
    }
    supported(index > 0 || compositing == LayerAlpha.Normal)
    val background = layer.flag("background", index == 0)
    supported(background == (index == 0) && (!background || mode == "normal"))
    val label = if (layer.has("colorLabel")) layer.int("colorLabel") else null
    val alpha = layer.number("opacity", 1.0)
    valid(alpha in 0.0..1.0)
    return RasterLayer(
        layer.getString("name"), layer.flag("visible", true),
        (alpha * 255).roundToInt(), layer.flag("locked", background),
        mode, layer.flag("alphaLocked", background), node.copy(depth = depth, alpha = compositing, stroke = stroke),
        colorLabel = xml?.layerColorLabel(label) ?: label ?: 0,
    )
}

/** Android prioritizes layers.xml over meta.json. Never accept different trees or a raster fallback for vector ink. */
private fun checkRevpNode(node: Element, layer: RasterLayer, index: Int, paths: RevpPaths) {
    val background = index == 0
    valid(blendMode(node.attr("compositeop", "normal")) == layer.blendMode)
    valid(layer.node.group || !node.hasAttribute("panel"))
    supported(node.legacyRevpMask || node.int(LEGACY_MASK_ATTRIBUTE, 0) == 0)
    supported(node.int("collab_perm", 0) == 0)
    valid(node.int("clipped", 0) == (layer.node.alpha == LayerAlpha.Clip).bit())
    valid(node.int("inherit_alpha", 0) == (layer.node.alpha == LayerAlpha.Inherit).bit())
    valid(node.int("alpha_locked", background.bit()) == layer.alphaLocked.bit())
    valid(node.getAttribute("name") == layer.name)
    if (!REVP.hasLayerPixels(layer.node)) {
        supported(node.int("x", 0) == 0 && node.int("y", 0) == 0)
    } else {
        valid(node.getAttribute("filename") == paths.layer(index))
    }
    valid(node.int("background", 0) == background.bit())
    valid(node.int("opacity", 255) == layer.opacity && node.int("visible", 1) == layer.visible.bit())
    valid(node.int("locked", 0) == layer.locked.bit())
}

/** Metadata is only a candidate. The image reader also verifies every pixel before removing this layer. */
private fun reservedPaper(
    meta: JSONObject,
    nodes: List<Element>?,
    layers: List<RasterLayer>,
    selected: Int,
    canonicalDesktop: Boolean,
): Boolean {
    if (nodes == null || selected !in 1..layers.lastIndex || layers.first() != paper) return false
    val first = nodes.first()
    if (!nodeAttributes.all { first.hasAttribute(it) }) return false
    // Pre-marker desktop projects had no UUIDs. Never infer paper in an Android file by name.
    if (!first.hasAttribute("uuid")) return canonicalDesktop
    if (first.getAttribute("uuid") != PAPER_UUID) return false
    val duplicate = nodes.drop(1).any {
        it.getAttribute("uuid").trim().removeSurrounding("{", "}").equals(PAPER_UUID, ignoreCase = true)
    }
    if (duplicate) return false
    if (canonicalDesktop) return true
    if (meta.optString("appName") != "ReveriePaint") return false
    val json = meta.getJSONArray("layers").getJSONObject(0)
    val keys = json.keys().asSequence().toSet()
    return keys.containsAll(layerFields) && androidPaperFields.containsAll(keys) && json.int("colorLabel", 0) == 0 &&
        first.onlyAttributes(nodeAttributesWithUuid + "color_label") &&
        meta.int("layerCount", layers.size) == layers.size &&
        first.int("x") == 0 && first.int("y") == 0 && first.int("color_label", 0) == 0 &&
        listOf("selectedLayerIndex", "activeLayerIndex", "currentLayerIndex").all { meta.int(it, selected) == selected }
}

/** Masks, local selection rows and synthetic paper have no host position of their own. */
internal fun IntArray.revpHostPosition(row: Int): Int {
    valid(row in indices && this[row] >= 0)
    return this[row]
}

/** Keep the actual declarations until path validation. A legacy script can lack optional sidecars. */
internal class RevpArchive(
    val project: RasterProject, val timeline: RasterTimeline?, val assets: Set<RevpTimelineAsset>,
    val paper: Int?,
)

internal fun ProjectArchiveCodec.readRevp(
    zip: ZipFile, allowAnimation: Boolean, allowTiles: Boolean = false,
): RevpArchive {
    val text = zip.readEntry(RevpManifest.ENTRY).decodeToString(throwOnInvalidSequence = true)
    val manifest = RevpManifest(parseProjectJson(text))
    val meta = manifest.json
    val paper = checkRasterProject(meta, allowTiles)
    val paths = if (paper == null) RevpPaths.Png else RevpPaths.Tiles
    val animation = allowAnimation && paper == null
    val assets = meta.readRevpAssets(zip, animation, limits.maxLayers)
    val list = meta.getJSONArray("layers")
    // Android serializes local selections as rows. Their byte masks have a separate budget.
    val rowLimit = limits.maxLayers + 1 + MAX_STORED_SELECTIONS
    if (list.length() !in 1..rowLimit) fail(ProjectIssue.LIMIT)
    val tree = zip.getEntry("layers.xml")?.let {
        val bytes = zip.readEntry(it.name, MAX_REVP_TREE_BYTES)
        bytes.checkRevpTreeSize(list.length())
        xml.read(bytes, "layers")
    }
    supported(tree?.hasAttribute(LEGACY_MASK_ATTRIBUTE) != true)
    if (paper == null) supported(tree?.hasAttribute("raster") != true)
    else supported(tree?.getAttribute("raster") == "tiles-v1")
    valid(tree?.hasAttribute("panel") != true && !meta.has("panel"))
    valid(inkAttributes.none { tree?.hasAttribute(it) == true || meta.has(it) })
    valid(!meta.has(MASK_DEFAULT_JSON) && tree?.hasAttribute(MASK_DEFAULT_XML) != true)
    val rows = tree?.let { root ->
        RevpTree(root, rowLimit) { row ->
            supported(meta.optString("appName") == "ReveriePaint")
            val mask = list.optJSONObject(row) ?: fail(ProjectIssue.DAMAGED)
            mask.int("depth")
        }
    }
    val nodes = rows?.nodes
    val maskHosts = rows?.maskHosts.orEmpty()
    val masks = maskHosts.keys
    val selectionRows = rows?.selectionRows.orEmpty()
    if (list.length() - selectionRows.size > limits.maxLayers + 1) fail(ProjectIssue.LIMIT)
    if (selectionRows.isNotEmpty()) supported(meta.optString("appName") == "ReveriePaint")
    val clones = nodes?.any { it.tagName == CLONE_TAG } == true
    val vectors = nodes?.any { inkAttributes.any(it::hasAttribute) } == true
    val desktop = meta.optString("appName") == DESKTOP_APP
    val selections = meta.readSelections(desktopRevp = desktop, paths = paths)
    if (selections.size + selectionRows.size > MAX_STORED_SELECTIONS) fail(ProjectIssue.LIMIT)
    val localMasks = selections.any { it.hostIndex != null }
    val rowReferences = localMasks || clones || vectors || masks.isNotEmpty()
    val structured = rowReferences || nodes?.any { it.tagName == GROUP_TAG } == true
    val desktopTimeline = desktop && meta.has("animation")
    supported(!desktopTimeline || allowAnimation)
    val strictDesktop = desktop && (rowReferences || desktopTimeline)
    if (structured) {
        supported(desktop || meta.optString("appName") == "ReveriePaint")
        valid(meta.int("layerCount", list.length()) == list.length())
    }
    valid(nodes == null || nodes.size == list.length())
    val metadata = manifest.properties()
    val groupKeys = meta.revpGroupKeys(limits)
    var knownView = groupKeys != null &&
        (metadata.view.canvasOrientation != null || !meta.has(CanvasOrientation.META_KEY))
    val keys = meta.keys().asSequence().toSet()
    val existingPaper = desktop && meta.flag(EXISTING_PAPER)
    val ids = meta.revpLayerIds(nodes, metadata.layerComps.items.isNotEmpty() || assets.motion.isNotEmpty())
    val reference = meta.opt(REFERENCE_LAYER)
    val fields = buildSet {
        addAll(desktopFields)
        if (desktopTimeline) add("animation")
        if (!assets.empty) add("assets")
        if (existingPaper) add(EXISTING_PAPER)
        if (meta.has(BACKGROUND_INDEX)) add(BACKGROUND_INDEX)
        if (reference != null) add(REFERENCE_LAYER)
        if (selections.isNotEmpty()) add(STORED_SELECTIONS)
        if (meta.has(ACTIVE_TEXT_LAYERS)) add(ACTIVE_TEXT_LAYERS)
    }
    var editable = desktop && keys - revpStatsFields == fields && metadata.completeFor(meta) &&
        tree != null && !tree.hasAttributes()
    val patterns = arrayOfNulls<ByteArray>(list.length())
    val maskDefaults = mutableMapOf<Int, Boolean>()
    val layers = MutableList(list.length()) { i ->
        val json = list.getJSONObject(i)
        val id = ids.getOrNull(i)
        val element = nodes?.get(i)
        json.maskDefaultBlack(element, desktop)?.let { maskDefaults[i] = it }
        if (element?.tagName == GENERATOR_TAG) patterns[i] = element.readRevpPattern()
        val layer = readRevpLayer(
            json, i, element, rows?.depths?.get(i) ?: 0, patterns[i], desktop,
            legacySelection = rows?.hasLegacyMaskSiblings == true && i in selectionRows,
        ).copy(
            isReference = id != null && id == reference, uuid = id,
        )
        if (nodes != null) {
            checkRevpNode(nodes[i], layer, i, paths)
            // REVP snapshots use canvas coordinates. ReverieCoreLayerIO applies node offsets
            // before restoring those pixels, so translating the PNG here would move it twice.
            val x = nodes[i].int("x", 0)
            val y = nodes[i].int("y", 0)
            val hasId = id != null || (i == 0 && nodes[i].getAttribute("uuid") == PAPER_UUID)
            val keys = if (hasId) nodeAttributesWithUuid else nodeAttributes
            val labeled = layer.colorLabel != 0
            val common = if (labeled) keys + "color_label" else keys
            val allowed = when {
                i in maskDefaults -> common + MASK_DEFAULT_XML
                layer.node.group -> common - "filename" + "pass_through" + "panel"
                layer.node.kind == LayerKind.Clone -> common + CLONE_PATH
                layer.node.vector -> common + "ink_id"
                layer.node.adjustment -> common - "filename" + revpAdjustmentAttributes
                layer.node.revpPaintFill -> common + paintFillAttributes
                layer.node.stroke != null -> common + strokeAttributes
                layer.node.kind == LayerKind.Pattern -> common + revpPatternAttributes
                else -> common
            }
            val base = if (labeled) labeledLayerFields else layerFields
            val fields = if (layer.node.stroke != null) base + strokeFields else base
            val expected = when {
                desktopTimeline && json.has("animated") -> fields + desktopKeyframeFields
                i in maskDefaults -> fields + MASK_DEFAULT_JSON
                layer.node.group -> fields + "passThrough"
                layer.node.kind == LayerKind.Clone -> fields + CLONE_SOURCE
                else -> fields
            }
            editable = editable && x == 0 && y == 0 && nodes[i].onlyAttributes(allowed) &&
                (!labeled || nodes[i].hasAttribute("color_label")) && json.keys().asSequence().toSet() == expected
            if (strictDesktop) {
                // In-place saves require the complete tree, including the timeline's physical host rows.
                supported(editable)
                valid(nodeAttributes.all {
                    it == "filename" && !REVP.hasLayerPixels(layer.node) || nodes[i].hasAttribute(it)
                })
                valid(json.number("opacity") == layer.opacity / 255.0)
                valid(json.opt("blendMode") == layer.blendMode)
                valid(nodes[i].getAttribute("compositeop") == layer.blendMode)
            }
        }
        layer
    }
    // REVP indices include Android's reserved paper. Bind before removing it.
    meta.restoreLayerText(layers)
    // Older projects without selection metadata open on the first paint layer in ReverieCore.
    val requested = manifest.selectedLayerIndex(default = 1)
    val selected = if (desktop) requested else requested.coerceIn(layers.indices)
    if (structured) {
        valid(requested in layers.indices)
        for (key in listOf("selectedLayerIndex", "activeLayerIndex", "currentLayerIndex")) {
            valid(meta.int(key, selected) == selected)
        }
        for ((index, parent) in maskHosts) {
            val mask = layers[index]
            val host = layers[parent]
            supported(!mask.isReference && !mask.node.hasText)
            supported(!mask.alphaLocked && mask.node.alpha == LayerAlpha.Normal && mask.blendMode == "normal")
            supported(mask.colorLabel == 0)
            if (index in selectionRows) {
                supported(!mask.locked && mask.opacity == 255 && isSavedSelectionName(mask.name, limits.maxNameLength))
                continue
            }
            supported(host.node.supportsTransparencyMask)
            layers[parent] = host.copy(node = host.node.copy(
                maskEnabled = mask.visible, maskLocked = mask.locked, maskOpacity = mask.opacity,
                maskName = mask.name, maskSelected = selected == index, maskUuid = mask.uuid,
                maskDefaultBlack = maskDefaults[index] ?: (nodes?.get(index)?.legacyRevpMask == true),
            ))
        }
    }
    if (editable) {
        valid(meta.int("selectedLayerIndex") == selected && meta.int("activeLayerIndex") == selected)
        valid(meta.int("layerCount") == layers.size)
    }
    val synthetic = paper == null && !existingPaper && reservedPaper(meta, nodes, layers, selected, editable)
    val start = synthetic.bit()
    val background = when {
        desktop && meta.has(BACKGROUND_INDEX) -> meta.int(BACKGROUND_INDEX).also {
            valid(it in start..layers.lastIndex && it !in masks)
        }
        !desktop && !synthetic -> 0
        else -> -1
    }
    if (background >= 0) layers[background] = layers[background].copy(isBackground = true)
    // Bind text, reference UUIDs and Android paper using physical indices before folding
    // the mask rows into their hosts. Each remaining source keeps its original PNG index.
    val hosts = (rows?.hosts ?: layers.indices.toList()).drop(start)
    // Clones, active layers and local selections refer to physical rows. Only surviving
    // hosts have a desktop position. Never bind a reference to a mask or synthetic paper.
    val positions = IntArray(layers.size) { -1 }
    hosts.forEachIndexed { position, row -> positions[row] = position }
    val properties = if (groupKeys.isNullOrEmpty()) metadata else {
        val groups = RevpGroupNames(layers, positions)
        knownView = knownView && groups.recognizes(groupKeys)
        metadata.copy(view = metadata.view.copy(collapsedGroups = groups.decode(groupKeys)))
    }
    if (desktop && clones) {
        for (row in hosts) {
            val layer = layers[row]
            if (layer.node.kind != LayerKind.Clone) continue
            val source = layer.node.argument
            val target = positions.revpHostPosition(source)
            valid(layers[source].node.paint)
            layers[row] = layer.copy(node = layer.node.copy(argument = target))
        }
    }
    val active = positions.revpHostPosition(maskHosts[selected] ?: selected)
    val saved = selections.map { item ->
        item.hostIndex?.let { item.copy(hostIndex = positions.revpHostPosition(it)) } ?: item
    } + selectionRows.map { row ->
        val mask = layers[row]
        val host = positions.revpHostPosition(maskHosts.getValue(row))
        RasterSelection(mask.uuid ?: paths.layer(row), mask.name, host)
    }
    // Global history and layer nodes use different file names and different pixel encodings.
    val selectionSources = selections.indices.map { SelectionSource(paths.selection(it), it) } +
        selectionRows.mapIndexed { index, row ->
            SelectionSource(paths.layer(row), selections.size + index, layerMask = true)
        }
    val document = RasterDocument(
        meta.int(if (paper == null) "width" else "canvasWidth"),
        meta.int(if (paper == null) "height" else "canvasHeight"), hosts.map(layers::get), active, saved,
    )
    if (existingPaper) {
        valid(document.canUseRevpBackground())
        valid(nodes?.first()?.hasAttribute("uuid") == false || layers.first().uuid != null)
    }
    val project = RasterProject(
        document,
        hosts.map { index ->
            val path = if (REVP.hasLayerPixels(layers[index].node)) paths.layer(index) else ""
            val mask = rows?.transparencyByHost?.get(index)
            val vector = layers[index].node.vector
            val inlineInk = if (vector) nodes?.get(index)?.readInlineInk() else null
            LayerSource(
                path, maskPath = mask?.let(paths::layer), patternPng = patterns[index],
                revpMaskDefaultBlack = mask?.let(maskDefaults::get),
                legacyRevpMask = mask != null && nodes?.get(mask)?.legacyRevpMask == true,
                inkPath = if (vector && inlineInk == null) revpInkPath(index) else null, inlineInk = inlineInk,
            )
        },
        editable && (synthetic || existingPaper) && metadata.createdTime != null && meta.opt("createdTime") is Number,
        syntheticPaper = synthetic, metadata = properties, selectionSources = selectionSources,
        importedClonePixels = clones && !desktop,
    )
    if (strictDesktop) {
        supported(project.editable && (existingPaper || nodes?.first()?.getAttribute("uuid") == PAPER_UUID))
        val modified = meta.opt("modifiedTime") as? Number
        valid(modified != null && (modified.toString().toLongOrNull() ?: 0L) > 0L)
    }
    val timeline = meta.readRevpTimeline(document, positions, animation, limits, desktopTimeline, assets)
    // Unknown view hints must not change synthetic paper detection or invalidate a complete layer tree.
    val result = when {
        meta.optString("appName") == "ReveriePaint" -> project.withoutTransformStashes(limits)
        project.editable && !knownView -> project.copy(editable = false)
        else -> project
    }
    return RevpArchive(result, timeline, assets.declared, paper)
}

private fun Boolean.bit() = if (this) 1 else 0

/** Keep both Android's flat compatibility metadata and its current tree in lockstep. */
internal fun ProjectArchiveCodec.writeRevp(
    zip: ZipOutputStream, info: RasterDocument, metadata: RasterMetadata, useExistingPaper: Boolean,
    revpMaskDefaults: Set<Int>, patternPng: ((Int) -> ByteArray)?, timeline: RasterTimeline?,
    infinitePaper: Int? = null,
) {
    val paths = if (infinitePaper == null) RevpPaths.Png else RevpPaths.Tiles
    val motion = timeline?.motionAssets(info).orEmpty()
    val rows = RevpRows(info, useExistingPaper, paper)
    val layers = rows.layers
    val maskDefaults = revpMaskDefaults.associate { host ->
        rows.maskIndices[host] to if (info.layers[host].node.maskDefaultBlack) 0 else 255
    }
    val selected = if (info.layers[info.active].node.maskSelected) {
        rows.maskIndices[info.active]
    } else rows.indices[info.active]
    val reference = layers.singleOrNull { it.isReference }
    val referenceId = reference?.let { it.uuid ?: UUID.randomUUID().toString() }
    val background = layers.indexOfFirst { it.isBackground }
    val now = System.currentTimeMillis()
    val meta = JSONObject().apply {
        if (infinitePaper == null) {
            put("version", 1)
            put("appName", DESKTOP_APP)
            put("width", info.width)
            put("height", info.height)
        } else {
            // Android v2 contract. Zero dimensions prevent v1 readers from replacing an active document.
            put("version", 2)
            put("appName", "ReveriePaint")
            put("producer", DESKTOP_APP)
            put("infiniteCanvas", true)
            put("canvasWidth", info.width)
            put("canvasHeight", info.height)
            put("width", 0)
            put("height", 0)
            put("backgroundArgb", infinitePaper.toUInt().toLong())
        }
        put("colorMode", "RGB 8-bit (sRGB)")
        put("colorDepth", 8)
        put("createdTime", metadata.createdTime ?: now)
        putStats(metadata)
        if (metadata.view.collapsedGroups.isNotEmpty()) {
            val keys = RevpGroupNames(layers, rows.sources).encode(metadata.view.collapsedGroups)
            put(REVP_COLLAPSED_GROUPS, JSONArray(keys))
        }
        putSelections(info.selections, rows.indices, paths = paths)
        putLayerText(layers)
        put("modifiedTime", now)
        if (useExistingPaper && infinitePaper == null) put(EXISTING_PAPER, true)
        if (referenceId != null) put(REFERENCE_LAYER, referenceId)
        if (background >= 0 && infinitePaper == null) put(BACKGROUND_INDEX, background)
        put("selectedLayerIndex", selected)
        put("activeLayerIndex", selected)
        put("layerCount", layers.size)
        put("layers", JSONArray(layers.mapIndexed { index, layer ->
            JSONObject().apply {
                put("index", index)
                maskDefaults[index]?.let { put(MASK_DEFAULT_JSON, it) }
                put("name", layer.name)
                if (layer.colorLabel != 0) put("colorLabel", layer.colorLabel)
                put("visible", layer.visible)
                put("opacity", layer.opacity / 255.0)
                put("blendMode", blendMode(layer.blendMode))
                put("locked", layer.locked)
                put("alphaLocked", layer.alphaLocked)
                put("clipped", layer.node.alpha == LayerAlpha.Clip)
                put("alphaInherited", layer.node.alpha == LayerAlpha.Inherit)
                put("isGroup", layer.node.group)
                if (layer.node.group) put("passThrough", layer.node.passThrough)
                if (layer.node.kind == LayerKind.Clone) put(CLONE_SOURCE, rows.indices[layer.node.argument])
                put("depth", layer.node.depth)
                put("background", index == 0)
                put("isStrokeLayer", layer.node.stroke != null)
                layer.node.stroke?.let {
                    put("strokeSize", it.size)
                    put("strokeColor", it.color.toUInt().toLong())
                    put("strokePosition", it.position)
                    put("strokeOpacity", it.opacity)
                }
                put("nodeType", when {
                    index in rows.masks -> TRANSPARENCY_MASK
                    layer.node.group -> GROUP
                    layer.node.kind == LayerKind.Clone -> CLONE
                    layer.node.adjustment -> ADJUSTMENT
                    layer.node.vector -> VECTOR
                    layer.node.fill -> FILL
                    layer.node.stroke != null -> REVP_STROKE
                    else -> 0
                })
            }
        }))
    }
    if (timeline != null) meta.putRevpTimeline(rows.indices, timeline, motion.keys)
    zip.metadata(RevpManifest.ENTRY, meta.toString().encodeToByteArray())
    val patterns = RevpPatternWriter(patternPng)
    val tree = xml.write("layers") {
        if (infinitePaper != null) setAttribute("raster", "tiles-v1")
        var next = 0
        fun Element.writeRow() {
            val index = next++
            val layer = layers[index]
            val tag = when {
                index in rows.masks -> MASK_TAG
                layer.node.group -> GROUP_TAG
                layer.node.kind == LayerKind.Clone -> CLONE_TAG
                layer.node.adjustment -> ADJUSTMENT_TAG
                layer.node.kind == LayerKind.Pattern -> GENERATOR_TAG
                else -> "paintlayer"
            }
            child(tag) {
                setLayerName(layer.name)
                maskDefaults[index]?.let { setAttribute(MASK_DEFAULT_XML, it.toString()) }
                if (layer.colorLabel != 0) setAttribute("color_label", layer.colorLabel.toString())
                when {
                    layer.node.group -> {
                        setAttribute("pass_through", layer.node.passThrough.bit().toString())
                        layer.node.panelJson?.let { setAttribute("panel", it) }
                    }
                    layer.node.adjustment -> writeRevpAdjustment(layer.node)
                    else -> setAttribute("filename", paths.layer(index))
                }
                if (layer.node.vector) {
                    setAttribute("ink_id", index.toString())
                } else if (layer.node.kind == LayerKind.Clone) {
                    setAttribute(CLONE_PATH, REVP.layerPath(rows.indices[layer.node.argument]))
                } else if (layer.node.kind == LayerKind.Pattern) {
                    patterns.write(this, layer.node, rows.sources[index])
                } else if (layer.node.revpPaintFill) {
                    setAttribute("is_fill", "1")
                    setAttribute("fill_color", layer.node.argument.toUInt().toString())
                }
                layer.node.stroke?.let {
                    setAttribute("is_stroke", "1")
                    setAttribute("stroke_size", it.size.toString())
                    setAttribute("stroke_color", it.color.toUInt().toString())
                    setAttribute("stroke_pos", it.position.toString())
                    setAttribute("stroke_opacity", it.opacity.toString())
                }
                val id = when {
                    index == 0 && !useExistingPaper -> PAPER_UUID
                    layer.isReference -> referenceId
                    else -> layer.uuid
                }
                if (id != null) setAttribute("uuid", id)
                setAttribute("visible", layer.visible.bit().toString())
                setAttribute("opacity", layer.opacity.toString())
                setAttribute("compositeop", blendMode(layer.blendMode))
                setAttribute("locked", layer.locked.bit().toString())
                setAttribute("alpha_locked", layer.alphaLocked.bit().toString())
                setAttribute("background", (index == 0).bit().toString())
                setAttribute("x", "0")
                setAttribute("y", "0")
                setAttribute("clipped", (layer.node.alpha == LayerAlpha.Clip).bit().toString())
                setAttribute("inherit_alpha", (layer.node.alpha == LayerAlpha.Inherit).bit().toString())
                while (next < layers.size && layers[next].node.depth > layer.node.depth) writeRow()
            }
        }
        while (next < layers.size) writeRow()
    }
    zip.metadata("layers.xml", tree, MAX_MANIFEST_BYTES + patterns.encodedBytes)
    if (timeline != null) zip.writeRevpAssets(timeline, rows.indices, motion)
}
