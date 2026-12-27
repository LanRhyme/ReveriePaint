// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.MarkdownBlock
import java.util.Locale
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class DesktopAboutTest {
    @Test fun bothBundledChangelogsMatchTheApplicationVersionAndUseTheActiveLocale() = runBlocking {
        val english = desktopBundledChangelog(Locale.ENGLISH)
        val chinese = desktopBundledChangelog(Locale.SIMPLIFIED_CHINESE)
        assertNotEquals(english, chinese)
        for (text in listOf(english, chinese)) {
            assertTrue(text.startsWith("## [v$desktopHostVersion]"))
            assertFalse(text.contains("[English](CHANGELOG.md)"))
        }
        assertEquals(english, desktopBundledChangelog(Locale.JAPANESE))
        assertEquals(chinese, desktopBundledChangelog(Locale.TRADITIONAL_CHINESE))
        assertEquals(chinese, desktopBundledChangelog(Locale.forLanguageTag("cat")))
        val parsed = desktopAboutData(Locale.ENGLISH).changelog()
        val first = assertIs<MarkdownBlock.Header>(parsed.first())
        assertEquals(english.lineSequence().first().removePrefix("## "), first.text)
        assertTrue(parsed.any { it is MarkdownBlock.ListItem })
    }
}
