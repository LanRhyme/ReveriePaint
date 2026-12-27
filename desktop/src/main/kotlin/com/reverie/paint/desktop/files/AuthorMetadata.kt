// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.model.AuthorProfile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.metadata.IIOMetadataNode

/** Use the same keywords as ReverieCore::exportPng, with UTF-8 iTXt for multilingual profiles. */
internal fun IIOMetadataNode.addPngCredit(author: AuthorProfile) {
    val contact = listOf(author.website, author.email).map { it.trim() }.filter { it.isNotBlank() }.joinToString(" | ")
    val fields = mapOf(
        "Author" to author.artist, "Artist" to author.artist, "Copyright" to author.copyright.trim(),
        "Organization" to author.organization.trim(), "Contact" to contact, "Software" to "ReveriePaint",
    )
    val text = IIOMetadataNode("iTXt")
    var bytes = 0
    for ((key, value) in fields) {
        if (value.isEmpty()) continue
        bytes += value.toByteArray().size
        if (bytes > 1024 * 1024) fail(FileError.LIMIT)
        text.appendChild(IIOMetadataNode("iTXtEntry").apply {
            setAttribute("keyword", key)
            setAttribute("compressionFlag", "FALSE")
            setAttribute("compressionMethod", "0")
            setAttribute("languageTag", "")
            setAttribute("translatedKeyword", "")
            setAttribute("text", value)
        })
    }
    appendChild(text)
}

/** JPEG exposes only artist and copyright. Exif ASCII cannot represent all names, XMP carries the UTF-8 originals. */
internal fun IIOMetadataNode.addJpegCredit(author: AuthorProfile) {
    val artist = author.artist
    val rights = author.copyright.trim()
    if (artist.isEmpty() && rights.isEmpty()) return
    val markers = getElementsByTagName("markerSequence").item(0) ?: fail(FileError.WRITE)
    fun app1(bytes: ByteArray) {
        if (bytes.size > 65533) fail(FileError.LIMIT)
        markers.insertBefore(IIOMetadataNode("unknown").apply {
            setAttribute("MarkerTag", "225")
            userObject = bytes
        }, markers.firstChild)
    }

    fun xml(text: String): String = text.filter { it >= ' ' || it in "\t\n\r" }
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    val xmp = buildString {
        append("http://ns.adobe.com/xap/1.0/\u0000")
        append("""<x:xmpmeta xmlns:x="adobe:ns:meta/">""")
        append("""<rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">""")
        append("""<rdf:Description rdf:about="" xmlns:dc="http://purl.org/dc/elements/1.1/">""")
        if (artist.isNotEmpty()) {
            append("<dc:creator><rdf:Seq><rdf:li>").append(xml(artist)).append("</rdf:li></rdf:Seq></dc:creator>")
        }
        if (rights.isNotEmpty()) {
            append("""<dc:rights><rdf:Alt><rdf:li xml:lang="x-default">""")
            append(xml(rights)).append("</rdf:li></rdf:Alt></dc:rights>")
        }
        append("</rdf:Description></rdf:RDF></x:xmpmeta>")
    }
    app1(xmp.toByteArray())
    val ascii = listOf(0x013b to artist, 0x8298 to rights).filter { (_, text) ->
        text.isNotEmpty() && text.all { it in ' '..'~' }
    }
    if (ascii.isNotEmpty()) app1(exifCredit(ascii))
}

private fun exifCredit(fields: List<Pair<Int, String>>): ByteArray {
    // Offsets are relative to TIFF immediately after the six-byte APP1 identifier.
    val body = 8 + 2 + 12 * fields.size + 4
    fun length(value: String) = if (value.length < 4) 0 else (value.length + 2) and -2
    val buffer = ByteBuffer.allocate(6 + body + fields.sumOf { length(it.second) }).order(ByteOrder.LITTLE_ENDIAN)
    buffer.put("Exif\u0000\u0000II".toByteArray()).putShort(42).putInt(8).putShort(fields.size.toShort())
    var offset = body
    for ((tag, value) in fields) {
        buffer.putShort(tag.toShort()).putShort(2).putInt(value.length + 1)
        if (value.length < 4) {
            buffer.put(value.padEnd(4, '\u0000').toByteArray())
        } else {
            buffer.putInt(offset)
            buffer.duplicate().position(6 + offset).put(value.toByteArray())
            offset += length(value)
        }
    }
    return buffer.array()
}
