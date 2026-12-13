/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.components

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.InlinePart
import com.reverie.paint.model.InlineStyleType
import com.reverie.paint.model.MarkdownBlock
import com.reverie.paint.model.MarkdownParser
import com.reverie.paint.ui.theme.Theme
import java.util.Locale

@Composable
fun MarkdownView(
    markdown: String,
    modifier: Modifier = Modifier,
    allowedLinkSchemes: Set<String>? = null,
) {
    val colors = Theme.current
    val blocks = remember(markdown) { MarkdownParser.parse(markdown) }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Header -> {
                    MarkdownHeader(block)
                }
                is MarkdownBlock.ListItem -> {
                    MarkdownListItem(block, allowedLinkSchemes = allowedLinkSchemes)
                }
                is MarkdownBlock.BlockQuote -> {
                    MarkdownBlockQuote(block, allowedLinkSchemes = allowedLinkSchemes)
                }
                is MarkdownBlock.CodeBlock -> {
                    MarkdownCodeBlock(block)
                }
                is MarkdownBlock.HorizontalRule -> {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        color = colors.subText.copy(alpha = 0.2f),
                        thickness = 1.dp,
                    )
                }
                is MarkdownBlock.Paragraph -> {
                    MarkdownRichText(
                        text = block.text,
                        modifier = Modifier.fillMaxWidth(),
                        allowedLinkSchemes = allowedLinkSchemes,
                    )
                }
            }
        }
    }
}

@Composable
private fun MarkdownHeader(block: MarkdownBlock.Header) {
    val colors = Theme.current
    when (block.level) {
        1 -> {
            Text(
                text = block.text,
                color = colors.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
            )
        }
        2 -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(Theme.corners.xs))
                        .background(colors.accent.copy(alpha = 0.16f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = block.text,
                        color = colors.accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        3 -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(13.dp)
                        .clip(RoundedCornerShape(Theme.corners.xs))
                        .background(colors.accent),
                )
                Text(
                    text = block.text,
                    color = colors.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        else -> {
            Text(
                text = block.text,
                color = colors.text.copy(alpha = 0.9f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun MarkdownListItem(
    block: MarkdownBlock.ListItem,
    allowedLinkSchemes: Set<String>? = null,
) {
    val colors = Theme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = (block.indent * 12).dp, top = 1.dp, bottom = 1.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (block.ordered) {
            Text(
                text = "${block.number ?: 1}.",
                color = colors.subText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .widthIn(min = 16.dp)
                    .padding(top = 1.dp),
            )
        } else {
            Box(
                modifier = Modifier
                    .padding(top = 6.5.dp, end = 8.dp)
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(colors.accent),
            )
        }

        MarkdownRichText(
            text = block.text,
            modifier = Modifier.weight(1f, fill = false),
            allowedLinkSchemes = allowedLinkSchemes,
        )
    }
}

@Composable
private fun MarkdownBlockQuote(
    block: MarkdownBlock.BlockQuote,
    allowedLinkSchemes: Set<String>? = null,
) {
    val colors = Theme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(18.dp)
                .clip(RoundedCornerShape(Theme.corners.xs))
                .background(colors.subText.copy(alpha = 0.45f)),
        )
        Spacer(Modifier.width(8.dp))
        MarkdownRichText(
            text = block.text,
            fontStyle = FontStyle.Italic,
            modifier = Modifier.fillMaxWidth(),
            allowedLinkSchemes = allowedLinkSchemes,
        )
    }
}

@Composable
private fun MarkdownCodeBlock(block: MarkdownBlock.CodeBlock) {
    val colors = Theme.current
    val hScroll = rememberScrollState()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Theme.corners.sm))
            .background(colors.panel.copy(alpha = 0.7f))
            .padding(8.dp),
    ) {
        Text(
            text = block.code,
            color = colors.text.copy(alpha = 0.88f),
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            modifier = Modifier.horizontalScroll(hScroll),
        )
    }
}

private fun isLinkAllowed(url: String?, allowedLinkSchemes: Set<String>?): Boolean {
    val raw = url?.trim()
    if (raw.isNullOrEmpty()) return false
    if (allowedLinkSchemes == null) return true
    val scheme = Uri.parse(raw).scheme?.lowercase(Locale.ROOT) ?: return false
    return allowedLinkSchemes.any { it.equals(scheme, ignoreCase = true) }
}

@Composable
private fun MarkdownRichText(
    text: String,
    modifier: Modifier = Modifier,
    fontStyle: FontStyle = FontStyle.Normal,
    allowedLinkSchemes: Set<String>? = null,
) {
    val colors = Theme.current
    val parts = remember(text) { MarkdownParser.parseInline(text) }

    val linkStyles = remember(colors) {
        TextLinkStyles(
            style = SpanStyle(
                color = colors.accent,
                textDecoration = TextDecoration.Underline,
                fontWeight = FontWeight.Medium,
            )
        )
    }

    val annotatedString = remember(parts, colors, allowedLinkSchemes) {
        buildAnnotatedString {
            parts.forEach { part ->
                when (part.type) {
                    InlineStyleType.BOLD -> {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = colors.text)) {
                            append(part.text)
                        }
                    }
                    InlineStyleType.ITALIC -> {
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                            append(part.text)
                        }
                    }
                    InlineStyleType.BOLD_ITALIC -> {
                        withStyle(
                            SpanStyle(
                                fontWeight = FontWeight.Bold,
                                fontStyle = FontStyle.Italic,
                                color = colors.text,
                            )
                        ) {
                            append(part.text)
                        }
                    }
                    InlineStyleType.CODE -> {
                        withStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                color = colors.accent,
                                background = colors.panel.copy(alpha = 0.8f),
                                fontSize = 11.sp,
                            )
                        ) {
                            append(" ${part.text} ")
                        }
                    }
                    InlineStyleType.STRIKE -> {
                        withStyle(
                            SpanStyle(
                                textDecoration = TextDecoration.LineThrough,
                                color = colors.subText,
                            )
                        ) {
                            append(part.text)
                        }
                    }
                    InlineStyleType.LINK -> {
                        if (isLinkAllowed(part.linkUrl, allowedLinkSchemes)) {
                            withLink(LinkAnnotation.Url(url = part.linkUrl!!.trim(), styles = linkStyles)) {
                                append(part.text)
                            }
                        } else {
                            append(part.text)
                        }
                    }
                    null -> {
                        append(part.text)
                    }
                }
            }
        }
    }

    Text(
        text = annotatedString,
        color = colors.text.copy(alpha = 0.82f),
        fontSize = 12.sp,
        lineHeight = 18.sp,
        fontStyle = fontStyle,
        modifier = modifier,
    )
}
