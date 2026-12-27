// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A named stream keeps Android files and desktop classpath resources out of the archive schema. */
class BrushBundleItem(val name: String, val open: () -> InputStream) {
    init {
        require(name.isNotBlank() && name != "." && name != ".." && '/' !in name && '\\' !in name)
    }
}

object BrushBundleArchive {
    const val MIME = "application/x-krita-resourcebundle"
    const val ICON_FOLDER = "META-INF/brush-icons"
    const val CREDITS_PATH = "META-INF/reverie-brushes.json"

    fun fileName(title: String, native: Boolean = false): String {
        val base = title.trim().replace(Regex("(?i)\\.(bundle|${ReverieBrushManifest.EXT})$"), "")
            .map { if (it.isISOControl() || it in "/\\:*?\"<>|") '_' else it }
            .joinToString("").take(80).dropLastWhile { it.isHighSurrogate() }.trim(' ', '.').ifBlank { "bundle" }
        return if (native) "$base.${ReverieBrushManifest.EXT}" else "$base.bundle"
    }

    /** Writes the Krita/OpenDocument layout and optional ReveriePaint settings. Closes [output]. */
    fun write(
        output: OutputStream,
        title: String,
        group: String,
        presets: List<BrushBundleItem>,
        tips: List<BrushBundleItem> = emptyList(),
        patterns: List<BrushBundleItem> = emptyList(),
        previews: Map<String, BrushBundleItem> = emptyMap(),
        author: String = "",
        description: String = "",
        groups: Map<String, String> = emptyMap(),
        credits: ByteArray? = null,
        settings: ByteArray? = null,
        icons: List<BrushBundleItem> = emptyList(),
    ) {
        val mime = if (settings != null) ReverieBrushManifest.MIME else MIME
        val manifest = StringBuilder(
            """<?xml version="1.0" encoding="UTF-8"?>
<manifest:manifest xmlns:manifest="urn:oasis:names:tc:opendocument:xmlns:manifest:1.0" manifest:version="1.2">
  <manifest:file-entry manifest:media-type="$mime" manifest:full-path="/"/>
""",
        )
        ZipOutputStream(output).use { zip ->
            fun entry(path: String, write: () -> Unit) {
                zip.putNextEntry(ZipEntry(path))
                write()
                zip.closeEntry()
            }
            fun resource(folder: String, item: BrushBundleItem, tag: String? = null) {
                val path = "$folder/${item.name}"
                // MD5 is the checksum used by KoResourceBundleManifest for resource lookup.
                val digest = MessageDigest.getInstance("MD5")
                entry(path) {
                    item.open().use { input -> java.security.DigestInputStream(input, digest).copyTo(zip) }
                }
                val checksum = digest.digest().joinToString("") { "%02x".format(it) }
                manifest.append("""  <manifest:file-entry manifest:media-type="$folder" """)
                    .append("""manifest:full-path="${escapeXml(path)}" manifest:md5sum="$checksum"""").append(
                        if (tag == null) "/>\n"
                        else ">\n    <manifest:tags>\n      <manifest:tag>${escapeXml(tag)}</manifest:tag>\n" +
                            "    </manifest:tags>\n  </manifest:file-entry>\n",
                    )
            }

            // OpenDocument requires the mimetype to be the first entry and uncompressed.
            val bytes = mime.toByteArray(Charsets.US_ASCII)
            zip.putNextEntry(ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = bytes.size.toLong()
                compressedSize = bytes.size.toLong()
                crc = CRC32().apply { update(bytes) }.value
            })
            zip.write(bytes)
            zip.closeEntry()
            if (settings != null) entry(ReverieBrushManifest.PATH) { zip.write(settings) }
            val fallback = group.trim().ifEmpty { "General" }
            for (item in presets) {
                val tag = groups[item.name]?.takeIf { it.isNotBlank() } ?: fallback
                resource("paintoppresets", item, tag)
                if (item.name.endsWith(".myb", true)) previews[item.name]?.let { preview ->
                    entry("paintoppresets/${item.name.dropLast(4)}_prev.png") {
                        preview.open().use { it.copyTo(zip) }
                    }
                }
            }
            tips.distinctBy { it.name }.forEach { resource("brushes", it) }
            patterns.distinctBy { it.name }.forEach { resource("patterns", it) }
            presets.firstOrNull { it.name.endsWith(".kpp", true) }?.let { preset ->
                entry("preview.png") { preset.open().use { it.copyTo(zip) } }
            }
            entry("meta.xml") { zip.write(metadata(title, fallback, author, description).toByteArray()) }
            icons.distinctBy { it.name }.forEach { icon ->
                entry("$ICON_FOLDER/${icon.name}") { icon.open().use { it.copyTo(zip) } }
            }
            if (credits != null) entry(CREDITS_PATH) { zip.write(credits) }
            manifest.append("</manifest:manifest>\n")
            entry("META-INF/manifest.xml") { zip.write(manifest.toString().toByteArray()) }
        }
    }

    private fun metadata(title: String, group: String, author: String, description: String): String {
        val escapedAuthor = escapeXml(author.trim().ifBlank { "ReveriePaint" })
        val dateIso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT).format(Date())
        return """<?xml version="1.0" encoding="UTF-8"?>
<meta:meta xmlns:meta="urn:oasis:names:tc:opendocument:xmlns:meta:1.0" xmlns:dc="http://purl.org/dc/elements/1.1/">
 <meta:generator>ReveriePaint</meta:generator>
 <meta:bundle-version>1</meta:bundle-version>
 <dc:author>$escapedAuthor</dc:author>
 <dc:title>${escapeXml(title.trim().ifEmpty { "bundle" })}</dc:title>
 <dc:description>${escapeXml(description.trim())}</dc:description>
 <meta:initial-creator>$escapedAuthor</meta:initial-creator>
 <dc:creator>$escapedAuthor</dc:creator>
 <meta:creation-date>$dateIso</meta:creation-date>
 <meta:dc-date>$dateIso</meta:dc-date>
 <meta:meta-userdefined meta:name="tag" meta:value="${escapeXml(group)}"/>
</meta:meta>
"""
    }

    private fun escapeXml(str: String): String = str.replace("&", "&amp;")
        .replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")
}
