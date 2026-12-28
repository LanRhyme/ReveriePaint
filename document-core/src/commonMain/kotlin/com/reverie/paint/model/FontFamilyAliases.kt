// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

// Legacy projects used display names before stable font IDs were introduced.
fun textFontId(family: String): String = when (family) {
    "霞鹜文楷" -> "bundled:lxgw_wenkai"
    "衬线体", "衬线", "serif", "system:serif_cjk" -> "system:serif"
    "等宽体", "等宽", "monospace" -> "system:monospace"
    "手写体", "手写", "cursive" -> "system:cursive"
    "无衬线体", "黑体", "sans-serif" -> "system:sans"
    "系统默认", "default" -> "system:default"
    else -> family
}
