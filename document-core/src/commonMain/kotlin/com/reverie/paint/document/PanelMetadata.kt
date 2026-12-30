// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.PanelDefaults
import com.reverie.paint.model.PanelJsonArray
import com.reverie.paint.model.PanelJsonBoolean
import com.reverie.paint.model.PanelJsonNode
import com.reverie.paint.model.PanelJsonNumber
import com.reverie.paint.model.PanelJsonObject
import com.reverie.paint.model.PanelJsonParser
import com.reverie.paint.model.parsePanelMetaFromObject

/** The Android editor tolerates unknown or partial records. A desktop round trip must account for every field. */
object PanelMetadata {
    const val MAX_LENGTH = 65_536
    const val MAX_TOTAL_LENGTH = 1_048_576
    const val MAX_PER_GROUP = 256
    const val MAX_PANELS = 1_024
    const val CROSS_CONTENT = "{\"crossContent\":true}"

    val defaults = PanelDefaults(
        borderWidth = 4f, borderColor = 0xff000000.toInt(), hGap = 12f, vGap = 12f,
        fillColor = 0xffffffff.toInt(), fillEnabled = false,
    )

    private val styleKeys = setOf("borderWidth", "borderColor", "fillColor", "fillEnabled", "cornerRadius")
    private val pageKeys = styleKeys + setOf("hGap", "vGap", "cropEnabled")
    private val panelKeys = setOf("panelId", "drawId", "quad", "style", "cropEnabled")

    /** Use this before accepting a raw group attribute. It never replaces the original text. */
    fun validate(json: String) {
        inspect(json, mutableSetOf())
    }

    fun parseDefaults(json: String?): PanelDefaults? {
        val record = optionalObject(json) ?: return null
        if (record.fields.isEmpty() || !pageKeys.containsAll(record.fields.keys)) return null
        return try {
            record.page()
        } catch (_: ProjectFormatException) {
            null
        }
    }

    fun isCrossContent(json: String?): Boolean = optionalObject(json)?.crossMarker() == true

    private fun optionalObject(json: String?): PanelJsonObject? {
        if (json == null || json.length > MAX_LENGTH) return null
        return PanelJsonParser.parse(json, strict = true) as? PanelJsonObject
    }

    private fun decode(json: String): PanelJsonNode {
        if (json.length > MAX_LENGTH) fail(ProjectIssue.LIMIT)
        return PanelJsonParser.parse(json, strict = true) ?: fail(ProjectIssue.DAMAGED)
    }

    private fun PanelJsonNode.asObject() = this as? PanelJsonObject ?: fail(ProjectIssue.DAMAGED)

    private fun PanelJsonObject.crossMarker() =
        fields.size == 1 && (fields["crossContent"] as? PanelJsonBoolean)?.value == true

    /** Panel IDs are document-wide. Shared drawings deliberately have repeated draw IDs. */
    fun validateGroups(groups: List<String>) {
        if (groups.isEmpty()) return
        val ids = mutableSetOf<Long>()
        var page: PanelDefaults? = null
        var remaining = MAX_TOTAL_LENGTH
        for (json in groups) {
            remaining -= json.length
            if (remaining < 0) fail(ProjectIssue.LIMIT)
            val value = inspect(json, ids) ?: continue
            supported(page == null || page == value)
            page = value
        }
    }

    private fun inspect(json: String, ids: MutableSet<Long>): PanelDefaults? {
        val root = decode(json).asObject()
        val fields = root.fields
        when {
            "crossContent" in fields -> valid(root.crossMarker())
            "panels" in fields -> {
                supported(fields.size == 1)
                val items = (fields["panels"] as? PanelJsonArray)?.items ?: fail(ProjectIssue.DAMAGED)
                valid(items.isNotEmpty())
                if (items.size > MAX_PER_GROUP) fail(ProjectIssue.LIMIT)
                for (item in items) item.asObject().panel(ids)
            }
            "panelId" in fields || "quad" in fields -> root.panel(ids)
            else -> return root.page()
        }
        return null
    }

    private fun PanelJsonObject.panel(ids: MutableSet<Long>) {
        supported(panelKeys.containsAll(fields.keys))
        val panel = parsePanelMetaFromObject(this) ?: fail(ProjectIssue.DAMAGED)
        supported(fields.getValue("quad").asObject().fields.size == 1)
        // Older Android versions used the full signed 64-bit layer handle as the drawing identity.
        valid(panel.panelId > 0 && ids.add(panel.panelId))
        if (ids.size > MAX_PANELS) fail(ProjectIssue.LIMIT)
        valid(!panel.quad.isDegenerate(1e-6f))
        val keys = fields["style"]?.asObject()?.fields?.keys ?: return
        supported(styleKeys.containsAll(keys))
        // Android falls back to page defaults on invalid style fields. Never erase such an override on save.
        with(panel.style) {
            valid("borderWidth" !in keys || borderWidth != null && borderWidth >= 0f)
            valid("borderColor" !in keys || borderColor != null)
            valid("fillColor" !in keys || fillColor != null)
            valid("fillEnabled" !in keys || fillEnabled != null)
            valid("cornerRadius" !in keys || cornerRadius != null)
        }
    }

    internal fun requireDefaults(json: String): PanelDefaults = decode(json).asObject().page()

    private fun PanelJsonObject.page(): PanelDefaults {
        valid(fields.isNotEmpty())
        supported(pageKeys.containsAll(fields.keys))
        fun number(key: String): String = (fields[key] as? PanelJsonNumber)?.raw ?: fail(ProjectIssue.DAMAGED)
        fun size(key: String, fallback: Float) = if (key !in fields) fallback else
            number(key).toFloatOrNull()?.takeIf { it.isFinite() && it >= 0f } ?: fail(ProjectIssue.DAMAGED)
        fun color(key: String, fallback: Int) = if (key !in fields) fallback else
            number(key).toIntOrNull() ?: fail(ProjectIssue.DAMAGED)
        fun flag(key: String, fallback: Boolean) = if (key !in fields) fallback else
            (fields[key] as? PanelJsonBoolean)?.value ?: fail(ProjectIssue.DAMAGED)
        return PanelDefaults(
            borderWidth = size("borderWidth", defaults.borderWidth),
            borderColor = color("borderColor", defaults.borderColor),
            hGap = size("hGap", defaults.hGap),
            vGap = size("vGap", defaults.vGap),
            fillColor = color("fillColor", defaults.fillColor),
            fillEnabled = flag("fillEnabled", defaults.fillEnabled),
            cornerRadius = size("cornerRadius", defaults.cornerRadius),
            cropEnabled = flag("cropEnabled", defaults.cropEnabled),
        )
    }

    fun encodeDefaults(value: PanelDefaults): String = with(value) {
        valid(borderWidth.isFinite() && borderWidth >= 0f && cornerRadius.isFinite() && cornerRadius >= 0f)
        valid(hGap.isFinite() && hGap >= 0f && vGap.isFinite() && vGap >= 0f)
        "{\"borderWidth\":$borderWidth,\"borderColor\":$borderColor,\"hGap\":$hGap,\"vGap\":$vGap," +
            "\"fillColor\":$fillColor,\"fillEnabled\":$fillEnabled,\"cornerRadius\":$cornerRadius," +
            "\"cropEnabled\":$cropEnabled}"
    }

    internal fun readCollapsed(json: String): List<Long> {
        val items = (decode(json) as? PanelJsonArray)?.items ?: fail(ProjectIssue.DAMAGED)
        if (items.size > MAX_PANELS) fail(ProjectIssue.LIMIT)
        return items.map { item ->
            (item as? PanelJsonNumber)?.raw?.toLongOrNull()?.takeIf { it > 0 } ?: fail(ProjectIssue.DAMAGED)
        }.distinct()
    }

    internal fun encodeCollapsed(ids: List<Long>): String {
        if (ids.size > MAX_PANELS) fail(ProjectIssue.LIMIT)
        valid(ids.all { it > 0 })
        return ids.distinct().joinToString(",", "[", "]")
    }
}

internal fun RasterDocument.validatePanels() {
    if (layers.none { it.node.panelJson != null }) return
    PanelMetadata.validateGroups(layers.mapNotNull { layer ->
        layer.node.panelJson?.also { valid(layer.node.group) }
    })
}

/** Android restores the live root first. Its style may have changed since the previous save or undo. */
internal fun RasterMetadata.withPanelDefaults(document: RasterDocument): RasterMetadata {
    val root = document.layers.asReversed().firstNotNullOfOrNull { PanelMetadata.parseDefaults(it.node.panelJson) }
    return if (root == null || root == panelDefaults) this else copy(panelDefaults = root)
}
