// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.CreationStatsSummary
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

internal enum class DashboardCard(val id: String, val title: StringResource) {
    Artwork("continue_artwork", Res.string.home_card_continue_title),
    Quote("daily_quote", Res.string.home_card_quote_title),
    Rhythm("creation_rhythm", Res.string.home_card_rhythm_title),
    News("studio_news", Res.string.home_card_news_title),
    Quick("quick_canvas", Res.string.home_card_quick_canvas_title),
    Shortcuts("studio_shortcuts", Res.string.home_card_shortcuts_title),
    ;

    companion object {
        fun visible(order: List<String>): List<DashboardCard> =
            order.mapNotNull { id -> entries.find { it.id == id } }.distinct().ifEmpty { entries }
    }
}

private const val DAY = 86_400_000L

/** Gallery timestamps count saved works, not strokes per day. The grid ends on Sunday. */
internal fun savedArtworkWeeks(
    today: Long,
    artworkDays: List<Long>,
    weeks: Int,
): List<List<Int>> {
    val monday = today - (today + 3).mod(7)
    val first = monday - (weeks - 1) * 7
    val counts = artworkDays.filter { it in first..today }.groupingBy { it }.eachCount()
    return List(weeks) { week ->
        List(7) { day -> (counts[first + week * 7 + day] ?: 0).coerceAtMost(4) }
    }
}

private fun dashboardDuration(seconds: Long): String {
    val hours = seconds / 3600
    val minutes = seconds % 3600 / 60
    return if (hours > 0) "${hours}h ${minutes}m" else "${minutes.coerceAtLeast(1)}m"
}

@Suppress("DEPRECATION")
@Composable
fun HomeDashboard(
    artworks: List<HomeArtwork>,
    thumbnail: @Composable (HomeArtwork) -> androidx.compose.ui.graphics.ImageBitmap?,
    onOpen: (HomeArtwork) -> Unit,
    onNew: () -> Unit,
    onQuickCreate: (Int, Int) -> Unit,
    onGallery: () -> Unit,
    onSettings: () -> Unit,
    onRecovery: () -> Unit,
    onLayouts: () -> Unit,
    modifier: Modifier = Modifier,
    localEpochMillis: Long = Clock.System.now().toEpochMilliseconds(),
    localOffsetMillis: Long = 0L,
    cardOrder: List<String> = emptyList(),
    onCardOrderChange: (List<String>) -> Unit = {},
    onOpenTemplates: (() -> Unit)? = null,
    statistics: CreationStatsSummary? = null,
    onStatistics: () -> Unit = onGallery,
) {
    val colors = homePalette()
    val clipboard = LocalClipboardManager.current
    val today = localEpochMillis.floorDiv(DAY)
    val hour = (localEpochMillis.mod(DAY) / 3_600_000).toInt()
    val chinese = Locale.current.language == "zh"
    val quotes = stringArrayResource(Res.array.dashboard_quotes)
    val labels = stringArrayResource(Res.array.dashboard_weekdays)
    var quoteIndex by remember(today, quotes.size) { mutableIntStateOf(today.mod(quotes.size)) }
    val quote = quotes[quoteIndex].let { HomeQuote(it.substringBefore('|'), it.substringAfter('|')) }
    val recent = remember(artworks) { artworks.take(12) }
    var selected by remember { mutableStateOf<String?>(null) }
    val hero = recent.find { it.key == selected } ?: recent.firstOrNull()
    val weeks = remember(artworks, today, localOffsetMillis, statistics) {
        statistics?.activityLevels() ?: run {
            val days = artworks.filter { it.modified > 0 }.map { (it.modified + localOffsetMillis).floorDiv(DAY) }
            savedArtworkWeeks(today, days, 24)
        }
    }
    val strokes = statistics?.totalStrokes ?: remember(artworks) {
        artworks.sumOf { it.strokes.coerceAtLeast(0).toLong() }
    }
    val total = formatStrokeCount(strokes, Locale.current.toLanguageTag())
    var editing by remember { mutableStateOf(false) }
    var cards by remember(cardOrder) { mutableStateOf(DashboardCard.visible(cardOrder)) }
    fun update(next: List<DashboardCard>) {
        cards = next
        onCardOrderChange(next.map { it.id })
    }
    val hidden = DashboardCard.entries.filterNot { it in cards }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val phone = maxWidth < 600.dp
        HomeDashboardLayout(
            colors, cards, DashboardCard.Artwork, editing,
            onStartEditing = { editing = true },
            onMove = { from, target ->
                val index = cards.indexOf(target)
                if (index >= 0 && from in cards) {
                    update(cards.toMutableList().apply { remove(from); add(index, from) })
                }
            },
            onHide = { if (cards.size > 1) update(cards - it) },
            header = { isPhone ->
                StudioGreetingHeader(
                    hour, colors, null, isPhone, editing,
                    onClickAuthor = onSettings,
                    onToggleEdit = { editing = !editing },
                    onResetLayout = { update(DashboardCard.entries) },
                )
                if (editing) Text(
                    stringResource(Res.string.home_edit_drag_hint),
                    color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            },
            renderCardBody = { card ->
                when (card) {
                    DashboardCard.Artwork -> EaselSpotlightCard(
                        colors, null, hero, recent, phone,
                        preview = { thumbnail(it)?.let { image -> HeroImage(image) } },
                        thumbnail = thumbnail,
                        onSelectProject = { if (!editing) selected = it.key },
                        onContinueProject = { item, _ -> if (!editing) onOpen(item) },
                        onStartNew = { if (!editing) onNew() },
                        formatDuration = ::dashboardDuration,
                    )
                    DashboardCard.Quote -> DailyQuoteCard(
                        colors, null, quote, chinese, isLoading = false, isEditing = editing,
                        onRefresh = { quoteIndex = (quoteIndex + 1) % quotes.size },
                        onCopy = {
                            val dash = if (chinese) "——" else "—"
                            clipboard.setText(AnnotatedString("${quote.text} $dash ${quote.author}"))
                        },
                    )
                    DashboardCard.Rhythm -> HomeActivityCard(
                        colors, null, phone,
                        weekLabels = List(7) { if (it % 2 == 0) labels[it / 2] else "" },
                        levels = { weeks.takeLast(it) },
                        summary = stringResource(Res.string.home_heatmap_total_strokes, total),
                        onClick = { if (!editing) onStatistics() },
                    )
                    DashboardCard.News -> HomeCardSurface(
                        colors, null, onClick = { if (!editing) onLayouts() },
                    ) {
                        StudioNewsSlide(
                            colors, stringResource(Res.string.home_workspace_title),
                            stringResource(Res.string.home_workspace_summary),
                            stringResource(Res.string.home_workspace_tip),
                            stringResource(Res.string.home_workspace_action),
                        )
                    }
                    DashboardCard.Quick -> QuickCanvasCard(
                        colors, null,
                        onLaunchPreset = { if (!editing) onQuickCreate(it.width, it.height) },
                        onOpenTemplates = onOpenTemplates?.let { open -> { if (!editing) open() } },
                        onOpenCustomCreate = { if (!editing) onNew() },
                    )
                    DashboardCard.Shortcuts -> Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        ShortcutMiniTile(
                            colors, null, stringResource(Res.string.gallery_title),
                            iconVector = Icons.Rounded.PhotoLibrary,
                            onClick = { if (!editing) onGallery() }, modifier = Modifier.weight(1f),
                        )
                        ShortcutMiniTile(
                            colors, null, stringResource(Res.string.settings_title),
                            iconVector = Icons.Rounded.Settings,
                            onClick = { if (!editing) onSettings() }, modifier = Modifier.weight(1f),
                        )
                        ShortcutMiniTile(
                            colors, null, stringResource(Res.string.home_shortcut_autosave_title),
                            iconVector = Icons.Rounded.History,
                            onClick = { if (!editing) onRecovery() }, modifier = Modifier.weight(1f),
                        )
                    }
                }
            },
            footer = {
                if (editing && hidden.isNotEmpty()) {
                    HiddenCardsTray(hidden, { stringResource(it.title) }, colors, null) { update(cards + it) }
                }
            },
        )
    }
}
