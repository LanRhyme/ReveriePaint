/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.reverie.paint.model.UndoScrubPacer

/** 主线程持有，生命周期与当前文档一致。按钮、快捷键和滑杆共用一个在途标记。 */
internal class HistorySessionState {
    private val pacer = UndoScrubPacer()
    private var lastActionMs = -1L
    private var showRequested = false
    var visible by mutableStateOf(false)
        private set
    var position by mutableIntStateOf(0)
        private set
    // 拇指跟随最后一次拖动的目标。引擎逐步追赶时，position 仍是已经完成的步数。
    var sliderPosition by mutableIntStateOf(0)
        private set
    var max by mutableIntStateOf(0)
        private set
    var lastActivityAt by mutableLongStateOf(0L)
        private set
    var busy = false
        private set
    val needsCounts get() = visible || showRequested

    fun activity(now: Long) {
        if (visible) lastActivityAt = now
    }

    fun recordAction(now: Long, fromPanel: Boolean) {
        val previous = lastActionMs
        lastActionMs = now
        if (visible) activity(now)
        else if (fromPanel || (previous >= 0L && now - previous in 0L..1000L)) showRequested = true
    }

    fun hide() {
        visible = false
        showRequested = false
        lastActionMs = -1L
        pacer.disarmTarget()
        sliderPosition = pacer.target
    }

    fun align(undo: Int, redo: Int, now: Long) {
        pacer.alignTo(undo, redo)
        position = pacer.position
        sliderPosition = pacer.target
        max = pacer.max
        if (max <= 1) {
            if (visible) hide()
            showRequested = false
        } else if (needsCounts) {
            visible = true
            showRequested = false
            activity(now)
        }
    }

    fun dragTo(target: Int) {
        if (!visible) return
        pacer.dragTarget(target)
        // 已在目标刻度时不能留下拖动意图，否则下一次按钮撤销会被自动重做。
        // 在途时则必须保留目标，允许反向拖回当前刻度。
        if (!busy && pacer.nextStep() == 0) pacer.disarmTarget()
        sliderPosition = pacer.target
    }

    fun nextStep(): Int = if (visible && !busy) pacer.nextStep() else 0

    fun beginOperation(direction: Int) {
        busy = true
        if (pacer.nextStep() == direction) pacer.beginStep(direction)
    }

    /** 失败或到达栈边界时结束追赶，避免反复提交同一无效操作。 */
    fun finishOperation(changed: Boolean, undo: Int, redo: Int, now: Long) {
        busy = false
        pacer.onStepDone()
        if (!changed) pacer.disarmTarget()
        align(undo, redo, now)
        if (pacer.nextStep() == 0) pacer.disarmTarget()
    }
}
