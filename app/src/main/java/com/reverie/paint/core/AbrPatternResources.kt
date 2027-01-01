// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import com.reverie.paint.core.brushstore.BrushDiagnostics
import com.reverie.paint.core.brushstore.ResourceStore
import com.reverie.paint.core.brushstore.ResourceStore.Kind.PATTERN
import com.reverie.paint.document.AbrPatternReader
import java.io.IOException

/** One ABR file may carry several pattern sections. Presets refer to a UUID, never a display name. */
internal class AbrPatternResources(private val store: ResourceStore, private val prefix: String) {
    private val registered = linkedMapOf<String, ResourceStore.Ref>()
    private val ambiguous = mutableSetOf<String>()
    val refs: Map<String, ResourceStore.Ref> get() = registered

    fun register(pattern: AbrPatternReader.Pattern) = bind(pattern.uuid) { name ->
        store.registerPng(PATTERN, name) {
            PngChunks.writeImage(it, pattern.width, pattern.height, 0, pattern.data)
        }
    }

    fun register(pattern: AbrParser.AbrPatternResource) = bind(pattern.uuid) { name ->
        store.register(pattern.pngBytes, PATTERN, name)
    }

    private inline fun bind(id: String, write: (String) -> ResourceStore.Ref) {
        if (id.isBlank() || id in ambiguous) return
        val name = "abr_pat_${prefix}_${id.replace(UNSAFE, "_")}.png"
        val ref = try {
            write(name)
        } catch (e: Exception) {
            if (e !is IOException && e !is IllegalArgumentException && e !is SecurityException) throw e
            BrushDiagnostics.log("abr_pattern_register_failed", "uuid" to id, "err" to e.javaClass.simpleName)
            return
        }
        val previous = registered.put(id, ref)
        if (previous != null && previous != ref) {
            registered.remove(id)
            ambiguous.add(id)
        }
    }

    private companion object {
        val UNSAFE = Regex("""[\\/:*?"<>|\p{Cc}]""")
    }
}
