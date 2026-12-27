// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.BrushNameTranslationTable
import java.io.FileNotFoundException
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopBrushTranslationsTest {
    @Test
    fun packagedTablesTranslateOnlyKnownPresetsAndKeepTheExactFilename() {
        val filename = "Airbrush_linear.kpp"
        val presets = listOf(filename, "My_Brush_2026.kpp", "Another.myb")
        val chinese = mapOf(filename to "喷枪 线性")
        assertEquals(chinese, desktopBrushTranslations(Locale.SIMPLIFIED_CHINESE, presets))
        assertEquals(chinese, desktopBrushTranslations(Locale.TRADITIONAL_CHINESE, presets))
        assertEquals(
            mapOf(filename to "エアブラシ (リニア)"),
            desktopBrushTranslations(Locale.JAPANESE, presets),
        )
        assertTrue(desktopBrushTranslations(Locale.ENGLISH, presets).isEmpty())
        assertTrue(desktopBrushTranslations(Locale.JAPANESE, emptyList()).isEmpty())
    }

    @Test
    fun unreadableAndMalformedTablesFallBackWithoutInventingTranslations() {
        val paths = mutableListOf<String>()
        val tag = BrushNameTranslationTable.localeTag(Locale.forLanguageTag("zh-Hant"))
        val names = BrushNameTranslationTable.load(tag) { path ->
            paths += path
            when (path.substringAfterLast('/')) {
                "zh-rTW.json" -> throw FileNotFoundException(path)
                "zh-rCN.json" -> "{".byteInputStream()
                "zh.json" -> """{"names":{"Brush A":"  A  ","B":false,"C":null}}""".byteInputStream()
                else -> null
            }
        }
        assertEquals(listOf("zh-rTW", "zh-rCN", "zh").map { "i18n/brush_names/$it.json" }, paths)
        assertEquals(mapOf("Brush A" to "A"), names)
        assertEquals("A", BrushNameTranslationTable.lookup(names, "Brush_A.kpp"))
    }
}
