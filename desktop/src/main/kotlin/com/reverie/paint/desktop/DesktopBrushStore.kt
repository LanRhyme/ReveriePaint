// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.atomicWrite
import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.BrushPressure
import com.reverie.paint.model.BrushSmoothing
import com.reverie.paint.model.fromProfileJson
import com.reverie.paint.model.toProfileJson
import com.reverie.paint.studio.PresetDynamics
import com.reverie.paint.studio.StudioPreset
import com.reverie.paint.studio.StudioPresetKey
import com.reverie.paint.studio.StudioPresetParameters
import com.reverie.paint.studio.StudioPresetSettings
import com.reverie.paint.studio.StudioPresets
import com.reverie.paint.studio.StudioTool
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

private fun validPresetFilename(name: String) = name.length in 1..1024 &&
    (name.endsWith(".kpp") || name.endsWith(".myb")) &&
    name.none { it.isISOControl() || it == '/' || it == '\\' }

// A slash cannot occur in a legacy preset key. Keep each tool and filename independently mergeable.
private val parameterPrefixes = mapOf(
    StudioTool.Brush to "@brush/",
    StudioTool.Eraser to "@eraser/",
    StudioTool.Smudge to "@smudge/",
)

private fun brushFileVersion(keys: Set<String>) = when {
    keys.any { '/' in it } -> "3"
    BRUSH_CATALOG in keys -> "2"
    else -> "1"
}

private fun StudioPresetParameters.inRange() = size in 1f..512f && opacity in 0f..1f && flow in 0f..1f

private fun decodeParameters(name: String, record: String): Pair<StudioPresetKey, StudioPresetParameters>? {
    if (record.length > 64) return null
    val (tool, prefix) = parameterPrefixes.entries.firstOrNull { name.startsWith(it.value) } ?: return null
    val filename = name.removePrefix(prefix)
    if (!validPresetFilename(filename)) return null
    val parts = record.split(',')
    if (parts.size != 3) return null
    val (size, opacity, flow) = parts.map { it.toFloatOrNull() ?: return null }
    val parameters = StudioPresetParameters(size, opacity, flow)
    if (!parameters.inRange()) return null
    return StudioPresetKey(tool, filename) to parameters
}

/** Brush curves may exceed the window preferences budget. Key overrides by the bundled filename,
 * never by translated display text or by a path supplied by the user. */
internal class DesktopBrushStore(directory: File) {
    private val file = directory.resolve("brushes.properties")
    private val guard = directory.resolve("brushes.lock")
    private var loaded = emptyMap<String, String>()
    internal val legacyParameters: Boolean
        get() = loaded.isNotEmpty() && brushFileVersion(loaded.keys) != "3"

    fun restore(library: StudioPresets) {
        try {
            loaded = read()
            library.catalog = loaded[BRUSH_CATALOG]?.let(::readBrushCatalog) ?: BrushCatalog()
            library.edits.clear()
            library.parameters.clear()
            loaded.forEach { (name, record) ->
                if ('/' in name) {
                    val (key, parameters) = checkNotNull(decodeParameters(name, record))
                    library.parameters[key] = parameters
                } else if (name != BRUSH_CATALOG) {
                    library.edits[name] = checkNotNull(DesktopBrushRecord.decode(name, record))
                }
            }
        } catch (_: IOException) {
            // An unreadable file must also pass read() under the lock before it can be replaced.
        } catch (_: SecurityException) {
            // Keep the default library when the config directory is unavailable.
        }
    }

    /** Active settings and per-preset overrides must share the same lock, even on first launch. */
    fun withBrushLock(update: () -> Unit) = withLibraryLock(guard, update)

    fun save(library: StudioPresets) = withBrushLock {
        saveLocked(library.edits, library.catalog, library.parameters)
    }

    fun saveLocked(
        edits: Map<String, StudioPresetSettings>,
        catalog: BrushCatalog,
        parameters: Map<StudioPresetKey, StudioPresetParameters>,
    ) {
        val current = edits.mapValuesTo(mutableMapOf()) { (name, settings) ->
            if (!validPresetFilename(name)) throw IOException("Invalid brush filename")
            DesktopBrushRecord.encode(settings)
        }
        for ((key, value) in parameters) {
            val prefix = parameterPrefixes[key.tool] ?: throw IOException("Invalid brush tool")
            if (!validPresetFilename(key.filename) || !value.inRange()) throw IOException("Invalid brush parameters")
            current[prefix + key.filename] = "${value.size},${value.opacity},${value.flow}"
        }
        if (catalog != BrushCatalog()) {
            val metadata = catalog.toCatalogJson()
            if (readBrushCatalog(metadata) != catalog) throw IOException("Invalid brush catalog")
            current[BRUSH_CATALOG] = metadata
        }
        val changed = (current.keys + loaded.keys).filter { current[it] != loaded[it] }
        if (changed.isEmpty()) return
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
            setProperty("version", brushFileVersion(merged.keys))
        }
        val text = java.io.StringWriter().also { data.writeSettings(it) }.toString()
        val bytes = text.encodeToByteArray()
        if (bytes.size > SIZE_LIMIT) throw IOException("Brush settings exceed the size limit")
        atomicWrite(file) { it.write(bytes) }
        loaded = current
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
            val version = values.remove("version")
            val keys = values.stringPropertyNames()
            require(version == brushFileVersion(keys))
            return keys.associateWith { name ->
                values.getProperty(name).also {
                    when {
                        name == BRUSH_CATALOG -> require(readBrushCatalog(it) != null)
                        '/' in name -> require(decodeParameters(name, it) != null)
                        else -> require(DesktopBrushRecord.decode(name, it) != null)
                    }
                }
            }
        } catch (error: IllegalArgumentException) {
            throw IOException("Cannot replace unreadable brush settings", error)
        }
    }

    companion object {
        private const val SIZE_LIMIT = 12 * 1024 * 1024
    }
}

/** The archive and the local store accept precisely the same bounded override records. */
internal object DesktopBrushRecord {
    private const val PRESSURE = "pressure="

    fun encode(settings: StudioPresetSettings): String = with(settings.preset) {
        // Preserve the original five-field record when no input overrides are needed. Optional
        // JSON occupies the final column, so commas inside the profile never split a field.
        buildString {
            pressure?.let {
                append(PRESSURE).append(it.enabled).append(',').append(it.curve).append('\n')
            }
            append(listOf(settings.size, settings.opacity, flow, angle, spacing).joinToString(","))
            if (streamline != 0f || taper != 0f || smoothing != null) {
                append(',').append(streamline).append(',').append(taper)
                smoothing?.let { append(',').append(it.toProfileJson()) }
            }
            append('\n').append(dynamics.encoded)
        }
    }

    fun decode(name: String, record: String): StudioPresetSettings? {
        if (!validPresetFilename(name) || record.length > 33024 + 2048) return null
        val pressure = if (record.startsWith(PRESSURE)) {
            val header = record.substringBefore('\n').removePrefix(PRESSURE)
            val enabled = header.substringBefore(',').toBooleanStrictOrNull() ?: return null
            val curve = header.substringAfter(',').toIntOrNull()?.takeIf { it in 0..3 } ?: return null
            BrushPressure(enabled, curve)
        } else null
        val body = if (pressure == null) record else record.substringAfter('\n', "")
        val parts = body.substringBefore('\n').split(',', limit = 8)
        if (parts.size != 5 && parts.size !in 7..8) return null
        val (size, opacity, flow, angle, spacing) = parts.take(5).map { it.toFloatOrNull() ?: return null }
        val streamline = if (parts.size == 5) 0f else parts[5].toFloatOrNull() ?: return null
        val taper = if (parts.size == 5) 0f else parts[6].toFloatOrNull() ?: return null
        if (streamline !in 0f..1f || taper !in 0f..1f) return null
        val smoothing = if (parts.size == 8) decodeBrushSmoothing(parts[7]) ?: return null else null
        if (size !in 1f..512f || opacity !in 0f..1f || flow !in 0f..1f || angle !in -180f..180f) return null
        if (spacing != 0f && spacing !in .02f..3f) return null
        val encoded = body.substringAfter('\n', "")
        val dynamics = PresetDynamics.restore(encoded)
        if (dynamics.encoded != encoded) return null
        val preset = StudioPreset(name, flow, angle, spacing, dynamics, streamline, taper, smoothing, pressure)
        return StudioPresetSettings(preset, size, opacity)
    }
}
