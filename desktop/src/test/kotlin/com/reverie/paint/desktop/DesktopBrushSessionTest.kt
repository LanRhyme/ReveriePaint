// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import com.reverie.paint.desktop.files.RecoveryStore
import com.reverie.paint.desktop.files.ImportedTip
import com.reverie.paint.model.BrushPressure
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.model.InitialBrush
import com.reverie.paint.model.PenTilt
import com.reverie.paint.studio.Command
import com.reverie.paint.studio.DefaultStampInput
import com.reverie.paint.studio.PresetDynamics
import com.reverie.paint.studio.RasterSurface
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampTiltChannel
import com.reverie.paint.studio.StudioPreset
import com.reverie.paint.studio.StudioPresetKey
import com.reverie.paint.studio.StudioPresetParameters
import com.reverie.paint.studio.StudioPresetSettings
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.StudioTool
import com.reverie.paint.studio.brushUsePreset
import com.reverie.paint.studio.chooseStamp
import com.reverie.paint.studio.eraserUseBuiltin
import com.reverie.paint.studio.eraserUsePreset
import java.awt.EventQueue
import java.awt.image.BufferedImage
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class DesktopBrushSessionTest {
    private val root = createTempDirectory("brush-session-").toFile()

    @AfterTest fun cleanup() {
        root.deleteRecursively()
    }

    private fun DesktopSession.runAndWait(action: DesktopSession.() -> Unit) {
        EventQueue.invokeAndWait { action() }
        state.awaitDocumentIo()
        assertNull(error)
    }

    private fun session(transparent: Boolean = false, block: DesktopSession.(DesktopPreferences) -> Unit) {
        val prefs = DesktopPreferences(root)
        val studio = StudioState().also(prefs::restore)
        lateinit var session: DesktopSession
        EventQueue.invokeAndWait {
            session = DesktopSession(
                studio, "Layer", "Paper", "Copy", recovery = RecoveryStore(root.resolve("recovery")),
                brushAssets = prefs.brushAssets, initialBrushPending = prefs.initialBrushPending,
                tipMask = prefs.stampStore::mask,
            )
        }
        try {
            session.runAndWait { create(128, 80, transparent) }
            session.block(prefs)
        } finally {
            EventQueue.invokeAndWait { session.close() }
            assertTrue(session.awaitClosed(20, TimeUnit.SECONDS))
        }
    }

    @Test fun tabletTiltReachesStampPixelsEvenWhenTheBrushIgnoresPressure() {
        if (bundledKrita) return
        val tip = StampSource(
            ImportedTip("Tilt", 2, 2, ByteArray(4) { -1 }, .2f, 0f),
            StampPreset(
                10f, 1f, 1f, 1f, 0f, 1f, input = DefaultStampInput.copy(pressureEnabled = false),
                tilt = mapOf(StampTiltChannel.Opacity to DynamicOptionConfig("Opacity", true, BrushSensor.TILT_X.id)),
            ),
        )
        session(transparent = true) { preferences ->
            val batch = StampImport.prepareBrushes(listOf(tip))
            val install = assertNotNull(preferences.stampStore.commitImport(emptyList(), batch))
            runAndWait {
                install(state.stamps)
                state.speedPressure = false
                state.chooseStamp(batch.entries.single().id)
                state.color = Color.Black
                down(20f, 40f, .25f, StudioTool.Brush, isStylus = true, tilt = PenTilt.of(30f, 0f))
                assertEquals(PenTilt.of(30f, 0f), cursorTilt)
                up()
                settled {}
            }
            assertEquals(.5f, frame.single().bitmap.toPixelMap()[20, 40].alpha, 1f / 255f)
            runAndWait { command(Command.Undo); settled {} }
            assertEquals(0f, frame.single().bitmap.toPixelMap()[20, 40].alpha)
            runAndWait {
                down(40f, 40f, .25f, StudioTool.Brush)
                assertEquals(PenTilt.Upright, cursorTilt)
                up()
                settled {}
            }
            assertEquals(1f, frame.single().bitmap.toPixelMap()[40, 40].alpha)
        }
    }

    @Test fun stampInputIsMappedExactlyOncePerStrokeAndDisabledPressurePaintsAtFullStrength() {
        if (bundledKrita) return
        val levels = listOf(1, 2, 3, 0, -1)
        val tips = levels.map { curve ->
            val input = DefaultStampInput.copy(pressureEnabled = curve >= 0, pressureCurve = curve.coerceAtLeast(0))
            StampSource(
                ImportedTip("Tip $curve", 2, 2, ByteArray(4) { -1 }, .2f, 0f),
                StampPreset(10f, 1f, 1f, 1f, 0f, 1f, input = input),
            )
        }
        session(transparent = true) { preferences ->
            val batch = StampImport.prepareBrushes(tips)
            val install = assertNotNull(preferences.stampStore.commitImport(emptyList(), batch))
            runAndWait {
                install(state.stamps)
                state.speedPressure = false
            }
            for ((index, curve) in levels.withIndex()) {
                val x = 16 + 20 * index
                val expected = if (curve < 0) 1f else BrushPressure.response(.5, curve).toFloat()
                runAndWait {
                    state.chooseStamp(batch.entries[index].id)
                    state.color = Color.Black
                    down(x.toFloat(), 40f, .5f, StudioTool.Brush, isStylus = true)
                    assertEquals(expected, cursorPressure, 1e-5f)
                    up()
                    settled {}
                }
                val alpha = frame.single().bitmap.toPixelMap()[x, 40].alpha
                assertEquals(expected, alpha, 1f / 255f, "curve $curve")
            }
            runAndWait { command(Command.Undo); settled {} }
            assertEquals(0f, frame.single().bitmap.toPixelMap()[96, 40].alpha)
            runAndWait { command(Command.Redo); settled {} }
            assertEquals(1f, frame.single().bitmap.toPixelMap()[96, 40].alpha)
        }
    }

    @Test fun restoredImageTipsUseSquareRootOpacityEvenAtLightStylusPressure() {
        if (bundledKrita) return
        val profiles = listOf(
            DefaultStampInput.copy(streamline = .34f),
            DefaultStampInput.copy(pressureEnabled = false),
            DefaultStampInput.copy(pressureCurve = 1),
        )
        val brushes = profiles.mapIndexed { index, input ->
            StampSource(
                ImportedTip("Ink $index", 2, 2, ByteArray(4) { -1 }, .2f, 0f),
                ImageTipPressure.preset(30f).copy(input = input),
            )
        }
        session(transparent = true) { preferences ->
            val batch = StampImport.prepareBrushes(brushes)
            val install = assertNotNull(preferences.stampStore.commitImport(emptyList(), batch))
            runAndWait {
                install(state.stamps)
                state.speedPressure = false
            }
            for ((index, profile) in profiles.withIndex()) {
                val x = 24 + 40 * index
                val raw = .04f
                val mapped = if (profile.pressureEnabled) BrushPressure.response(raw.toDouble(), profile.pressureCurve)
                else 1.0
                runAndWait {
                    state.chooseStamp(batch.entries[index].id)
                    state.color = Color.Black
                    down(x.toFloat(), 40f, raw, StudioTool.Brush, isStylus = true)
                    up()
                    settled {}
                }
                val pixels = frame.single().bitmap.toPixelMap()
                assertEquals(kotlin.math.sqrt(mapped).toFloat(), pixels[x, 40].alpha, 1f / 255f)
                assertEquals(!profile.pressureEnabled, pixels[x + 12, 40].alpha > 0f)
            }
        }
    }

    @Test fun closingACanvasCapturesUnpublishedSmudgeEditsEvenWithoutANativePresetLibrary() {
        val id = "k)_Blender_Basic.kpp"
        val base = StudioPreset(id, .85f, 0f, .2f, PresetDynamics.restore("mask=-1\n@Engine=colorsmudge"))
        val defaults = StudioPresetSettings(base, 63f, .67f)
        val edited = base.copy(
            dynamics = PresetDynamics.restore("mask=-1\n@Engine=colorsmudge\n@Texture=1\n@Pattern=custom.png"),
        )
        session {
            runAndWait {
                state.tool = StudioTool.Smudge
                state.smudgeUsePreset(id, edited, defaults)
                assertNull(state.presets.edits[id])
            }
            runAndWait { returnHome() }
            assertEquals(edited, state.presets.edits[id]?.preset)
        }
    }

    @Test fun portableFactorySelectionLoadsOnTheWorkerAndKeepsItsOwnSurfaceAcrossRestart() {
        if (bundledKrita) return
        val initial = InitialBrush.PRIMARY + ".kpp"
        val charcoal = "h)_Charcoal_pencil_large.kpp"
        val shared = RasterSurface(masking = true, angle = 19f)
        lateinit var changed: RasterSurface
        fun DesktopSession.assertSelection() {
            assertNull(state.activePreset)
            assertNull(state.stamps.customId)
            assertEquals(charcoal, state.stamps.selectedId)
            assertEquals(52f, state.diameter)
            assertEquals(.75f, state.opacity)
            assertEquals(.34f, state.brushFlow)
            assertEquals(.44f, state.stamps.current?.scatter)
            assertEquals(changed, state.brushRasterSurface)
            assertEquals(shared, state.rasterSurface)
            assertTrue(state.stamps.items.isEmpty())
        }
        session { prefs ->
            assertTrue(state.presets.raster.available)
            assertEquals(initial, state.stamps.selectedId)
            assertContains(state.presets.names, charcoal)
            runAndWait {
                state.rasterSurface = shared
                state.presets.select(charcoal)
            }
            val original = state.brushRasterSurface
            assertTrue(original.masking && original.texture)
            changed = original.copy(scale = 2.5f, textureMinimum = .1f)
            runAndWait {
                state.diameter = 52f
                state.opacity = .75f
                state.brushFlow = .34f
                state.activeRasterSurface = changed
                assertTrue(state.stamps.setScatter(.44f))
                state.presets.select(initial)
            }
            assertEquals(initial, state.stamps.selectedId)
            assertNotEquals(changed, state.activeRasterSurface)
            runAndWait { state.presets.select(charcoal) }
            assertSelection()
            runAndWait {
                down(24f, 44f, .35f, StudioTool.Brush, isStylus = true)
                move(106f, 44f, 1f, isStylus = true)
                up()
                settled {}
            }
            assertTrue(state.document.canUndo)
            runAndWait {
                command(Command.Undo)
                settled {}
            }
            assertTrue(state.document.canRedo)
            runAndWait {
                command(Command.Redo)
                settled {}
            }
            assertTrue(state.document.canUndo)
            runAndWait { returnHome() }
            EventQueue.invokeAndWait { prefs.save(state) }
        }
        val atHome = DesktopPreferences(root)
        val gallery = StudioState().also(atHome::restore)
        assertEquals(charcoal, gallery.presets.raster.pendingId)
        assertNull(gallery.stamps.current)
        atHome.save(gallery)
        session {
            assertSelection()
            runAndWait { state.presets.select(initial) }
            runAndWait { state.presets.select(charcoal) }
            assertSelection()
        }
    }

    @Test fun selectingFactoryErasersAffectsRealStrokesAndTheTemporaryOverrideDoesNotLeakAcrossRestart() {
        if (bundledKrita) return
        val brown = Color(0xff804020)
        fun DesktopSession.pixel() = frame.single().bitmap.toPixelMap()[64, 40].toArgb()
        fun DesktopSession.draw(ink: Color) {
            runAndWait {
                state.diameter = 45f
                state.opacity = 1f
                state.brushFlow = 1f
                state.color = ink
                down(64f, 40f, 1f, StudioTool.Brush, isStylus = true)
                up()
                settled {}
            }
        }
        session(transparent = true) { prefs ->
            // This KPP has a soft centre. Measure the real dab separately on transparent paper.
            runAndWait { state.presets.select("l)_Adjust_Multiply.kpp") }
            draw(brown)
            val coverage = pixel() ushr 24
            assertTrue(coverage in 1..254)
            runAndWait {
                command(Command.Undo)
                settled {}
            }
            runAndWait { state.presets.select("Basic_circle.kpp") }
            draw(brown)
            assertEquals(brown.toArgb(), pixel())
            runAndWait { state.presets.select("l)_Adjust_Multiply.kpp") }
            draw(brown)
            fun channel(value: Int): Int {
                val multiply = (value * value + 127) / 255
                return (value * (255 - coverage) + multiply * coverage + 127) / 255
            }
            val mixed = Color(channel(128), channel(64), channel(32)).toArgb()
            assertEquals(mixed, pixel())
            runAndWait { state.presets.select("Eraser_hard.kpp") }
            assertEquals(StudioTool.Brush, state.tool)
            assertTrue(state.brushEraseMode)
            draw(Color.Magenta)
            assertEquals(0, pixel())
            runAndWait {
                command(Command.Undo)
                settled {}
            }
            assertEquals(mixed, pixel())
            runAndWait {
                command(Command.Redo)
                settled {}
            }
            assertEquals(0, pixel())
            runAndWait { state.toggleBrushEraseMode() }
            assertFalse(state.brushEraseMode)
            draw(Color.Magenta)
            assertEquals(Color.Magenta.toArgb(), pixel())
            runAndWait { returnHome() }
            EventQueue.invokeAndWait { prefs.save(state) }
        }
        session(transparent = true) {
            assertEquals("Eraser_hard.kpp", state.stamps.selectedId)
            assertTrue(state.brushEraseMode)
            runAndWait { state.presets.select("Basic_circle.kpp") }
            assertFalse(state.brushEraseMode)
        }
    }

    @Test fun returningHomeCapturesUnpublishedEraserPresetEditsWithoutChangingTheBrush() {
        val id = "a)_Eraser_Circle.kpp"
        val base = StudioPreset(id, 1f, 0f, .2f)
        val defaults = StudioPresetSettings(base, 48f, 1f)
        val edited = StudioPresetSettings(base.copy(flow = .42f), 27f, .68f)
        session {
            val brush = state.presets.active
            runAndWait {
                state.tool = StudioTool.Eraser
                state.eraserUsePreset(base, defaults)
                state.diameter = edited.size
                state.opacity = edited.opacity
                state.brushFlow = edited.preset.flow
                assertEquals(edited, state.eraser.settings)
                assertNull(state.presets.edits[id])
            }
            runAndWait { returnHome() }
            assertNull(state.presets.edits[id])
            assertEquals(
                StudioPresetParameters(27f, .68f, .42f),
                state.presets.parameters[StudioPresetKey(StudioTool.Eraser, id)],
            )
            assertEquals(brush, state.presets.active)
        }
    }

    @Test fun sharedPresetSlidersStaySeparateAcrossCanvasChangesRestartAndReselection() {
        val id = "k)_Blender_Basic.kpp"
        val blender = StudioPreset(id, .85f, 0f, .2f, PresetDynamics.restore("mask=-1\n@Engine=colorsmudge"))
        val defaults = StudioPresetSettings(blender, 63f, .67f)
        val expected = mapOf(
            StudioTool.Brush to StudioPresetParameters(19f, .72f, .43f),
            StudioTool.Eraser to StudioPresetParameters(37f, .51f, .24f),
            StudioTool.Smudge to StudioPresetParameters(46f, .38f, .65f),
        )
        fun DesktopSession.select(tool: StudioTool) {
            runAndWait { state.tool = tool }
            runAndWait {
                if (state.kritaAvailable) {
                    state.presets.select(id)
                } else {
                    // Exercise the same state transitions when no native presets are installed.
                    when (tool) {
                        StudioTool.Brush -> state.brushUsePreset(blender, defaults)
                        StudioTool.Eraser -> state.eraserUsePreset(blender, defaults)
                        StudioTool.Smudge -> state.smudgeUsePreset(id, blender, defaults)
                        else -> fail("Unexpected tool $tool")
                    }
                }
            }
            assertEquals(tool, state.tool)
            assertEquals(id, state.activePreset?.filename)
        }
        fun StudioState.checkSavedParameters() {
            assertNull(presets.edits[id])
            for ((tool, values) in expected) assertEquals(values, presets.parameters[StudioPresetKey(tool, id)])
        }
        fun StudioState.checkActiveParameters() {
            assertEquals(expected[tool], StudioPresetParameters(requestedDiameter, opacity, brushFlow), tool.name)
        }
        session { prefs ->
            for ((tool, values) in expected) {
                select(tool)
                runAndWait {
                    state.diameter = values.size
                    state.opacity = values.opacity
                    state.brushFlow = values.flow
                }
            }
            runAndWait { returnHome() }
            state.checkSavedParameters()
            runAndWait { create(160, 96) }
            state.checkSavedParameters()
            if (state.kritaAvailable) {
                assertEquals(StudioTool.Smudge, state.tool)
                state.checkActiveParameters()
            }
            EventQueue.invokeAndWait { prefs.save(state) }
        }
        session { prefs ->
            state.checkSavedParameters()
            if (state.kritaAvailable) {
                for (tool in expected.keys) {
                    runAndWait { state.tool = tool }
                    assertEquals(id, state.activePreset?.filename)
                    state.checkActiveParameters()
                }
            } else {
                // Editing fallback tips must not replace parameters for an unavailable preset.
                for (tool in expected.keys) {
                    runAndWait {
                        state.tool = tool
                        assertNull(state.activePreset)
                        state.diameter = 12f
                        state.opacity = .3f
                        state.brushFlow = .9f
                    }
                }
                EventQueue.invokeAndWait { prefs.save(state) }
                StudioState().also(DesktopPreferences(root)::restore).checkSavedParameters()
            }
            for (tool in expected.keys.reversed()) {
                select(tool)
                state.checkActiveParameters()
            }
        }
    }

    private fun image(name: String, x: Int) = root.resolve("$name.png").also {
        val pixels = BufferedImage(12, 8, BufferedImage.TYPE_INT_ARGB)
        for (y in 0..7) pixels.setRGB(x, y, 0xff000000.toInt())
        assertTrue(ImageIO.write(pixels, "png", it))
    }

    @Test fun builtInEraserAcceptsBothAssetKindsEvenWhenKritaIsAvailable() {
        val assets = DesktopBrushAssets(root)
        val pattern = assets.patterns.install(image("Canvas", 2))
        val mask = assets.tips.install(image("Ring", 5))
        val state = StudioState().apply {
            kritaAvailable = true
            tool = StudioTool.Eraser
            eraserUseBuiltin()
        }
        assertNull(state.activePreset)
        val results = mutableListOf<String?>()
        val texture = assertNotNull(state.brushAssetReceiver(pattern = true) { results += it })
        texture(listOf(pattern))
        val tip = assertNotNull(state.brushAssetReceiver(pattern = false) { results += it })
        val other = ImportedBrushAsset("other.png", "Other")
        tip(listOf(mask, other))
        assertNotNull(state.brushAssetReceiver(pattern = false) { results += it })(emptyList())
        assertEquals(listOf(pattern.filename, mask.filename, null), results)
        assertEquals(mapOf(pattern.filename to "Canvas"), state.presets.customPatterns)
        assertEquals(mapOf(mask.filename to "Ring", other.filename to other.label), state.presets.customMaskTips)

        state.tool = StudioTool.Brush
        assertNull(state.brushAssetReceiver(pattern = true) {})
        state.kritaAvailable = false
        assertNotNull(state.brushAssetReceiver(pattern = true) {})
        state.tool = StudioTool.Smudge
        assertNull(state.brushAssetReceiver(pattern = false) {})
    }

    @Test fun switchingToolsOrPresetsDuringImportOnlyUpdatesTheLibrary() {
        val state = StudioState().apply {
            tool = StudioTool.Eraser
            eraserUseBuiltin()
        }
        val tip = assertNotNull(state.brushAssetReceiver(pattern = false) { fail("Changed the brush") })
        state.tool = StudioTool.Brush
        tip(listOf(ImportedBrushAsset("ink.png", "Ink")))
        assertEquals("Ink", state.presets.customMaskTips["ink.png"])

        state.kritaAvailable = true
        state.presets.active = StudioPreset("Chalk.kpp", 1f, 0f, .1f)
        val texture = assertNotNull(state.brushAssetReceiver(pattern = true) { fail("Changed the new preset") })
        state.presets.active = StudioPreset("Pencil.kpp", 1f, 0f, .1f)
        texture(listOf(ImportedBrushAsset("paper.png", "Paper")))
        assertEquals("Paper", state.presets.customPatterns["paper.png"])
    }

    @Test fun returningHomeAndRestartingPreserveSeparateBrushAndEraserTexturesAndMaskTips() {
        val assets = DesktopBrushAssets(root)
        fun surface(name: String, x: Int) = RasterSurface(
            texture = true, pattern = assets.patterns.install(image("${name}Pattern", x)).filename,
            masking = true, maskTip = assets.tips.install(image("${name}Tip", x + 1)).filename,
        )
        val brush = surface("Brush", 1)
        val eraserSurface = surface("Eraser", 7)
        fun StudioState.checkSurfaces() {
            assertEquals(brush, rasterSurface)
            assertEquals(eraserSurface, eraser.surface)
            assertEquals("", eraser.presetId)
            for (surface in listOf(brush, eraserSurface)) {
                assertContains(presets.customPatterns.keys, surface.pattern)
                assertContains(presets.customMaskTips.keys, surface.maskTip)
            }
        }
        session { prefs ->
            runAndWait {
                state.tool = StudioTool.Brush
                // Test the loose brush surface independently of the default pixel library preset.
                state.chooseStamp(null)
                state.activeRasterSurface = brush
                state.tool = StudioTool.Eraser
                state.eraserUseBuiltin()
                state.activeRasterSurface = eraserSurface
            }
            runAndWait { returnHome() }
            runAndWait { create(160, 96) }
            state.checkSurfaces()
            EventQueue.invokeAndWait { prefs.save(state) }
        }
        session { state.checkSurfaces() }
    }

    @Test fun returningHomeKeepsTheLatestSmudgeTextureSeparateFromTheBrushMaskAcrossRestart() {
        val assets = DesktopBrushAssets(root)
        val mask = assets.tips.install(image("Mask", 1)).filename
        val first = assets.patterns.install(image("First", 3)).filename
        val second = assets.patterns.install(image("Second", 7)).filename
        fun surface(pattern: String) = RasterSurface(texture = true, pattern = pattern, masking = true, maskTip = mask)
        fun StudioState.checkAssets(pattern: String) {
            assertContains(presets.customPatterns.keys, pattern)
            assertContains(presets.customMaskTips.keys, mask)
            if (kritaAvailable) {
                assertEquals(StudioTool.Smudge, tool)
                assertContains(assertNotNull(activePreset).dynamics.encoded, "@Pattern=$pattern")
                assertContains(assertNotNull(presets.active).dynamics.encoded, "@MaskTip=$mask")
            } else {
                assertEquals(surface(pattern), rasterSurface)
            }
        }
        session { prefs ->
            if (state.kritaAvailable) {
                runAndWait { state.presets.select("b)_Basic-6_Details.kpp") }
                runAndWait {
                    state.presets.active = checkNotNull(state.presets.active).copy(
                        dynamics = PresetDynamics.restore("mask=1\n@MaskTip=$mask"),
                    )
                    state.tool = StudioTool.Smudge
                }
            }
            for (pattern in listOf(first, second)) {
                runAndWait {
                    if (state.kritaAvailable) {
                        val defaults = checkNotNull(state.smudgeDefaults)
                        val edited = defaults.preset.copy(
                            dynamics = PresetDynamics.restore(
                                "mask=-1\n@Engine=colorsmudge\n@Texture=1\n@Pattern=$pattern",
                            ),
                        )
                        state.smudgeUsePreset(edited.filename, edited, defaults)
                    } else {
                        state.rasterSurface = surface(pattern)
                    }
                }
                state.checkAssets(pattern)
                runAndWait { returnHome() }
                runAndWait { create(160, 96) }
                state.checkAssets(pattern)
            }
            EventQueue.invokeAndWait { prefs.save(state) }
        }
        session { state.checkAssets(second) }
    }
}
