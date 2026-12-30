// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.backup

import com.reverie.paint.document.MAX_MANIFEST_BYTES
import com.reverie.paint.model.backup.ArtworkArchive.MAX_ARTWORKS
import com.reverie.paint.model.backup.ArtworkArchive.MAX_FILE_BYTES
import com.reverie.paint.model.backup.ArtworkArchive.MAX_TOTAL_BYTES
import com.reverie.paint.model.backup.BackupArchiveCodec.MANIFEST_ENTRY
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.json.JSONObject

class ArtworkArchiveTest {
    private val bytes = ByteArray(111_111) { (it * 17 + 241).toByte() }
    private val project = entry("page.revp")
    private val name = "data/projects/page.revp"

    private fun entry(path: String, body: ByteArray = bytes) = BackupFileEntry(
        path, body.size.toLong(), MessageDigest.getInstance("SHA-256").digest(body).toHexString(),
    )

    private fun manifest(
        projects: List<BackupFileEntry> = listOf(project), autosaves: List<BackupFileEntry> = emptyList(),
    ) = BackupManifest(
        categories = buildList {
            if (projects.isNotEmpty()) add("projects")
            if (autosaves.isNotEmpty()) add("autosave")
        },
        projects = projects, autosaves = autosaves,
        totalFilesBytes = projects.sumOf { it.size } + autosaves.sumOf { it.size },
    )

    private fun archive(test: (File) -> Unit) {
        val file = Files.createTempFile("artwork", ".revpbak").toFile()
        try {
            test(file)
        } finally {
            Files.delete(file.toPath())
        }
    }

    private fun File.zip(entries: List<Pair<String, ByteArray>>) {
        ZipOutputStream(outputStream()).use { zip ->
            for ((path, body) in entries) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(body)
                zip.closeEntry()
            }
        }
    }

    private fun header(manifest: BackupManifest = manifest()) =
        MANIFEST_ENTRY to BackupArchiveCodec.encodeManifest(manifest).encodeToByteArray()

    @Test fun streamsToAndroidInManifestOrderAndPreservesDistinctRoots() = archive { file ->
        val page = project.copy(relativePath = "册一/🎨.REVP")
        val draft = page.copy()
        val expected = manifest(listOf(page), listOf(draft))
        val opened = mutableListOf<BackupFileEntry>()
        val target = object : ByteArrayOutputStream() {
            var closed = false
            override fun close() { closed = true }
        }
        ArtworkArchive.write(target, expected, open = {
            opened.add(it)
            bytes.inputStream()
        })
        assertFalse(target.closed)
        assertTrue(opened[0] === page && opened[1] === draft)
        file.writeBytes(target.toByteArray())
        ZipInputStream(file.inputStream()).use { zip ->
            assertEquals(MANIFEST_ENTRY, zip.nextEntry.name)
            assertEquals(expected, BackupArchiveCodec.decodeManifest(zip.readBytes().decodeToString()))
            for (folder in listOf("projects", "autosave")) {
                assertEquals("data/$folder/册一/🎨.REVP", zip.nextEntry.name)
                assertContentEquals(bytes, zip.readBytes())
            }
            assertNull(zip.nextEntry)
        }
        val found = ArtworkArchive.inspect(file)
        assertEquals(expected, found)
        val roots = mutableListOf<String>()
        ArtworkArchive.extract(file, found, consume = { root, item, input ->
            roots.add(root)
            assertEquals(page, item)
            input.use {
                assertEquals(bytes[0].toInt() and 255, it.read())
                assertContentEquals(bytes.copyOfRange(1, bytes.size), it.readBytes())
                assertEquals(-1, it.read())
                assertEquals(0, it.read(ByteArray(0)))
            }
        })
        assertEquals(listOf("projects", "autosave"), roots)
    }

    @Test fun ignoresAndroidSideDataAndAutosaveHistoryWithoutExtractingIt() = archive { file ->
        val draft = entry("副本.revp", byteArrayOf(8))
        val extra = listOf(
            BackupArchiveCodec.PREFERENCES_ENTRY to """{"example":{"t":"bool","v":true}}""".encodeToByteArray(),
            BackupArchiveCodec.PALETTES_ENTRY to """{"userPalettes":"[]","recentColors":""}""".encodeToByteArray(),
            BackupArchiveCodec.SHORTCUTS_ENTRY to "{}".encodeToByteArray(),
            BackupArchiveCodec.CREATE_PREFS_ENTRY to "{}".encodeToByteArray(),
            "data/autosave_history/old.revp" to bytes,
            "data/autosave_history/snapshots_meta.json" to byteArrayOf(),
            "data/brushes/tips/tip.png" to bytes,
            "data/references/reference_metadata.json" to byteArrayOf(4),
            "data/fonts/user.otf" to bytes,
            "data/3d_models/scene.obj" to bytes,
            "data/timelapse/a/frame.jpg" to bytes,
        )
        val expected = manifest(autosaves = listOf(draft)).copy(
            appVersion = "Android", categories = BackupCategory.entries.map { it.id },
            fileChecksums = mapOf("data/brushes/tips/tip.png" to project.sha256),
            totalFilesBytes = project.size + draft.size + extra.sumOf { it.second.size.toLong() },
            autosaveHistoryCount = 1,
        )
        val originals = listOf("data/autosave/副本.revp" to byteArrayOf(8), name to bytes)
        file.zip(listOf(header(expected)) + extra + originals)
        assertEquals(expected, ArtworkArchive.inspect(file))
        val files = mutableListOf<String>()
        ArtworkArchive.extract(file, expected, consume = { root, item, input ->
            files.add("$root/${item.relativePath}")
            assertContentEquals(if (item == draft) byteArrayOf(8) else bytes, input.readBytes())
        })
        assertEquals(listOf("projects/page.revp", "autosave/副本.revp"), files)
        assertEquals(true, SettingsBackup.read(file).settings["example"])
        assertFailsWith<IllegalArgumentException> {
            ArtworkArchive.write(ByteArrayOutputStream(), expected, open = { error("side data would be lost") })
        }
    }

    @Test fun supportsAutosaveOnlyBackupsAndSkipsEmptyDirectoryRecords() = archive { file ->
        val expected = manifest(emptyList(), listOf(project))
        val folders = listOf("data/", "data/autosave/", "data/autosave/sub/").map { it to byteArrayOf() }
        file.zip(listOf(header(expected)) + folders + listOf("data/autosave/page.revp" to bytes))
        assertEquals(expected, ArtworkArchive.inspect(file))
        val names = mutableListOf<String>()
        ArtworkArchive.extract(file, expected, consume = { root, item, input ->
            names.add("$root/${item.relativePath}")
            assertContentEquals(bytes, input.readBytes())
        })
        assertEquals(listOf("autosave/page.revp"), names)
    }

    @Test fun portablePathsRejectTraversalDeviceNamesAndNormalizationAliases() {
        val unsafe = listOf(
            "", "folder", "x.png", ".revp", "   .revp", "x.revp ", "x.revp.", "/x.revp", "../x.revp",
            "a//x.revp", "a/./x.revp", "a/../x.revp", "x\\y.revp", "C:x.revp", "C:/x.revp", "a.. /x.revp",
            "a./x.revp", "a /x.revp", "a\u0000.revp", "\u007f.revp", "\udc00.revp", "x?.revp", "x*.revp",
            "a<.revp", "a>.revp", "a\".revp", "a|.revp", "a／x.revp", "．．/x.revp", "file：stream.revp",
            "Nul.revp", "CON.revp", "PrN.x.revp", "com9.revp", "Lpt¹.revp", "COM３.revp", "NUL .x.revp",
            "Aux/x.revp", "CONIN$.revp", "CONOUT$.revp", "a/".repeat(32) + "x.revp",
            "a".repeat(251) + ".revp", "絵".repeat(84) + ".revp", ("a".repeat(255) + "/").repeat(4) + "x.revp",
        )
        for (path in unsafe) assertFailsWith<IllegalArgumentException>(path) { ArtworkArchive.pathKey(path) }
        for (path in listOf("LPT10.revp", "Conifer.revp", "Auxiliary/x.revp", "a".repeat(250) + ".revp")) {
            assertTrue(ArtworkArchive.pathKey(path).endsWith(".REVP"))
        }
        for ((left, right) in listOf(
            "x.revp" to "x.revp", "x.revp" to "X.REVP", "café.revp" to "cafe\u0301.revp",
            "Ｍ.revp" to "m.revp", "straße.revp" to "STRASSE.revp", "straße.revp" to "STRAẞE.revp",
            "Album/a.revp" to "album/b.revp",
            "p.revp" to "P.revp/inside.revp", "p.revp/inside.revp" to "p.revp",
        )) {
            val values = listOf(left, right).map { project.copy(relativePath = it) }
            assertFailsWith<IllegalArgumentException>("$left, $right") { ArtworkArchive.validate(manifest(values)) }
        }
    }

    @Test fun fileAndAggregateBudgetsAreCheckedAsLongsAcrossBothRoots() {
        fun entries(count: Int, size: Long) = List(count) { project.copy(relativePath = "$it.revp", size = size) }
        ArtworkArchive.validate(manifest(entries(MAX_ARTWORKS, 1)))
        val large = manifest(entries(2, MAX_FILE_BYTES), entries(2, MAX_FILE_BYTES))
        assertEquals(MAX_TOTAL_BYTES, large.totalFilesBytes)
        ArtworkArchive.validate(large)
        val valid = manifest()
        val invalid = listOf(
            valid.copy(version = 2), valid.copy(createdAt = -1), valid.copy(totalFilesBytes = project.size - 1),
            valid.copy(categories = listOf("autosave")), valid.copy(categories = listOf("projects", "new")),
            valid.copy(categories = listOf("projects", "projects")), valid.copy(fileChecksums = mapOf(name to "x")),
            valid.copy(appVersion = "x".repeat(257)), manifest(emptyList()),
            manifest(entries(MAX_ARTWORKS, 1), entries(1, 1)), manifest(entries(4, MAX_FILE_BYTES), entries(1, 1)),
            manifest(entries(1, 0)), manifest(entries(1, -1)), manifest(entries(1, MAX_FILE_BYTES + 1)),
            manifest(entries(1, Long.MAX_VALUE)),
        ) + listOf("", "abc", "z".repeat(64), "0".repeat(65)).map {
            manifest(listOf(project.copy(sha256 = it)))
        }
        for (bad in invalid) assertFailsWith<IllegalArgumentException> { ArtworkArchive.validate(bad) }
    }

    @Test fun rejectsTooLargeAnEncodedManifestBeforeOpeningInputs() {
        val path = ("a".repeat(240) + "/").repeat(4)
        val entries = List(MAX_ARTWORKS) { project.copy(relativePath = "$path$it.revp") }
        val sink = ByteArrayOutputStream()
        assertFailsWith<IllegalArgumentException> {
            ArtworkArchive.write(sink, manifest(entries), open = { error("unreachable") })
        }
        assertEquals(0, sink.size())
    }

    @Test fun rejectsUndeclaredDuplicateAndInconsistentItemsBeforeConsumingAnyFile() = archive { file ->
        val expected = manifest()
        val page = name to bytes
        val header = header(expected)
        for (items in listOf(
            listOf(page, header), listOf(header), listOf(header, name to byteArrayOf(1)),
            listOf(header, "data/projects/PAGE.revp" to bytes),
            listOf(header, page, "data/projects/unknown.revp" to bytes),
            listOf(header, page, "data/autosave/unknown.revp" to bytes),
            listOf(header, page, "data/PROJECTS/page.revp" to bytes),
            listOf(header, page, "data/projects/../unknown.revp" to bytes),
            listOf(header, page, "data/unknown/other" to bytes),
            listOf(header, page, "data/timelapse/ignored.jpg" to bytes),
            listOf(header, page, "data/projects/sub/" to byteArrayOf(1)),
            listOf(header, page, "data/projects/../" to byteArrayOf()),
        )) {
            file.zip(items)
            assertFails { ArtworkArchive.inspect(file) }
            var touched = false
            assertFails { ArtworkArchive.extract(file, expected, consume = { _, _, _ -> touched = true }) }
            assertFalse(touched)
        }
        file.zip(listOf(header, page, "data/projects/lake.revp" to bytes))
        // Preserve byte offsets while creating duplicate local and central filenames.
        val binary = file.readBytes().toString(Charsets.ISO_8859_1)
        file.writeBytes(binary.replace("data/projects/lake.revp", name).toByteArray(Charsets.ISO_8859_1))
        assertFails { ArtworkArchive.inspect(file) }
    }

    @Test fun rejectsCoercedSizesAmbiguousManifestTypesAndUnboundedJson() = archive { file ->
        val valid = BackupArchiveCodec.encodeManifest(manifest())
        fun modified(edit: JSONObject.() -> Unit) = JSONObject(valid).apply(edit).toString()
        fun page(root: JSONObject) = root.getJSONArray("projects").getJSONObject(0)
        val invalid = listOf(
            modified { put("version", 4_294_967_297L) }, modified { put("version", "1") },
            modified { remove("createdAt") }, modified { put("autosaves", "[]") },
            modified { put("totalFilesBytes", project.size.toString()) },
            modified { page(this).put("size", project.size + .75) },
            modified { page(this).put("size", project.size.toString()) },
            modified { page(this).remove("sha256") }, modified { page(this).put("path", "../page.revp") },
            modified { put("categories", "projects") }, modified { getJSONArray("projects").put(page(this)) },
            valid + "{}", "{" + "\"other\":" + "[".repeat(25) + "]".repeat(25) + "," + valid.drop(1),
            " ".repeat(MAX_MANIFEST_BYTES) + valid,
        )
        for (text in invalid) {
            file.zip(listOf(MANIFEST_ENTRY to text.encodeToByteArray(), name to bytes))
            assertFails { ArtworkArchive.inspect(file) }
        }
        file.zip(listOf(MANIFEST_ENTRY to (byteArrayOf(-128) + valid.encodeToByteArray()), name to bytes))
        assertFails { ArtworkArchive.inspect(file) }
    }

    @Test fun doesNotTrustReplacedManifestsOrIncompleteConsumers() = archive { file ->
        val expected = manifest()
        file.zip(listOf(header(expected), name to bytes))
        var touched = false
        assertFails {
            ArtworkArchive.extract(file, expected.copy(createdAt = expected.createdAt + 1), consume = { _, _, _ ->
                touched = true
            })
        }
        assertFalse(touched)
        assertFails { ArtworkArchive.extract(file, expected, consume = { _, _, input -> input.read() }) }
        ArtworkArchive.extract(file, expected, consume = { _, _, input ->
            assertEquals(project.size, input.skip(project.size + 1))
            assertEquals(-1, input.read())
        })
    }

    @Test fun changedTruncatedAndGrowingInputsFailAndCloseWithoutPublishing() = archive { file ->
        val expected = manifest()
        val altered = bytes.clone().also { it[7]++ }
        for (body in listOf(altered, bytes.copyOf(bytes.size - 1), bytes + byteArrayOf(0))) {
            val source = object : ByteArrayInputStream(body) {
                var closed = false
                override fun close() { closed = true }
            }
            assertFails { ArtworkArchive.write(ByteArrayOutputStream(), expected, open = { source }) }
            assertTrue(source.closed)
            file.zip(listOf(header(expected), name to body))
            assertFails {
                ArtworkArchive.extract(file, expected, consume = { _, _, input -> input.readBytes() })
            }
        }
    }

    private fun File.changeCentralEntry(index: Int, change: (ByteBuffer, Int) -> Unit) {
        val contents = readBytes()
        val buffer = ByteBuffer.wrap(contents).order(LITTLE_ENDIAN)
        var start = buffer.getInt(contents.size - 6)
        repeat(index) {
            start += 46 + buffer.getShort(start + 28) + buffer.getShort(start + 30) + buffer.getShort(start + 32)
        }
        assertEquals(0x02014b50, buffer.getInt(start))
        change(buffer, start)
        writeBytes(contents)
    }

    @Test fun verifiesBothCrcsAndRejectsBodiesThatInflatePastTheirDeclaredSize() = archive { file ->
        val expected = manifest()
        for (index in 0..1) {
            file.zip(listOf(header(expected), name to bytes))
            file.changeCentralEntry(index) { buffer, at ->
                buffer.putInt(at + 16, buffer.getInt(at + 16) xor 1)
            }
            if (index == 0) assertFails { ArtworkArchive.inspect(file) }
            assertFails { ArtworkArchive.extract(file, expected, consume = { _, _, input -> input.readBytes() }) }
        }
        val shorter = manifest(listOf(entry("page.revp", bytes.copyOf(bytes.size - 1))))
        file.zip(listOf(header(shorter), name to bytes))
        file.changeCentralEntry(1) { buffer, at -> buffer.putInt(at + 24, bytes.size - 1) }
        var consumed = 0
        assertFails {
            ArtworkArchive.extract(file, shorter, consume = { _, _, input -> consumed = input.readBytes().size })
        }
        assertTrue(consumed < bytes.size)
    }

    @Test fun rejectsDirectoryCountsAndByteSizesOverTheSharedZipBudget() = archive { file ->
        file.zip(listOf(header(), name to bytes))
        val raw = file.readBytes()
        val end = raw.size - 22
        val binary = ByteBuffer.wrap(raw).order(LITTLE_ENDIAN)
        binary.putShort(end + 10, 16_385)
        file.writeBytes(raw)
        assertFails { ArtworkArchive.inspect(file) }
        binary.putShort(end + 10, 2).putInt(end + 12, MAX_MANIFEST_BYTES + 1)
        file.writeBytes(raw)
        assertFails { ArtworkArchive.inspect(file) }
    }

    @Test fun acceptsOffsetOnlyZip64WithABoundedCentralDirectory() = archive { file ->
        val expected = manifest()
        file.zip(listOf(header(expected), name to bytes))
        val raw = file.readBytes()
        // Simulate the JDK's >4 GiB end records without creating a multi-gigabyte test file.
        val end = raw.size - 22
        val directory = ByteBuffer.wrap(raw).order(LITTLE_ENDIAN)
        val expanded = ByteBuffer.allocate(raw.size + 76).order(LITTLE_ENDIAN)
        expanded.put(raw, 0, end)
        expanded.putInt(0x06064b50).putLong(44).putShort(45).putShort(45)
        expanded.putInt(0).putInt(0).putLong(2).putLong(2)
        expanded.putLong(directory.getInt(end + 12).toLong()).putLong(directory.getInt(end + 16).toLong())
        expanded.putInt(0x07064b50).putInt(0).putLong(end.toLong()).putInt(1)
        directory.putInt(end + 16, -1)
        expanded.put(raw, end, 22)
        file.writeBytes(expanded.array())
        assertEquals(expected, ArtworkArchive.inspect(file))
        ArtworkArchive.extract(file, expected, consume = { _, _, input ->
            assertContentEquals(bytes, input.readBytes())
        })
    }

    @Test fun cancellationChecksRunDuringEachLargeCopyAndPropagateWithoutWrapping() = archive { file ->
        val expected = manifest()
        file.zip(listOf(header(expected), name to bytes))
        assertFailsWith<CancellationException> { ArtworkArchive.inspect(file) { throw CancellationException() } }
        val source = bytes.inputStream()
        assertFailsWith<CancellationException> {
            ArtworkArchive.write(ByteArrayOutputStream(), expected, { source }) {
                if (source.available() != bytes.size) throw CancellationException()
            }
        }
        assertTrue(source.available() in 1 until bytes.size)
        var consumed = 0
        assertFailsWith<CancellationException> {
            ArtworkArchive.extract(file, expected, { _, _, input ->
                val buffer = ByteArray(bytes.size)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    consumed += count
                }
            }) {
                if (consumed > 0) throw CancellationException()
            }
        }
        assertTrue(consumed in 1..32 * 1024)
    }
}
