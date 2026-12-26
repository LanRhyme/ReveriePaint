// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.MAX_CANVAS_DPI
import com.reverie.paint.model.MIN_CANVAS_DPI
import org.json.JSONObject
import org.w3c.dom.Element

internal const val EXTENSION = "urn:reveriepaint:openraster:1"

internal val revpStatsFields = setOf("dpi", "strokeCount", "elapsedSeconds")
internal val oraImageAttributes = setOf(
    "version", "w", "h", "xmlns:reverie", "xres", "yres",
    "reverie:created-time", "reverie:stroke-count", "reverie:elapsed-seconds",
)

private fun String.dpi() = toIntOrNull()?.takeIf { it in MIN_CANVAS_DPI..MAX_CANVAS_DPI }
private fun String.count() = toIntOrNull()?.takeIf { it >= 0 }
private fun String.seconds() = toLongOrNull()?.takeIf { it >= 0L }

/** Treat invalid optional properties as absent on import. Only a fully preserved document may be replaced. */
internal fun RevpManifest.properties(): RasterMetadata = RasterMetadata(
    dpi = json.numberText("dpi")?.dpi(),
    createdTime = createdTime.takeIf { it > 0 },
    strokeCount = json.numberText("strokeCount")?.count(),
    elapsedSeconds = json.numberText("elapsedSeconds")?.seconds(),
)

private fun JSONObject.numberText(key: String) = (opt(key) as? Number)?.toString()

internal fun RasterMetadata.completeFor(json: JSONObject) =
    (dpi != null || !json.has("dpi")) && (strokeCount != null || !json.has("strokeCount")) &&
        (elapsedSeconds != null || !json.has("elapsedSeconds"))

internal fun JSONObject.putStats(properties: RasterMetadata) {
    properties.dpi?.let { put("dpi", it) }
    properties.strokeCount?.let { put("strokeCount", it) }
    properties.elapsedSeconds?.let { put("elapsedSeconds", it) }
}

internal fun Element.properties(): RasterMetadata {
    val horizontal = getAttribute("xres").dpi()
    return RasterMetadata(
        dpi = horizontal?.takeIf { it == getAttribute("yres").dpi() },
        createdTime = getAttributeNS(EXTENSION, "created-time").toLongOrNull()?.takeIf { it > 0L },
        strokeCount = getAttributeNS(EXTENSION, "stroke-count").count(),
        elapsedSeconds = getAttributeNS(EXTENSION, "elapsed-seconds").seconds(),
    )
}

internal fun RasterMetadata.completeFor(image: Element) =
    (dpi != null || !image.hasAttribute("xres") && !image.hasAttribute("yres")) &&
        (createdTime != null || !image.hasAttribute("reverie:created-time")) &&
        (strokeCount != null || !image.hasAttribute("reverie:stroke-count")) &&
        (elapsedSeconds != null || !image.hasAttribute("reverie:elapsed-seconds"))

internal fun Element.putStats(properties: RasterMetadata) {
    properties.dpi?.let {
        setAttribute("xres", it.toString())
        setAttribute("yres", it.toString())
    }
    properties.createdTime?.let { setAttributeNS(EXTENSION, "reverie:created-time", it.toString()) }
    properties.strokeCount?.let { setAttributeNS(EXTENSION, "reverie:stroke-count", it.toString()) }
    properties.elapsedSeconds?.let { setAttributeNS(EXTENSION, "reverie:elapsed-seconds", it.toString()) }
}
