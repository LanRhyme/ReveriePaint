// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.Test
import kotlin.test.assertEquals

class FontFamilyAliasesTest {
    @Test fun historicalIdsResolveToTheSamePresetWithoutRewritingCustomNames() {
        val aliases = mapOf(
            "bundled:lxgw_wenkai" to listOf("霞鹜文楷"),
            "system:serif" to listOf("衬线体", "衬线", "serif", "system:serif_cjk"),
            "system:monospace" to listOf("等宽体", "等宽", "monospace"),
            "system:cursive" to listOf("手写体", "手写", "cursive"),
            "system:sans" to listOf("无衬线体", "黑体", "sans-serif"),
            "system:default" to listOf("系统默认", "default"),
        )
        for ((id, names) in aliases) {
            for (name in names + id) assertEquals(id, textFontId(name))
        }
        for (name in listOf("custom_123", "本地字体", "serif.ttf", "")) assertEquals(name, textFontId(name))
    }
}
