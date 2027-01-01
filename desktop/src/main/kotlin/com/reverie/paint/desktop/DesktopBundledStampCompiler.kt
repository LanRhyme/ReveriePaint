// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.DesktopBrushAssetStore.Companion.hash
import com.reverie.paint.desktop.DesktopBrushAssetStore.Companion.normalize
import com.reverie.paint.model.decodeBrushPipe
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Gradle entry point. Only reads bundled assets. A Windows cross build runs this on the Linux JDK. */
internal object DesktopBundledStampCompiler {
    @JvmStatic
    fun main(args: Array<String>) {
        val assets = File(args[0])
        val destination = File(args[1])
        destination.parentFile.mkdirs()
        ZipOutputStream(destination.outputStream().buffered()).use { write(assets, it) }
    }

    private fun write(assets: File, zip: ZipOutputStream) {
        val paths = sortedSetOf<String>()
        val brushes = setOf("png", "gbr", "gih", "svg")
        for (dir in listOf("brushes", "patterns")) {
            val extensions = if (dir == "brushes") brushes else setOf("png", "pat")
            for (file in checkNotNull(assets.resolve(dir).listFiles())) {
                if (file.isFile && file.extension in extensions) paths += "$dir/${file.name}"
            }
        }
        val materials = BundledMaterials()
        val images = DesktopKppImages(paths, { assets.resolve(it).readBytes() }, materials)
        val names = sortedSetOf<String>()
        val candidates = checkNotNull(assets.resolve("paintoppresets").listFiles())
        for (file in candidates.filter { it.extension == "kpp" }.sortedBy { it.name }) {
            try {
                val bytes = file.readBytes()
                val preset = DesktopKppPreset.read(bytes, KppReadBudget()) ?: continue
                val stamp = images.decode(preset, DesktopKppPreset.displayName(file.name))
                check(names.add(file.name))
                zip.entry("paintoppresets/${file.name}", bytes)
                zip.entry("stamps/${file.name}.rpt", stamp.record())
            } catch (failure: Exception) {
                throw IllegalStateException("Cannot prepare pixel preset ${file.name}", failure)
            }
        }
        check(names.isNotEmpty())
        // This old file has only one whole GBR under a four-frame header. Its primary mask is usable,
        // but it must never be offered as an animated mask or copied to another brush as a valid pipe.
        paths.remove("brushes/fairy-dust.gih")
        for (path in paths) zip.entry(path, assets.resolve(path).readBytes())
        for ((name, bytes) in materials.extra) {
            check(paths.add(name))
            zip.entry(name, bytes)
        }
        zip.entry("portable-images.txt", paths.joinToString("\n").encodeToByteArray())
        zip.entry("portable-presets.txt", names.joinToString("\n").encodeToByteArray())
        println("Prepared ${names.size} portable pixel presets with ${paths.size} shared brush assets")
    }

    private fun ZipOutputStream.entry(path: String, bytes: ByteArray) {
        putNextEntry(ZipEntry(path).apply { time = 0 })
        write(bytes)
        closeEntry()
    }

    private fun StampSource.record(): ByteArray {
        val bytes = ByteArrayOutputStream()
        val settings = DesktopTipSettings(tip.name, tip.spacing, tip.angle, scatter, bothAxes, checkNotNull(preset))
        DataOutputStream(bytes).use { stream ->
            val version = when {
                preset.usesComposite -> DesktopStampRecord.RPT8
                pipe != null -> DesktopStampRecord.RPT7
                else -> DesktopStampRecord.RPT6
            }
            stream.writeInt(version)
            stream.writeShort(tip.width)
            stream.writeShort(tip.height)
            DesktopStampRecord.write(stream, version, settings)
            DesktopStampRecord.writePipe(stream, version, pipe)
            stream.write(tip.mask)
        }
        return bytes.toByteArray()
    }

    /** Share existing patterns and tip sequences without installing anything in the user's library. */
    private class BundledMaterials : KppMaterials {
        val extra = sortedMapOf<String, ByteArray>()

        override fun tip(file: KppAsset, name: String): String {
            if (name.endsWith(".gih", true)) checkNotNull(decodeBrushPipe(file.bytes))
            file.path?.let { return it.substringAfter('/') }
            check(name.endsWith(".gih", true))
            return extra("brushes", "Pipe", "gih", file.bytes)
        }

        override fun pattern(file: KppAsset, label: String, image: BufferedImage): String {
            file.path?.let { return it.substringAfter('/') }
            val base = label.filter { it.isLetterOrDigit() || it in "-_ " }.ifEmpty { "Paper" }
            return extra("patterns", base, "png", normalize(image))
        }

        private fun extra(folder: String, base: String, extension: String, bytes: ByteArray): String {
            val name = "$base-${hash(bytes).take(12)}.$extension"
            val previous = extra.put("$folder/$name", bytes)
            check(previous == null || previous.contentEquals(bytes))
            return name
        }
    }
}
