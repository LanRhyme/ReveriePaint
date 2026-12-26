// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.atomicWrite
import com.reverie.paint.model.workspace.Workspace
import com.reverie.paint.model.workspace.WorkspaceCodec
import org.json.JSONException
import org.json.JSONTokener
import java.io.File
import java.io.IOException

/** Read and write the same versioned JSON as Android. The host applies only successful imports. */
internal object DesktopLayouts {
    @Throws(IOException::class)
    fun read(file: File): Workspace {
        val bytes = try {
            if (!file.isFile) throw IOException()
            file.inputStream().use { it.readNBytes(WorkspaceCodec.LIMIT + 1) }
        } catch (error: SecurityException) {
            throw IOException(error)
        }
        if (bytes.size > WorkspaceCodec.LIMIT) throw IOException()
        val json = bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
        val layout = WorkspaceCodec.decode(json) ?: throw IOException()
        // JSONObject accepts a valid prefix. Reject a second object or a damaged trailing payload.
        // Run this only after the codec has checked the nesting depth.
        try {
            val tokens = JSONTokener(json)
            tokens.nextValue()
            if ('\u0000' in json || tokens.nextClean() != '\u0000') throw IOException()
        } catch (error: JSONException) {
            throw IOException(error)
        }
        return layout.forDesktop()
    }

    @Throws(IOException::class)
    fun write(file: File, workspace: Workspace) {
        val desktop = workspace.forDesktop()
        val json = WorkspaceCodec.encode(desktop)
        val bytes = json.encodeToByteArray()
        // Out-of-range floating coordinates must not replace a previously readable file.
        if (bytes.size > WorkspaceCodec.LIMIT || WorkspaceCodec.decode(json) != desktop) throw IOException()
        atomicWrite(file) { it.write(bytes) }
    }
}
