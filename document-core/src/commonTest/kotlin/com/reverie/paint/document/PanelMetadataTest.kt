// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.PanelStyle
import com.reverie.paint.model.parsePanelMeta
import com.reverie.paint.model.parsePanelMetas
import com.reverie.paint.model.serializePanelMetas
import com.reverie.paint.model.toJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PanelMetadataTest {
    // Early Android single record. Negative, out-of-canvas and fractional coordinates are valid.
    private val triangle = """{"panelId":7,"cropEnabled":false,"quad":{"corners":[[-1,0],[4,0],[0,1e-1]]}}"""
    private val legacy = assertNotNull(parsePanelMeta(triangle))

    @Test fun oldSinglesAndLinkedDrawingsRetainExplicitOverrides() {
        PanelMetadata.validate(triangle)
        assertEquals(7L, legacy.drawId)
        assertEquals(PanelStyle(), legacy.style)
        val linked = legacy.copy(
            panelId = 8, style = PanelStyle(0f, -65536, 0, false, 0f),
        )
        val group = serializePanelMetas(listOf(legacy, linked))
        PanelMetadata.validate(group)
        assertEquals(listOf(legacy, linked), parsePanelMetas(group))
        PanelMetadata.validateGroups(listOf(triangle, linked.toJson(), PanelMetadata.CROSS_CONTENT))
        for (json in listOf(triangle, group, PanelMetadata.CROSS_CONTENT)) {
            assertNull(PanelMetadata.parseDefaults(json))
        }
        assertTrue(PanelMetadata.isCrossContent(""" { "crossContent" : true } """))
        assertFalse(PanelMetadata.isCrossContent("""{"crossContent":true,"other":false}"""))
    }

    @Test fun oldPageOverridesFillOnlyMissingValuesAndExplicitFalseSurvives() {
        val old = """{"hGap": 6.25, "borderWidth":0,"fillEnabled":true}"""
        val expected = PanelMetadata.defaults.copy(hGap = 6.25f, borderWidth = 0f, fillEnabled = true)
        PanelMetadata.validate(old)
        assertEquals(expected, PanelMetadata.parseDefaults(old))
        val full = expected.copy(vGap = 2500f, cornerRadius = 2.5f, cropEnabled = false, borderColor = Int.MIN_VALUE)
        assertEquals(full, PanelMetadata.parseDefaults(PanelMetadata.encodeDefaults(full)))
        assertNull(PanelMetadata.parseDefaults(null))
        for (bad in listOf(full.copy(vGap = -1f), full.copy(cornerRadius = Float.NaN))) {
            assertFailsWith<ProjectFormatException> { PanelMetadata.encodeDefaults(bad) }
        }
    }

    @Test fun strictImportRejectsDamagedGroupsWithoutChangingAndroidFallbacks() {
        val badMember = """{"panels":[$triangle,{"panelId":8}]}"""
        val badStyle = legacy.toJson().replace("\"style\":{}", "\"style\":{\"borderColor\":\"red\"}")
        val duplicate = triangle.replace("\"panelId\":7", "\"panelId\":6,\"panelId\":7")
        val future = triangle.dropLast(1) + ",\"future\":true}"
        assertEquals(listOf(legacy), parsePanelMetas(badMember))
        for (json in listOf(duplicate, badStyle, future)) assertEquals(legacy, parsePanelMeta(json))
        for (json in listOf(
            "", "{}", "null", "[]", "true", badMember, badStyle, duplicate, future,
            """{"panels":[]}""", """{"crossContent":false}""", """{"crossContent":1}""",
            """{"crossContent":true,"panels":[$triangle]}""", """{"hGap":-1}""", """{"vGap":1e80}""",
            """{"fillColor":2147483648}""", """{"cropEnabled":0}""", """{"panels":[null]}""",
            """{"panels":[$triangle,$triangle]}""", """{"borderWidth":5,"future":false}""",
            """{"hGap":1,"hGap":2}""", """{"cornerRadius":null}""", """{"fillEnabled":"true"}""",
            triangle.replace("[4,0]", "[4,0,0]"), triangle.replace("1e-1", "0"),
            triangle.replace("\"corners\":", "\"unknown\":[],\"corners\":"),
            triangle.replace("7", "0"), triangle.replace("7", "-1"), triangle.replace("7", "07"),
            triangle.replace("1e-1", "+2"), triangle.replace("1e-1", ".3"), triangle.replace("1e-1", "1e100"),
            triangle.replace("1e-1", "NaN"), triangle + "[]", triangle + '\u00a0',
            legacy.toJson().replace("\"drawId\":7", "\"drawId\":\"7\""),
            legacy.copy(style = PanelStyle(cornerRadius = -1f)).toJson(),
            legacy.copy(style = PanelStyle(borderWidth = -0.5f)).toJson(),
            legacy.toJson().replace("\"style\":{}", "\"style\":{\"unknown\":1}"),
            "[".repeat(35) + triangle + "]".repeat(35),
        )) {
            assertFailsWith<ProjectFormatException>(json) { PanelMetadata.validate(json) }
            assertNull(PanelMetadata.parseDefaults(json))
        }
    }

    @Test fun documentLimitsAndIdentityAreEnforcedOnBothSidesOfTheBoundary() {
        val marker = PanelMetadata.CROSS_CONTENT.padEnd(PanelMetadata.MAX_LENGTH)
        PanelMetadata.validate(marker)
        fun exceeds(block: () -> Unit) =
            assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException>(block = block).issue)
        exceeds { PanelMetadata.validate(marker + " ") }
        exceeds { PanelMetadata.validateGroups(List(PanelMetadata.MAX_TOTAL_LENGTH / marker.length + 1) { marker }) }
        fun group(count: Int) = serializePanelMetas(List(count) { legacy.copy(panelId = it + 1L) })
        PanelMetadata.validate(group(PanelMetadata.MAX_PER_GROUP))
        exceeds { PanelMetadata.validate(group(PanelMetadata.MAX_PER_GROUP + 1)) }
        val all = List(PanelMetadata.MAX_PANELS) { legacy.copy(panelId = it + 1L).toJson() }
        PanelMetadata.validateGroups(all)
        exceeds { PanelMetadata.validateGroups(all + legacy.copy(panelId = all.size + 1L).toJson()) }
        assertFailsWith<ProjectFormatException> { PanelMetadata.validateGroups(listOf(triangle, triangle)) }
        assertFailsWith<ProjectFormatException> {
            PanelMetadata.validateGroups(listOf("""{"hGap":1}""", """{"hGap":2}"""))
        }
        val bad = LayerNode(panelJson = triangle)
        assertFalse(bad.revpCompatible)
        val doc = RasterDocument(1, 1, listOf(RasterLayer("Ink", true, 255, node = bad)), 0)
        assertFailsWith<ProjectFormatException> { RasterLimits(8, 64, 8, 512, 128).validate(doc) }
    }
}
