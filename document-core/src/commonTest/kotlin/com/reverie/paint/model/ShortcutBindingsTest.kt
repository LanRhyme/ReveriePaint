// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.*

class ShortcutBindingsTest {
    @Test fun bothHostsAcceptModifierAliasesAndHoldBindings() {
        assertEquals("CTRL+ALT+SHIFT+W", normalizeShortcut("RightShift + Win + W + LeftAlt + LeftCtrl"))
        assertTrue(shortcutKeysOverlap("Space(长按)", "Space"))
        assertTrue(shortcutBindingMatchesKey("Space(长按)", "space"))
        assertFalse(shortcutBindingMatchesKey("Space(长按)", "Ctrl + Space"))
        assertFalse(isShortcutMatch(NO_BINDING, "none"))
        assertFalse(shortcutKeysOverlap("Ctrl+Z", "Ctrl+Shift+Z"))
    }

    @Test fun sharedTextFormatPreservesEmptyOverridesAndFiltersUnknownActions() {
        val text = "#ReveriePaint Shortcuts v1\r\nundo\tLeftCtrl + Z\tCtrl+Z\tW\tQ\r\n" +
            "missing\tA\nredo\t无\nplugin_sc:example\tY"
        val decoded = decodeShortcutScheme(text) { it == "undo" || it == "redo" }
        assertEquals(mapOf("undo" to listOf("LeftCtrl + Z", "W"), "redo" to emptyList()), decoded)
        val encoded = encodeShortcutBindings(decoded)
        assertEquals("#ReveriePaint Shortcuts v1\nredo\nundo\tLeftCtrl + Z\tW", encoded)
        assertEquals(decoded, decodeShortcutScheme(encoded) { true })
        assertTrue(decodeShortcutScheme(null) { true }.isEmpty())
    }
}
