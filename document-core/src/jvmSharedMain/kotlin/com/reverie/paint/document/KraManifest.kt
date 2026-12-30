// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.MAX_CANVAS_DPI
import com.reverie.paint.model.MIN_CANVAS_DPI
import kotlin.io.encoding.Base64
import kotlin.math.abs
import kotlin.math.roundToInt
import org.w3c.dom.Element
import org.xml.sax.SAXException

private const val KRA_NAMESPACE = "http://www.calligra.org/DTD/krita"
private const val KRA_DTD = "<!DOCTYPE DOC PUBLIC '-//KDE//DTD krita 2.0//EN' '$KRA_NAMESPACE-2.0.dtd'>"
internal val kraProfiles = setOf("sRGB built-in", "sRGB built-in - (lcms internal)", "sRGB-elle-V2-srgbtrc.icc")
private val kraFile = Regex("layer[0-9]+")
private val kraImageKeys = setOf(
    "name", "width", "height", "mime", "colorspacename", "profile", "description", "x-res", "y-res",
)
private val kraLayerKeys = setOf(
    "name", "filename", "nodetype", "colorspacename", "opacity", "compositeop", "visible", "locked",
    "lockalpha", "clipping", "inherit-alpha", "channelflags", "channellockflags", "selected", "uuid",
    "colorlabel", "color_label", "x", "y", "collapsed", "intimeline", "onionskin",
)

/** Static RGBA8 paint layers only. Loading always creates an independent document, never a KRA save target. */
internal fun readKraManifest(bytes: ByteArray, limits: RasterLimits, xml: ManifestXml): RasterProject {
    val doc = xml.kraRoot(bytes)
    supported(doc.attr("xmlns", KRA_NAMESPACE) == KRA_NAMESPACE)
    supported(doc.getAttribute("syntaxVersion") in setOf("2", "2.0"))
    val image = doc.children("IMAGE").singleOrNull() ?: fail(ProjectIssue.DAMAGED)
    supported(image.onlyAttributes(kraImageKeys) && image.getAttribute("mime") == "application/x-kra")
    supported(image.getAttribute("colorspacename") == "RGBA")
    supported(!image.hasAttribute("profile") || image.getAttribute("profile") in kraProfiles)
    val directory = image.getAttribute("name")
    valid(directory.isNotBlank() && directory != "." && directory != "..")
    valid(directory.none { it == '/' || it == '\\' || it == ':' || it.isISOControl() })
    // Bound the shared directory before concatenating it with every layer name.
    if (directory.length > 256) fail(ProjectIssue.LIMIT)
    val width = image.int("width")
    val height = image.int("height")
    val entries = image.kraLayers().children("layer", limits.maxLayers)
    valid(entries.isNotEmpty())
    if (!limits.fits(width, height, entries.size)) fail(ProjectIssue.LIMIT)

    val layers = mutableListOf<RasterLayer>()
    val sources = mutableListOf<LayerSource>()
    val filenames = mutableSetOf<String>()
    var selected: Int? = null
    for (entry in entries.asReversed()) {
        if (entry.kraFlag("selected")) {
            valid(selected == null)
            selected = layers.size
        }
        layers.add(entry.kraPaintLayer())
        val file = entry.getAttribute("filename")
        if (file.length > 256) fail(ProjectIssue.LIMIT)
        valid(kraFile.matches(file) && filenames.add(file))
        sources.add(LayerSource("$directory/layers/$file", entry.int("x", 0), entry.int("y", 0)))
    }
    val document = RasterDocument(width, height, layers, selected ?: layers.lastIndex)
    return RasterProject(document, sources, editable = false, metadata = RasterMetadata(dpi = image.kraDpi()))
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

private fun Element.kraLayers(): Element {
    val sections = children(
        "layers", 12, "ProjectionBackgroundColor", "GlobalAssistantsColor", "MirrorAxis",
        "ColorHistory", "Palettes", "resources", "animation",
    )
    valid(sections.distinctBy { it.tagName }.size == sections.size)
    for (section in sections) when (section.tagName) {
        // Krita writes playback preferences even for a static document. Animated layers have keyframes.
        "animation" -> section.children("framerate", 3, "range", "currentTime")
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
    return sections.singleOrNull { it.tagName == "layers" } ?: fail(ProjectIssue.DAMAGED)
}

private fun Element.kraPaintLayer(): RasterLayer {
    supported(onlyAttributes(kraLayerKeys) && getAttribute("nodetype") == "paintlayer")
    supported(attr("colorspacename", "RGBA") == "RGBA" && !kraFlag("onionskin"))
    children()
    val inherit = kraAlphaOff("channelflags", "inherit-alpha")
    val alpha = when {
        kraFlag("clipping") -> LayerAlpha.Clip
        inherit -> LayerAlpha.Inherit
        else -> LayerAlpha.Normal
    }
    return RasterLayer(
        name = getAttribute("name"), visible = kraFlag("visible", true), opacity = int("opacity", 255),
        locked = kraFlag("locked"), blendMode = blendMode(attr("compositeop", "normal")),
        alphaLocked = kraAlphaOff("channellockflags", "lockalpha"), node = LayerNode(alpha = alpha),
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
