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
        readKraManifest(text.encodeToByteArray(), bounds, JdkProjectXml).project.also { bounds.validate(it.document) }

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

    private fun group(content: String, attributes: String = "") =
        """<layer name="Group" nodetype="grouplayer" $attributes><layers>$content</layers></layer>"""

    private fun wrap(text: String, attributes: String = ""): String {
        val layers = text.substringAfter("<layers>").substringBeforeLast("</layers>")
        return text.replace(layers, group(layers, attributes))
    }

    @Test fun nestedGroupsRetainChildOrderSelectionAndParentAttributes() {
        val attrs = """filename="layer1" passthrough="0" locked="1" opacity="92" visible="0" """
        val grouped = wrap(wrap(base), attrs)
        val project = parse(grouped)
        val doc = project.document
        assertEquals(listOf(2, 2, 1, 0), doc.layers.map { it.node.depth })
        assertEquals(0, doc.active)
        assertEquals(listOf("Paper", "Ink & Wash", "Group", "Group"), doc.layers.map { it.name })
        assertEquals(listOf("Sketch/layers/layer3", "Sketch/layers/layer2", "", ""), project.sources.map { it.path })
        assertEquals(RasterLayer("Group", false, 92, locked = true, node = LayerNode(LayerKind.Group)), doc.layers.last())
        assertEquals(2, parse(wrap(base.replace("selected=\"true\"", ""), "selected=\"1\"")).document.active)
    }

    @Test fun groupBoundariesCannotBypassStructureOrResourceChecks() {
        for (attr in listOf("passthrough=\"1\"", "x=\"2\"", "filename=\"layer2\"", "lockalpha=\"1\"")) {
            assertFailsWith<ProjectFormatException>(attr) { parse(wrap(base, attr)) }
        }
        assertFailsWith<ProjectFormatException> { parse(wrap(base).replace("</layer>", "<masks/></layer>")) }
        val nested = generateSequence(base) { wrap(it) }.drop(LayerNode.MAX_DEPTH).first()
        val bounds = limits.copy(maxLayers = 32)
        assertEquals(LayerNode.MAX_DEPTH, parse(nested, bounds).document.layers.first().node.depth)
        assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> { parse(wrap(nested), bounds) }.issue)
        assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> {
            parse(wrap(base), limits.copy(maxLayers = 2))
        }.issue)
    }

    @Test fun attachedMaskHasItsOwnDeviceAndCountsAgainstTheTransferBudget() {
        val mask = """<mask nodetype="transparencymask" filename="mask0" name="Wash" visible="0"
            locked="1" opacity="137" x="2" y="-1" selected="true"/>"""
        fun withMask(child: String) = base.replace("selected=\"true\"", "")
            .replace("onionskin=\"0\"/>", "onionskin=\"0\">$child</layer>")
        val project = parse(withMask("<masks>$mask</masks>"))
        assertEquals(project, parse(withMask(mask)))
        assertEquals(3, project.document.planeCount)
        assertEquals(1, project.document.active)
        assertEquals(
            LayerNode(alpha = LayerAlpha.Inherit, maskEnabled = false, maskSelected = true, maskName = "Wash",
                maskOpacity = 137, maskLocked = true),
            project.document.layers.last().node,
        )
        assertEquals(
            LayerSource("Sketch/layers/layer2", -3, 2, "Sketch/layers/mask0.pixelselection", maskX = 2, maskY = -1),
            project.sources.last(),
        )
        assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> {
            parse(withMask(mask), limits.copy(maxLayers = 2))
        }.issue)
        for (bad in listOf(
            "<masks>$mask$mask</masks>", "$mask$mask", "<masks/>", mask.replace("mask0", "../mask0"),
            mask.replace("mask0", "layer3"), mask.replace("transparencymask", "filtermask"),
            mask.replace("137", "300"), mask.replace("/>", " keyframes=\"animation\"/>"),
        )) assertFailsWith<ProjectFormatException>(bad) { parse(withMask(bad)) }
    }

    @Test fun localSelectionMasksRejectAmbiguousTargetsAndUnsupportedProperties() {
        val local = """<mask nodetype="selectionmask" filename="mask8" name="Wash" active="0"/>"""
        fun read(child: String) = parse(base.replace("onionskin=\"0\"/>", """onionskin="0"><masks>$child</masks></layer>"""))
        val doc = read(local).document
        assertEquals(1, doc.selections.single().hostIndex)
        assertFalse(doc.layers.last().node.hasMask)
        for (bad in listOf(
            local + local, local.replace("mask8", "layer3"), local.replace("mask8", "../mask8"),
            local.replace("active=", "unknown="), local.replace("0", "2"), local.replace("/>", """ locked="1"/>"""),
            local.replace("/>", """ opacity="112"/>"""), local.replace("/>", """ selected="1"/>"""),
        )) assertFailsWith<ProjectFormatException>(bad) { read(bad) }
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
