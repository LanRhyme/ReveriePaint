// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
fun MarkdownView(
    markdown: String,
    modifier: Modifier = Modifier,
    allowedLinkSchemes: Set<String>? = null,
) = com.reverie.paint.studio.home.MarkdownView(markdown, modifier, allowedLinkSchemes)
