// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import java.io.ByteArrayOutputStream
import java.io.StringWriter
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopPropertyWriterTest {
    @Test
    fun writesSortedEntriesWithoutTimeZoneOrDateHeader() {
        val settings = Properties().apply {
            setProperty("z", "C:\\user\\new file.ora")
            setProperty("a", "  ")
        }
        val encoded = StringWriter().also { settings.writeSettings(it) }.toString()
        assertEquals("a=\\  \nz=C\\:\\\\user\\\\new file.ora\n", encoded)
    }

    @Test
    fun bothExistingLoadersRoundTripEscapedKeysValuesAndUnicode() {
        val settings = Properties().apply {
            setProperty("", "")
            setProperty("# !:=\t\n\\", "  \r\nnext=value\u000c\t\u0000\\")
            setProperty("!folder with spaces", "\\u1234\n#ignored")
            setProperty("\u00e9", "\u753b\ud83c\udfa8\ud800")
        }
        val text = StringWriter().also { settings.writeSettings(it) }.toString()
        assertTrue("\u753b" in text)
        assertEquals(settings, Properties().apply { load(text.encodeToByteArray().inputStream().reader()) })
        val bytes = ByteArrayOutputStream().also { settings.writeSettings(it) }.toByteArray()
        assertTrue(bytes.all { it >= 0 })
        assertEquals(settings, Properties().apply { load(bytes.inputStream()) })
    }
}
