/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import android.view.KeyEvent
import com.reverie.paint.model.BUTTON_DOUBLE_MS
import com.reverie.paint.model.BUTTON_HOLD_MS
import com.reverie.paint.model.VolumePress

/** Owned by the painting session. Never changes the user's keyboard bindings. */
internal class VolumeKeyController(private val vm: PaintViewModel) {
    private val louder = Key(true)
    private val quieter = Key(false)
    private val allowed
        get() = vm.currentPage == Page.PAINTING && !vm.isTextInputActive && !vm.isShortcutRecordingActive

    fun reset() {
        louder.cancel()
        quieter.cancel()
    }

    fun handle(event: KeyEvent): Boolean {
        val key = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> louder
            KeyEvent.KEYCODE_VOLUME_DOWN -> quieter
            else -> return false
        }
        if (!allowed) {
            reset()
            return false
        }
        return key.handle(event)
    }

    private inner class Key(private val up: Boolean) {
        private val press = VolumePress()
        private val mapping get() = vm.physicalButtons.volume(up)

        private fun execute(id: String, repeating: Boolean = false) {
            if (!allowed || !mapping.enabled || id == "none") return
            val action = if (id == "inherit") {
                vm.physicalButtons.shortcut(up)?.takeUnless { it.holdAction }?.id ?: return
            } else id
            vm.executeShortcutAction(action, repeating = repeating)
        }

        private val single = Runnable {
            if (press.consumeSingle()) execute(mapping.click)
        }

        private val repeat = object : Runnable {
            override fun run() {
                if (!allowed || !mapping.enabled || !press.down) {
                    cancel()
                    return
                }
                val repeating = press.holding
                press.startHold()
                if (mapping.hold in continuous) {
                    execute(mapping.hold, repeating)
                    vm.mainHandler.postDelayed(this, 100L)
                }
            }
        }

        fun handle(event: KeyEvent): Boolean {
            val binding = mapping
            if (!binding.enabled || (!press.down && !event.hasNoModifiers())) return false
            if (event.isCanceled) {
                cancel()
                return true
            }
            when (event.action) {
                KeyEvent.ACTION_DOWN -> {
                    if (event.repeatCount != 0 || !press.press()) return true
                    if (binding.hold != "none") {
                        vm.mainHandler.postAtTime(repeat, event.downTime + BUTTON_HOLD_MS)
                    }
                }
                KeyEvent.ACTION_UP -> {
                    if (!press.down) return false
                    vm.mainHandler.removeCallbacks(repeat)
                    // A congested main thread can deliver UP before the scheduled hold.
                    if (!press.holding && binding.hold != "none" &&
                        event.eventTime - event.downTime >= BUTTON_HOLD_MS
                    ) {
                        press.startHold()
                        if (binding.hold in continuous) execute(binding.hold)
                    }
                    val held = press.holding
                    val action = press.release(binding)
                    if (!held) {
                        vm.mainHandler.removeCallbacks(single)
                        if (action == null) vm.mainHandler.postDelayed(single, BUTTON_DOUBLE_MS)
                        else execute(action)
                    }
                }
                else -> return false
            }
            return true
        }

        fun cancel() {
            vm.mainHandler.removeCallbacks(single)
            vm.mainHandler.removeCallbacks(repeat)
            press.reset()
        }
    }

    companion object {
        val continuous = setOf(
            "brush_size_inc", "brush_size_dec", "brush_opacity_inc", "brush_opacity_dec", "zoom_in", "zoom_out",
        )
    }
}
