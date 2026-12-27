// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.reverie.paint.model.CachedDailyQuote
import com.reverie.paint.model.DailyQuote
import com.reverie.paint.model.QuoteAttribution
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.stringResource

internal data class QuoteDay(val key: String, val seed: Int)
internal expect fun localQuoteDay(): QuoteDay

/** Owned by one host. Sharing a single in-memory result avoids fetching again when a card re-enters view. */
class DailyQuoteActions(
    private val read: suspend (Boolean) -> CachedDailyQuote?,
    private val refresh: suspend (Boolean, String, QuoteAttribution) -> CachedDailyQuote?,
) {
    private var last: CachedDailyQuote? = null

    internal fun peek(chinese: Boolean) = last?.takeIf { it.preferChinese == chinese }

    internal suspend fun load(chinese: Boolean): CachedDailyQuote? = peek(chinese)
        ?: read(chinese)?.takeIf { it.preferChinese == chinese }?.also { last = it }

    internal suspend fun update(
        chinese: Boolean, day: String, attribution: QuoteAttribution,
    ): CachedDailyQuote? {
        return refresh(chinese, day, attribution)?.takeIf { it.preferChinese == chinese }?.also { last = it }
    }
}

@Suppress("DEPRECATION")
@Composable
fun DailyQuoteTile(
    colors: HomePalette, backdrop: Modifier?, actions: DailyQuoteActions, preferChinese: Boolean,
    dayTick: String, isEditing: Boolean, onCopied: (String) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val copied = stringResource(Res.string.home_quote_copied)
    val labels = QuoteAttribution(
        stringResource(Res.string.home_quote_source_hitokoto),
        stringResource(Res.string.home_quote_source_poetry),
        stringResource(Res.string.home_quote_unknown),
    )
    val day = remember(dayTick) { localQuoteDay() }
    val pool = stringArrayResource(Res.array.dashboard_quotes)
    fun fallback(): DailyQuote {
        val value = pool[day.seed.mod(pool.size)]
        return DailyQuote(value.substringBefore('|'), value.substringAfter('|', labels.unknown))
    }

    var current by remember(actions, preferChinese, day, pool) {
        mutableStateOf(actions.peek(preferChinese)?.quote ?: fallback())
    }
    var busy by remember(actions, preferChinese, day) { mutableStateOf(true) }
    var refresh by remember(actions, preferChinese, day) { mutableIntStateOf(0) }
    LaunchedEffect(actions, preferChinese, day, refresh) {
        try {
            val cached = actions.load(preferChinese)
            if (cached != null) current = cached.quote
            if (cached?.day != day.key || refresh > 0) {
                actions.update(preferChinese, day.key, labels)?.let { current = it.quote }
            }
        } finally {
            busy = false
        }
    }
    DailyQuoteCard(
        colors, backdrop, HomeQuote(current.text, current.author), preferChinese, busy, isEditing,
        onRefresh = {
            if (!busy) {
                refresh++
                busy = true
            }
        },
        onCopy = {
            val dash = if (preferChinese) "——" else "—"
            clipboard.setText(AnnotatedString("${current.text} $dash ${current.author}"))
            onCopied(copied)
        },
    )
}
