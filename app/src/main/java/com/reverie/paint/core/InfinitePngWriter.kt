// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import com.reverie.paint.model.AuthorProfile
import com.reverie.paint.model.InfiniteExportArea
import java.io.OutputStream

/** 顺序编码 ARGB 条带。最大工作区为 8192 × 64，压缩流跨条带连续。 */
internal object InfinitePngWriter {
    const val ROWS = 64

    fun write(
        area: InfiniteExportArea,
        output: OutputStream,
        author: AuthorProfile?,
        readArgb: (top: Int, rows: Int, pixels: IntArray) -> Unit,
    ) {
        require(area.valid)
        val metadata = mutableListOf<PngChunks.NewChunk>()
        if (author != null && author.enabled && author.isNotEmpty()) {
            val name = author.name.trim().ifEmpty { author.nickname.trim() }
            val contact = listOf(author.website.trim(), author.email.trim()).filter { it.isNotEmpty() }
            for ((key, value) in listOf(
                "Author" to name, "Artist" to name, "Copyright" to author.copyright.trim(),
                "Organization" to author.organization.trim(), "Contact" to contact.joinToString(" | "),
                "Software" to "ReveriePaint",
            )) {
                if (value.isNotBlank()) metadata += PngChunks.itxt(key, value)
            }
        }
        PngChunks.writeArgbStrips(output, area.width, area.height, ROWS, metadata) { top, rows, pixels ->
            readArgb(area.y + top, rows, pixels)
        }
    }
}
