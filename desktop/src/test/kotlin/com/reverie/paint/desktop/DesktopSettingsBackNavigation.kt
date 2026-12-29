// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.backhandler.LocalCompatNavigationEventDispatcherOwner
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.navigationevent.DirectNavigationEventInput
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.home.SettingsSubPage
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
internal fun checkSettingsBackNavigation(controller: DesktopController, state: StudioState) {
    val original = state.authorProfiles
    state.appearance.speed = UiAnimationSpeed.OFF
    var exits = 0
    // Offscreen scenes lack the AWT window's Escape-to-back input.
    val input = DirectNavigationEventInput()
    val scene = ImageComposeScene(950, 620) {
        val dispatcher = checkNotNull(LocalCompatNavigationEventDispatcherOwner.current).navigationEventDispatcher
        DisposableEffect(dispatcher) {
            dispatcher.addInput(input)
            onDispose { dispatcher.removeInput(input) }
        }
        StudioTheme(state) {
            DesktopSettings(controller, initialPage = SettingsSubPage.AUTHOR) { exits++ }
        }
    }
    var time = 0L
    fun render() {
        repeat(5) {
            Snapshot.sendApplyNotifications()
            time += 64_000_000L
            scene.render(time).close()
        }
    }
    fun click(id: StringResource) {
        val label = runBlocking { getString(id) }
        fun find(node: SemanticsNode): SemanticsNode? {
            if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true) return node
            if (node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true) return node
            return node.children.firstNotNullOfOrNull(::find)
        }
        val target = assertNotNull(find(scene.semanticsOwners.last().rootSemanticsNode), label)
        val action = generateSequence(target) { it.parent }
            .firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }
        assertTrue(assertNotNull(action, label)())
        render()
    }
    fun editName(node: SemanticsNode): Boolean {
        val setText = node.config.getOrNull(SemanticsActions.SetText)?.action
        return setText?.invoke(AnnotatedString("Draft name")) ?: node.children.any(::editName)
    }
    fun escape(remaining: Int) {
        for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) {
            val key = KeyEvent(Key.Escape, type)
            assertFalse(controller.key(key))
            if (type == KeyEventType.KeyDown) input.backCompleted()
            render()
        }
        assertEquals(remaining + 1, scene.semanticsOwners.size)
        assertEquals(0, exits)
    }
    try {
        render()
        click(Res.string.author_preset_default_name)
        escape(0)
        click(Res.string.author_preset_default_name)
        click(Res.string.author_preset_manage_action)
        click(Res.string.author_preset_rename_dialog_title)
        assertEquals(3, scene.semanticsOwners.size)
        assertTrue(editName(scene.semanticsOwners.last().rootSemanticsNode))
        render()
        escape(1)
        escape(0)
        assertEquals(original, state.authorProfiles)
        val key = KeyEvent(Key.Escape, KeyEventType.KeyDown)
        assertFalse(controller.key(key))
        input.backCompleted()
        render()
        assertEquals(1, exits)
    } finally {
        scene.close()
    }
    assertNull(controller.settingsBack)
}
