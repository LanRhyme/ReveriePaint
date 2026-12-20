/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import com.reverie.paint.model.Tool
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** Only numeric counters and built-in identifiers may go into the system's process summary. */
internal data class ExitSnapshot(
    val sampledAtMs: Long,
    val versionCode: Int,
    val state: State,
    val javaMiB: Int,
    val nativeMiB: Int,
    val localBinders: Int,
    val proxyBinders: Int,
) {
    data class State(
        val page: Page,
        val adpf: RenderPerformanceHints.Status,
        val tool: Tool? = null,
        val width: Int = 0,
        val height: Int = 0,
        val layers: Int = 0,
        val strokes: Int = 0,
        val pending: Int = 0,
        val autoSaving: Boolean = false,
    )

    fun encode(): ByteArray {
        val bytes = ByteArrayOutputStream(MAX_BYTES)
        DataOutputStream(bytes).use { out ->
            out.writeInt(MAGIC)
            out.writeLong(sampledAtMs)
            out.writeInt(versionCode)
            // Store names, not ordinals. The next launch may be a different version.
            out.writeUTF(state.page.name)
            out.writeUTF(state.adpf.name)
            out.writeUTF(state.tool?.id.orEmpty())
            out.writeInt(state.width)
            out.writeInt(state.height)
            out.writeInt(state.layers)
            out.writeInt(state.strokes)
            out.writeInt(state.pending)
            out.writeBoolean(state.autoSaving)
            out.writeInt(javaMiB)
            out.writeInt(nativeMiB)
            out.writeInt(localBinders)
            out.writeInt(proxyBinders)
        }
        check(bytes.size() <= MAX_BYTES)
        return bytes.toByteArray()
    }

    fun describe(exitTimeMs: Long): String = buildString {
        val age = exitTimeMs - sampledAtMs
        append("sampleMs=$sampledAtMs ageMs=${if (age >= 0) age else "unknown"} build=$versionCode")
        append(" page=${state.page} ADPF=${state.adpf}")
        if (state.page == Page.PAINTING) {
            append(" canvas=${state.width}x${state.height} layers=${state.layers}")
            append(" tool=${state.tool?.id ?: "other"} strokes=${state.strokes}")
            append(" pending=${state.pending} autoSaving=${state.autoSaving}")
        }
        append(" javaMiB=$javaMiB nativeMiB=$nativeMiB localBinders=$localBinders proxyBinders=$proxyBinders")
    }

    companion object {
        private const val MAGIC = 0x52504531 // RPE1
        private const val MAX_BYTES = 128

        fun decode(bytes: ByteArray?): ExitSnapshot? {
            if (bytes == null || bytes.size !in 1..MAX_BYTES) return null
            return runCatching {
                val input = DataInputStream(ByteArrayInputStream(bytes))
                if (input.readInt() != MAGIC) return null
                val time = input.readLong()
                val version = input.readInt()
                val state = State(
                    Page.valueOf(input.readUTF()),
                    RenderPerformanceHints.Status.valueOf(input.readUTF()),
                    Tool.fromIdOrNull(input.readUTF()),
                    input.readInt(), input.readInt(), input.readInt(), input.readInt(), input.readInt(),
                    input.readBoolean(),
                )
                val snapshot = ExitSnapshot(
                    time, version, state, input.readInt(), input.readInt(), input.readInt(), input.readInt(),
                )
                snapshot.takeIf { input.available() == 0 && time > 0 && version > 0 }
            }.getOrNull()
        }
    }
}
