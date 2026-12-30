// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import com.reverie.paint.desktop.files.ImportedTip
import com.reverie.paint.desktop.files.atomicWrite
import com.reverie.paint.desktop.files.readTips
import com.reverie.paint.model.BrushTipOutline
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
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.CheckedOutputStream
import kotlin.math.roundToInt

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
        fun prepare(tips: List<ImportedTip>): StampImport {
            val masks = mutableMapOf<String, ByteArray>()
            val items = tips.map { tip ->
                val id = UUID.randomUUID().toString()
                val record = StoredTip(id, tip.name, tip.width, tip.height, tip.spacing, tip.angle, Mask(tip.mask))
                masks[id] = tip.mask
                record.preview()
            }
            return StampImport(items, masks)
        }
    }
}

/** Masks are immutable brush resources, never a copy of the document or stroke coverage. */
internal class DesktopStampStore(directory: File) {
    private val file = directory.resolve("tips.dat")
    private val lock = directory.resolve("tips.lock")
    private var loaded = emptyList<StoredTip>()
    private var masks = emptyMap<String, ByteArray>()

    fun mask(id: String): ByteArray? = masks[id]

    fun export(stamp: StudioStamp): ImportedTip? {
        val bytes = mask(stamp.id) ?: return null
        return ImportedTip(stamp.name, stamp.width, stamp.height, bytes, stamp.spacing, stamp.angle)
    }

    fun install(state: StudioStamps, batch: StampImport): Boolean {
        if (batch.entries.isEmpty() || state.items.size + batch.entries.size > StudioStamps.MAX_STAMPS) return false
        val original = state.items
        val combined = original + batch.entries
        if (!accepted(combined)) return false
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

    fun save(state: StudioStamps) {
        val current = state.items.map { item ->
            val mask = masks[item.id] ?: throw IOException("Missing brush mask")
            StoredTip(
                item.id, item.name, item.width, item.height, item.spacing, item.angle, Mask(mask),
                item.scatter, item.scatterBothAxes,
            )
        }
        if (current == loaded) return
        withLibraryLock(lock) {
            val disk = read()
            val result = mergeLibrary(
                loaded, disk, current, state.selectedId, StudioStamps.MAX_STAMPS,
                StoredTip::id, { entry, id -> entry.copy(id = id) },
            )
            val items = if (current == result.items) state.items else result.items.map { it.preview() }
            if (!accepted(items)) throw IOException("Invalid brush library")
            if (result.items != disk) write(result.items)
            loaded = result.items
            masks = loaded.associate { it.id to it.mask.bytes }
            state.restore(items, result.selectedId)
        }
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
            if (version != RPT1 && version != RPT2) throw IOException("Unknown brush library")
            val count = stream.readInt()
            if (count !in 0..StudioStamps.MAX_STAMPS) throw IOException("Invalid tip count")
            val entries = List(count) {
                val id = stream.readUTF()
                val name = stream.readUTF()
                val width = stream.readUnsignedShort()
                val height = stream.readUnsignedShort()
                val spacing = stream.readFloat()
                val angle = stream.readFloat()
                val scatter = if (version == RPT2) stream.readFloat() else 0f
                val bothAxes = if (version == RPT1) true else when (stream.readUnsignedByte()) {
                    0 -> false
                    1 -> true
                    else -> throw IOException("Invalid tip scatter axes")
                }
                if (width !in 1..512 || height !in 1..512) throw IOException("Invalid tip size")
                val bytes = ByteArray(width * height)
                stream.readFully(bytes)
                StoredTip(id, name, width, height, spacing, angle, Mask(bytes), scatter, bothAxes)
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
            val version = if (entries.any { it.scatter != 0f || !it.scatterBothAxes }) RPT2 else RPT1
            data.writeInt(version)
            data.writeInt(entries.size)
            for (tip in entries) {
                data.writeUTF(tip.id)
                data.writeUTF(tip.name)
                data.writeShort(tip.width)
                data.writeShort(tip.height)
                data.writeFloat(tip.spacing)
                data.writeFloat(tip.angle)
                if (version == RPT2) {
                    data.writeFloat(tip.scatter)
                    data.writeBoolean(tip.scatterBothAxes)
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
) {
    init {
        if (width !in 1..512 || height !in 1..512 || mask.bytes.size != width * height ||
            mask.bytes.none { it != 0.toByte() } || spacing !in StudioStamps.SPACING ||
            angle !in StudioStamps.ANGLE || scatter !in StudioStamps.SCATTER ||
            name.isBlank() || name.length > StudioStamps.MAX_NAME_LENGTH || name.any { it.isISOControl() } ||
            id.isBlank() || id.length > StudioStamps.MAX_ID_LENGTH || id.any { it.isISOControl() }
        ) throw IOException("Invalid brush tip")
    }

    fun preview() = StudioStamp(
        id, name, thumbnail(), width, height, spacing, angle,
        outline = lazy { BrushTipOutline.trace(width, height, mask.bytes) },
        scatter = scatter, scatterBothAxes = scatterBothAxes,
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
