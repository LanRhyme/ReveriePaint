// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.document.ink.InkCodec
import java.io.DataInputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

const val MAX_MANIFEST_BYTES = 2 * 1024 * 1024

/** Bounded raster archives. Pixel codecs and engine transactions are supplied by the host. */
class ProjectArchiveCodec(val limits: RasterLimits, internal val xml: ManifestXml) {
    private val baseEntries = limits.maxLayers + 16
    // A layer may have a pattern tile or an ink entry. Tighten this after parsing the declared layer types.
    private val maxEntries = baseEntries + limits.maxLayers + MAX_STORED_SELECTIONS
    private val maxRevpEntries =
        maxEntries + MAX_REVP_KEYFRAMES + RevpTimelineAsset.entries.size + MAX_AUDIO_CLIPS + limits.maxLayers

    fun open(file: File): ZipFile = openBoundedZip(file, maxEntries)

    /** Animation is opt-in. Existing static imports and overwrite checks retain their original limits. */
    fun openRevp(file: File): ZipFile = openBoundedZip(file, maxRevpEntries)

    fun readRevpProject(zip: ZipFile): RevpContents {
        val result = inspectRevp(zip, allowAnimation = true, allowTiles = false)
        return RevpContents(result.project, result.timeline)
    }

    /** Opt in to finite copies of infinite drawings. A gallery can inspect this without inflating any tiles. */
    fun readRevpImport(zip: ZipFile, allowAnimation: Boolean = true): RevpImport =
        inspectRevp(zip, allowAnimation, allowTiles = true)

    private fun inspectRevp(zip: ZipFile, allowAnimation: Boolean, allowTiles: Boolean): RevpImport {
        val format = RasterFormat.REVP
        val files = zip.manifestFiles(format, maxRevpEntries)
        val contents = readRevp(zip, allowAnimation, allowTiles)
        val tiles = contents.paper?.let { RevpTileSource(zip, contents.project, limits, it) }
        val project = validateManifest(zip, format, files, contents.project, contents.timeline, contents.assets, tiles)
        return RevpImport(project, contents.timeline, tiles)
    }

    fun readManifest(zip: ZipFile, format: RasterFormat): RasterProject {
        val files = zip.manifestFiles(format, maxEntries)
        val project = when (format) {
            RasterFormat.REVP -> readRevp(zip, allowAnimation = false).project
            RasterFormat.ORA -> readOra(zip)
        }
        return validateManifest(zip, format, files, project)
    }

    private fun ZipFile.manifestFiles(format: RasterFormat, limit: Int): Set<String> {
        val files = checkedFileNames(limit)
        if (format == RasterFormat.ORA || "mimetype" in files) {
            valid(readEntry("mimetype", 64).decodeToString() == format.mime)
        }
        return files
    }

    private fun validateManifest(
        zip: ZipFile, format: RasterFormat, files: Set<String>, project: RasterProject, timeline: RasterTimeline? = null,
        assets: Set<RevpTimelineAsset> = emptySet(), tiles: RevpTileSource? = null,
    ): RasterProject {
        val hasComments = !zip.comment.isNullOrEmpty() || zip.entries().asSequence().any { !it.comment.isNullOrEmpty() }
        limits.validate(project, format)
        limits.validateComps(project.document, project.metadata.layerComps)
        val selections = project.selectionSources
        val known = mutableSetOf("mimetype", format.preview, format.thumbnail)
        when (format) {
            RasterFormat.REVP -> known.addAll(listOf(RevpManifest.ENTRY, "layers.xml"))
            RasterFormat.ORA -> known.add("stack.xml")
        }
        val paths = project.sources.mapNotNullTo(mutableSetOf()) { it.path.takeIf(String::isNotEmpty) }
        project.sources.mapNotNullTo(paths) { it.maskPath }
        var sidecars = 0
        for (source in project.sources) {
            val path = source.inkPath ?: continue
            valid(paths.add(path))
            val entry = zip.getEntry(path) ?: fail(ProjectIssue.DAMAGED)
            valid(entry.size > 0)
            if (entry.size > InkCodec.MAX_BYTES) fail(ProjectIssue.LIMIT)
            sidecars++
        }
        if (format == RasterFormat.ORA) {
            project.document.layers.forEachIndexed { index, layer ->
                if (layer.node.kind == LayerKind.Pattern) {
                    valid(paths.add(oraPatternPath(index)))
                    sidecars++
                }
            }
        }
        val keys = timeline?.tracks?.sumOf { it.frames.size } ?: 0
        for (asset in assets) valid(paths.add(asset.path))
        val audio = timeline?.audio.orEmpty()
        for (item in audio) valid(paths.add("assets/" + item.clip.name))
        val motion = timeline?.motionAssets(project.document).orEmpty()
        for (name in motion.keys) valid(paths.add("assets/$name"))
        val continuations = tiles?.continuations().orEmpty()
        for (part in continuations) valid(paths.add(part))
        val entryLimit = baseEntries + selections.size + sidecars + keys + assets.size + audio.size + motion.size +
            continuations.size
        if (zip.size() > entryLimit) fail(ProjectIssue.LIMIT)
        if (timeline != null) {
            if (project.editable) valid("mimetype" in files)
            // Check even hidden and out-of-range keys before the host starts a lazy preview.
            val maxBytes = project.document.width.toLong() * project.document.height * 5 + MAX_MANIFEST_BYTES
            for (track in timeline.tracks) for (frame in track.frames) {
                valid(paths.add(frame.path))
                val entry = zip.getEntry(frame.path) ?: fail(ProjectIssue.DAMAGED)
                if (entry.size !in 1L..maxBytes) fail(ProjectIssue.LIMIT)
            }
        }
        if (project.syntheticPaper) paths.add(format.layerPath(0))
        for (source in selections) valid(paths.add(source.path))
        valid(files.containsAll(paths) && paths.none { it in known })
        // Reject undeclared data, including unreferenced masks, tiles or selection payloads.
        supported(files.all { it in paths || it in known })
        // Our writer does not reproduce ZIP comments, which can contain author or license details.
        val metadata = project.metadata.withPanelDefaults(project.document)
        if (!hasComments && metadata === project.metadata) return project
        return project.copy(editable = project.editable && !hasComments, metadata = metadata)
    }

    /** Write MIME, metadata and tree first, then let the host stream the PNGs and vector ink. */
    fun writeManifest(zip: ZipOutputStream, format: RasterFormat, document: RasterDocument, createdTime: Long? = null) =
        writeManifest(zip, format, document, RasterMetadata(createdTime = createdTime))

    /** REVP mask defaults and tile requests use document indices, before inserting any synthetic paper. */
    fun writeManifest(
        zip: ZipOutputStream, format: RasterFormat, document: RasterDocument, metadata: RasterMetadata,
        useExistingPaper: Boolean = false, revpMaskDefaults: Set<Int> = emptySet(),
        patternPng: ((Int) -> ByteArray)? = null,
    ) = writeManifestData(zip, format, document, metadata, useExistingPaper, revpMaskDefaults, patternPng, null)

    /**
     * Emit the complete desktop timeline manifest before the host streams layer snapshots and keys.
     * Each key needs its own PNG at [RasterDocument.revpFramePath], including hidden and clipped keys.
     */
    fun writeRevpTimelineManifest(
        zip: ZipOutputStream, document: RasterDocument, metadata: RasterMetadata, timeline: RasterTimeline,
        useExistingPaper: Boolean = false, revpMaskDefaults: Set<Int> = emptySet(),
        patternPng: ((Int) -> ByteArray)? = null,
    ) = writeManifestData(
        zip, RasterFormat.REVP, document, metadata, useExistingPaper, revpMaskDefaults, patternPng, timeline,
    )

    private fun writeManifestData(
        zip: ZipOutputStream, format: RasterFormat, document: RasterDocument, metadata: RasterMetadata,
        useExistingPaper: Boolean, revpMaskDefaults: Set<Int>, patternPng: ((Int) -> ByteArray)?,
        timeline: RasterTimeline?,
    ) {
        limits.validate(document)
        limits.validateComps(document, metadata.layerComps)
        valid(metadata.view.collapsedGroups.all { document.layers.getOrNull(it)?.node?.group == true })
        valid(revpMaskDefaults.all {
            format == RasterFormat.REVP && document.layers.getOrNull(it)?.node?.hasMask == true
        })
        if (useExistingPaper) valid(format == RasterFormat.REVP && document.canUseRevpBackground())
        if (format == RasterFormat.REVP) {
            supported(document.layers.all { it.node.revpCompatible })
            supported(patternPng != null || document.layers.none { it.node.needsPatternPng })
        }
        val checked = timeline?.forRevpSave(document, useExistingPaper, limits.revpFramePixels)
        val identified = document.withMotionIds(checked)
        val properties = metadata.withPanelDefaults(document)
        zip.writeMimeType(format.mime)
        when (format) {
            RasterFormat.REVP -> writeRevp(
                zip, identified, properties, useExistingPaper, revpMaskDefaults, patternPng, checked,
            )
            RasterFormat.ORA -> writeOra(zip, document, properties)
        }
    }
}

/** OpenRaster, REVP and KRA put a stored, uncompressed MIME entry first. */
internal fun ZipOutputStream.writeMimeType(type: String) {
    val mime = type.encodeToByteArray()
    putNextEntry(ZipEntry("mimetype").apply {
        method = ZipEntry.STORED
        size = mime.size.toLong()
        crc = CRC32().apply { update(mime) }.value
    })
    write(mime)
    closeEntry()
}

/** Check paths and duplicates before any codec looks up an entry by name. */
internal fun ZipFile.checkedFileNames(maxEntries: Int, kra: Boolean = false): Set<String> {
    if (size() > maxEntries) fail(ProjectIssue.LIMIT)
    val files = mutableSetOf<String>()
    for (entry in entries()) {
        if (entry.isDirectory) {
            valid(entry.size == 0L)
            continue
        }
        val name = entry.name
        valid(name.length in 1..256 && '\\' !in name)
        // Only this literal Krita metadata suffix contains a colon. Check the full directory
        // prefix as usual. No archive entry is ever extracted to a filesystem path.
        val checked = if (kra) name.removeSuffix("/annotations/$KRA_PSD_LAYER_STATE") else name
        valid(':' !in checked)
        valid(name.split('/').none { it == "." || it == ".." || it.isEmpty() })
        valid(files.add(name))
    }
    return files
}

/** ZipFile loads the whole central directory before it exposes size(). Bound that allocation first. */
fun openBoundedZip(file: File, maxEntries: Int): ZipFile {
    val endSize = 22 // End of central directory, excluding its variable-length comment.
    val tail = ByteArray(minOf(file.length(), endSize + 65535L).toInt())
    RandomAccessFile(file, "r").use {
        it.seek(it.length() - tail.size)
        it.readFully(tail)
    }
    val record = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)
    val start = (tail.size - endSize downTo 0).firstOrNull { record.getInt(it) == 0x06054b50 }
        ?: fail(ProjectIssue.DAMAGED)
    val count = record.getShort(start + 10).toInt() and 0xffff
    val size = record.getInt(start + 12)
    val comment = record.getShort(start + 20).toInt() and 0xffff
    valid(start + endSize + comment == tail.size)
    if (count > maxEntries || size !in 0..MAX_MANIFEST_BYTES) fail(ProjectIssue.LIMIT)
    return ZipFile(file)
}

/** ZipFile does not verify CRC while reading. Reject longer streams than their declared size as well. */
fun ZipFile.readEntry(name: String, maxBytes: Int = MAX_MANIFEST_BYTES): ByteArray {
    val entry = getEntry(name) ?: fail(ProjectIssue.DAMAGED)
    if (entry.size !in 1L..maxBytes.toLong()) fail(ProjectIssue.LIMIT)
    val bytes = ByteArray(entry.size.toInt())
    DataInputStream(getInputStream(entry)).use {
        it.readFully(bytes)
        valid(it.read() == -1)
    }
    valid(CRC32().apply { update(bytes) }.value == entry.crc)
    return bytes
}

internal fun ZipOutputStream.metadata(name: String, bytes: ByteArray, maxBytes: Int = MAX_MANIFEST_BYTES) {
    if (bytes.size > maxBytes) fail(ProjectIssue.LIMIT)
    putNextEntry(ZipEntry(name))
    write(bytes)
    closeEntry()
}
