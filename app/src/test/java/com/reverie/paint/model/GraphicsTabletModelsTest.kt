/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphicsTabletModelsTest {

    @Test
    fun `AUTO rotation rotates 90 degrees when tablet and target orientations mismatch`() {
        assertEquals(
            90,
            GraphicsTabletMapper.resolveRotationDegrees(
                mode = TabletRotationMode.AUTO,
                tabletAspectRatio = 1.6f,
                targetWidth = 1080f,
                targetHeight = 2400f,
            ),
        )
        assertEquals(
            0,
            GraphicsTabletMapper.resolveRotationDegrees(
                mode = TabletRotationMode.AUTO,
                tabletAspectRatio = 1.6f,
                targetWidth = 2400f,
                targetHeight = 1080f,
            ),
        )
        assertEquals(
            180,
            GraphicsTabletMapper.resolveRotationDegrees(
                mode = TabletRotationMode.DEG_180,
                tabletAspectRatio = 1.6f,
                targetWidth = 2400f,
                targetHeight = 1080f,
            ),
        )
    }

    @Test
    fun `rotation transforms normalized coordinates and tilt vector accurately`() {
        val out = FloatArray(4)

        // 0°: nx=0.25, ny=0.10 -> x=250, y=100
        GraphicsTabletMapper.mapNormalized(
            nx = 0.25f,
            ny = 0.10f,
            tiltXDeg = 12f,
            tiltYDeg = -8f,
            tabletAspectRatio = 1f,
            targetLeft = 0f,
            targetTop = 0f,
            targetWidth = 1000f,
            targetHeight = 1000f,
            rotationMode = TabletRotationMode.DEG_0,
            aspectMode = TabletAspectMode.STRETCH_FILL,
            out = out,
        )
        assertEquals(250f, out[0], 0.01f)
        assertEquals(100f, out[1], 0.01f)
        assertEquals(12f, out[2], 0.01f)
        assertEquals(-8f, out[3], 0.01f)

        // 90° clockwise: (nx, ny) -> (1 - ny, nx), (tx, ty) -> (-ty, tx)
        GraphicsTabletMapper.mapNormalized(
            nx = 0.25f,
            ny = 0.10f,
            tiltXDeg = 12f,
            tiltYDeg = -8f,
            tabletAspectRatio = 1f,
            targetLeft = 0f,
            targetTop = 0f,
            targetWidth = 1000f,
            targetHeight = 1000f,
            rotationMode = TabletRotationMode.DEG_90,
            aspectMode = TabletAspectMode.STRETCH_FILL,
            out = out,
        )
        assertEquals(900f, out[0], 0.01f)
        assertEquals(250f, out[1], 0.01f)
        assertEquals(8f, out[2], 0.01f)
        assertEquals(12f, out[3], 0.01f)

        // 180°: (nx, ny) -> (1 - nx, 1 - ny), (tx, ty) -> (-tx, -ty)
        GraphicsTabletMapper.mapNormalized(
            nx = 0.25f,
            ny = 0.10f,
            tiltXDeg = 12f,
            tiltYDeg = -8f,
            tabletAspectRatio = 1f,
            targetLeft = 0f,
            targetTop = 0f,
            targetWidth = 1000f,
            targetHeight = 1000f,
            rotationMode = TabletRotationMode.DEG_180,
            aspectMode = TabletAspectMode.STRETCH_FILL,
            out = out,
        )
        assertEquals(750f, out[0], 0.01f)
        assertEquals(900f, out[1], 0.01f)
        assertEquals(-12f, out[2], 0.01f)
        assertEquals(8f, out[3], 0.01f)

        // 270° counter-clockwise: (nx, ny) -> (ny, 1 - nx), (tx, ty) -> (ty, -tx)
        GraphicsTabletMapper.mapNormalized(
            nx = 0.25f,
            ny = 0.10f,
            tiltXDeg = 12f,
            tiltYDeg = -8f,
            tabletAspectRatio = 1f,
            targetLeft = 0f,
            targetTop = 0f,
            targetWidth = 1000f,
            targetHeight = 1000f,
            rotationMode = TabletRotationMode.DEG_270,
            aspectMode = TabletAspectMode.STRETCH_FILL,
            out = out,
        )
        assertEquals(100f, out[0], 0.01f)
        assertEquals(750f, out[1], 0.01f)
        assertEquals(-8f, out[2], 0.01f)
        assertEquals(-12f, out[3], 0.01f)
    }

    @Test
    fun `KEEP_RATIO centers physical tablet bounds inside square target while STRETCH_FILL fills edges`() {
        val keepOut = FloatArray(4)
        val stretchOut = FloatArray(4)

        // 2:1 tablet mapped onto 1000x1000 square without rotation:
        // KEEP_RATIO maps Y into 250..750 centered band (height=500), so ny=0 -> y=250
        GraphicsTabletMapper.mapNormalized(
            nx = 0f,
            ny = 0f,
            tiltXDeg = 0f,
            tiltYDeg = 0f,
            tabletAspectRatio = 2f,
            targetLeft = 0f,
            targetTop = 0f,
            targetWidth = 1000f,
            targetHeight = 1000f,
            rotationMode = TabletRotationMode.DEG_0,
            aspectMode = TabletAspectMode.KEEP_RATIO,
            out = keepOut,
        )
        GraphicsTabletMapper.mapNormalized(
            nx = 0f,
            ny = 0f,
            tiltXDeg = 0f,
            tiltYDeg = 0f,
            tabletAspectRatio = 2f,
            targetLeft = 0f,
            targetTop = 0f,
            targetWidth = 1000f,
            targetHeight = 1000f,
            rotationMode = TabletRotationMode.DEG_0,
            aspectMode = TabletAspectMode.STRETCH_FILL,
            out = stretchOut,
        )
        assertEquals(0f, keepOut[0], 0.01f)
        assertEquals(250f, keepOut[1], 0.01f)
        assertEquals(0f, stretchOut[0], 0.01f)
        assertEquals(0f, stretchOut[1], 0.01f)
    }

    @Test
    fun `HidReportDescriptorParser parses standard digitizer pen report and decodes frame`() {
        // Minimal standard USB HID Digitizer (Pen) descriptor with Report ID 7:
        // byte0=id(7), byte1=flags(Tip/Barrel/Invert/InRange + 4 pad bits), byte2..3=X(0..10000), byte4..5=Y(0..5000), byte6..7=Pressure(0..8191)
        val desc = intArrayOf(
            0x05, 0x0D, // Usage Page (Digitizers)
            0x09, 0x02, // Usage (Pen)
            0xA1, 0x01, // Collection (Application)
            0x85, 0x07, //   Report ID (7)
            0x09, 0x42, //   Usage (Tip Switch)
            0x09, 0x44, //   Usage (Barrel Switch)
            0x09, 0x3C, //   Usage (Invert)
            0x09, 0x32, //   Usage (In Range)
            0x15, 0x00, //   Logical Min (0)
            0x25, 0x01, //   Logical Max (1)
            0x75, 0x01, //   Report Size (1)
            0x95, 0x04, //   Report Count (4)
            0x81, 0x02, //   Input (Data,Var,Abs)
            0x75, 0x04, //   Report Size (4)
            0x95, 0x01, //   Report Count (1)
            0x81, 0x03, //   Input (Const,Var,Abs)
            0x05, 0x01, //   Usage Page (Generic Desktop)
            0x09, 0x30, //   Usage (X)
            0x26, 0x10, 0x27, // Logical Max (10000)
            0x75, 0x10, //   Report Size (16)
            0x95, 0x01, //   Report Count (1)
            0x81, 0x02, //   Input (Data,Var,Abs)
            0x09, 0x31, //   Usage (Y)
            0x26, 0x88, 0x13, // Logical Max (5000)
            0x81, 0x02, //   Input (Data,Var,Abs)
            0x05, 0x0D, //   Usage Page (Digitizers)
            0x09, 0x30, //   Usage (Tip Pressure)
            0x26, 0xFF, 0x1F, // Logical Max (8191)
            0x81, 0x02, //   Input (Data,Var,Abs)
            0xC0, // End Collection
        ).map { it.toByte() }.toByteArray()

        val layout = HidReportDescriptorParser.parsePenLayout(desc)
        assertNotNull(layout)
        layout!!
        assertEquals(7, layout.reportId)
        assertEquals(2f, layout.aspectRatio, 0.01f)

        // X=5000 (0x1388), Y=2500 (0x09C4), P=4096 (0x1000), flags=Tip(1)|InRange(8)=0x09
        val packet = byteArrayOf(
            0x07,
            0x09,
            0x88.toByte(), 0x13,
            0xC4.toByte(), 0x09,
            0x00, 0x10,
        )
        val frame = MutableTabletHidFrame()
        assertTrue(layout.decode(packet, packet.size, frame))
        assertTrue(frame.hasPenData)
        assertTrue(frame.inRange)
        assertTrue(frame.tipDown)
        assertFalse(frame.button1)
        assertEquals(0.5f, frame.nx, 0.001f)
        assertEquals(0.5f, frame.ny, 0.001f)
        assertEquals(4096f / 8191f, frame.pressure, 0.001f)
    }

    @Test
    fun `TabletVendorRegistry decodes UC-Logic params, pen packet, and pad button packet`() {
        // maxX=32768 (0x008000), maxY=16384 (0x004000), maxP=8191 (0x1FFF)
        val rawParams = byteArrayOf(
            0x00, 0x80.toByte(), 0x00,
            0x00, 0x40, 0x00,
            0x00, 0x00,
            0xFF.toByte(), 0x1F,
            0xE8.toByte(), 0x03,
        )
        val bounds = TabletVendorRegistry.parseUcLogicParams(rawParams)
        assertNotNull(bounds)
        bounds!!
        assertEquals(32768, bounds.maxX)
        assertEquals(16384, bounds.maxY)
        assertEquals(8191, bounds.maxPressure)

        // Pen packet: id=0x07, flags=0x83 (inRange + tipDown + button1), X=16384, Y=8192, P=4095, tilt=(-15, 20)
        val penReport = byteArrayOf(
            0x07,
            0x83.toByte(),
            0x00, 0x40,
            0x00, 0x20,
            0xFF.toByte(), 0x0F,
            (-15).toByte(), 20,
        )
        val frame = MutableTabletHidFrame()
        assertTrue(
            TabletVendorRegistry.decodeVendorFallbackReport(
                family = TabletVendorFamily.UGEE_XPPEN,
                report = penReport,
                length = penReport.size,
                bounds = bounds,
                out = frame,
            ),
        )
        assertTrue(frame.tipDown)
        assertTrue(frame.button1)
        assertEquals(0.5f, frame.nx, 0.001f)
        assertEquals(0.5f, frame.ny, 0.001f)
        assertEquals(4095f / 8191f, frame.pressure, 0.001f)
        assertEquals(-15f, frame.tiltXDeg, 0.01f)
        assertEquals(20f, frame.tiltYDeg, 0.01f)

        // Pad button packet: id=0x02, flags=0xF0, mask=0x04 -> padButtonIndex=3
        val padReport = byteArrayOf(0x02, 0xF0.toByte(), 0x00, 0x00, 0x04, 0x00, 0x00, 0x00)
        assertTrue(
            TabletVendorRegistry.decodeVendorFallbackReport(
                family = TabletVendorFamily.UGEE_XPPEN,
                report = padReport,
                length = padReport.size,
                bounds = bounds,
                out = frame,
            ),
        )
        assertFalse(frame.hasPenData)
        assertEquals(3, frame.padButtonIndex)
    }

    @Test
    fun `HidReportDescriptorParser decodes unsigned 16-bit logicalMax above 0x7FFF and skips non-pen collections`() {
        // Descriptor with:
        // 1) Touch Screen (0x0D, 0x04) dummy collection first (must be ignored)
        // 2) Pen (0x0D, 0x02) with Report ID 2, X max = 50800 (0xC670), Y max = 40000 (0x9C40), Pressure max = 8191
        val desc = intArrayOf(
            // Non-pen collection (Touch Screen 0x04)
            0x05, 0x0D, 0x09, 0x04, 0xA1, 0x01,
            0x85, 0x01,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x15, 0x00, 0x26, 0x00, 0x10, 0x75, 0x10, 0x95, 0x02, 0x81, 0x02,
            0xC0,
            // Pen collection (0x02)
            0x05, 0x0D, 0x09, 0x02, 0xA1, 0x01,
            0x85, 0x02,
            0x09, 0x42, 0x09, 0x32, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x02, 0x81, 0x02,
            0x75, 0x06, 0x95, 0x01, 0x81, 0x03, // padding
            0x05, 0x01,
            0x09, 0x30, 0x15, 0x00, 0x26, 0x70, 0xC6, 0x75, 0x10, 0x95, 0x01, 0x81, 0x02, // X = 50800
            0x09, 0x31, 0x26, 0x40, 0x9C, 0x81, 0x02, // Y = 40000
            0x05, 0x0D, 0x09, 0x30, 0x26, 0xFF, 0x1F, 0x81, 0x02, // Pressure = 8191
            0xC0,
        ).map { it.toByte() }.toByteArray()

        val layout = HidReportDescriptorParser.parsePenLayout(desc)
        assertNotNull(layout)
        layout!!
        assertEquals(2, layout.reportId)
        assertEquals(50800, layout.x.logicalMax)
        assertEquals(40000, layout.y.logicalMax)
        assertEquals(8191, layout.pressure?.logicalMax)

        // Midpoint packet: X=25400 (0x6338), Y=20000 (0x4E20), P=4096 (0x1000)
        val pkt = byteArrayOf(0x02, 0x03, 0x38, 0x63, 0x20, 0x4E, 0x00, 0x10)
        val frame = MutableTabletHidFrame()
        assertTrue(layout.decode(pkt, pkt.size, frame))
        assertEquals(0.5f, frame.nx, 0.001f)
        assertEquals(0.5f, frame.ny, 0.001f)
    }

    @Test
    fun `safe defaults and friendlyProductName work as expected`() {
        assertEquals(TabletDriverMode.SYSTEM_MOTION, TabletDriverMode.fromPref(null))
        assertEquals(TabletRotationMode.DEG_0, TabletRotationMode.fromPref(null))
        assertEquals(TabletAspectMode.STRETCH_FILL, TabletAspectMode.fromPref(null))

        assertEquals(
            "XP-Pen Deco Fun L",
            TabletVendorRegistry.friendlyProductName(0x28BD, 0x0936, "10 inch tablet"),
        )
        assertEquals(
            "Custom Pad",
            TabletVendorRegistry.friendlyProductName(0x1234, 0x5678, " Custom Pad "),
        )
    }
}
