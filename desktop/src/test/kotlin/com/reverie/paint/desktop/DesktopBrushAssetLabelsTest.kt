// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import java.awt.image.BufferedImage
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class DesktopBrushAssetLabelsTest {
    private val directory = createTempDirectory("brush-labels").toFile()

    @AfterTest fun close() {
        directory.deleteRecursively()
    }

    private fun store(pattern: Boolean) =
        DesktopBrushAssetStore(directory, if (pattern) "patterns" else "brushes", pattern) { null }

    private fun image(label: String, shade: Int) = directory.resolve("$label.png").also { file ->
        val pixels = BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB)
        pixels.setRGB(1, 1, shade * 0x010101)
        assertTrue(ImageIO.write(pixels, "png", file))
    }

    private val ImportedBrushAsset.digest get() = filename.substringAfterLast('_').substringBefore('.')

    @Test fun sameNameDifferentArtworkGetsDistinctPersistentLabelsWithinEachLibrary() {
        for (pattern in listOf(true, false)) {
            val library = store(pattern)
            val first = library.install(image("粒子", 10))
            val next = library.install(image("粒子", 20))
            assertEquals("粒子", first.label)
            assertEquals("粒子_${next.digest.take(8)}", next.label)
            val restored = store(pattern)
            assertEquals(mapOf(first.filename to first.label, next.filename to next.label), restored.restore())
            assertEquals(first, restored.install(image("copy", 10)))
            assertEquals(next, restored.install(image("copy", 20)))
        }
    }

    @Test fun importedBundleLabelsKeepWindowsReservedCharactersOutOfPathsButNotThePicker() {
        for (pattern in listOf(true, false)) {
            val library = store(pattern)
            val source = store(!pattern)
            val original = source.install(image("input", if (pattern) 10 else 20))
            val name = (if (pattern) "rp_p_" else "rp_b_") + original.digest + ".png"
            val png = source.archivePng(original.filename)
            val label = "纸:点?*|<\"> 100%3A+🎨"
            val imported = library.preparePng(name, png).install(label)
            val folder = directory.resolve(if (pattern) "patterns" else "brushes")
            val saved = folder.listFiles()!!.single { it.name.startsWith(original.digest) }
            assertFalse(saved.name.any { it in ":*?\"<>|" }, saved.name)
            assertEquals(label, imported.label)
            val reopened = store(pattern)
            assertEquals(label, reopened.restore()[name])
            assertContentEquals(png, reopened.archivePng(name))
            assertEquals(imported, reopened.preparePng(name, png).install("renamed"))
        }
    }

    @Test fun longestEscapedLabelsSurviveDuplicatesAndIgnoreMalformedCopies() {
        val source = store(false)
        val library = store(true)
        val label = "?".repeat(48)
        fun install(shade: Int): ImportedBrushAsset {
            val tip = source.install(image("test", shade))
            return library.preparePng("rp_p_${tip.digest}.png", source.archivePng(tip.filename)).install(label)
        }
        val first = install(10)
        val second = install(20)
        assertEquals(label, first.label)
        assertEquals(label.take(39) + "_" + second.digest.take(8), second.label)
        val expected = mapOf(first.filename to first.label, second.filename to second.label)
        assertEquals(expected, store(true).restore())
        val folder = directory.resolve("patterns")
        val original = folder.listFiles()!!.single { it.name.startsWith(first.digest) }
        val malformed = listOf("%3f%2f", "%3f%00", "%3f%5c", "%3f%2", "plain", "%3f" + "x".repeat(48))
        for (raw in malformed) {
            original.copyTo(folder.resolve("${first.digest}~$raw.png"))
        }
        assertEquals(expected, store(true).restore())
        assertEquals(first, install(10))
    }

    @Test fun originalPercentSequencesInLegacyNamesAreAlwaysLiteral() {
        val name = "Nib%3a+%25"
        val asset = store(false).install(image(name, 20))
        val folder = directory.resolve("brushes")
        assertEquals("${asset.digest}_$name.png", folder.list()!!.single())
        assertEquals(name, store(false).restore()[asset.filename])
    }

    @Test fun alreadyTakenSuffixAddsOrdinalOnBundleImport() {
        val library = store(true)
        val original = library.install(image("grain", 10))
        val source = store(false)
        val tip = source.install(image("grain", 20))
        val occupied = library.install(image("grain_${tip.digest.take(8)}", 30))
        val prepared = library.preparePng("rp_p_${tip.digest}.png", source.archivePng(tip.filename))
        val imported = prepared.install(original.label)
        assertEquals("${occupied.label}_2", imported.label)
        assertEquals(imported, prepared.install("renamed"))
        assertEquals(3, store(true).restore().values.distinct().size)
    }

    @Test fun suffixNeverSplitsAnEmojiAtTheLabelLimit() {
        val library = store(false)
        val prefix = "a".repeat(38)
        val label = "${prefix}🎨 texture"
        library.install(image(label, 10))
        val next = library.install(image(label, 20))
        assertEquals("${prefix}_${next.digest.take(8)}", next.label)
        assertEquals(next.label, store(false).restore()[next.filename])
    }

    @Test fun legacyDuplicatesStayDistinctAcrossReimportsWithoutRenamingStoredFiles() {
        val library = store(true)
        val first = library.install(image("ink", 10))
        val next = library.install(image("other", 20))
        val folder = directory.resolve("patterns")
        Files.move(
            folder.resolve("${next.digest}_other.png").toPath(),
            folder.resolve("${next.digest}_ink.png").toPath(),
        )
        val originalFiles = folder.list()!!.toSet()
        val labels = store(true).restore()
        val sorted = listOf(first, next).sortedBy { it.digest }
        assertEquals("ink", labels[sorted.first().filename])
        assertEquals("ink_${sorted.last().digest.take(8)}", labels[sorted.last().filename])
        assertEquals(labels[first.filename], library.install(image("copy", 10)).label)
        assertEquals(labels[next.filename], library.install(image("copy", 20)).label)
        assertEquals(originalFiles, folder.list()!!.toSet())
        assertEquals(labels, store(true).restore())
    }
}
