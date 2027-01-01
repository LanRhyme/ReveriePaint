// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import com.reverie.paint.desktop.DesktopStampRecord.LATEST
import com.reverie.paint.desktop.DesktopStampRecord.RPT1
import com.reverie.paint.desktop.DesktopStampRecord.RPT2
import com.reverie.paint.desktop.DesktopStampRecord.RPT3
import com.reverie.paint.desktop.DesktopStampRecord.RPT4
import com.reverie.paint.desktop.DesktopStampRecord.RPT5
import com.reverie.paint.desktop.DesktopStampRecord.RPT6
import com.reverie.paint.desktop.DesktopStampRecord.RPT7
import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.ImportedTip
import com.reverie.paint.desktop.files.atomicWrite
import com.reverie.paint.desktop.files.fail
import com.reverie.paint.desktop.files.readPipeFile
import com.reverie.paint.desktop.files.readTips
import com.reverie.paint.desktop.files.tipLabel
import com.reverie.paint.model.BrushTipOutline
import com.reverie.paint.studio.StampColor
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampVariation
import com.reverie.paint.studio.StudioStamp
import com.reverie.paint.studio.StudioStamps
import com.reverie.paint.studio.StudioState
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.CheckedOutputStream
import kotlin.math.roundToInt

internal data class StampSource(
    val tip: ImportedTip,
    val preset: StampPreset? = null,
    val scatter: Float = 0f,
    val bothAxes: Boolean = true,
    val pipe: String? = null,
) {
    fun preview(id: String) = StoredTip(
        id, tip.name, tip.width, tip.height, tip.spacing, tip.angle, Mask(tip.mask),
        scatter, bothAxes, preset, pipe,
    ).preview()
}

/** Commit linked masks, textures and the library together. Only publish after every write succeeded. */
internal class PreparedStamps(
    val batch: StampImport, val skipped: Int, private val images: DesktopBrushAssetStore.PresetImages,
    val approximate: Int = 0,
) {
    fun commit(
        assets: DesktopBrushAssets, store: DesktopStampStore, existing: List<StudioStamp>,
    ): (StudioState) -> Unit {
        lateinit var publish: (StudioState) -> Unit
        images.install(assets) { tips, patterns ->
            val install = store.commitImport(existing, batch) ?: fail(FileError.LIMIT)
            publish = { state ->
                state.presets.customMaskTips = state.presets.customMaskTips + tips
                state.presets.customPatterns = state.presets.customPatterns + patterns
                install(state.stamps)
            }
        }
        return publish
    }
}

internal class StampImport private constructor(
    val entries: List<StudioStamp>,
    val masks: Map<String, ByteArray>,
) {
    companion object {
        /** Stop before making previews if the complete selection cannot fit in the stamp library. */
        fun read(files: List<File>, available: Int): PreparedStamps? {
            if (files.isEmpty() || files.size > available) return null
            val tips = mutableListOf<StampSource>()
            val images = DesktopBrushAssetStore.PresetImages()
            for (file in files) {
                if (tips.size == available) return null
                if (file.extension.equals("gih", true)) {
                    tips += images.primaryPipe(file.tipLabel(), readPipeFile(file))
                } else {
                    val decoded = readTips(file)
                    if (tips.size + decoded.size > available) return null
                    decoded.mapTo(tips) { StampSource(it) }
                }
            }
            return PreparedStamps(prepareBrushes(tips), 0, images)
        }

        /** Build previews on the I/O worker. No changes to the library until every entry is ready. */
        fun prepare(tips: List<ImportedTip>) = prepareBrushes(tips.map { StampSource(it) })

        fun prepareBrushes(brushes: List<StampSource>): StampImport {
            val masks = mutableMapOf<String, ByteArray>()
            val items = brushes.map { brush ->
                val id = UUID.randomUUID().toString()
                masks[id] = brush.tip.mask
                brush.preview(id)
            }
            return StampImport(items, masks)
        }
    }
}

/** Only editable values cross from the workbench to the writer. Masks and previews stay with their owners. */
internal data class DesktopTipSettings(
    val name: String,
    val spacing: Float,
    val angle: Float,
    val scatter: Float,
    val scatterBothAxes: Boolean,
    val preset: StampPreset?,
)

internal fun StudioStamp.tipSettings() = DesktopTipSettings(name, spacing, angle, scatter, scatterBothAxes, preset)

internal data class DesktopStampEdits(val generation: Long, val settings: Map<String, DesktopTipSettings>)

/** Masks are immutable brush resources, never a copy of the document or stroke coverage. */
internal class DesktopStampStore(directory: File) {
    private val file = directory.resolve("tips.dat")
    private val lock = directory.resolve("tips.lock")
    private var loaded = emptyList<StoredTip>()
    private var masks = emptyMap<String, ByteArray>()
    // An import commits on the worker before the new library is visible on the UI thread.
    private var committedGeneration = 0L
    private var publishedGeneration = 0L

    fun capture(state: StudioStamps) = DesktopStampEdits(
        publishedGeneration,
        state.items.associate { it.id to it.tipSettings() },
    )

    fun mask(id: String): ByteArray? = masks[id]

    fun export(stamp: StudioStamp): ImportedTip? {
        val bytes = mask(stamp.id) ?: return null
        return ImportedTip(stamp.name, stamp.width, stamp.height, bytes, stamp.spacing, stamp.angle)
    }

    private fun combined(original: List<StudioStamp>, batch: StampImport): List<StudioStamp>? {
        if (batch.entries.isEmpty() || original.size + batch.entries.size > StudioStamps.MAX_STAMPS) return null
        return (original + batch.entries).takeIf(::accepted)
    }

    /** Stage an in-memory library. Interactive file imports use [commitImport] to survive an interrupted session. */
    fun install(state: StudioStamps, batch: StampImport): Boolean {
        val original = state.items
        val combined = combined(original, batch) ?: return false
        val active = original.mapTo(mutableSetOf()) { it.id }
        masks = masks.filterKeys { it in active } + batch.masks
        state.restore(combined, batch.entries.first().id)
        return true
    }

    fun restore(state: StudioStamps) {
        try {
            val entries = read()
            val items = entries.map { it.preview() }
            if (!accepted(items)) return
            loaded = entries
            masks = entries.associate { it.id to it.mask.bytes }
            state.restore(items, null)
        } catch (_: IOException) {
            // Keep the original file. A later save must re-read a complete library first.
        } catch (_: SecurityException) {
            // The rest of the application can still operate without custom tips.
        }
    }

    /** Called by the import worker while the library is busy. Publish on the UI thread only after the write. */
    fun commitImport(original: List<StudioStamp>, batch: StampImport): ((StudioStamps) -> Unit)? {
        val items = combined(original, batch) ?: return null
        return persist(items, batch.entries.first().id, masks + batch.masks)
    }

    /** Save a confirmed removal as one change. Shared textures and secondary tips have their own libraries. */
    fun commitRemoval(
        original: List<StudioStamp>, removed: Set<String>, active: String?,
    ): (StudioStamps) -> Unit {
        val keep = original.filterNot { it.id in removed }
        if (removed.isEmpty() || keep.size + removed.size != original.size) fail(FileError.CHANGED)
        return persist(keep, active?.takeUnless { it in removed }, masks, removed)
    }

    fun save(state: StudioStamps) {
        persist(state.items, state.customId, masks)(state)
    }

    /**
     * Save edits without replacing live UI state. Only explicit library changes and final saves
     * can change membership. A snapshot queued before a commit cannot undo it.
     */
    @Synchronized
    fun saveEdits(snapshot: DesktopStampEdits): Boolean {
        if (snapshot.generation != committedGeneration) return false
        val current = loaded.map { tip ->
            val edit = snapshot.settings[tip.id]
            if (edit == null || edit == tip.settings) tip else tip.copy(
                name = edit.name, spacing = edit.spacing, angle = edit.angle, scatter = edit.scatter,
                scatterBothAxes = edit.scatterBothAxes, preset = edit.preset,
            )
        }
        if (current == loaded) return true
        withLibraryLock(lock) {
            val disk = read()
            val merged = merge(disk, current, null).items
            // A conflict with a deletion or another edit would add an entry and possibly
            // change the active ID. Leave it for the normal merge that can publish both.
            if (merged.size != disk.size) throw IOException("Brush tip changed in a different window")
            if (merged != disk) write(merged)
            // Only advance what this window has seen. Keep unrelated remote edits on disk.
            loaded = current
        }
        return true
    }

    private fun merge(disk: List<StoredTip>, current: List<StoredTip>, selected: String?) = mergeLibrary(
        loaded, disk, current, selected, StudioStamps.MAX_STAMPS,
        StoredTip::id, { entry, id -> entry.copy(id = id) },
    )

    @Synchronized
    private fun persist(
        entries: List<StudioStamp>, selection: String?, coverage: Map<String, ByteArray>,
        removed: Set<String> = emptySet(),
    ): (StudioStamps) -> Unit {
        val current = entries.map { item ->
            val mask = coverage[item.id] ?: throw IOException("Missing brush mask")
            StoredTip(
                item.id, item.name, item.width, item.height, item.spacing, item.angle, Mask(mask),
                item.scatter, item.scatterBothAxes, item.preset, item.pipe,
            )
        }
        if (current == loaded && removed.isEmpty()) return {}
        Files.createDirectories(file.toPath().parent)
        lateinit var publish: (StudioStamps) -> Unit
        withLibraryLock(lock) {
            val disk = read()
            if (removed.isNotEmpty()) {
                // Do not partially apply a batch if another window edited or removed a confirmed tip.
                val expected = loaded.filter { it.id in removed }
                if (expected.size != removed.size || disk.filter { it.id in removed } != expected) {
                    fail(FileError.CHANGED)
                }
            }
            val result = merge(disk, current, selection)
            val items = if (current == result.items) entries else result.items.map { it.preview() }
            if (!accepted(items)) throw IOException("Invalid brush library")
            val nextMasks = result.items.associate { it.id to it.mask.bytes }
            if (result.items != disk) write(result.items)
            val generation = ++committedGeneration
            publish = { state ->
                loaded = result.items
                masks = nextMasks
                publishedGeneration = generation
                state.restore(items, result.selectedId)
            }
        }
        return publish
    }

    private fun accepted(items: List<StudioStamp>): Boolean {
        val checked = StudioStamps()
        checked.restore(items, null)
        return checked.items == items
    }

    private fun read(): List<StoredTip> {
        val input = try {
            Files.newInputStream(file.toPath(), NOFOLLOW_LINKS)
        } catch (_: NoSuchFileException) {
            return emptyList()
        }
        val checksum = CRC32()
        return DataInputStream(CheckedInputStream(input.buffered(), checksum)).use { stream ->
            val version = stream.readInt()
            if (version !in RPT1..LATEST) throw IOException("Unknown brush library")
            val count = stream.readInt()
            if (count !in 0..StudioStamps.MAX_STAMPS) throw IOException("Invalid tip count")
            val entries = List(count) {
                val id = stream.readUTF()
                val name = stream.readUTF()
                val width = stream.readUnsignedShort()
                val height = stream.readUnsignedShort()
                val tip = DesktopStampRecord.read(stream, version, name)
                val pipe = DesktopStampRecord.readPipe(stream, version)
                if (width !in 1..512 || height !in 1..512) throw IOException("Invalid tip size")
                val bytes = ByteArray(width * height)
                stream.readFully(bytes)
                StoredTip(
                    id, name, width, height, tip.spacing, tip.angle, Mask(bytes),
                    tip.scatter, tip.scatterBothAxes, tip.preset, pipe,
                )
            }
            val sum = checksum.value.toInt()
            if (sum != stream.readInt() || stream.read() != -1 || entries.distinctBy { it.id }.size != count) {
                throw IOException("Incomplete brush library")
            }
            entries
        }
    }

    private fun write(entries: List<StoredTip>) {
        atomicWrite(file) { output ->
            val checksum = CRC32()
            val data = DataOutputStream(CheckedOutputStream(output, checksum))
            // Keep libraries using only the original defaults readable by older desktop builds.
            val settingsVersion = entries.maxOfOrNull { it.preset.settingsVersion } ?: RPT6
            val version = when {
                settingsVersion > RPT7 -> settingsVersion
                entries.any { it.pipe != null } -> RPT7
                entries.any { it.preset != null && it.preset.variation.color != StampColor.None } -> RPT6
                entries.any { it.preset?.surface != null } -> RPT5
                entries.any { it.preset != null && it.preset.variation != StampVariation.None } -> RPT4
                entries.any { it.preset != null } -> RPT3
                entries.any { it.scatter != 0f || !it.scatterBothAxes } -> RPT2
                else -> RPT1
            }
            data.writeInt(version)
            data.writeInt(entries.size)
            for (tip in entries) {
                data.writeUTF(tip.id)
                data.writeUTF(tip.name)
                data.writeShort(tip.width)
                data.writeShort(tip.height)
                DesktopStampRecord.write(data, version, tip.settings)
                DesktopStampRecord.writePipe(data, version, tip.pipe)
                data.write(tip.mask.bytes)
            }
            data.writeInt(checksum.value.toInt())
            data.flush()
        }
    }
}

private class Mask(val bytes: ByteArray) {
    override fun equals(other: Any?) = other is Mask && bytes.contentEquals(other.bytes)
    override fun hashCode() = bytes.contentHashCode()
}

private data class StoredTip(
    val id: String, val name: String, val width: Int, val height: Int,
    val spacing: Float, val angle: Float, val mask: Mask,
    val scatter: Float = 0f, val scatterBothAxes: Boolean = true,
    val preset: StampPreset? = null,
    val pipe: String? = null,
) {
    init {
        if (width !in 1..512 || height !in 1..512 || mask.bytes.size != width * height ||
            mask.bytes.none { it != 0.toByte() } || spacing !in StudioStamps.SPACING ||
            angle !in StudioStamps.ANGLE || scatter !in StudioStamps.SCATTER ||
            name.isBlank() || name.length > StudioStamps.MAX_NAME_LENGTH || name.any { it.isISOControl() } ||
            preset?.valid == false || id.isBlank() || id.length > StudioStamps.MAX_ID_LENGTH || id.any { it.isISOControl() }
        ) throw IOException("Invalid brush tip")
    }

    val settings = DesktopTipSettings(name, spacing, angle, scatter, scatterBothAxes, preset)

    fun preview() = StudioStamp(
        id, name, thumbnail(), width, height, spacing, angle,
        outline = lazy { BrushTipOutline.trace(width, height, mask.bytes) },
        scatter = scatter, scatterBothAxes = scatterBothAxes, preset = preset, pipe = pipe,
    )

    private fun thumbnail(): ImageBitmap {
        val scale = minOf(1f, 96f / maxOf(width, height))
        val w = (width * scale).roundToInt().coerceAtLeast(1)
        val h = (height * scale).roundToInt().coerceAtLeast(1)
        val pixels = ByteArray(w * h * 4)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var total = 0
                var count = 0
                for (row in y * height / h until (y + 1) * height / h) {
                    for (col in x * width / w until (x + 1) * width / w) {
                        total += mask.bytes[row * width + col].toInt() and 255
                        count++
                    }
                }
                val offset = (y * w + x) * 4
                val alpha = ((total + count / 2) / count).toByte()
                pixels.fill(alpha, offset, offset + 4)
            }
        }
        val info = ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
        val bitmap = Bitmap()
        if (!bitmap.installPixels(info, pixels, w * 4)) throw IOException("Brush preview failed")
        return bitmap.setImmutable().asComposeImageBitmap()
    }
}
