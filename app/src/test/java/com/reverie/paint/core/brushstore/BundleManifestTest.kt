package com.reverie.paint.core.brushstore

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** bundle 的 manifest 标签解析在管线里（原先内联在 PaintViewModelBrush 导入函数里，JVM 测不到） */
class BundleManifestTest {
    private lateinit var root: File

    @Before fun setUp() {
        root = Files.createTempDirectory("bundlemf").toFile()
        BrushStoreBootstrap.resetForTest()
    }

    @After fun tearDown() {
        BrushStoreBootstrap.resetForTest()
        root.deleteRecursively()
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z -> for ((n, b) in entries) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return bos.toByteArray()
    }

    private fun manifest(vararg entries: Pair<String, String?>): ByteArray {
        val body = entries.joinToString("") { (path, tag) ->
            """<manifest:file-entry manifest:media-type="paintoppresets" manifest:full-path="$path" manifest:md5sum="x">""" +
                (if (tag != null) "<manifest:tags><manifest:tag>$tag</manifest:tag></manifest:tags>" else "") +
                "</manifest:file-entry>"
        }
        return """<?xml version="1.0" encoding="UTF-8"?><manifest:manifest xmlns:manifest="urn:oasis:names:tc:opendocument:xmlns:manifest:1.0" manifest:version="1.2">$body</manifest:manifest>""".toByteArray()
    }

    private val stems by lazy { KppFixtures.all.map { it.first }.take(3) }

    @Test
    fun manifestTagsAttachToPresets_includingNestedBundles() {
        val (a, b, c) = stems
        val inner = zip(
            "paintoppresets/$c.kpp" to KppFixtures.bytes(c),
            "META-INF/manifest.xml" to manifest("paintoppresets/$c.kpp" to "内层标签"),
        )
        val outer = zip(
            "paintoppresets/$a.kpp" to KppFixtures.bytes(a),
            "paintoppresets/$b.kpp" to KppFixtures.bytes(b),
            "inner.bundle" to inner,
            "META-INF/manifest.xml" to manifest("paintoppresets/$a.kpp" to "水彩", "paintoppresets/$b.kpp" to null),
        )
        val p = BrushImportPipeline.parseArchive(outer, "P.bundle")
        assertEquals(mapOf(a to "水彩", b to null, c to "内层标签"), p.presets.associate { it.wantedName to it.tag })
    }

    @Test
    fun malformedManifestDoesNotBlockImport() {
        val (a) = stems
        val p = BrushImportPipeline.parseArchive(
            zip("paintoppresets/$a.kpp" to KppFixtures.bytes(a), "META-INF/manifest.xml" to "<not xml".toByteArray()), "P.bundle",
        )
        assertEquals(1, p.presets.size)
        assertNull(p.presets[0].tag)
    }

    @Test
    fun doctypeInManifestIsIgnored() {
        val (a) = stems
        val evil = """<?xml version="1.0"?><!DOCTYPE m [<!ENTITY x SYSTEM "file:///etc/passwd">]><m><file-entry full-path="paintoppresets/$a.kpp"><tag>&x;</tag></file-entry></m>""".toByteArray()
        val p = BrushImportPipeline.parseArchive(zip("paintoppresets/$a.kpp" to KppFixtures.bytes(a), "META-INF/manifest.xml" to evil), "P.bundle")
        assertNull(p.presets[0].tag)
    }

    @Test
    fun genericDefaultTagsAreSupersededBySpecificTag() {
        val (a, b) = stems
        val mf = """<?xml version="1.0" encoding="UTF-8"?>
            <manifest:manifest xmlns:manifest="urn:oasis:names:tc:opendocument:xmlns:manifest:1.0" manifest:version="1.2">
                <manifest:file-entry manifest:media-type="paintoppresets" manifest:full-path="paintoppresets/$a.kpp">
                    <manifest:tags>
                        <manifest:tag>Default</manifest:tag>
                        <manifest:tag>我的画笔</manifest:tag>
                        <manifest:tag>默认</manifest:tag>
                    </manifest:tags>
                </manifest:file-entry>
                <manifest:file-entry manifest:media-type="paintoppresets" manifest:full-path="paintoppresets/$b.kpp">
                    <manifest:tags>
                        <manifest:tag>默认</manifest:tag>
                    </manifest:tags>
                </manifest:file-entry>
            </manifest:manifest>""".trimIndent().toByteArray()
        val p = BrushImportPipeline.parseArchive(
            zip("paintoppresets/$a.kpp" to KppFixtures.bytes(a), "paintoppresets/$b.kpp" to KppFixtures.bytes(b), "META-INF/manifest.xml" to mf),
            "P.bundle",
        )
        assertEquals("我的画笔", p.presets.first { it.wantedName == a }.tag)
        assertEquals("默认", p.presets.first { it.wantedName == b }.tag)
    }

    @Test
    fun nestedPresetSubdirDerivesTagAndManifestTakesPrecedence() {
        val (a, b, c) = stems
        val mf = manifest("paintoppresets/05 INK LP/$b.kpp" to "显式标签")
        val bytes = zip(
            "paintoppresets/05 INK LP/$a.kpp" to KppFixtures.bytes(a),
            "paintoppresets/05 INK LP/$b.kpp" to KppFixtures.bytes(b),
            "mypaintoppresets/05 INK LP/$c.kpp" to KppFixtures.bytes(c),
            "META-INF/manifest.xml" to mf,
        )

        val parsed = BrushImportPipeline.parseArchive(bytes, "INK.bundle")
        assertEquals(mapOf(a to "05 INK LP", b to "显式标签"), parsed.presets.associate { it.wantedName to it.tag })

        val presetDir = File(root, "presets").apply { mkdirs() }
        val brushDir = File(root, "brushes").apply { mkdirs() }
        val patternDir = File(root, "patterns").apply { mkdirs() }
        BrushStoreBootstrap.run(root, presetDir, true, "1", { emptyMap() }, migrate = { true })
        val bundleFile = File(root, "INK.bundle").apply { writeBytes(bytes) }
        val imported = BrushImportPipeline.importArchive(
            archiveFile = bundleFile,
            presetDir = presetDir,
            brushDir = brushDir,
            patternDir = patternDir,
        )
        assertEquals(mapOf(a to "05 INK LP", b to "显式标签"), imported.imported.associate { it.wantedName to it.tag })
    }
}
