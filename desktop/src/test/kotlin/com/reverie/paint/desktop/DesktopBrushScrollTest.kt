// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.BrushGroupIds
import com.reverie.paint.model.BrushPanelViewMode
import com.reverie.paint.studio.*
import java.util.Properties
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class DesktopBrushScrollTest {
    private val root = createTempDirectory("brush-scroll-").toFile()
    private val file = root.resolve("settings.properties")
    private val entriesKey = "brush_category_preset_scroll_map"

    @AfterTest fun cleanup() {
        root.deleteRecursively()
    }

    private fun reopen(prefs: DesktopPreferences = DesktopPreferences(root)) = StudioState().also(prefs::restore)

    @Test fun oldSettingsKeepTheirViewAndStartWithoutScrollHistory() {
        file.writeText("version=1\npreset_category=ink\nbrush_panel_view_mode=grid\n")
        val state = reopen()
        assertEquals(BrushGroupIds.INK, state.presets.category)
        assertEquals(BrushPanelViewMode.GRID, state.presets.mode)
        assertEquals(StudioBrushScroll(), state.presets.brushScrollSnapshot())
    }

    @Test fun categoryBarsViewsAndPropertiesKeepIndependentPositionsAcrossRestarts() {
        val prefs = DesktopPreferences(root)
        val state = reopen(prefs)
        val scroll = StudioBrushScroll(
            categories = mapOf(
                StudioTool.Brush to BrushListPosition(1, 15),
                StudioTool.Eraser to BrushListPosition(5, 6),
                StudioTool.Smudge to BrushListPosition(3, 22),
            ),
            entries = mapOf(
                (BrushGroupIds.INK to BrushPanelViewMode.STROKE_ICON_NAME) to BrushListPosition(2, 19),
                (BrushGroupIds.INK to BrushPanelViewMode.STROKE_NAME) to BrushListPosition(4, 17),
                (BrushGroupIds.INK to BrushPanelViewMode.TWO_COLUMN) to BrushListPosition(6, 13),
                (BrushGroupIds.INK to BrushPanelViewMode.LIST) to BrushListPosition(8, 9),
                (BrushGroupIds.INK to BrushPanelViewMode.GRID) to BrushListPosition(10, 0),
                (BrushGroupIds.PENCIL to BrushPanelViewMode.GRID) to BrushListPosition(0, 24),
            ),
            propertyScroll = 432,
        )
        state.presets.restoreBrushScroll(scroll)
        prefs.save(state)

        val values = Properties().apply { file.reader().use { load(it) } }
        assertEquals(
            setOf(
                "ink\tstroke_icon_name\t2\t19", "ink\tstroke_name\t4\t17", "ink\ttwo_column\t6\t13",
                "ink\tlist\t8\t9", "ink\tgrid\t10\t0", "pencil\tgrid\t0\t24",
            ),
            assertNotNull(values.getProperty(entriesKey)).lines().toSet(),
        )
        val next = DesktopPreferences(root)
        val restored = reopen(next)
        assertEquals(scroll, restored.presets.brushScrollSnapshot())
        restored.presets.restoreBrushScroll(StudioBrushScroll())
        next.save(restored)
        assertEquals(StudioBrushScroll(), reopen().presets.brushScrollSnapshot())
    }

    @Test fun malformedRowsDoNotReplaceValidPositionsOrDiscardTheFollowingRows() {
        val rows = listOf(
            "ink\tlist\t3\t18",
            "水彩\tlist\t2\t1",
            "../ink\tgrid\t2\t1",
            "folder_1234567890abcdef\tlist\t4\t5",
            "recent\tgrid\t2\t6",
            "\tgrid\t2\t1",
            "ink\tunknown\t1\t2",
            "ink\tlist\t-1\t8",
            "ink\tgrid\t3\t-1",
            "basic\tgrid\t2147483648\t3",
            "basic\tlist\t5\t2147483648",
            "basic\tlist\t1",
            "pencil\ttwo_column\t4\t6",
        )
        val values = Properties().apply {
            setProperty("version", "1")
            setProperty(entriesKey, rows.joinToString("\n"))
        }
        file.writer().use { values.writeSettings(it) }
        val expected = mapOf(
            (BrushGroupIds.INK to BrushPanelViewMode.LIST) to BrushListPosition(3, 18),
            (BrushGroupIds.RECENT to BrushPanelViewMode.GRID) to BrushListPosition(2, 6),
            (BrushGroupIds.PENCIL to BrushPanelViewMode.TWO_COLUMN) to BrushListPosition(4, 6),
        )
        assertEquals(expected, reopen().presets.brushScrollSnapshot().entries)
    }
}
