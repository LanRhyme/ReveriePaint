// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core.brushstore

import com.reverie.paint.core.KppHelper
import com.reverie.paint.model.PortableStampRecord
import java.io.File
import java.security.MessageDigest

/**
 * Restore the desktop record only for a byte-identical KPP and its original resources. Android
 * may have assigned new file names on import. Undo those aliases in the staging directory only.
 */
internal class PortableStampExport(
    private val staging: File,
    private val tips: MutableMap<String, File>,
    private val patterns: MutableMap<String, File>,
) {
    private class Preset(val id: String, val file: File, val references: Set<String>)

    private val presets = mutableListOf<Preset>()
    private val keys = mutableMapOf<String, String>()

    fun track(id: String, file: File, tipNames: List<String>, patternFiles: List<File>) {
        val paths = buildSet {
            for (name in tipNames) add("brushes/$name")
            for (pattern in patternFiles) add("patterns/${pattern.name}")
        }
        if (paths.isNotEmpty()) presets += Preset(id, file, paths)
    }

    fun restore(): Map<String, PortableStampRecord> {
        val records = linkedMapOf<String, PortableStampRecord>()
        val needed = mutableSetOf<String>()
        // Resolve after collecting the whole selection. Another preset may still need a local alias,
        // or even use a different image under the original desktop name.
        for (preset in presets) {
            val record = restore(preset)
            if (record != null) records["paintoppresets/${preset.file.name}"] = record
            needed += record?.paths ?: preset.references
        }
        tips.keys.removeAll { "brushes/$it" !in needed }
        patterns.keys.removeAll { "patterns/$it" !in needed }
        return records
    }

    private fun assets(path: String) = if (path.startsWith("patterns/")) patterns else tips

    private fun canonicalPath(path: String): String? {
        keys[path]?.let { return it }
        val file = assets(path)[path.substringAfter('/')] ?: return null
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val folder = path.substringBefore('/')
        val name = PortableStampRecord.resourceKey(folder == "patterns", digest.digest().toHexString(), file.extension)
        return "$folder/$name".also { keys[path] = it }
    }

    private fun restore(preset: Preset): PortableStampRecord? {
        val source = PresetSnapshotStore.source(preset.id) ?: return null
        val record = PortableStampRecord.decode(source.optJSONObject("stamp")) ?: return null
        val file = PresetSnapshotStore.snapshotFile(preset.id) ?: return null
        if (file.length() !in 1L..PortableStampRecord.MAX_PRESET_BYTES.toLong()) return null
        val original = file.readBytes()
        if (PortableStampRecord.hash(original) != record.presetDigest) return null
        val aliases = linkedMapOf<String, String>()
        for (path in preset.references) {
            val target = canonicalPath(path) ?: return null
            if (aliases.put(target, path) != null) return null
        }
        if (aliases.keys != record.paths) return null
        val changes = aliases.filter { (target, path) -> target != path }
        for (target in changes.keys) {
            val name = target.substringAfter('/')
            if (assets(target).keys.any { it.equals(name, true) && it != name }) return null
            if (name in assets(target) && canonicalPath(target) != target) return null
        }
        val expected = if (changes.isEmpty()) original else {
            val renames = changes.entries.associate { (target, path) ->
                target.substringAfter('/') to path.substringAfter('/')
            }
            val xml = KppHelper.readPresetXml(original, stripEmbeddedResources = true) ?: return null
            val raw = BrushImportPipeline.rewriteRefs(xml, renames)
            EffectivePresetBuilder.build(original, "kpp", BrushOverrideStore.Overrides(rawKeys = raw))
        }
        if (preset.file.length() != expected.size.toLong() || !preset.file.readBytes().contentEquals(expected)) {
            return null
        }
        for ((target, path) in changes) {
            val files = assets(target)
            files.getOrPut(target.substringAfter('/')) {
                val copy = File(staging, "portable/$target")
                files.getValue(path.substringAfter('/')).copyTo(copy)
            }
        }
        if (changes.isNotEmpty()) preset.file.writeBytes(original)
        // Original display names can contain characters the desktop writer replaced in the ZIP name.
        if (source.optString("file") == preset.file.name) return record
        val name = preset.file.nameWithoutExtension.filterNot { it.isISOControl() }
            .take(PortableStampRecord.MAX_NAME_LENGTH).dropLastWhile { it.isHighSurrogate() }.trim()
        return record.copy(name = name.ifEmpty { record.name })
    }
}
