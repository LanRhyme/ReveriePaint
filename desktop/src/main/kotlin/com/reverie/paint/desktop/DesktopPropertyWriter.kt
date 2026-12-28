// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import java.io.OutputStream
import java.io.Writer
import java.util.Properties

/**
 * Properties.store always formats a local timestamp on JDK 17. Avoid loading timezone display
 * names while closing the window, where that lookup has crashed the bundled JVM under Wine.
 * Reader-based settings keep UTF-8. InputStream-based caches need ASCII with Unicode escapes.
 */
internal fun Properties.writeSettings(writer: Writer, asciiOnly: Boolean = false) {
    for (name in stringPropertyNames().sorted()) {
        writer.write(propertyText(name, key = true, asciiOnly))
        writer.write("=")
        writer.write(propertyText(getProperty(name), key = false, asciiOnly))
        writer.write("\n")
    }
}

internal fun Properties.writeSettings(output: OutputStream) {
    val writer = output.bufferedWriter(Charsets.US_ASCII)
    writeSettings(writer, asciiOnly = true)
    writer.flush()
}

private fun propertyText(text: String, key: Boolean, asciiOnly: Boolean) = buildString(text.length) {
    text.forEachIndexed { index, ch ->
        when (ch) {
            '\\' -> append("\\\\")
            '\t' -> append("\\t")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\u000c' -> append("\\f")
            ' ' -> append(if (key || index == 0) "\\ " else " ")
            '=', ':', '#', '!' -> append('\\').append(ch)
            else -> if ((asciiOnly && ch.code !in 32..126) || ch.isSurrogate()) {
                append("\\u").append(ch.code.toString(16).padStart(4, '0'))
            } else {
                append(ch)
            }
        }
    }
}
