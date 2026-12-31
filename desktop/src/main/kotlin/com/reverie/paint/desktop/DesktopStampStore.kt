// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import com.reverie.paint.desktop.files.ImportedTip
import com.reverie.paint.desktop.files.atomicWrite
import com.reverie.paint.desktop.files.readTips
import com.reverie.paint.model.BrushTipOutline
import com.reverie.paint.studio.RasterSurface
import com.reverie.paint.studio.StampColor
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampVariation
import com.reverie.paint.studio.StudioStamp
import com.reverie.paint.studio.StudioStamps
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
import java.util.Properties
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
)

internal class StampImport private constructor(
    val entries: List<StudioStamp>,
    val masks: Map<String, ByteArray>,
) {
    companion object {
        /** Stop before making previews if the complete selection cannot fit in the stamp library. */
        fun read(files: List<File>, available: Int): StampImport? {
            if (files.isEmpty() || files.size > available) return null
            val tips = mutableListOf<ImportedTip>()
            for (file in files) {
                val decoded = readTips(file)
                if (tips.size + decoded.size > available) return null
                tips += decoded
            }
            return prepare(tips)
        }

        /** Build previews on the I/O worker. No changes to the library until every entry is ready. */
        fun prepare(tips: List<ImportedTip>) = prepareBrushes(tips.map { StampSource(it) })

        fun prepareBrushes(brushes: List<StampSource>): StampImport {
            val masks = mutableMapOf<String, ByteArray>()
            val items = brushes.map { (tip, preset, scatter, bothAxes) ->
                val id = UUID.randomUUID().toString()
                val record = StoredTip(
                    id, tip.name, tip.width, tip.height, tip.spacing, tip.angle, Mask(tip.mask),
                    scatter, bothAxes, preset,
                )
                masks[id] = tip.mask
                record.preview()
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
        state.items.associate { tip ->
            tip.id to DesktopTipSettings(
                tip.name, tip.spacing, tip.angle, tip.scatter, tip.scatterBothAxes, tip.preset,
            )
        },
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

    fun save(state: StudioStamps) {
        persist(state.items, state.selectedId, masks)(state)
    }

    /**
     * Save edits without replacing live UI state. Imports and final saves own additions, removals
     * and conflict copies. A queued snapshot from before an import cannot undo that import.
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
    ): (StudioStamps) -> Unit {
        val current = entries.map { item ->
            val mask = coverage[item.id] ?: throw IOException("Missing brush mask")
            StoredTip(
                item.id, item.name, item.width, item.height, item.spacing, item.angle, Mask(mask),
                item.scatter, item.scatterBothAxes, item.preset,
            )
        }
        if (current == loaded) return {}
        Files.createDirectories(file.toPath().parent)
        lateinit var publish: (StudioStamps) -> Unit
        withLibraryLock(lock) {
            val disk = read()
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
            if (version !in RPT1..RPT6) throw IOException("Unknown brush library")
            val count = stream.readInt()
            if (count !in 0..StudioStamps.MAX_STAMPS) throw IOException("Invalid tip count")
            val entries = List(count) {
                val id = stream.readUTF()
                val name = stream.readUTF()
                val width = stream.readUnsignedShort()
                val height = stream.readUnsignedShort()
                val spacing = stream.readFloat()
                val angle = stream.readFloat()
                val scatter = if (version >= RPT2) stream.readFloat() else 0f
                val bothAxes = version == RPT1 || stream.flag()
                val preset = if (version >= RPT3 && stream.flag()) StampPreset(
                    stream.readFloat(), stream.readFloat(), stream.readFloat(),
                    stream.readFloat(), stream.readFloat(), stream.readFloat(),
                    if (version >= RPT4) stream.variation(version) else StampVariation.None,
                    if (version >= RPT5 && stream.flag()) stream.surface() else null,
                ) else null
                if (width !in 1..512 || height !in 1..512) throw IOException("Invalid tip size")
                val bytes = ByteArray(width * height)
                stream.readFully(bytes)
                StoredTip(id, name, width, height, spacing, angle, Mask(bytes), scatter, bothAxes, preset)
            }
            val sum = checksum.value.toInt()
            if (sum != stream.readInt() || stream.read() != -1 || entries.distinctBy { it.id }.size != count) {
                throw IOException("Incomplete brush library")
            }
            entries
        }
    }

    private fun DataInputStream.flag() = when (readUnsignedByte()) {
        0 -> false
        1 -> true
        else -> throw IOException("Invalid tip flag")
    }

    // RPT4 uses fixed-width values inside the optional preset record. Plain tips have no extra payload.
    private fun DataInputStream.variation(version: Int) = StampVariation(
        readFloat(), readFloat(), readFloat(), readFloat(), readFloat(), readFloat(),
        readUnsignedByte(), flag(), flag(), flag(), flag(),
        if (version >= RPT6) {
            StampColor(readFloat(), readFloat(), readFloat(), readFloat(), flag())
        } else StampColor.None,
    )

    private fun DataOutputStream.variation(value: StampVariation, version: Int) {
        writeFloat(value.roundnessMinimum)
        writeFloat(value.sizeJitter)
        writeFloat(value.angleJitter)
        writeFloat(value.roundnessJitter)
        writeFloat(value.opacityJitter)
        writeFloat(value.flowJitter)
        writeByte(value.scatterCount)
        writeBoolean(value.scatterPressure)
        writeBoolean(value.followDirection)
        writeBoolean(value.flipXJitter)
        writeBoolean(value.flipYJitter)
        if (version >= RPT6) with(value.color) {
            writeFloat(hueJitter)
            writeFloat(satJitter)
            writeFloat(valJitter)
            writeFloat(secondaryMix)
            writeBoolean(pressureMix)
        }
    }

    // Reuse the portable surface keys and ranges, but reject unknown or damaged values in the
    // binary library. Preferences can fall back silently. A library must survive a failed read intact.
    private fun RasterSurface.properties() = Properties().apply { storeRasterSurface(this@properties, "") }

    private fun DataInputStream.surface(): RasterSurface {
        val fields = Properties()
        val count = readUnsignedByte()
        if (count !in 1..32) throw IOException("Invalid surface field count")
        repeat(count) {
            val key = readUTF()
            val value = readUTF()
            if (key.length > 32 || value.length > 255 || fields.setProperty(key, value) != null) {
                throw IOException("Invalid surface field")
            }
        }
        val surface = fields.readRasterSurface("")
        if (surface.properties() != fields) throw IOException("Invalid brush surface")
        return surface
    }

    private fun DataOutputStream.surface(value: RasterSurface?) {
        writeBoolean(value != null)
        if (value == null) return
        val fields = value.properties()
        writeByte(fields.size)
        for (key in fields.stringPropertyNames().sorted()) {
            writeUTF(key)
            writeUTF(fields.getProperty(key))
        }
    }

    private fun write(entries: List<StoredTip>) {
        atomicWrite(file) { output ->
            val checksum = CRC32()
            val data = DataOutputStream(CheckedOutputStream(output, checksum))
            // Keep libraries using only the original defaults readable by older desktop builds.
            val version = when {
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
                data.writeFloat(tip.spacing)
                data.writeFloat(tip.angle)
                if (version >= RPT2) {
                    data.writeFloat(tip.scatter)
                    data.writeBoolean(tip.scatterBothAxes)
                }
                if (version >= RPT3) {
                    data.writeBoolean(tip.preset != null)
                    tip.preset?.let {
                        data.writeFloat(it.diameter)
                        data.writeFloat(it.opacity)
                        data.writeFloat(it.flow)
                        data.writeFloat(it.sizeMinimum)
                        data.writeFloat(it.opacityMinimum)
                        data.writeFloat(it.flowMinimum)
                        if (version >= RPT4) data.variation(it.variation, version)
                        if (version >= RPT5) data.surface(it.surface)
                    }
                }
                data.write(tip.mask.bytes)
            }
            data.writeInt(checksum.value.toInt())
            data.flush()
        }
    }

    private companion object {
        const val RPT1 = 0x52505401
        const val RPT2 = 0x52505402 // Scatter amount and axis flag precede each mask.
        const val RPT3 = 0x52505403 // Optional preset defaults and pressure minima.
        const val RPT4 = 0x52505404 // Per-dab shape, transfer and scatter variation.
        const val RPT5 = 0x52505405 // Optional per-preset texture and secondary tip settings.
        const val RPT6 = 0x52505406 // Color dynamics. The actual secondary color is captured at stroke start.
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
        scatter = scatter, scatterBothAxes = scatterBothAxes, preset = preset,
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
