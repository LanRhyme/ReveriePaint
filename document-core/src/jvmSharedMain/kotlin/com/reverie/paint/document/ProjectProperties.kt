// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.AuthorProfile
import com.reverie.paint.model.CanvasOrientation
import com.reverie.paint.model.authorProfile
import com.reverie.paint.model.jsonObject
import com.reverie.paint.model.toJson
import com.reverie.paint.model.MAX_CANVAS_DPI
import com.reverie.paint.model.MIN_CANVAS_DPI
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import org.w3c.dom.Element

internal const val EXTENSION = "urn:reveriepaint:openraster:1"
internal const val REVP_COLLAPSED_GROUPS = "collapsedGroups"
private const val ORA_CANVAS_ORIENTATION = "reverie:canvas-orientation"

internal val revpStatsFields = setOf(
    "dpi", "strokeCount", "elapsedSeconds", "author", "pigment_mixing", "pigment_version", REVP_COMPS,
    "panelDefaults", "collapsedPanels", CanvasOrientation.META_KEY, REVP_COLLAPSED_GROUPS,
)
internal val oraImageAttributes = setOf(
    "version", "w", "h", "xmlns:reverie", "xres", "yres",
    "reverie:pigment-mixing", ORA_SELECTIONS, ORA_COMPS,
    "reverie:panel-defaults", "reverie:collapsed-panels", ORA_CANVAS_ORIENTATION,
    "reverie:created-time", "reverie:stroke-count", "reverie:elapsed-seconds", "reverie:author",
)

/** org.json parses nested arrays recursively. Bound depth before invoking it on an archive entry. */
internal fun parseProjectJson(text: String): JSONObject {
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

private fun String.dpi() = toIntOrNull()?.takeIf { it in MIN_CANVAS_DPI..MAX_CANVAS_DPI }
private fun String.count() = toIntOrNull()?.takeIf { it >= 0 }
private fun String.seconds() = toLongOrNull()?.takeIf { it >= 0L }

// Partial metadata, additional fields and non-string values may contain information that our
// serializer would silently strip. The native Android writer omits the enabled flag added by Kotlin.
private fun JSONObject.projectAuthor(): AuthorProfile? {
    val author = authorProfile().forExport() ?: return null
    val expected = author.jsonObject()
    if (!has("enabled")) expected.remove("enabled")
    return author.takeIf {
        length() == expected.length() && expected.keys().asSequence().all { key -> opt(key) == expected.opt(key) }
    }
}

private fun Element.projectAuthor(): AuthorProfile? {
    val value = getAttributeNS(EXTENSION, "author")
    if (value.isNullOrEmpty()) return null
    return try {
        parseProjectJson(value).projectAuthor()
    } catch (_: ProjectFormatException) {
        null
    } catch (_: JSONException) {
        null
    }
}

/** Optional stats may be absent. Layer comps and panel settings must survive a round trip. */
internal fun RevpManifest.properties(): RasterMetadata = RasterMetadata(
    view = RasterView(CanvasOrientation.fromJsonValue(json.opt(CanvasOrientation.META_KEY) as? String)),
    dpi = json.numberText("dpi")?.dpi(),
    createdTime = createdTime.takeIf { it > 0 },
    strokeCount = json.numberText("strokeCount")?.count(),
    elapsedSeconds = json.numberText("elapsedSeconds")?.seconds(),
    author = json.optJSONObject("author")?.projectAuthor(),
    layerComps = json.readLayerComps(),
    panelDefaults = if (json.has("panelDefaults")) {
        val page = json.optJSONObject("panelDefaults") ?: fail(ProjectIssue.DAMAGED)
        // Early Android projects wrote an empty object even when no panels existed.
        if (page.length() == 0) null else PanelMetadata.requireDefaults(page.toString())
    } else null,
    collapsedPanels = if (json.has("collapsedPanels")) {
        val ids = json.optJSONArray("collapsedPanels") ?: fail(ProjectIssue.DAMAGED)
        if (ids.length() > PanelMetadata.MAX_PANELS) fail(ProjectIssue.LIMIT)
        PanelMetadata.readCollapsed(ids.toString())
    } else null,
    // Match ReverieCore's v1 flag. Ignore future algorithms without claiming safe overwrite.
    pigmentMixing = (json.opt("pigment_mixing") as? Boolean)?.takeIf {
        !json.has("pigment_version") || json.numberText("pigment_version") == "1"
    },
)

private fun JSONObject.numberText(key: String) = (opt(key) as? Number)?.toString()

/** A malformed optional hint can be ignored for viewing, but must not authorize an in-place rewrite. */
internal fun JSONObject.revpGroupKeys(limits: RasterLimits): Set<String>? {
    if (!has(REVP_COLLAPSED_GROUPS)) return emptySet()
    val values = optJSONArray(REVP_COLLAPSED_GROUPS) ?: return null
    if (values.length() > limits.maxLayers) return null
    val keys = mutableSetOf<String>()
    val limit = limits.maxNameLength.toLong() + 1 + limits.maxLayers.toString().length
    for (i in 0 until values.length()) {
        val key = values.opt(i) as? String ?: return null
        if (key.length > limit) return null
        keys.add(key)
    }
    return keys
}

internal fun RasterMetadata.completeFor(json: JSONObject) =
    (pigmentMixing != null || !json.has("pigment_mixing") && !json.has("pigment_version")) &&
        (author != null || !json.has("author")) &&
        (dpi != null || !json.has("dpi")) && (strokeCount != null || !json.has("strokeCount")) &&
        (elapsedSeconds != null || !json.has("elapsedSeconds"))

internal fun JSONObject.putStats(properties: RasterMetadata) {
    properties.view.canvasOrientation?.let { put(CanvasOrientation.META_KEY, it.jsonValue) }
    if (properties.hasLayerComps) put(REVP_COMPS, properties.layerComps.toJson())
    properties.panelDefaults?.let { put("panelDefaults", JSONObject(PanelMetadata.encodeDefaults(it))) }
    properties.collapsedPanels?.let { put("collapsedPanels", JSONArray(PanelMetadata.encodeCollapsed(it))) }
    properties.pigmentMixing?.let {
        put("pigment_mixing", it)
        put("pigment_version", 1)
    }
    properties.author?.let { put("author", it.jsonObject()) }
    properties.dpi?.let { put("dpi", it) }
    properties.strokeCount?.let { put("strokeCount", it) }
    properties.elapsedSeconds?.let { put("elapsedSeconds", it) }
}

internal fun Element.panelAttribute(name: String): String? {
    getAttributeNode("reverie:$name")?.let { supported(it.namespaceURI == EXTENSION) }
    return getAttributeNodeNS(EXTENSION, name)?.value
}

internal fun Element.properties(): RasterMetadata {
    val horizontal = getAttribute("xres").dpi()
    return RasterMetadata(
        view = RasterView(CanvasOrientation.fromJsonValue(getAttributeNS(EXTENSION, "canvas-orientation"))),
        dpi = horizontal?.takeIf { it == getAttribute("yres").dpi() },
        createdTime = getAttributeNS(EXTENSION, "created-time").toLongOrNull()?.takeIf { it > 0L },
        strokeCount = getAttributeNS(EXTENSION, "stroke-count").count(),
        elapsedSeconds = getAttributeNS(EXTENSION, "elapsed-seconds").seconds(),
        author = projectAuthor(),
        layerComps = readLayerComps(),
        panelDefaults = panelAttribute("panel-defaults")?.let(PanelMetadata::requireDefaults),
        collapsedPanels = panelAttribute("collapsed-panels")?.let(PanelMetadata::readCollapsed),
        pigmentMixing = getAttributeNS(EXTENSION, "pigment-mixing").toBooleanStrictOrNull(),
    )
}

internal fun RasterMetadata.completeFor(image: Element) =
    (view.canvasOrientation != null || !image.hasAttribute(ORA_CANVAS_ORIENTATION)) &&
        (pigmentMixing != null || !image.hasAttribute("reverie:pigment-mixing")) &&
        (author != null || !image.hasAttribute("reverie:author")) &&
        (dpi != null || !image.hasAttribute("xres") && !image.hasAttribute("yres")) &&
        (createdTime != null || !image.hasAttribute("reverie:created-time")) &&
        (strokeCount != null || !image.hasAttribute("reverie:stroke-count")) &&
        (elapsedSeconds != null || !image.hasAttribute("reverie:elapsed-seconds"))

internal fun Element.putStats(properties: RasterMetadata) {
    properties.view.canvasOrientation?.let { setAttributeNS(EXTENSION, ORA_CANVAS_ORIENTATION, it.jsonValue) }
    if (properties.hasLayerComps) setAttributeNS(EXTENSION, ORA_COMPS, properties.layerComps.toJson().toString())
    properties.panelDefaults?.let {
        setAttributeNS(EXTENSION, "reverie:panel-defaults", PanelMetadata.encodeDefaults(it))
    }
    properties.collapsedPanels?.let {
        setAttributeNS(EXTENSION, "reverie:collapsed-panels", PanelMetadata.encodeCollapsed(it))
    }
    properties.pigmentMixing?.let { setAttributeNS(EXTENSION, "reverie:pigment-mixing", it.toString()) }
    properties.author?.let { setAttributeNS(EXTENSION, "reverie:author", it.toJson()) }
    properties.dpi?.let {
        setAttribute("xres", it.toString())
        setAttribute("yres", it.toString())
    }
    properties.createdTime?.let { setAttributeNS(EXTENSION, "reverie:created-time", it.toString()) }
    properties.strokeCount?.let { setAttributeNS(EXTENSION, "reverie:stroke-count", it.toString()) }
    properties.elapsedSeconds?.let { setAttributeNS(EXTENSION, "reverie:elapsed-seconds", it.toString()) }
}
