// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.DesktopInkLayers
import com.reverie.paint.desktop.core.DocumentInfo
import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.core.desktopRasterLimits
import com.reverie.paint.document.JdkProjectXml
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.MAX_MANIFEST_BYTES
import com.reverie.paint.document.ProjectArchiveCodec
import com.reverie.paint.document.ProjectFormatException
import com.reverie.paint.document.ProjectIssue
import com.reverie.paint.document.RasterDocument
import com.reverie.paint.document.RasterFormat
import com.reverie.paint.document.RasterLayer
import com.reverie.paint.document.RasterMetadata
import com.reverie.paint.document.RasterProject
import com.reverie.paint.document.RasterTransfer
import com.reverie.paint.document.RevpImport
import com.reverie.paint.document.canExportKra
import com.reverie.paint.document.canUseRevpBackground
import com.reverie.paint.document.hasLayerPixels
import com.reverie.paint.document.oraMaskPath
import com.reverie.paint.document.ink.InkCodec
import com.reverie.paint.document.ink.InkTransforms
import com.reverie.paint.document.oraInkPath
import com.reverie.paint.document.oraPatternPath
import com.reverie.paint.document.revpInkPath
import com.reverie.paint.document.readEntry
import com.reverie.paint.document.readKra
import com.reverie.paint.document.readPsd
import com.reverie.paint.document.revpLayerIndices
import com.reverie.paint.document.revpMaskIndices
import com.reverie.paint.document.revpFramePath
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.selectionPath
import com.reverie.paint.document.writeKra
import com.reverie.paint.document.writeRevpTiles
import com.reverie.paint.model.AuthorProfile
import com.reverie.paint.model.CompLayer
import com.reverie.paint.model.CompStyle
import com.reverie.paint.model.MAX_CANVAS_DPI
import com.reverie.paint.model.MIN_CANVAS_DPI
import java.awt.image.BufferedImage
import java.awt.image.DataBuffer
import java.awt.image.DataBufferInt
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.imageio.stream.ImageInputStream
import javax.imageio.stream.MemoryCacheImageInputStream

// Checking bounds for previews must not initialize the painting engine.
internal val archiveCodec = ProjectArchiveCodec(desktopRasterLimits, JdkProjectXml)

internal sealed interface OpenResult

internal data class OpenedDocument(
    val writable: Boolean, val metadata: RasterMetadata, val importedClonePixels: Boolean = false,
    val animated: Boolean = false, val finiteCopy: Boolean = false,
) : OpenResult

internal class ProjectTransfer(source: RasterDocument) {
    private val layers = source.layers.toMutableList()
    val document = source.copy(layers = layers)
    val pixels = Array(layers.size) { IntArray(0) }
    val vector = DesktopInkLayers(layers.size)
    val masks = arrayOfNulls<IntArray>(layers.size)
    val selectionMasks = Array(source.selections.size) { ByteArray(0) }

    fun setRevpMask(index: Int, mask: RevpMask) {
        val layer = layers[index]
        layers[index] = layer.copy(node = layer.node.copy(maskDefaultBlack = mask.defaultBlack))
        masks[index] = mask.pixels
    }
}

/**
 * Old desktop snapshots recorded only the host. Preserve the mask as it looked on open.
 * An identified mask omitted from a snapshot is genuinely newer and must stay omitted.
 */
private fun RasterProject.upgradeMaskComps(): RasterProject {
    val book = metadata.layerComps
    if (book.items.isEmpty() || document.layers.none { it.node.hasMask && it.node.maskUuid == null }) return this
    val masks = mutableMapOf<String, LayerNode>()
    val layers = document.layers.map { layer ->
        val node = layer.node
        if (!node.hasMask || node.maskUuid != null || layer.uuid == null) return@map layer
        val identified = node.copy(maskUuid = UUID.randomUUID().toString())
        masks[checkNotNull(layer.uuid)] = identified
        layer.copy(node = identified)
    }
    val items = book.items.map { comp ->
        val states = comp.layers.toMutableMap()
        for ((host, state) in comp.layers) {
            val mask = masks[host] ?: continue
            val style = state.style?.let { CompStyle(mask.maskOpacity, "normal") }
            states[checkNotNull(mask.maskUuid)] = CompLayer(checkNotNull(mask.maskEnabled), style)
        }
        comp.copy(layers = states)
    }
    return copy(document = document.copy(layers = layers), metadata = metadata.copy(layerComps = book.copy(items = items)))
}

private fun decodeProject(file: File, format: RasterFormat) = if (format == RasterFormat.REVP) {
    archiveCodec.openRevp(file).use { zip -> archiveCodec.readRevpImport(zip, allowAnimation = false).decode(zip) }
} else archiveCodec.open(file).use { zip -> decodeProject(zip, format, archiveCodec.readManifest(zip, format)) }

/** Share validation and the final native transaction with PNG projects. Never make a finite copy writable in place. */
private fun RevpImport.decode(zip: ZipFile, checkActive: () -> Unit = {}): Pair<ProjectTransfer, OpenedDocument> {
    val source = tiles ?: return decodeProject(zip, RasterFormat.REVP, project)
    supported(project.document.layers.all { it.blendMode in Core.BLEND_MODES })
    val transfer = source.read(checkActive)
    val copy = project.copy(document = transfer.document).upgradeMaskComps()
    val data = ProjectTransfer(copy.document)
    LayerReader(zip, RasterFormat.REVP, copy).importTiles(transfer, data, checkActive)
    checkActive()
    return data to OpenedDocument(false, copy.metadata, copy.importedClonePixels, finiteCopy = true)
}

private fun decodeProject(zip: ZipFile, format: RasterFormat, source: RasterProject): Pair<ProjectTransfer, OpenedDocument> {
    val project = source.upgradeMaskComps()
    supported(project.document.layers.all { it.blendMode in Core.BLEND_MODES })
    val data = ProjectTransfer(project.document)
    val editable = LayerReader(zip, format, project).read(data)
    return data to OpenedDocument(editable, project.metadata, project.importedClonePixels)
}

/** Desktop animations can reopen for editing or recovery. Only interactive opens can preview Android timelines. */
internal fun openForDisplay(
    version: FileVersion, task: TimelineTask = TimelineTask(), editCopy: TimelineSource? = null,
    recovery: Boolean = false,
): OpenResult = fileIO(FileError.DAMAGED) {
    val file = version.path.toFile()
    if (!file.extension.equals("revp", true)) return@fileIO DocumentFiles.load(file)
    val realFile = version.projectReadPath().toFile()
    checkProjectSize(realFile)
    val source = if (realFile == file) version else FileVersion.observe(realFile)
    if (editCopy != null) {
        if (!editCopy.canEditCopy || source.path != editCopy.version.path) fail(FileError.CHANGED)
        editCopy.version.checkCurrent()
    }
    val decoded = archiveCodec.openRevp(realFile).use { zip ->
        val contents = archiveCodec.readRevpImport(zip)
        val project = contents.project
        val timeline = contents.timeline
        if (recovery && contents.tiles != null) fail(FileError.RECOVERY)
        if (editCopy != null && editCopy.preview.timeline != timeline) fail(FileError.CHANGED)
        if (timeline != null) {
            if (recovery && !project.editable) fail(FileError.RECOVERY)
            if (project.editable || editCopy != null) {
                return@fileIO installAnimation(zip, project.upgradeMaskComps(), timeline, task) {
                    // Even failure while closing the input must leave the previous drawing intact.
                    zip.close()
                    editCopy?.version?.checkCurrent()
                    version.checkCurrent()
                    source.checkCurrent()
                }
            }
            val preview = prepareTimeline(zip, project, timeline, task)
            version.checkCurrent()
            source.checkCurrent()
            return@fileIO TimelineSource(source, preview, project.document.canEdit(timeline))
        }
        contents.decode(zip, task::checkActive)
    }
    version.checkCurrent()
    source.checkCurrent()
    installDecoded(decoded)
}

/** Close the source before replacing the document, so any I/O failure leaves the engine untouched. */
internal fun importProject(file: File, format: RasterFormat): OpenedDocument =
    installDecoded(decodeProject(file, format))

private fun installDecoded(decoded: Pair<ProjectTransfer, OpenedDocument>): OpenedDocument {
    val (data, result) = decoded
    installDocument(data.document, data.pixels, data.masks, data.selectionMasks, data.vector)
    if (result.metadata.pigmentMixing == true) transfer(Core.setPigmentMixing(true))
    return result
}

private fun decodeLayeredImage(file: File) = try {
    val limits = archiveCodec.limits.copy(blendModes = Core.BLEND_MODES.toSet())
    val checkTransfer: (RasterDocument) -> Unit = { checkCanvas(it.width, it.height, it.planeCount) }
    when (file.extension.lowercase()) {
        "psd" -> readPsd(file, limits, checkTransfer)
        "kra" -> ProjectArchiveCodec(limits, JdkProjectXml).readKra(file, checkTransfer)
        else -> fail(FileError.EXTENSION)
    }
} catch (cause: ProjectFormatException) {
    if (cause.issue != ProjectIssue.FEATURES) throw cause
    fail(if (file.extension.equals("kra", ignoreCase = true)) FileError.KRA_FEATURES else FileError.PSD_FEATURES, cause)
}

internal fun importLayeredImage(file: File): Int? {
    val raster = decodeLayeredImage(file)
    installDocument(raster.document, raster.pixels, raster.masks, raster.selectionMasks)
    return raster.dpi
}

/** On the engine worker for backend capabilities. Decode one file without installing its layers. */
internal fun checkGalleryDocument(file: File, task: TimelineTask = TimelineTask()): Unit = fileIO(FileError.DAMAGED) {
    task.checkActive()
    checkDocumentSize(file)
    when (val ext = file.extension.lowercase()) {
        in DocumentFiles.imageExtensions -> readRaster(file).flush()
        "psd", "kra" -> decodeLayeredImage(file)
        "revp" -> archiveCodec.openRevp(file).use { zip ->
            val contents = archiveCodec.readRevpImport(zip)
            val project = contents.project
            val timeline = contents.timeline
            when {
                timeline == null -> contents.decode(zip, task::checkActive)
                project.editable -> verifyAnimation(zip, project, timeline, task)
                else -> {
                    supported(project.document.layers.all { it.blendMode in Core.BLEND_MODES })
                    LayerReader(zip, RasterFormat.REVP, project).verifyPreview(timeline, task)
                }
            }
        }
        else -> {
            val format = RasterFormat.entries.firstOrNull { it.extension == ext } ?: fail(FileError.EXTENSION)
            decodeProject(file, format)
        }
    }
}

private fun installDocument(
    document: RasterDocument, pixels: Array<IntArray>, masks: Array<IntArray?>? = null,
    selectionMasks: Array<ByteArray> = emptyArray(), vector: DesktopInkLayers? = null,
) {
    transfer(Core.replaceDocument(
        document.width, document.height, document.layerInfo(), pixels, document.active, masks,
        document.selections, selectionMasks, vector,
    ))
}

internal fun RasterDocument.layerInfo() = layers.map {
    LayerInfo(
        0, it.name, it.visible, it.opacity, it.locked, it.blendMode, it.alphaLocked, it.node,
        it.isReference, it.isBackground, it.uuid, it.colorLabel,
    )
}

internal fun checkTarget(file: File, format: RasterFormat, allowTimeline: Boolean): RasterMetadata {
    if (allowTimeline && format == RasterFormat.REVP) return checkTimelineTarget(file)
    return archiveCodec.open(file).use { zip ->
        val project = archiveCodec.readManifest(zip, format)
        if (!project.editable || project.document.layers.any { it.blendMode !in Core.BLEND_MODES } ||
            !LayerReader(zip, format, project).read(null)
        ) fail(FileError.SAVE_COPY)
        project.metadata
    }
}

internal class LayerReader(private val zip: ZipFile, private val format: RasterFormat, private val project: RasterProject) {
    private val width = project.document.width
    private val height = project.document.height
    private val revp = format == RasterFormat.REVP

    /** With no transfer target, verify that replacing an existing archive will not destroy unreadable data. */
    fun read(target: ProjectTransfer?, checkActive: () -> Unit = {}): Boolean =
        readLayers(target, checkActive, overwrite = target == null)

    /** Sparse devices store the full raster snapshot in world coordinates, independently of editable sources. */
    fun importTiles(planes: RasterTransfer, target: ProjectTransfer, checkActive: () -> Unit) {
        val dx = -planes.originX
        val dy = -planes.originY
        planes.masks?.copyInto(target.masks)
        planes.selectionMasks.copyInto(target.selectionMasks)
        for ((index, layer) in project.document.layers.withIndex()) {
            checkActive()
            val pixels = planes.pixels[index]
            val node = layer.node
            if (node.vector) readInk(index, target.vector, retain = true, dx = dx, dy = dy)
            target.pixels[index] = when (node.kind) {
                LayerKind.Pattern -> readPattern(index, node, pixels, dx, dy)
                LayerKind.Fill -> {
                    valid(pixels.all { it == node.argument })
                    IntArray(0)
                }
                else -> pixels
            }
        }
    }

    /** Always validate the editable record, including when verifying a save destination. */
    private fun readInk(index: Int, vector: DesktopInkLayers, retain: Boolean, dx: Int = 0, dy: Int = 0) {
        val source = project.sources[index]
        val bytes = source.inlineInk ?: zip.readEntry(source.inkPath ?: fail(FileError.DAMAGED), vector.bytesLeft)
        if (bytes.size > vector.bytesLeft) fail(FileError.LIMIT)
        try {
            val data = if (dx == 0 && dy == 0) bytes else {
                val ink = InkCodec.decode(bytes)
                val shifted = InkTransforms.translate(ink, dx, dy)
                if (shifted === ink) bytes else InkCodec.encode(shifted)
            }
            vector.accept(index, data, retain)
        } catch (bad: IllegalArgumentException) {
            fail(FileError.DAMAGED, bad)
        }
    }

    /** Android previews must validate the whole archive, even though it cannot be overwritten. */
    fun verifyPreview(timeline: RasterTimeline, task: TimelineTask) {
        readLayers(null, task::checkActive, overwrite = false)
        checkFrames(timeline, task = task)
    }

    private fun readLayers(target: ProjectTransfer?, checkActive: () -> Unit, overwrite: Boolean): Boolean {
        val selections = project.selectionSources
        checkCanvas(width, height, project.document.planeCount, if (overwrite) 0 else selections.size)
        var writable = project.editable
        if (project.syntheticPaper) {
            layerInput(RasterFormat.REVP.layerPath(0)).use {
                writable = it.checkPng(width, height, reservedPaper = true) && writable
                supported(decodeLayer(it, 0, 0).all { pixel -> pixel == -1 })
            }
        }
        val layers = project.document.layers
        val vector = target?.vector ?: DesktopInkLayers(layers.size)
        val cloneSources = layers.mapNotNullTo(mutableSetOf()) { layer ->
            layer.node.argument.takeIf { layer.node.kind == LayerKind.Clone }
        }
        // A clone can appear before its source. Decode its source first and keep a reference
        // to the transfer pixels, including when validating an existing save destination.
        val originals = mutableMapOf<Int, IntArray>()
        for (index in cloneSources + layers.indices) {
            checkActive()
            val layer = layers[index]
            val node = layer.node
            val source = project.sources[index]
            if (node.vector) readInk(index, vector, retain = target != null)
            source.maskPath?.let { path ->
                layerInput(path).use { input ->
                    if (revp) {
                        // Android projects are read-only at the manifest level. Even a desktop
                        // manifest cannot authorize replacing a sentinel or a foreign PNG layout.
                        val mask = input.readRevpMask(
                            width, height, source.revpMaskDefaultBlack, legacy = source.legacyRevpMask,
                        )
                        writable = writable && mask.replaceable
                        target?.setRevpMask(index, mask)
                    } else {
                        // A damaged or undersized mask must not hide part of a layer on import.
                        valid(input.checkPng(width, height))
                        val pixels = decodeLayer(input, 0, 0)
                        if (target != null) target.masks[index] = pixels
                    }
                }
            }
            // Groups have no bitmap of their own, but their masks still need decoding and validation.
            if (!format.hasLayerPixels(node)) continue
            layerInput(source.path).use { input ->
                // Desktop-authored REVP files can use a real, locked white layer as Android paper.
                // Verify the declared background even when only checking an overwrite destination.
                val existingPaper = revp && index == 0 && project.editable && !project.syntheticPaper
                writable = input.checkPng(width, height, reservedPaper = existingPaper) && writable
                val visiblePaper = revp && !project.syntheticPaper && index == 0 && layer.visible
                if (target == null && node.paint && !existingPaper && !visiblePaper && index !in cloneSources) {
                    if (overwrite && !writable) return false
                    verifyPixels(input)
                } else {
                    val pixels = decodeLayer(input, source.x, source.y)
                    // A visible REVP background also enables a white projection in ReverieCore.
                    if (existingPaper) {
                        supported(pixels.all { it == -1 })
                    } else if (visiblePaper) {
                        supported(layer.opacity == 255 && pixels.all { it ushr 24 == 255 })
                    }
                    // Reject conflicting PNGs before installing or overwriting a project. The
                    // engine regenerates non-pixel layers exclusively from their node data.
                    when (node.kind) {
                        LayerKind.Paint, LayerKind.PaintedFill, LayerKind.Vector -> {
                            if (index in cloneSources) originals[index] = pixels
                            if (target != null) target.pixels[index] = pixels
                        }
                        // A filter has no paint pixels. Its source is the live lower stack.
                        LayerKind.Adjustment -> valid(pixels.all { it == 0 })
                        LayerKind.Fill -> valid(pixels.all { it == node.argument })
                        LayerKind.Pattern -> {
                            val tile = readPattern(index, node, pixels)
                            if (target != null) target.pixels[index] = tile
                        }
                        LayerKind.Clone -> valid(pixels.contentEquals(originals[node.argument]))
                        LayerKind.Group -> Unit
                    }
                }
            }
        }
        // Decode even on overwrite. Corrupt or empty masks must never be replaced silently.
        val legacyMasks = selections.isNotEmpty() && project.sources.any { it.legacyRevpMask }
        for ((path, slot, layerMask) in selections) {
            checkActive()
            layerInput(path).use { input ->
                val mask = if (layerMask) {
                    writable = false
                    input.readRevpSelection(width, height, legacy = legacyMasks)
                } else {
                    writable = input.checkPng(width, height, selectionMask = true) && writable
                    val raster = readImage(input, true, width, height).raster
                    supported(raster.numBands == 1 && raster.transferType == DataBuffer.TYPE_BYTE)
                    // Android stores coverage as raw bytes. getRGB would apply a gray-to-sRGB conversion.
                    raster.getDataElements(0, 0, width, height, null) as ByteArray
                }
                checkSelectionMask(mask, width * height)
                if (target != null && slot != null) target.selectionMasks[slot] = mask
            }
        }
        return writable
    }

    // A reader without the extension sees the full layer. Reject conflicts before opening or overwriting.
    private fun readPattern(
        index: Int, node: LayerNode, projection: IntArray, dx: Int = 0, dy: Int = 0,
    ): IntArray {
        node.generatorColor?.let { color ->
            valid(projection.all { it == color || (it ushr 24 == 0 && color ushr 24 == 0) })
            return intArrayOf(color)
        }
        val w = node.patternWidth
        val h = node.patternHeight
        val png = if (revp) project.sources[index].patternPng ?: fail(FileError.DAMAGED)
        else zip.readEntry(oraPatternPath(index), w * h * 5 + MAX_MANIFEST_BYTES)
        val original = MemoryCacheImageInputStream(ByteArrayInputStream(png)).use { input ->
            // Android imports can carry RGB or PNG metadata. Never strip it on an in-place save.
            val replaceable = input.checkPng(w, h)
            valid(replaceable || (revp && !project.editable))
            val bitmap = readImage(input, true, w, h)
            valid(bitmap.width == w && bitmap.height == h)
            bitmap.getRGB(0, 0, w, h, null, 0, w)
        }
        val tile = RevpPatternTransform.shifted(node, original, dx, dy)
        for (y in 0 until height) {
            val row = y % h * w
            for (x in 0 until width) valid(projection[y * width + x] == tile[row + x % w])
        }
        return tile
    }

    /** CRCs do not guarantee a decodable IDAT stream. Decode all scanlines but keep one column
     * when there is no need to import or compare pixels. Still reject a nonempty Android sentinel. */
    private fun verifyPixels(input: ImageInputStream) {
        withImageReader(input, true, width, height) { reader, w, h ->
            val sentinel = revp && (w != width || h != height)
            if (sentinel) valid(w == 1 && h == 1)
            val params = reader.defaultReadParam.apply { setSourceSubsampling(w, 1, 0, 0) }
            val column = reader.read(0, params)
            if (sentinel) valid(column.getRGB(0, 0) ushr 24 == 0)
        }
    }

    fun verifyFrame(path: String): Boolean = layerInput(path).use { input ->
        val replaceable = input.checkPng(width, height)
        verifyPixels(input)
        replaceable
    }

    /** Frame devices use the same Android empty-layer sentinel and full-canvas coordinates. */
    fun readFrame(path: String, onLayout: (Boolean) -> Unit = {}): IntArray = layerInput(path).use { input ->
        onLayout(input.checkPng(width, height))
        decodeLayer(input, 0, 0)
    }

    private fun layerInput(name: String): ImageInputStream {
        val png = zip.readEntry(name, width * height * 5 + MAX_MANIFEST_BYTES)
        return MemoryCacheImageInputStream(ByteArrayInputStream(png))
    }

    private fun decodeLayer(input: ImageInputStream, x: Int, y: Int): IntArray {
        val image = readImage(input, true, width - x, height - y)
        // makeSnapshotLayerJob writes a 1x1 transparent PNG for an empty Android layer.
        if (revp && (image.width != width || image.height != height)) {
            valid(image.width == 1 && image.height == 1 && image.getRGB(0, 0) ushr 24 == 0)
        }
        return image.getRGB(0, 0, image.width, image.height, IntArray(width * height), y * width + x, width)
    }
}

private fun DocumentInfo.rasterDocument(): RasterDocument {
    val rows = layers.map {
        RasterLayer(
            it.name, it.visible, it.opacity, it.locked, it.blendMode, it.alphaLocked, it.node,
            it.isReference, it.isBackground, it.uuid, it.colorLabel,
        )
    }
    return RasterDocument(width, height, rows, active, Core.storedSelections())
}

/** The source stays a fixed canvas. A v2 exchange copy is never a Save or recovery destination. */
internal fun exportInfiniteCopy(
    file: File, metadata: RasterMetadata, destination: FileVersion?,
) = fileIO(FileError.WRITE) {
    if (!file.extension.equals("revp", true)) fail(FileError.EXTENSION)
    if (Core.timeline() != null) fail(FileError.ANIMATION_REVP)
    val info = Core.info()
    val doc = info.rasterDocument()
    checkCanvas(doc.width, doc.height, doc.planeCount)
    publishInfiniteCopy(FileVersion.observe(file, destination)) { zip ->
        val image = BufferedImage(doc.width, doc.height, BufferedImage.TYPE_INT_ARGB)
        val argb = (image.raster.dataBuffer as DataBufferInt).data
        archiveCodec.writeRevpTiles(
            zip, doc, metadata, argb,
            readLayer = { index, mask ->
                transfer(Core.readLayer(index, argb, mask))
                if (mask) needsRevpMaskDefault(argb, info.layers[index].node.maskDefaultBlack)
            },
            ink = { Core.readVectorInk(it) ?: fail(FileError.TRANSFER) },
            selection = { Core.storedSelectionMask(it) ?: fail(FileError.TRANSFER) },
            patternPng = { encodedPattern(it, info) },
        )
        transfer(Core.render(argb))
        val preview = image.thumbnail(400)
        zip.setLevel(Deflater.NO_COMPRESSION)
        zip.png(RasterFormat.REVP.preview, preview)
        zip.png(RasterFormat.REVP.thumbnail, preview)
    }
    Unit
}

private fun encodedPattern(index: Int, info: DocumentInfo): ByteArray =
    ByteArrayOutputStream().apply { writePng(this, patternBitmap(index, info)) }.toByteArray()

/** Export on the engine worker. No KRA is ever installed as an in-place save target. */
internal fun exportKra(
    file: File, dpi: Int?, author: AuthorProfile?, destination: FileVersion?,
) = fileIO(FileError.WRITE) {
    checkLayeredTarget(file)
    if (dpi != null && dpi !in MIN_CANVAS_DPI..MAX_CANVAS_DPI) fail(FileError.LIMIT)
    val doc = Core.info().rasterDocument()
    if (!doc.canExportKra()) fail(FileError.KRA_FEATURES)
    checkCanvas(doc.width, doc.height, doc.planeCount)
    val metadata = RasterMetadata(dpi, author = author?.forExport())
    publishKra(FileVersion.observe(file, destination)) { zip ->
        checkLayeredTarget(file)
        val image = BufferedImage(doc.width, doc.height, BufferedImage.TYPE_INT_ARGB)
        val argb = (image.raster.dataBuffer as DataBufferInt).data
        archiveCodec.writeKra(zip, doc, metadata, argb, readSelection = { id ->
            Core.storedSelectionMask(id) ?: fail(FileError.TRANSFER)
        }) { index, mask, pixels ->
            transfer(Core.readLayer(index, pixels, mask))
        }
        transfer(Core.render(argb))
        zip.setLevel(Deflater.NO_COMPRESSION)
        zip.png("mergedimage.png", image)
        zip.png("preview.png", image.thumbnail(400))
    }
    Unit
}

internal fun DocumentInfo.revpMaskDefaults(argb: IntArray, animated: Boolean): Set<Int> = buildSet {
    val issue = if (animated) FileError.ANIMATION_MASK else FileError.REVP_MASK
    for ((index, layer) in layers.withIndex()) {
        if (!layer.node.hasMask) continue
        transfer(Core.readLayer(index, argb, mask = true))
        if (needsRevpMaskDefault(argb, layer.node.maskDefaultBlack, issue)) add(index)
    }
}

/** Returns whether any mask needs desktop metadata to retain its coverage outside the canvas. */
internal fun writeProject(
    zip: ZipOutputStream, format: RasterFormat, info: DocumentInfo, metadata: RasterMetadata,
    timeline: RasterTimeline?,
): Boolean {
    val document = info.rasterDocument()
    val image = BufferedImage(info.width, info.height, BufferedImage.TYPE_INT_ARGB)
    val argb = (image.raster.dataBuffer as DataBufferInt).data
    val revp = format == RasterFormat.REVP
    // The manifest precedes the PNGs. Reuse the transfer buffer for the preflight and
    // read the paper last, since its verified white pixels are used by the first PNG.
    val maskDefaults = if (revp) info.revpMaskDefaults(argb, timeline != null) else emptySet()
    val animatedBase = timeline?.tracks?.any { it.layer == 0 } == true
    val existingPaper = if (revp && !animatedBase && document.canUseRevpBackground()) {
        transfer(Core.readLayer(0, argb))
        argb.all { it == -1 }
    } else false
    try {
        val pattern: (Int) -> ByteArray = { encodedPattern(it, info) }
        if (timeline == null) {
            archiveCodec.writeManifest(zip, format, document, metadata, existingPaper, maskDefaults, pattern)
        } else {
            archiveCodec.writeRevpTimelineManifest(
                zip, document, metadata, timeline, existingPaper, maskDefaults, pattern,
            )
        }
    } catch (cause: ProjectFormatException) {
        // REVP embeds tiles in its bounded XML. ORA streams them separately.
        if (revp && cause.issue == ProjectIssue.LIMIT && document.layers.any { it.node.kind == LayerKind.Pattern }) {
            fail(if (timeline == null) FileError.REVP_LIMIT else FileError.ANIMATION_PATTERN, cause)
        }
        throw cause
    }
    // PNGs are already compressed. Reuse one transfer buffer for all layers.
    zip.setLevel(Deflater.NO_COMPRESSION)
    // An Android adjustment has a row but no PNG. A child mask consumes its own row and PNG.
    val physical = if (revp) document.revpLayerIndices(existingPaper) else null
    val maskRows = if (revp) document.revpMaskIndices(existingPaper) else null
    if (revp && !existingPaper) {
        argb.fill(-1)
        zip.png(format.layerPath(0), image)
    }
    var inkBytesLeft = InkCodec.MAX_BYTES
    for (index in info.layers.indices) {
        val node = info.layers[index].node
        val row = physical?.get(index) ?: index
        if (format.hasLayerPixels(node)) {
            if (index != 0 || !existingPaper) transfer(Core.readLayer(index, argb))
            zip.png(format.layerPath(row), image)
        }
        if (node.vector) {
            val bytes = Core.readVectorInk(index) ?: fail(FileError.TRANSFER)
            if (bytes.size > inkBytesLeft) fail(FileError.LIMIT)
            inkBytesLeft -= bytes.size
            zip.putNextEntry(ZipEntry(if (revp) revpInkPath(row) else oraInkPath(index)))
            zip.write(bytes)
            zip.closeEntry()
        }
        if (!revp && node.kind == LayerKind.Pattern) zip.png(oraPatternPath(index), patternBitmap(index, info))
        if (node.hasMask) {
            transfer(Core.readLayer(index, argb, mask = true))
            // Android panel groups store their crop mask after the child layers.
            zip.png(if (revp) format.layerPath(checkNotNull(maskRows)[index]) else oraMaskPath(index), image)
        }
    }
    if (timeline != null) for (track in timeline.tracks) for (key in track.frames) {
        transfer(Core.readTimelineKey(track.layer, key.time, argb))
        zip.png(document.revpFramePath(existingPaper, track.layer, key.time), image)
    }
    transfer(Core.render(argb))
    zip.png(format.preview, image)
    zip.png(format.thumbnail, image.thumbnail(if (revp) 400 else 256))
    if (document.selections.isNotEmpty()) {
        val gray = BufferedImage(info.width, info.height, BufferedImage.TYPE_BYTE_GRAY)
        document.selections.forEachIndexed { index, selection ->
            val mask = Core.storedSelectionMask(selection.id) ?: fail(FileError.TRANSFER)
            checkSelectionMask(mask, info.width * info.height)
            gray.raster.setDataElements(0, 0, info.width, info.height, mask)
            zip.png(selectionPath(index), gray)
        }
    }
    return maskDefaults.isNotEmpty()
}

private fun checkSelectionMask(mask: ByteArray, area: Int) {
    valid(mask.size == area && mask.any { it != 0.toByte() })
}

internal fun patternBitmap(index: Int, info: DocumentInfo): BufferedImage {
    val node = info.layers[index].node
    val tile = Core.fillLayerPattern(index) ?: fail(FileError.WRITE)
    return patternBitmap(node.patternWidth, node.patternHeight, tile)
}

internal fun patternBitmap(width: Int, height: Int, tile: IntArray): BufferedImage =
    BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB).apply {
        setRGB(0, 0, width, height, tile, 0, width)
    }

private fun ZipOutputStream.png(name: String, image: BufferedImage) {
    putNextEntry(ZipEntry(name))
    writePng(this, image)
    closeEntry()
}
