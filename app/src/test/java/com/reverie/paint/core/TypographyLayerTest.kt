/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import com.reverie.paint.document.parseTextLayerJson
import com.reverie.paint.document.toJsonObject
import com.reverie.paint.document.typographyConfigFromJson
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.ShapeGeometry
import com.reverie.paint.model.TextLayerHitPolicy
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.model.isLayerEffectivelyHiddenAt
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class TypographyLayerTest {

    @Test
    fun `TypographyConfig serialization and deserialization roundtrip preserves all attributes`() {
        val original = TypographyConfig(
            id = "test-uuid-12345",
            text = "Hello ReveriePaint 文字图层",
            fontFamilyName = "custom_font",
            fontPath = "/data/user/0/com.reverie.paint/files/font.ttf",
            fontSize = 64f,
            letterSpacingSp = 2.5f,
            lineHeightMultiplier = 1.5f,
            isBold = true,
            isItalic = true,
            isUnderline = true,
            isAllCaps = false,
            alignment = 1,
            textColor = "#FF5722",
            posX = 250f,
            posY = 480f,
            boxWidth = 600f,
            boxHeight = 320f,
            rotationDeg = 45f,
            snapEnabled = false,
            isVertical = true,
            verticalRtl = false,
        )

        val json = original.toJsonObject()

        assertEquals("test-uuid-12345", json.getString("id"))
        assertEquals("Hello ReveriePaint 文字图层", json.getString("text"))
        assertEquals(64.0, json.getDouble("fontSize"), 0.001)
        assertEquals(45.0, json.getDouble("rotationDeg"), 0.001)
        assertTrue(json.getBoolean("isVertical"))

        val restored = typographyConfigFromJson(json)
        assertEquals(original.id, restored.id)
        assertEquals(original.text, restored.text)
        assertEquals(original.fontFamilyName, restored.fontFamilyName)
        assertEquals(original.fontPath, restored.fontPath)
        assertEquals(original.fontSize, restored.fontSize, 0.001f)
        assertEquals(original.letterSpacingSp, restored.letterSpacingSp, 0.001f)
        assertEquals(original.lineHeightMultiplier, restored.lineHeightMultiplier, 0.001f)
        assertEquals(original.isBold, restored.isBold)
        assertEquals(original.isItalic, restored.isItalic)
        assertEquals(original.isUnderline, restored.isUnderline)
        assertEquals(original.isAllCaps, restored.isAllCaps)
        assertEquals(original.alignment, restored.alignment)
        assertEquals(original.textColor, restored.textColor)
        assertEquals(original.posX, restored.posX, 0.001f)
        assertEquals(original.posY, restored.posY, 0.001f)
        assertEquals(original.boxWidth, restored.boxWidth, 0.001f)
        assertEquals(original.boxHeight, restored.boxHeight, 0.001f)
        assertEquals(original.rotationDeg, restored.rotationDeg, 0.001f)
        assertEquals(original.snapEnabled, restored.snapEnabled)
        assertEquals(original.isVertical, restored.isVertical)
        assertEquals(original.verticalRtl, restored.verticalRtl)
    }

    @Test
    fun `parseTextLayerJson supports multiple text items per layer`() {
        val item1 = TypographyConfig(id = "item-1", text = "标题文本", fontSize = 72f)
        val item2 = TypographyConfig(id = "item-2", text = "正文对白", fontSize = 36f)

        val layerJson = JSONObject().apply {
            put("layerId", 10086L)
            put("layerName", "对白图层")
            put("items", JSONArray().apply {
                put(item1.toJsonObject())
                put(item2.toJsonObject())
            })
        }

        val parsed = parseTextLayerJson(layerJson)
        assertNotNull(parsed)
        assertEquals(10086L, parsed!!.first)
        assertEquals(2, parsed.second.size)
        assertEquals("item-1", parsed.second[0].id)
        assertEquals("标题文本", parsed.second[0].text)
        assertEquals("item-2", parsed.second[1].id)
        assertEquals("正文对白", parsed.second[1].text)
    }

    @Test
    fun `parseTextLayerJson backward compatibility with legacy single-item format`() {
        val legacyJson = JSONObject().apply {
            put("layerId", 42L)
            put("text", "Legacy Single Text")
            put("fontSize", 50.0)
        }

        val parsed = parseTextLayerJson(legacyJson)
        assertNotNull(parsed)
        assertEquals(42L, parsed!!.first)
        assertEquals(1, parsed.second.size)
        assertEquals("Legacy Single Text", parsed.second[0].text)
        assertEquals(50f, parsed.second[0].fontSize, 0.001f)
    }

    @Test
    fun `ShapeGeometry rotatePoint correctly transforms hit-test coordinates`() {
        val center = Point2D(100f, 100f)
        val point = Point2D(100f, 50f) // 50 units directly above center

        // Rotate 90 degrees clockwise -> should be at (150, 100)
        val rotated90 = ShapeGeometry.rotatePoint(point, center, 90f)
        assertTrue(abs(rotated90.x - 150f) < 0.01f)
        assertTrue(abs(rotated90.y - 100f) < 0.01f)

        // Rotate back -90 degrees -> should return to (100, 50)
        val unrotated = ShapeGeometry.rotatePoint(rotated90, center, -90f)
        assertTrue(abs(unrotated.x - point.x) < 0.01f)
        assertTrue(abs(unrotated.y - point.y) < 0.01f)
    }

    @Test
    fun `candidateLayerIndicesForHitTest scopes to selected text layer and never hijacks other layers`() {
        // Layer tree matching Issue #311:
        // 0: Background, 1: HiddenGroup(vis=false), 2: TextLayerInHiddenGroup(vis=true, depth=1),
        // 3: VisibleGroup(vis=true), 4: SelectedTextLayer(vis=true, depth=1)
        val depths = intArrayOf(0, 0, 1, 0, 1)
        val visibles = booleanArrayOf(true, false, true, true, true)
        val groups = booleanArrayOf(false, true, false, true, false)
        val isText = booleanArrayOf(false, false, true, false, true)
        val locked = booleanArrayOf(false, false, false, false, false)

        val candidates = TextLayerHitPolicy.candidateLayerIndicesForHitTest(
            layerCount = 5,
            currentLayerIndex = 4,
            isCurrentLayerText = true,
            isTextLayerAt = { isText[it] },
            isLockedAt = { locked[it] },
            isEffectivelyHiddenAt = { idx ->
                isLayerEffectivelyHiddenAt(idx, 5, { depths[it] }, { visibles[it] }, { groups[it] }, { false })
            },
        )
        assertEquals(listOf(4), candidates)
    }

    @Test
    fun `candidateLayerIndicesForHitTest skips text layers inside hidden ancestor group when on paint layer`() {
        // 0: PaintLayer(selected), 1: HiddenGroup(vis=false), 2: TextInHiddenGroup(vis=true, depth=1), 3: VisibleText(vis=true, depth=0)
        val depths = intArrayOf(0, 0, 1, 0)
        val visibles = booleanArrayOf(true, false, true, true)
        val groups = booleanArrayOf(false, true, false, false)
        val isText = booleanArrayOf(false, false, true, true)
        val locked = booleanArrayOf(false, false, false, false)

        val candidates = TextLayerHitPolicy.candidateLayerIndicesForHitTest(
            layerCount = 4,
            currentLayerIndex = 0,
            isCurrentLayerText = false,
            isTextLayerAt = { isText[it] },
            isLockedAt = { locked[it] },
            isEffectivelyHiddenAt = { idx ->
                isLayerEffectivelyHiddenAt(idx, 4, { depths[it] }, { visibles[it] }, { groups[it] }, { false })
            },
        )
        assertEquals(listOf(3), candidates)
    }

    @Test
    fun `candidateLayerIndicesForHitTest returns empty if active text layer is hidden or locked`() {
        val depths = intArrayOf(0, 1, 0)
        val visibles = booleanArrayOf(false, true, true)
        val groups = booleanArrayOf(true, false, false)
        val isText = booleanArrayOf(false, true, true)

        val hiddenGroupCandidates = TextLayerHitPolicy.candidateLayerIndicesForHitTest(
            layerCount = 3,
            currentLayerIndex = 1,
            isCurrentLayerText = true,
            isTextLayerAt = { isText[it] },
            isLockedAt = { false },
            isEffectivelyHiddenAt = { idx ->
                isLayerEffectivelyHiddenAt(idx, 3, { depths[it] }, { visibles[it] }, { groups[it] }, { false })
            },
        )
        assertTrue(hiddenGroupCandidates.isEmpty())

        val lockedCandidates = TextLayerHitPolicy.candidateLayerIndicesForHitTest(
            layerCount = 3,
            currentLayerIndex = 2,
            isCurrentLayerText = true,
            isTextLayerAt = { isText[it] },
            isLockedAt = { it == 2 },
            isEffectivelyHiddenAt = { false },
        )
        assertTrue(lockedCandidates.isEmpty())
    }

    @Test
    fun `shouldCommitOrCancelOnLayerSwitch catches both new drafts and existing layer edits`() {
        assertTrue(TextLayerHitPolicy.shouldCommitOrCancelOnLayerSwitch(true, null, 10L, true))
        assertTrue(TextLayerHitPolicy.shouldCommitOrCancelOnLayerSwitch(true, 10L, 20L, true))
        assertFalse(TextLayerHitPolicy.shouldCommitOrCancelOnLayerSwitch(true, 10L, 10L, true))
        assertFalse(TextLayerHitPolicy.shouldCommitOrCancelOnLayerSwitch(true, 10L, 20L, false))
        assertFalse(TextLayerHitPolicy.shouldCommitOrCancelOnLayerSwitch(false, null, 20L, true))
    }

    @Test
    fun `textHitMarginDocPx clamps hit halo at low zoom`() {
        val marginLowZoom = TextLayerHitPolicy.textHitMarginDocPx(density = 3f, currentScale = 0.25f)
        assertTrue(marginLowZoom <= 28f)
        val marginZoomedIn = TextLayerHitPolicy.textHitMarginDocPx(density = 3f, currentScale = 2.0f)
        assertEquals(9f, marginZoomedIn, 0.01f)
    }
}
