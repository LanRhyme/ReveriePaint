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
import com.reverie.paint.community.DesktopRelease
import com.reverie.paint.model.MarkdownParser
import com.reverie.paint.model.ProjectContributor
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class SettingsAboutSceneTest {
    private class AboutScene(width: Int, check: (suspend () -> DesktopRelease?)?) {
        private val state = StudioState().apply { appearance.speed = UiAnimationSpeed.OFF }
        val events = mutableListOf<String>()
        private val links = object : UriHandler {
            override fun openUri(uri: String) {
                events += uri
                if (uri == SUPPORT_URL || uri.contains("/releases/tag/")) error("No browser installed")
            }
        }
        private val about = AboutData(
            version = "2.0.0-Preview1",
            checkDesktopRelease = check,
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
                    HomeSettings(state, {}, {}, {}, about = about, version = "v${about.version}")
                }
            }
        }
        private var time = 0L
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
        fun label(id: StringResource, value: String) = runBlocking { getString(id, value) }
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
        fun search(query: String, target: String) {
            val input = assertNotNull(find { SemanticsActions.SetText in it })
            assertTrue(input.config[SemanticsActions.SetText].action!!(AnnotatedString(query)))
            render()
            click(target)
        }
    }

    private fun aboutPage(
        width: Int,
        check: (suspend () -> DesktopRelease?)? = null,
        test: AboutScene.() -> Unit,
    ) {
        val ui = AboutScene(width, check)
        try {
            ui.render()
            ui.test()
        } finally {
            ui.scene.close()
        }
    }

    @Test fun searchOpenReadAndCloseOfflineHistoryBeforeBrowsingCommunityLinks() {
        for (width in listOf(480, 1350)) {
            aboutPage(width) {
                val title = label(Res.string.settings_changelog_title)
                search(title, title)
                assertNull(lookup(label(Res.string.settings_version_title)))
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
            }
        }
    }

    @Test fun releaseCheckIsManualAndOnlyOpensTheMatchingStableVersionOnAnotherClick() {
        val pending = CompletableDeferred<DesktopRelease?>()
        var calls = 0
        aboutPage(1350, check = {
            when (++calls) {
                1 -> pending.await()
                2 -> error("Disconnected")
                3 -> DesktopRelease("v1.17.2", available = false)
                4 -> DesktopRelease("v1.17.2", available = true)
                else -> DesktopRelease("v2.0.0", available = true)
            }
        }) {
            val version = label(Res.string.settings_version_title)
            search(label(Res.string.settings_check_update), version)
            assertEquals(0, calls)
            assertNotNull(lookup(label(Res.string.desktop_update_stable, "2.0.0-Preview1")))
            click(version)
            assertEquals(1, calls)
            assertNotNull(lookup(label(Res.string.settings_checking_update)))
            pending.complete(null)
            render()
            assertNotNull(lookup(label(Res.string.desktop_update_failed)))
            click(version)
            assertNotNull(lookup(label(Res.string.desktop_update_failed)))
            click(version)
            assertNotNull(lookup(label(Res.string.desktop_update_unavailable, "v1.17.2")))
            click(version)
            assertNotNull(lookup(label(Res.string.desktop_update_current, "2.0.0-Preview1")))
            click(version)
            assertNotNull(lookup(label(Res.string.desktop_update_available, "v2.0.0")))
            assertTrue(events.isEmpty())
            click(version)
            val link = "$PROJECT_URL/releases/tag/v2.0.0"
            assertEquals(listOf(link), events)
            assertEquals(5, calls)
            assertNotNull(lookup(link))
            click(label(Res.string.common_close))
            assertNull(lookup(link))
        }
    }
}
