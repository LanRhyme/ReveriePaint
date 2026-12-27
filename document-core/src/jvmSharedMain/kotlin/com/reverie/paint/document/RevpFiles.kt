// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.document.RasterFormat.REVP
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.w3c.dom.Element

// Android protects index 0 unconditionally. Reserve an invisible white background so every real
// desktop layer, including a transparent bottom one, stays editable when opened in ReverieCore.
private const val DESKTOP_APP = "ReveriePaint Desktop"
// Android rewrites appName on save, but preserves an existing XML layer UUID across syncLayersFromImage.
// Reserve this UUID only for the temporary paper, never for a user layer.
private const val PAPER_UUID = "6cf2fefb-b438-524f-a94a-dbbb50472d71"
private val paper = RasterLayer("Background", false, 255, locked = true, alphaLocked = true)

private val desktopFields = setOf(
    "appName", "version", "width", "height", "colorDepth", "colorMode", "createdTime", "modifiedTime",
    "selectedLayerIndex", "activeLayerIndex", "layerCount", "layers",
)
private val layerFields = setOf(
    "index", "name", "visible", "opacity", "blendMode", "locked", "alphaLocked", "clipped",
    "alphaInherited", "isGroup", "depth", "background", "isStrokeLayer", "nodeType",
)
private val nodeAttributes = setOf(
    "name", "filename", "visible", "opacity", "compositeop", "locked", "alpha_locked",
    "background", "x", "y", "clipped", "inherit_alpha",
)
private val paperAttributes = nodeAttributes + "uuid"
private val androidPaperFields = layerFields + setOf(
    "colorLabel", "strokeSize", "strokeColor", "strokePosition", "strokeOpacity",
)

/** org.json parses nested arrays recursively. Bound depth before invoking it on an archive entry. */
private fun parseMeta(bytes: ByteArray): JSONObject {
    val text = bytes.decodeToString(throwOnInvalidSequence = true)
    var depth = 0
    var quoted = false
    var escaped = false
    for (c in text) {
        when {
            escaped -> escaped = false
            quoted && c == '\\' -> escaped = true
            c == '"' -> quoted = !quoted
            quoted -> continue
            c == '\'' || c == '\u0000' -> fail(ProjectIssue.DAMAGED)
            c == '{' || c == '[' -> depth++
            c == '}' || c == ']' -> depth--
        }
        valid(depth in 0..24)
    }
    valid(depth == 0 && !quoted)
    val tokens = JSONTokener(text)
    return JSONObject(tokens).also { valid(tokens.nextClean() == '\u0000') }
}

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

private fun checkStaticProject(meta: JSONObject) {
    supported(meta.int("version") == 1 && !meta.flag("infiniteCanvas"))
    supported(meta.int("colorDepth", 8) == 8 && meta.optString("colorMode", "RGB") in setOf(
        "RGB", "RGB 8-bit", "RGB 8-bit (sRGB)",
    ))
    supported(!meta.flag("isCollab") && !meta.has("reference_layer_uuid"))
    for (name in listOf("active3DLayers", "activeTextLayers", "assets", "storedSelections")) {
        supported(meta.emptyList(name))
    }
    if (meta.has("layer_comps")) supported(meta.getJSONObject("layer_comps").emptyList("items"))
    if (meta.has("animation")) {
        val animation = meta.getJSONObject("animation")
        supported(animation.emptyList("keyframeTags"))
        supported(!animation.has("lastFrameHolds") || animation.getJSONObject("lastFrameHolds").length() == 0)
    }
}

private fun readPaintLayer(layer: JSONObject, index: Int): RasterLayer {
    valid(layer.int("index", index) == index)
    supported(layer.int("nodeType", 0) == 0 && layer.int("depth", 0) == 0)
    val mode = blendMode(layer.optString("blendMode", "normal"))
    supported(!layer.flag("isGroup") && !layer.flag("isStrokeLayer"))
    supported(!layer.flag("animated") && layer.emptyList("keyframes"))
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
    val alpha = layer.number("opacity", 1.0)
    valid(alpha in 0.0..1.0)
    return RasterLayer(
        layer.getString("name"), layer.flag("visible", true),
        (alpha * 255).roundToInt(), layer.flag("locked", background),
        mode, layer.flag("alphaLocked", background), LayerNode(alpha = compositing),
    )
}

/** Android prioritizes layers.xml over meta.json. Never accept different trees or a raster fallback for vector ink. */
private fun checkPaintNode(node: Element, layer: RasterLayer, index: Int) {
    val background = index == 0
    node.children()
    valid(blendMode(node.attr("compositeop", "normal")) == layer.blendMode)
    supported(!node.hasAttribute("ink_id") && !node.hasAttribute("vector_ink") && !node.hasAttribute("panel"))
    for (key in listOf("is_fill", "is_stroke", "is_transparency_mask", "collab_perm")) {
        supported(node.int(key, 0) == 0)
    }
    valid(node.int("clipped", 0) == (layer.node.alpha == LayerAlpha.Clip).bit())
    valid(node.int("inherit_alpha", 0) == (layer.node.alpha == LayerAlpha.Inherit).bit())
    valid(node.int("alpha_locked", background.bit()) == layer.alphaLocked.bit())
    valid(node.getAttribute("filename") == REVP.layerPath(index) && node.getAttribute("name") == layer.name)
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
        first.onlyAttributes(paperAttributes + "color_label") && meta.int("layerCount", layers.size) == layers.size &&
        first.int("x") == 0 && first.int("y") == 0 && first.int("color_label", 0) == 0 &&
        listOf("selectedLayerIndex", "activeLayerIndex", "currentLayerIndex").all { meta.int(it, selected) == selected }
}

internal fun ProjectArchiveCodec.readRevp(zip: ZipFile): RasterProject {
    val manifest = RevpManifest(parseMeta(zip.readEntry(RevpManifest.ENTRY)))
    val meta = manifest.json
    checkStaticProject(meta)
    val list = meta.getJSONArray("layers")
    if (list.length() !in 1..limits.maxLayers + 1) fail(ProjectIssue.LIMIT)
    val tree = zip.getEntry("layers.xml")?.let { xml.read(zip.readEntry(it.name), "layers") }
    supported(tree?.hasAttribute("raster") != true)
    val nodes = tree?.children("paintlayer", limits.maxLayers + 1)
    valid(nodes == null || nodes.size == list.length())
    val desktop = meta.optString("appName") == DESKTOP_APP
    val metadata = manifest.properties()
    val keys = meta.keys().asSequence().toSet()
    var editable = desktop && keys - revpStatsFields == desktopFields && metadata.completeFor(meta) &&
        tree != null && !tree.hasAttributes()
    val layers = List(list.length()) { i ->
        val json = list.getJSONObject(i)
        val layer = readPaintLayer(json, i)
        if (nodes != null) {
            checkPaintNode(nodes[i], layer, i)
            // REVP snapshots use canvas coordinates. ReverieCoreLayerIO applies node offsets
            // before restoring those pixels, so translating the PNG here would move it twice.
            val x = nodes[i].int("x", 0)
            val y = nodes[i].int("y", 0)
            val keys = if (i == 0 && nodes[i].getAttribute("uuid") == PAPER_UUID) paperAttributes else nodeAttributes
            editable = editable && x == 0 && y == 0 && nodes[i].onlyAttributes(keys) &&
                json.keys().asSequence().toSet() == layerFields
        }
        layer
    }
    // Older projects without selection metadata open on the first paint layer in ReverieCore.
    val requested = manifest.selectedLayerIndex(default = 1)
    val selected = if (desktop) requested else requested.coerceIn(layers.indices)
    if (editable) {
        valid(meta.int("selectedLayerIndex") == selected && meta.int("activeLayerIndex") == selected)
        valid(meta.int("layerCount") == layers.size)
    }
    val synthetic = reservedPaper(meta, nodes, layers, selected, editable)
    val start = synthetic.bit()
    return RasterProject(
        RasterDocument(meta.int("width"), meta.int("height"), layers.drop(start), selected - start),
        (start..layers.lastIndex).map { LayerSource(REVP.layerPath(it)) },
        editable && synthetic && metadata.createdTime != null && meta.opt("createdTime") is Number,
        syntheticPaper = synthetic, metadata = metadata,
    )
}

private fun Boolean.bit() = if (this) 1 else 0

/** Keep both Android's flat compatibility metadata and its current tree in lockstep. */
internal fun ProjectArchiveCodec.writeRevp(zip: ZipOutputStream, info: RasterDocument, metadata: RasterMetadata) {
    val layers = listOf(paper) + info.layers
    val now = System.currentTimeMillis()
    val meta = JSONObject().apply {
        put("version", 1)
        put("appName", DESKTOP_APP)
        put("width", info.width)
        put("height", info.height)
        put("colorMode", "RGB 8-bit (sRGB)")
        put("colorDepth", 8)
        put("createdTime", metadata.createdTime ?: now)
        putStats(metadata)
        put("modifiedTime", now)
        put("selectedLayerIndex", info.active + 1)
        put("activeLayerIndex", info.active + 1)
        put("layerCount", layers.size)
        put("layers", JSONArray(layers.mapIndexed { index, layer ->
            JSONObject().apply {
                put("index", index)
                put("name", layer.name)
                put("visible", layer.visible)
                put("opacity", layer.opacity / 255.0)
                put("blendMode", blendMode(layer.blendMode))
                put("locked", layer.locked)
                put("alphaLocked", layer.alphaLocked)
                put("clipped", layer.node.alpha == LayerAlpha.Clip)
                put("alphaInherited", layer.node.alpha == LayerAlpha.Inherit)
                put("isGroup", false)
                put("depth", 0)
                put("background", index == 0)
                put("isStrokeLayer", false)
                put("nodeType", 0)
            }
        }))
    }
    zip.metadata(RevpManifest.ENTRY, meta.toString().encodeToByteArray())
    zip.metadata("layers.xml", xml.write("layers") {
        layers.forEachIndexed { index, layer ->
            child("paintlayer") {
                setLayerName(layer.name)
                setAttribute("filename", REVP.layerPath(index))
                if (index == 0) setAttribute("uuid", PAPER_UUID)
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
            }
        }
    })
}
