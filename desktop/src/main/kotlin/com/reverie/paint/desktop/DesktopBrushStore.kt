// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.atomicWrite
import com.reverie.paint.model.BrushSmoothing
import com.reverie.paint.model.fromProfileJson
import com.reverie.paint.model.toProfileJson
import com.reverie.paint.studio.PresetDynamics
import com.reverie.paint.studio.StudioPreset
import com.reverie.paint.studio.StudioPresetSettings
import com.reverie.paint.studio.StudioPresets
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.util.Properties
import org.json.JSONException
import org.json.JSONObject

/** Use the same profile format and bounds as Android. */
internal fun decodeBrushSmoothing(raw: String?): BrushSmoothing? {
    if (raw.isNullOrBlank() || raw.length > 2048) return null
    return try {
        BrushSmoothing.fromProfileJson(JSONObject(raw))
    } catch (_: JSONException) {
        null
    }
}

/** Brush curves may exceed the window preferences budget. Key overrides by the bundled filename,
 * never by translated display text or by a path supplied by the user. */
internal class DesktopBrushStore(directory: File) {
    private val file = directory.resolve("brushes.properties")
    private val guard = directory.resolve("brushes.lock")
    private var loaded = emptyMap<String, String>()

    fun restore(library: StudioPresets) {
        try {
            loaded = read()
            library.edits.clear()
            loaded.forEach { (name, record) -> decode(name, record)?.let { library.edits[name] = it } }
        } catch (_: IOException) {
            // An unreadable file must also pass read() under the lock before it can be replaced.
        } catch (_: SecurityException) {
            // Keep the default library when the config directory is unavailable.
        }
    }

    fun save(library: StudioPresets) {
        val current = library.edits.mapValues { (_, settings) -> encode(settings) }
        val changed = (current.keys + loaded.keys).filter { current[it] != loaded[it] }
        if (changed.isEmpty()) return
        withLibraryLock(guard) {
            val merged = read().toMutableMap()
            for (name in changed) {
                val value = current[name]
                if (merged[name] != loaded[name] && merged[name] != value) {
                    throw IOException("Brush changed in a different window")
                }
                if (value == null) merged.remove(name) else merged[name] = value
            }
            val data = Properties().apply {
                putAll(merged)
                setProperty("version", "1")
            }
            val text = java.io.StringWriter().also { data.store(it, null) }.toString()
            val bytes = text.encodeToByteArray()
            if (bytes.size > SIZE_LIMIT) throw IOException("Brush settings exceed the size limit")
            atomicWrite(file) { it.write(bytes) }
            loaded = current
        }
    }

    private fun read(): Map<String, String> {
        val bytes = try {
            Files.newInputStream(file.toPath(), NOFOLLOW_LINKS).use { it.readNBytes(SIZE_LIMIT + 1) }
        } catch (_: NoSuchFileException) {
            return emptyMap()
        }
        try {
            require(bytes.size <= SIZE_LIMIT)
            val values = Properties()
            bytes.decodeToString(throwOnInvalidSequence = true).reader().use { values.load(it) }
            require(values.remove("version") == "1")
            return values.stringPropertyNames().associateWith { name ->
                values.getProperty(name).also { require(decode(name, it) != null) }
            }
        } catch (error: IllegalArgumentException) {
            throw IOException("Cannot replace unreadable brush settings", error)
        }
    }

    private fun encode(settings: StudioPresetSettings): String = with(settings.preset) {
        // Preserve the original five-field record when no input overrides are needed. Optional
        // JSON occupies the final column, so commas inside the profile never split a field.
        buildString {
            append(listOf(settings.size, settings.opacity, flow, angle, spacing).joinToString(","))
            if (streamline != 0f || taper != 0f || smoothing != null) {
                append(',').append(streamline).append(',').append(taper)
                smoothing?.let { append(',').append(it.toProfileJson()) }
            }
            append('\n').append(dynamics.encoded)
        }
    }

    private fun decode(name: String, record: String): StudioPresetSettings? {
        if (name.length !in 1..1024 || name.any { it.isISOControl() || it == '/' || it == '\\' }) return null
        if ((!name.endsWith(".kpp") && !name.endsWith(".myb")) || record.length > 33024 + 2048) return null
        val parts = record.substringBefore('\n').split(',', limit = 8)
        if (parts.size != 5 && parts.size !in 7..8) return null
        val (size, opacity, flow, angle, spacing) = parts.take(5).map { it.toFloatOrNull() ?: return null }
        val streamline = if (parts.size == 5) 0f else parts[5].toFloatOrNull() ?: return null
        val taper = if (parts.size == 5) 0f else parts[6].toFloatOrNull() ?: return null
        if (streamline !in 0f..1f || taper !in 0f..1f) return null
        val smoothing = if (parts.size == 8) decodeBrushSmoothing(parts[7]) ?: return null else null
        if (size !in 1f..512f || opacity !in .01f..1f || flow !in 0f..1f || angle !in -180f..180f) return null
        if (spacing != 0f && spacing !in .05f..2f) return null
        val encoded = record.substringAfter('\n', "")
        val dynamics = PresetDynamics.restore(encoded)
        if (dynamics.encoded != encoded) return null
        val preset = StudioPreset(name, flow, angle, spacing, dynamics, streamline, taper, smoothing)
        return StudioPresetSettings(preset, size, opacity)
    }

    companion object {
        private const val SIZE_LIMIT = 12 * 1024 * 1024
    }
}
