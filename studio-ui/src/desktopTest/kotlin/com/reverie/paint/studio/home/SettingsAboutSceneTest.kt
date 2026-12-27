// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import com.reverie.paint.model.MarkdownParser
import com.reverie.paint.model.ProjectContributor
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class SettingsAboutSceneTest {
    @Test fun searchOpenReadAndCloseOfflineHistoryBeforeBrowsingCommunityLinks() {
        for (width in listOf(480, 1350)) {
            val state = StudioState().apply { appearance.speed = UiAnimationSpeed.OFF }
            val events = mutableListOf<String>()
            val links = object : UriHandler {
                override fun openUri(uri: String) {
                    events += uri
                    if (uri == SUPPORT_URL) error("No browser installed")
                }
            }
            val about = AboutData(
                version = "2.0",
                changelog = {
                    events += "notes"
                    MarkdownParser.parse("## Release 2.0\n- **Ink** on paper")
                },
                contributors = {
                    events += "authors"
                    listOf(ProjectContributor("Test-Author"))
                },
            )
            val scene = ImageComposeScene(width, 810, coroutineContext = Dispatchers.Unconfined) {
                StudioTheme(state) {
                    CompositionLocalProvider(LocalUriHandler provides links) {
                        HomeSettings(state, {}, {}, {}, about = about, version = "v2.0")
                    }
                }
            }
            var time = 0L
            fun render() {
                repeat(6) {
                    Snapshot.sendApplyNotifications()
                    scene.render(time++ * 32_000_000L).close()
                }
            }
            fun find(matches: (SemanticsConfiguration) -> Boolean): SemanticsNode? {
                fun visit(node: SemanticsNode): SemanticsNode? =
                    if (matches(node.config)) node else node.children.firstNotNullOfOrNull(::visit)
                return scene.semanticsOwners.toList().asReversed().firstNotNullOfOrNull {
                    visit(it.unmergedRootSemanticsNode)
                }
            }
            fun label(id: StringResource) = runBlocking { getString(id) }
            fun lookup(text: String) = find { config ->
                config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true ||
                    config.getOrNull(SemanticsProperties.ContentDescription)?.contains(text) == true
            }
            fun click(text: String) {
                val click = generateSequence(assertNotNull(lookup(text), text)) { it.parent }
                    .firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }
                assertTrue(assertNotNull(click, text)(), text)
                render()
            }
            try {
                render()
                val title = label(Res.string.settings_changelog_title)
                val input = assertNotNull(find { SemanticsActions.SetText in it })
                assertTrue(input.config[SemanticsActions.SetText].action!!(AnnotatedString(title)))
                render()
                click(title)
                assertTrue(events.isEmpty())
                click(title)
                assertNotNull(lookup("Release 2.0"))
                assertNotNull(lookup("Ink on paper"))
                click(label(Res.string.common_confirm))
                assertNull(lookup("Release 2.0"))
                click(label(Res.string.settings_contributors))
                assertNotNull(lookup(label(Res.string.contributors_credits)))
                click("Test-Author")
                click(label(Res.string.common_close))
                click(label(Res.string.settings_website))
                click(label(Res.string.settings_sponsors))
                assertNotNull(lookup(SUPPORT_URL))
                click(label(Res.string.common_close))
                assertNull(lookup(SUPPORT_URL))
                assertEquals(
                    listOf("notes", "authors", "https://github.com/Test-Author", PROJECT_URL, SUPPORT_URL), events,
                )
            } finally {
                scene.close()
            }
        }
    }
}
