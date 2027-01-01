// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.readImageTip
import com.reverie.paint.desktop.files.readTips
import com.reverie.paint.model.IMPORT_PATTERN_EDGE
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DesktopSvgTipTest {
    private val directory = createTempDirectory("svg-tip").toFile()
    private val source = directory.resolve("石墨.SVG")
    private val tips = DesktopBrushAssetStore(directory, "brushes", false) { null }
    private val mark = """<rect width="1" height="1"/>"""

    @AfterTest fun close() {
        directory.deleteRecursively()
    }

    private fun svg(body: String) = """<svg viewBox="0 0 8 8">$body</svg>"""

    private fun rejected(xml: String, library: DesktopBrushAssetStore = tips): FileError {
        source.writeText(xml)
        return assertFailsWith<FileFailure>(xml.take(100)) { library.install(source) }.issue
    }

    @Test fun opacityAndGraySurvivePngStorageRestartAndExchange() {
        val xml = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="10 20 7 1">
                <rect x="10" y="20" width="1" height="1"/>
                <rect x="11" y="20" width="1" height="1" fill="#808080"/>
                <rect x="12" y="20" width="1" height="1" fill="white"/>
                <g fill="#000" fill-opacity=".5">
                    <rect x="13" y="20" width="1" height="1"/>
                    <rect x="14" y="20" width="1" height="1" opacity=".5"/>
                </g>
                <rect x="15" y="20" width="1" height="1" fill="#aaa"/>
            </svg>
        """.trimIndent()
        source.writeText(xml)
        assertTrue("svg" in tips.extensions)
        val tip = tips.install(source)
        assertContentEquals(readImageTip(tips.image(tip.filename), tip.label).mask, readTips(source).single().mask)
        assertEquals("石墨", tip.label)
        assertTrue(tip.filename.startsWith("rp_b_") && tip.filename.endsWith(".png"))
        assertEquals(tip, tips.install(source))
        assertEquals(xml, source.readText())
        val png = tips.archivePng(tip.filename)
        assertEquals(tip, tips.prepare(tip.filename, png).install(tip.label))
        assertTrue(source.delete())
        val runtime = directory.resolve("runtime").also { it.mkdir() }
        val restored = DesktopBrushAssetStore(directory, "brushes", false) { runtime.toPath() }
        assertEquals(mapOf(tip.filename to tip.label), restored.restore())
        assertContentEquals(png, runtime.listFiles()!!.single().readBytes())
        val image = restored.image(tip.filename)
        for (x in 0 until image.width) assertEquals(255, image.getRGB(x, 0) ushr 24)
        val mask = readImageTip(image, tip.label).mask.map { it.toInt() and 255 }
        assertEquals(listOf(255, 127, 0, 128, 64, 85, 0), mask)
    }

    @Test fun relativeAndImplicitPathCommandsPreserveHolesAndCenterTheViewBox() {
        source.writeText(
            """<svg width="12px" height="8" viewBox="0,0,8,8">
                <path fill-rule="evenodd" d="M0 0H8V8H0Z m2 2 4 0 0 4 -4 0z"/>
            </svg>""",
        )
        val image = tips.image(tips.install(source).filename)
        assertEquals(12, image.width)
        assertEquals(8, image.height)
        for (y in 0..7) for (x in 0..11) {
            val ink = x in 2..9 && !(x in 4..7 && y in 2..5)
            assertEquals(if (ink) 0xff000000.toInt() else -1, image.getRGB(x, y), "($x,$y)")
        }
    }

    @Test fun ignoresInkscapeMetadataAndOnlyTranslatesTheSpecifiedLayer() {
        val svg = """<svg width="4" height="1" id="page" version="1.1"
            xmlns="http://www.w3.org/2000/svg"
            xmlns:i="http://www.inkscape.org/namespaces/inkscape" i:version="0.91"
            xmlns:s="http://sodipodi.sourceforge.net/DTD/sodipodi-0.dtd" s:docname="ink.svg"
            xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"
            xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:cc="http://creativecommons.org/ns#">
            <defs id="empty"/>
            <s:namedview showgrid="false" i:zoom="0.5"/>
            <metadata><rdf:RDF><cc:Work rdf:about="">
                <dc:format>image/svg+xml</dc:format>
            </cc:Work></rdf:RDF></metadata>
            <g i:label="Leaves" transform="translate(2,-52.25)">
                <path style="fill:#555555;" d="M0 52.25h1v1h-1Z" id="ink" i:connector-curvature="0"/>
            </g>
            $mark
        </svg>"""
        val image = readSvgTip(svg.encodeToByteArray())
        assertEquals(listOf(0, 255, 85, 255), (0..3).map { image.getRGB(it, 0) and 255 })
    }

    @Test fun ignoresNeitherUnrecognizedStylesNorArbitraryMarkupInEditorMetadata() {
        for (extra in listOf(
            "<metadata><script/></metadata>", "<defs><image/></defs>",
            "<metadata><?xml-stylesheet href='other.css'?></metadata>",
            "<g transform='translate(1,2) scale(3)'>$mark</g>",
            "<g transform='translate(0,-1e20)'>$mark</g>", "<g transform='matrix(1,0,0,1,0,0)'>$mark</g>",
            "<path d='M1 1h2v2z' style='fill:url(#pattern)'/>", "<path d='M1 1h2v2z' style='fill:#abc'/>",
            "<path d='M1 1h2v2z' style='fill:black;stroke:none'/>",
            "<path d='M1 1h2v2z' fill='white' style='fill:black'/>",
            "<g xmlns:i='urn:other' i:label='ink'>$mark</g>",
        )) rejected(svg(mark + extra))
        assertTrue(tips.restore().isEmpty())
    }

    @Test fun curvesAndRoundShapesUseTheSameBoundedViewport() {
        source.writeText(
            """<svg width="8192" height="32">
                <circle cx="16" cy="16" r="16"/>
                <ellipse cx="48" cy="16" rx="14" ry="16"/>
                <path d="M64 0 q16 0 32 0 L96 32 C80 32 68 32 64 32 Z"/>
            </svg>""",
        )
        val image = tips.image(tips.install(source).filename)
        assertEquals(IMPORT_PATTERN_EDGE, image.width)
        assertEquals(8, image.height)
        for (x in listOf(4, 12, 20)) assertEquals(0xff000000.toInt(), image.getRGB(x, 4))
        assertEquals(-1, image.getRGB(24, 4))
    }

    @Test fun unsupportedXmlNeverReachesTheRuntimeOrAltersTheExistingLibrary() {
        val runtime = directory.resolve("runtime").also { it.mkdir() }
        val library = DesktopBrushAssetStore(directory, "brushes", false) { runtime.toPath() }
        val patterns = DesktopBrushAssetStore(directory, "patterns", true) { null }
        assertTrue("svg" !in patterns.extensions)
        assertEquals(FileError.EXTENSION, rejected(svg(mark), patterns))
        val previous = library.install(source)
        val clean = svg(mark)
        val invalid = listOf(
            """<!DOCTYPE svg [<!ENTITY test "ignored">]>$clean""",
            """<?xml-stylesheet href="other.css"?>$clean""",
            """<svg xmlns="urn:other" viewBox="0 0 8 8">$mark</svg>""",
            """<svg onload="noop()" viewBox="0 0 8 8">$mark</svg>""",
            svg("$mark<script/>"), svg("$mark<image href='other.png'/>"),
            svg("$mark<use href='#tip'/>"), svg("$mark<g style='fill:black'/>"),
            svg("$mark<circle r='1' fill='url(#pattern)'/>"),
            svg("$mark<ellipse rx='1' ry='1' fill='#ff0000'/>"),
            svg("$mark<rect width='1' height='1' onclick='noop()'/>"),
            svg("$mark<path d='M0 0'><animate/></path>"),
            svg(""), svg("<rect width='8' height='8' fill='#fff'/>"),
            svg("<rect width='8' height='8' opacity='0'/>"), svg("<circle cx='100' cy='100' r='1'/>"),
        )
        for (xml in invalid) rejected(xml, library)
        assertEquals(previous.filename, runtime.listFiles()!!.single().name)
        assertEquals(mapOf(previous.filename to previous.label), library.restore())
    }

    @Test fun invalidGeometryAndIncompletePathsAreNeverPartiallyApplied() {
        for (box in listOf("0 0 8", "0 0 0 8", "0,,0,8,8", "0 0 8.4.5", "0 0 -8 8", "0 0 NaN 8", "0 0 8 8 extra")) {
            rejected("""<svg viewBox="$box">$mark</svg>""")
        }
        for (value in listOf("0", "-1", "Inf", "NaN", "1e999", "1000001", "2%", "1foo", "1 px")) {
            rejected(svg("$mark<circle r='$value'/>"))
        }
        for (d in listOf(
            "", "L0 0", "M0", "M0 0 1", "M0 0 L3,", "M0 0 L1,,2", "M0 0Z 1 2",
            "M0 0 C1 2 3 4 5", "M0 0 L1 2e", "M0 0A1 1 0 0 0 1 1", "M0 0h999999h2",
        )) rejected(svg("$mark<path d='$d'/>"))
        rejected(svg("$mark<g fill-opacity='1.1'/>"))
        assertTrue(tips.restore().isEmpty())
    }

    @Test fun boundsInputBytesElementCountAndPathWorkBeforeStaging() {
        assertEquals(FileError.LIMIT, rejected(svg(mark + " ".repeat(128 * 1024))))
        assertEquals(FileError.LIMIT, rejected(svg(mark.repeat(257))))
        val d = "M0 0" + "h1v1h-1v-1".repeat(150)
        assertEquals(FileError.LIMIT, rejected(svg("$mark<path d='$d'/>")))
        assertEquals(FileError.LIMIT, rejected(svg("<rect width='5000' height='5000'/>")))
        assertTrue(tips.restore().isEmpty())
    }
}
