// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import com.reverie.paint.studio.paintingPlural
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.community.DesktopRelease
import com.reverie.paint.model.MarkdownBlock
import com.reverie.paint.model.ProjectContributor
import com.reverie.paint.studio.resources.*
import kotlin.math.sin
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

const val PROJECT_URL = "https://github.com/LanRhyme/ReveriePaint"
const val SUPPORT_URL = "https://afdian.com/a/LanRhyme"

/** All work is deferred until the corresponding dialog opens. */
class AboutData(
    val version: String,
    val changelog: suspend () -> List<MarkdownBlock>,
    val contributors: suspend () -> List<ProjectContributor>,
    val avatar: suspend (Long) -> ImageBitmap? = { null },
    val checkDesktopRelease: (suspend () -> DesktopRelease?)? = null,
)

@Composable
private fun AboutHeader(title: String, subtitle: String?, onDismiss: () -> Unit) {
    val colors = RevoTheme.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            if (subtitle != null) Text(subtitle, color = colors.subText, fontSize = 12.sp)
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Rounded.Close, stringResource(Res.string.common_close), Modifier.size(18.dp), colors.text)
        }
    }
}

@Composable
fun ReleaseNotesDialog(data: AboutData, onDismiss: () -> Unit) {
    val colors = RevoTheme.colors
    val notes by produceState<List<MarkdownBlock>?>(null, data) { value = data.changelog() }
    RevoDialogSurface(
        onDismissRequest = onDismiss, containerColor = colors.panel, maxWidth = 520.dp,
        modifier = Modifier.heightIn(max = 620.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier.size(36.dp).background(colors.accent.copy(alpha = .15f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.NewReleases, null, Modifier.size(20.dp), colors.accent)
            }
            AboutHeader(
                stringResource(Res.string.settings_changelog_title),
                stringResource(Res.string.changelog_dialog_subtitle, data.version),
                onDismiss,
            )
        }
        Spacer(Modifier.height(14.dp))
        Box(
            Modifier.weight(1f, fill = false).heightIn(min = 120.dp, max = 430.dp).fillMaxWidth()
                .clip(RoundedCornerShape(RevoTheme.corners.md)).background(colors.panelHi),
            contentAlignment = Alignment.Center,
        ) {
            val content = notes
            when {
                content == null -> CircularProgressIndicator(Modifier.size(24.dp), colors.accent, strokeWidth = 2.dp)
                content.isEmpty() -> Text(stringResource(Res.string.changelog_load_empty), color = colors.subText)
                else -> {
                    val scroll = rememberLazyListState()
                    LazyColumn(
                        Modifier.fillMaxWidth(), state = scroll, verticalArrangement = Arrangement.spacedBy(4.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        items(content) { MarkdownItem(it, allowedLinkSchemes = setOf("https")) }
                    }
                    RevoTopRightScrollIndicator(listState = scroll, topPadding = 8.dp, endPadding = 4.dp)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        RevoTextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End), contentColor = colors.accent) {
            Text(stringResource(Res.string.common_confirm), fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
internal fun ContributorsDialog(data: AboutData, open: (String) -> Unit, onDismiss: () -> Unit) {
    val colors = RevoTheme.colors
    val people by produceState<List<ProjectContributor>?>(null, data) { value = data.contributors() }
    RevoDialogSurface(
        onDismissRequest = onDismiss, containerColor = colors.panel, maxWidth = 620.dp,
        modifier = Modifier.heightIn(max = 680.dp),
    ) {
        val list = people
        val subtitle = when {
            list.isNullOrEmpty() -> null
            list.all { it.contributions == null } -> stringResource(Res.string.contributors_credits)
            else -> paintingPlural(Res.plurals.contributors_total, list.size, list.size)
        }
        AboutHeader(stringResource(Res.string.contributors_title), subtitle, onDismiss)
        Spacer(Modifier.height(16.dp))
        if (list.isNullOrEmpty()) {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (list == null) CircularProgressIndicator(color = colors.accent)
                Text(
                    stringResource(
                        if (list == null) Res.string.contributors_loading else Res.string.contributors_load_failed,
                    ),
                    color = colors.subText,
                )
            }
        } else {
            ContributorBubbles(data, list, open)
        }
    }
}

@Composable
private fun ContributorBubbles(data: AboutData, people: List<ProjectContributor>, open: (String) -> Unit) {
    val scroll = rememberLazyListState()
    val motion = RevoTheme.motion
    val time = if (motion == RevoMotion.Off) null else {
        rememberInfiniteTransition(label = "contributors").animateFloat(
            initialValue = 0f, targetValue = 6.2831853f,
            animationSpec = infiniteRepeatable(tween(8000, easing = LinearEasing)), label = "floatTime",
        )
    }
    // Preserve Android's staggered rows of three/four. Narrow dialogs reduce the row size to avoid clipping.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val count = (maxWidth / 132.dp).toInt().coerceIn(1, 4)
        val rows = remember(count, people) {
            buildList {
                var index = 0
                while (index < people.size) {
                    val rowSize = if (count == 4 && size % 2 == 0) 3 else count
                    val end = minOf(index + rowSize, people.size)
                    add(people.subList(index, end))
                    index = end
                }
            }
        }
        LazyColumn(
            Modifier.fillMaxWidth(), state = scroll, contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(rows) { row ->
                Row(
                    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    row.forEach { person -> ContributorBubble(data, person, time, open) }
                }
            }
        }
        RevoTopRightScrollIndicator(listState = scroll, topPadding = 8.dp, endPadding = 4.dp)
    }
}

@Composable
private fun ContributorBubble(
    data: AboutData, person: ProjectContributor, time: State<Float>?, open: (String) -> Unit,
) {
    val colors = RevoTheme.colors
    val size = 75f + ((person.contributions ?: 0) * 1.5f).coerceAtMost(45f)
    val avatar by produceState<ImageBitmap?>(null, data, person.avatarId) {
        value = person.avatarId?.let { data.avatar(it) }
    }
    val phase = (person.login.hashCode() % 628) / 100f
    Column(
        Modifier.padding(horizontal = 6.dp).width(size.dp).graphicsLayer {
            if (time != null) {
                translationX = sin(time.value + phase) * 4.dp.toPx()
                translationY = sin(time.value + phase + 1.5f) * 8.dp.toPx()
            }
        }.clickable { open(person.profile) },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(CircleShape).background(colors.panelHi)
                .border(2.dp, colors.accent.copy(alpha = .6f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            val image = avatar
            if (image != null) {
                Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Text(person.login.take(1).uppercase(), color = colors.accent, fontSize = (size * .35f).sp)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            person.login, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
            color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        person.contributions?.let {
            Text(
                paintingPlural(Res.plurals.contributors_count, it, it),
                fontSize = 10.sp, color = colors.subText, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
