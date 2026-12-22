// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.workspace

import com.reverie.paint.model.workspace.DockItem.*
import org.junit.Assert.*
import org.junit.Test

class WorkspaceTest {
    private val start = Workspace.default()
    private val box = DockRect(100f, 70f, 400f, 380f)

    @Test fun `opening animation docks below the canvas and leaves the sidebars alone`() {
        val animated = start.forAnimationDocument(true)
        fun Workspace.area(item: DockItem) = DockGeometry(this, 1280f, 840f).cells
            .single { item in it.node.items }.bounds
        for (item in listOf(TOP, TOOLS, SLIDERS, COLOR, LAYERS)) {
            assertEquals(start.area(item), animated.area(item))
        }
        val canvas = animated.area(CANVAS)
        val timeline = animated.area(TIMELINE)
        assertEquals(canvas.w, timeline.w, .01f)
        assertEquals(canvas.x, timeline.x, .01f)
        assertEquals(canvas.y + canvas.h + GUTTER, timeline.y, .01f)
        assertSame(animated, animated.forAnimationDocument(true))
        assertTrue(animated.windows.isEmpty())
        assertEquals(start.main, animated.forAnimationDocument(false).main)
    }

    @Test fun `detaching the timeline keeps its working width and docking restores the default split`() {
        val animated = start.forAnimationDocument(true)
        val geometry = DockGeometry(animated, 1280f, 840f)
        val track = geometry.cells.single { TIMELINE in it.node.items }
        val drag = DockDrag.Move(geometry, track.node, track.bounds, track.bounds.x, track.bounds.y, DockPointer.TOUCH)
        val floating = drag.drop(100f, 150f, floatOnly = true)
        assertEquals(track.bounds.w, floating.windows.single().bounds.w, .01f)
        val target = DockTarget(CANVAS.single(), Side.BELOW)
        assertEquals(animated, floating.move(track.node, target, box))
    }

    @Test fun `timeline restores resized split floating window and grouped tab after static documents`() {
        val animated = start.forAnimationDocument(true)
        val split = DockGeometry(animated, 1280f, 840f).dividers.single { it.split.second == TIMELINE.single() }
        val resized = animated.divide(split.split, .57f)
        val floating = animated.move(TIMELINE.single(), null, box)
        val tabbed = animated.move(TIMELINE.single(), DockTarget(COLOR.single(), Side.TAB, COLOR), box)
        for (layout in listOf(resized, floating, tabbed)) {
            val static = layout.forAnimationDocument(false)
            assertFalse(TIMELINE in static.items)
            assertSame(static, static.forAnimationDocument(false))
            val restored = WorkspaceCodec.decode(WorkspaceCodec.encode(static))!!
            assertEquals(layout, restored.forAnimationDocument(true))
            assertEquals(layout, layout.hide(TIMELINE).focus(TIMELINE))
        }
        val inactive = tabbed.focus(COLOR)
        assertSame(inactive, inactive.forAnimationDocument(true))
        assertTrue(inactive.focus(TIMELINE).visible(TIMELINE))
    }

    @Test fun `document timeline follows a floating canvas without disabling layout lock`() {
        val locked = start.move(CANVAS.single(), null, box).copy(locked = true)
        val animated = locked.forAnimationDocument(true)
        assertEquals(listOf(CANVAS, TIMELINE), animated.windows.single().root.items)
        assertTrue(animated.locked)
        assertSame(animated, animated.hide(TIMELINE))
        val static = animated.forAnimationDocument(false)
        assertTrue(static.locked)
        assertEquals(locked.windows, static.windows)
        assertEquals(animated, static.forAnimationDocument(true))
    }

    @Test fun legacyPreferenceIsPreserved() {
        assertEquals(WorkspaceMode.FLOATING, WorkspaceMode.restore(null, true))
        assertEquals(WorkspaceMode.ATTACHED, WorkspaceMode.restore("unknown", false))
        assertEquals(WorkspaceMode.STUDIO, WorkspaceMode.restore("STUDIO", true))
    }

    @Test fun splitFloatMergeAndPrune() {
        val one = start.move(BRUSH.single(), null, box)
        assertEquals(Tabs(listOf(LAYERS)), one.find(LAYERS))
        val two = one.move(COLOR.single(), DockTarget(BRUSH.single(), Side.BELOW), box)
        val group = two.windows.single().root as Split
        assertEquals(listOf(BRUSH, COLOR), group.items)
        val three = two.move(group, DockTarget(CANVAS.single(), Side.LEFT), box)
        assertTrue(three.windows.isEmpty())
        assertEquals(start.items.toSet(), three.items.toSet())
        val four = three.move(COLOR.single(), DockTarget(BRUSH.single(), Side.TAB), box)
        assertEquals(Tabs(listOf(BRUSH, COLOR), COLOR), four.find(BRUSH))
        val five = four.move(COLOR.single(), DockTarget(four.find(BRUSH)!!, Side.TAB, BRUSH), box)
        assertEquals(listOf(COLOR, BRUSH), five.find(BRUSH)?.items)
        assertEquals(CANVAS.single(), five.items.fold(five) { w, item -> w.hide(item) }.main)
        assertEquals(SLIDERS.single(), five.hide(SLIDERS).focus(SLIDERS).find(SLIDERS))
    }

    @Test fun uniqueCanvasCanFloatJoinTabsAndRedock() {
        val f = start.move(CANVAS.single(), null, box)
        assertEquals(CANVAS.single(), f.windows.single().root)
        assertEquals(start, f.move(CANVAS.single(), DockTarget(EmptyDock, Side.TAB), box))
        val merged = f.move(CANVAS.single(), DockTarget(COLOR.single(), Side.TAB), box)
        assertTrue(merged.visible(CANVAS))
        assertFalse(merged.focus(COLOR).visible(CANVAS))
        assertEquals(merged, WorkspaceCodec.decode(WorkspaceCodec.encode(merged)))
        assertEquals(1, DockGeometry(merged, 1000f, 700f).cells.count { CANVAS in it.node.items })
        assertThrows(IllegalArgumentException::class.java) { Workspace(COLOR.single()) }
    }

    @Test fun invalidMovesAreAtomic() {
        assertSame(start, start.hide(CANVAS))
        assertSame(start, start.move(EmptyDock, null, box))
        assertSame(start, start.move(TOP.single(), DockTarget(COLOR.single(), Side.TAB), box))
        assertSame(start, start.move(TOOLS.single(), DockTarget(TOOLS.single(), Side.ABOVE), box))
        assertSame(start, start.move(BRUSH.single(), DockTarget(Tabs(listOf(COLOR, LAYERS)), Side.ABOVE), box))
        val locked = start.copy(locked = true)
        assertSame(locked, locked.move(COLOR.single(), null, box))
        assertSame(locked, locked.hide(TOP))
        assertTrue(locked.focus(BRUSH).visible(BRUSH))
        for (item in listOf(CANVAS, TOP)) {
            assertThrows(IllegalArgumentException::class.java) {
                start.copy(windows = listOf(DockWindow(item.single(), box)))
            }
        }
    }

    @Test fun roundTripAndCorruption() {
        val floating = start.move(TOP.single(), null, box).focus(BRUSH).copy(locked = true)
        val json = WorkspaceCodec.encode(floating)
        assertEquals(floating, WorkspaceCodec.decode(json))
        for (invalid in listOf(null, "", "{", json.replace("TOP", "COLOR"), json.replace("TOOLS", "NOPE"),
            "[".repeat(5000), "x".repeat(WorkspaceCodec.LIMIT + 1))) {
            assertNull(WorkspaceCodec.decode(invalid))
        }
    }

    @Test fun toolsRotateAndRedock() {
        val moved = start.move(TOP.single(), null, box)
        val turned = moved.rotate(moved.find(TOP) as Rail)
        assertTrue((turned.find(TOP) as Rail).vertical)
        val back = turned.move(turned.find(TOP)!!, DockTarget(CANVAS.single(), Side.BELOW), box)
        assertFalse((back.find(TOP) as Rail).vertical)
        assertTrue(back.windows.isEmpty())
    }

    @Test fun geometryHandlesSmallWindowsAndOffscreenBounds() {
        val f = start.move(COLOR.single(), null, box.copy(x = 900f, y = 1000f))
        for (width in listOf(0f, 30f, 200f, 1200f)) {
            val g = DockGeometry(f, width, 750f)
            assertEquals(1, g.cells.count { CANVAS in it.node.items })
            for ((_, b) in g.cells) {
                assertTrue(b.x >= 0 && b.y >= 0 && b.x + b.w <= width + .01f && b.y + b.h <= 750.01f)
            }
        }
        val g = DockGeometry(f, 1200f, 750f)
        assertEquals(Side.RIGHT, g.target(BRUSH.single(), 1199f, 690f)?.side)
        assertEquals(Side.TAB, g.target(BRUSH.single(), 950f, 600f)?.side)
        assertNull(g.target(COLOR.single(), 400f, 300f))
    }

    @Test fun floatingGripsStayClearOfSystemGesturesWithoutShrinkingDocks() {
        val area = DockRect(20f, 0f, 1150f, 760f)
        val rect = DockRect(800f, 600f, 700f, 500f)
        val layout = start.move(CANVAS.single(), null, rect)
        val geometry = DockGeometry(layout, 1200f, 800f, area)
        val frame = geometry.floating.single().bounds
        assertEquals(DockRect(470f, 260f, 700f, 500f), frame)
        assertEquals(1200f, geometry.cells.single { TOP in it.node.items }.bounds.w)
        assertEquals(area, geometry.preview(start).floatingArea)
        assertEquals(rect, layout.windows.single().bounds)
        assertEquals(area, DockRect(0f, 0f, 1800f, 1000f).fit(CANVAS.single(), area))
    }

    @Test fun floatingCanvasOnlySnapsInTheVacantDockAtItsCenter() {
        val layout = start.move(CANVAS.single(), null, box)
        val geometry = DockGeometry(layout, 1200f, 800f)
        val slot = geometry.cells.single { it.node == EmptyDock }.bounds
        val x = slot.x + slot.w / 2
        val y = slot.y + slot.h / 2
        assertNull(geometry.target(CANVAS.single(), x + 120, y))
        assertEquals(EmptyDock, geometry.target(CANVAS.single(), x, y)?.node)
    }

    @Test fun hundredsOfPanelMovesPreserveOneCanvasAndAllTools() {
        val random = kotlin.random.Random(671)
        var workspace = DockItem.entries.fold(start) { w, item -> w.focus(item) }
        repeat(500) { step ->
            val g = DockGeometry(workspace, 1280f, 840f)
            val cell = g.cells.filter { it.node != EmptyDock }.random(random)
            val part = if (random.nextBoolean()) cell.node else cell.node.items.random(random).single()
            val target = if (step % 5 == 0) null else {
                DockTarget(g.cells.random(random).node, Side.entries.random(random))
            }
            workspace = workspace.move(part, target, box)
            assertEquals(DockItem.entries.toSet(), workspace.items.toSet())
            assertEquals(1, workspace.items.count { it == CANVAS })
            assertEquals(workspace, WorkspaceCodec.decode(WorkspaceCodec.encode(workspace)))
        }
    }

    @Test fun quickWindowsCanDockOutsideTheRailsAndJoinOtherTabs() {
        val open = start.focus(REFERENCE).focus(QUICK_OKLCH).focus(QUICK_ACTION)
        val root = DockGeometry(open, 1200f, 800f)
        val target = root.target(REFERENCE.single(), 4f, 300f)
        assertEquals(DockTarget(start.main, Side.LEFT), target)
        val left = open.move(REFERENCE.single(), target, box)
        assertEquals(REFERENCE.single(), (left.main as Split).first)
        val merged = left.move(QUICK_OKLCH.single(), DockTarget(REFERENCE.single(), Side.TAB), box)
        assertFalse(merged.visible(REFERENCE))
        assertTrue(merged.visible(QUICK_OKLCH))
        assertEquals(merged, WorkspaceCodec.decode(WorkspaceCodec.encode(merged)))
        assertTrue(merged.focus(REFERENCE).visible(REFERENCE))
        assertEquals(1, merged.windows.size)
        assertTrue(DockItem.entries.size <= com.reverie.paint.model.MAX_WORKSPACE_CLIPS)
    }

    @Test fun brushAndToolLanesAreIndependentAndBounded() {
        val layout = start.withLanes(TOOLS, 4).withLanes(SLIDERS, 3)
        assertEquals(3, (layout.find(SLIDERS) as Rail).lanes)
        assertEquals(4, (layout.find(TOOLS) as Rail).lanes)
        assertEquals(layout, WorkspaceCodec.decode(WorkspaceCodec.encode(layout)))
        assertSame(layout, layout.withLanes(SLIDERS, 4))
        assertSame(layout, layout.withLanes(TOP, 2))
        assertThrows(IllegalArgumentException::class.java) { Rail(SLIDERS, true, 4) }
    }

    @Test fun toolColumnsFollowOrientationAndSurviveMovesAndOldLayouts() {
        val multi = start.withLanes(TOOLS, 3)
        val rail = multi.find(TOOLS) as Rail
        val width = DockGeometry(multi, 1200f, 800f).cells.single { it.node == rail }.bounds.w
        assertEquals(BAR_SIZE + 72f, width)
        val floating = multi.move(rail, null, box)
        val turned = floating.rotate(rail)
        val rows = turned.find(TOOLS) as Rail
        assertEquals(3, rows.lanes)
        assertFalse(rows.vertical)
        val next = turned.move(rows, DockTarget(turned.main, Side.BELOW), box)
        assertEquals(width, DockGeometry(next, 1200f, 800f).cells.single { it.node == rows }.bounds.h)
        assertEquals(next, WorkspaceCodec.decode(WorkspaceCodec.encode(next)))
        val old = WorkspaceCodec.encode(start).replace(",\"lanes\":1", "").replace("\"lanes\":1,", "")
        assertEquals(start, WorkspaceCodec.decode(old))
        assertSame(start, start.withLanes(TOOLS, 5))
        val locked = start.copy(locked = true)
        assertSame(locked, locked.withLanes(TOOLS, 2))
        assertSame(locked, locked.focus(REFERENCE))
    }

    @Test fun paletteRemembersFloatAndLastDockAcrossRestart() {
        val open = start.focus(QUICK_OKLCH)
        assertEquals(QUICK_OKLCH.single(), open.windows.single().root)
        val floating = open.resize(open.windows.single(), box)
        fun reopen(layout: Workspace, item: DockItem): Workspace {
            val hidden = layout.hide(item)
            assertFalse(item in hidden.items)
            assertSame(hidden, hidden.hide(item))
            return WorkspaceCodec.decode(WorkspaceCodec.encode(hidden))!!.focus(item)
        }
        assertEquals(floating, reopen(floating, QUICK_OKLCH))
        val tabs = open.move(QUICK_OKLCH.single(), DockTarget(COLOR.single(), Side.TAB, COLOR), box)
        assertEquals(tabs, reopen(tabs, QUICK_OKLCH))
        assertEquals(start, reopen(start, LAYERS))
        val left = open.move(QUICK_OKLCH.single(), DockTarget(start.main, Side.LEFT), box)
        val resized = left.divide(left.main as Split, .31f)
        assertEquals(resized, reopen(resized, QUICK_OKLCH))
        assertEquals(start, reopen(start, TOOLS))
        assertEquals(start, reopen(start, SLIDERS))
    }

    @Test fun hiddenSlotsValidateAndRecoverWithoutTheirOriginalNeighbour() {
        val pair = start.focus(REFERENCE).focus(MIXING)
            .move(MIXING.single(), DockTarget(REFERENCE.single(), Side.TAB), box)
        val closed = pair.hide(MIXING).hide(REFERENCE)
        val restored = closed.focus(MIXING)
        assertEquals(pair.windows.single().bounds, restored.windows.single().bounds)
        assertTrue(restored.visible(MIXING))
        assertThrows(IllegalArgumentException::class.java) { closed.copy(hidden = closed.hidden + closed.hidden) }
        assertThrows(IllegalArgumentException::class.java) { DockSlot(CANVAS.single(), box) }
        val json = WorkspaceCodec.encode(closed)
        assertNull(WorkspaceCodec.decode(json.replace("MIXING", "TOOLS")))
        assertNull(WorkspaceCodec.decode(json.replace("MIXING", "CANVAS")))
        assertEquals(closed, WorkspaceCodec.decode(json))
    }

    @Test fun dropAtDividerInsertsPanelBetweenAdaptiveRails() {
        val open = start.focus(REFERENCE)
        val g = DockGeometry(open, 1300f, 900f)
        val middle = g.dividers.single { it.split.items == listOf(TOOLS, SLIDERS) }.grip
        val target = g.target(REFERENCE.single(), middle.x + middle.w / 2, middle.y + middle.h / 2)
        assertEquals(DockTarget(TOOLS.single(), Side.BELOW), target)
        val placed = open.move(REFERENCE.single(), target, box)
        val next = g.preview(placed)
        fun bounds(item: DockItem) = next.cells.single { item in it.node.items }.bounds
        assertTrue(bounds(TOOLS).y < bounds(REFERENCE).y && bounds(REFERENCE).y < bounds(SLIDERS).y)
        assertEquals(bounds(TOOLS).w, bounds(REFERENCE).w, .01f)
        assertEquals(bounds(TOOLS).w, bounds(SLIDERS).w, .01f)
        assertTrue(bounds(REFERENCE).w >= 260f)
        assertEquals(start, placed.hide(REFERENCE).copy(hidden = emptyList()))
        assertEquals(placed, placed.hide(REFERENCE).focus(REFERENCE))
        assertEquals(placed, WorkspaceCodec.decode(WorkspaceCodec.encode(placed)))
    }

    @Test fun railGridFollowsItsBoundsAndKeepsTheSliderAccessibleOnAShortShelf() {
        val metrics = RailMetrics(toolCount = 18, sliderLength = 175)
        val tools = TOOLS.single() as Rail
        val sliders = SLIDERS.single() as Rail
        fun flow(node: Rail, w: Float, h: Float) = metrics.flow(node, DockRect(0f, 0f, w, h))
        assertEquals(RailFlow(true, 1), flow(tools, 42f, 400f))
        assertEquals(RailFlow(true, 5), flow(tools, 190f, 200f))
        assertEquals(RailFlow(false, 1), flow(tools, 700f, 42f))
        assertEquals(RailFlow(true, 2), flow(sliders, 78f, 400f))
        assertEquals(RailFlow(false, 3), flow(sliders, 310f, 140f))
        assertEquals(RailFlow(false, 1), flow(sliders, 440f, 42f))
        assertEquals(RailFlow(true, 3), flow(sliders, 120f, 280f))
        assertEquals(RailFlow(true, 1), flow(sliders, 42f, 490f))
        val layout = DockGeometry(start, 1300f, 900f, rails = metrics)
        val edge = layout.dividers.single { it.split.first.items == listOf(TOOLS, SLIDERS) }
        val wide = start.divide(edge.split, .15f)
        val bounds = layout.preview(wide).cells.single { TOOLS in it.node.items }.bounds
        assertEquals(5, metrics.flow(tools, bounds).lanes)
        assertEquals(wide, WorkspaceCodec.decode(WorkspaceCodec.encode(wide)))
    }

    @Test fun droppingRailsAtEitherEndPreservesTheirAxis() {
        val separate = start.move(SLIDERS.single(), null, box)
        val geometry = DockGeometry(separate, 1200f, 850f)
        val strip = geometry.cells.single { TOOLS in it.node.items }.bounds
        val target = geometry.target(SLIDERS.single(), strip.x + strip.w / 2, strip.y + strip.h * .8f)
        assertEquals(DockTarget(TOOLS.single(), Side.BELOW), target)
        assertEquals(start, separate.move(SLIDERS.single(), target, box))
        val above = separate.move(SLIDERS.single(), DockTarget(TOOLS.single(), Side.ABOVE), box)
        assertTrue((above.find(SLIDERS) as Rail).vertical)
        val areas = geometry.preview(above).cells
        val sliderY = areas.single { SLIDERS in it.node.items }.bounds.y
        assertTrue(sliderY < areas.single { TOOLS in it.node.items }.bounds.y)
    }

    @Test fun hidingMiddlePanelCompactsToolsWithoutForgettingManualRatio() {
        val docked = start.focus(REFERENCE).move(REFERENCE.single(), DockTarget(TOOLS.single(), Side.BELOW), box)
        val g = DockGeometry(docked, 1300f, 900f)
        val bottom = g.dividers.single { it.split.second.items == listOf(SLIDERS) }
        val adjusted = docked.divide(bottom.split, .89f)
        val closed = adjusted.hide(REFERENCE)
        val compact = g.preview(closed)
        fun top(geometry: DockGeometry) = geometry.cells.single { SLIDERS in it.node.items }.bounds.y
        assertTrue(top(g.preview(adjusted)) > 750f)
        assertEquals(top(g.preview(start)), top(compact), .01f)
        assertEquals(adjusted, WorkspaceCodec.decode(WorkspaceCodec.encode(closed))!!.focus(REFERENCE))
    }

    @Test fun aFloatingStackAlsoAcceptsAPanelAtItsDivider() {
        val group = Split(false, TOOLS.single(), SLIDERS.single())
        val workspace = Workspace(CANVAS.single(), listOf(DockWindow(group, box))).focus(QUICK_ACTION)
        val geometry = DockGeometry(workspace, 1300f, 900f)
        val gap = geometry.dividers.single().grip
        val target = geometry.target(QUICK_ACTION.single(), gap.x + gap.w / 2, gap.y + gap.h / 2)
        assertEquals(DockTarget(TOOLS.single(), Side.BELOW), target)
        val next = workspace.move(QUICK_ACTION.single(), target, box)
        assertEquals(listOf(TOOLS, QUICK_ACTION, SLIDERS), next.windows.single().root.items)
        assertEquals(CANVAS.single(), next.main)
    }
}
