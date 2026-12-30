// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import kotlin.test.*

class KraManifestTest {
    private val limits = RasterLimits(1024, 1024 * 1024, 8, 1024 * 1024, 128)
    private val dtd = "<!DOCTYPE DOC PUBLIC '-//KDE//DTD krita 2.0//EN' 'http://www.calligra.org/DTD/krita-2.0.dtd'>"
    private val id = "{cb108eb4-2e5d-4fe3-841d-d9ec567fdebb}"
    private val base = """
        <?xml version="1.0" encoding="UTF-8"?>
        $dtd
        <DOC xmlns="http://www.calligra.org/DTD/krita" syntaxVersion="2" editor="Krita">
         <IMAGE width="256" height="128" name="Sketch" mime="application/x-kra"
                colorspacename="RGBA" profile="sRGB-elle-V2-srgbtrc.icc" x-res="300" y-res="300">
          <layers>
           <layer name="Ink &amp; Wash" nodetype="paintlayer" filename="layer2" channelflags="1110"
                  channellockflags="1110" visible="0" opacity="137" colorlabel="3" locked="1" uuid="$id"
                  x="-3" y="2" compositeop="multiply" intimeline="1" onionskin="0"/>
           <layer name="Paper" nodetype="paintlayer" filename="layer3" channelflags="" selected="true"/>
          </layers>
          <ProjectionBackgroundColor ColorData="AAAAAA=="/>
          <ColorHistory><RGB space="Rec2020-elle-V4-g10.icc" r="1" g="0" b="0"/></ColorHistory>
          <animation>
           <framerate type="value" value="24"/>
           <range from="0" to="100" type="timerange"/>
           <currentTime type="value" value="0"/>
          </animation>
         </IMAGE>
        </DOC>
    """.trimIndent()

    private fun parse(text: String, bounds: RasterLimits = limits): RasterProject =
        readKraManifest(text.encodeToByteArray(), bounds, JdkProjectXml).also { bounds.validate(it.document) }

    @Test fun staticKritaLayerOrderAndAlphaFlagsSurviveDefaultPlaybackPreferences() {
        val project = parse(base)
        assertFalse(project.editable)
        assertEquals(300, project.metadata.dpi)
        assertEquals(0, project.document.active)
        assertEquals(RasterLayer("Paper", true, 255), project.document.layers.first())
        assertEquals(
            RasterLayer(
                "Ink & Wash", false, 137, locked = true, blendMode = "multiply", alphaLocked = true,
                node = LayerNode(alpha = LayerAlpha.Inherit), uuid = id, colorLabel = 3,
            ),
            project.document.layers.last(),
        )
        assertEquals(
            listOf(LayerSource("Sketch/layers/layer3"), LayerSource("Sketch/layers/layer2", -3, 2)),
            project.sources,
        )
    }

    @Test fun androidPaintLayerCarriesExplicitClippingAndAlphaLockAndCanOmitSelection() {
        val android = base.replace("syntaxVersion=\"2\"", "syntaxVersion=\"2.0\"")
            .replace("sRGB-elle-V2-srgbtrc.icc", "sRGB built-in")
            .replace("300", "72.0000000000058")
            .replace("selected=\"true\"", "")
            .replace("channelflags=\"1110\"", "inherit-alpha=\"0\" clipping=\"1\" channelflags=\"1111\"")
            .replace("channellockflags=\"1110\"", "lockalpha=\"1\" channellockflags=\"1110\"")
        val project = parse(android)
        assertEquals(72, project.metadata.dpi)
        assertEquals(1, project.document.active)
        assertEquals(LayerAlpha.Clip, project.document.layers.last().node.alpha)
        assertTrue(project.document.layers.last().alphaLocked)
        assertNull(parse(android.replace("x-res=\"72.0000000000058\"", "x-res=\"100\"")).metadata.dpi)
    }

    @Test fun arbitraryDtdAndEntitySubsetsNeverReachTheXmlParser() {
        val parser = object : ManifestXml by JdkProjectXml {
            override fun read(bytes: ByteArray, root: String): org.w3c.dom.Element {
                assertFalse("<!DOCTYPE" in bytes.decodeToString())
                return JdkProjectXml.read(bytes, root)
            }
        }
        for (header in listOf("", dtd, dtd.replace('\'', '"'))) {
            readKraManifest(base.replace(dtd, header).encodeToByteArray(), limits, parser)
        }
        for (header in listOf(
            "<!DOCTYPE DOC SYSTEM 'file:///untrusted.dtd'>",
            dtd.dropLast(1) + " [<!ENTITY untrusted 'x'>]>",
            "$dtd\n$dtd",
        )) {
            assertFailsWith<ProjectFormatException> {
                readKraManifest(base.replace(dtd, header).encodeToByteArray(), limits, parser)
            }
        }
    }

    @Test fun unsupportedImageSemanticsAndInvalidLayerReferencesFailBeforeInstall() {
        for ((before, after) in listOf(
            "RGBA" to "RGBA16",
            "sRGB-elle-V2-srgbtrc.icc" to "DisplayP3",
            "layer2" to "../layer2",
            "Sketch" to "../Sketch",
            "Sketch" to "x".repeat(257),
            "layer3" to "layer2",
            "paintlayer" to "grouplayer",
            "intimeline=\"1\"" to "keyframes=\"layer2.keyframes.xml\"",
            "intimeline=\"1\"" to "style=\"shadow\"",
            "onionskin=\"0\"/>" to "><masks><mask/></masks></layer>",
            "intimeline=\"1\"" to "selected=\"true\"",
            "multiply" to "unsupported",
            "1110" to "0111",
            "opacity=\"137\"" to "opacity=\"256\"",
            "AAAAAA==" to "/////w==",
        )) {
            assertTrue(before in base)
            assertFailsWith<ProjectFormatException>(after) { parse(base.replace(before, after)) }
        }
        assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> {
            parse(base, limits.copy(maxLayers = 1))
        }.issue)
    }
}
