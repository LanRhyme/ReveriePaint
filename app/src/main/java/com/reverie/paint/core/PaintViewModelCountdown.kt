/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import android.os.SystemClock
import androidx.lifecycle.viewModelScope
import com.reverie.paint.R
import com.reverie.paint.model.captureEdgeAnchor
import com.reverie.paint.model.isFloatingWindowPositioned
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal fun PaintViewModel.toggleCountdownWindow() {
    countdownWindowOpen = !countdownWindowOpen
    persistCountdownWindowState()
}

internal fun PaintViewModel.persistCountdownWindowState(updateAnchor: Boolean = false) {
    if (!isAppContextReady()) return
    runCatching {
        if (updateAnchor && isFloatingWindowPositioned(countdownWindowX, countdownWindowY)) {
            if (isLandscapeMode) {
                countdownWindowX_land = countdownWindowX
                countdownWindowY_land = countdownWindowY
            } else {
                countdownWindowX_port = countdownWindowX
                countdownWindowY_port = countdownWindowY
            }
            val hostW = floatingHostWidthPx
            val hostH = floatingHostHeightPx
            if (hostW > 0f && hostH > 0f) {
                val density = appContext.resources.displayMetrics.density
                val w = if (countdownWindowWidth > 0f) countdownWindowWidth else 156f * density
                val h = if (countdownWindowHeight > 0f) countdownWindowHeight else 42f * density
                captureEdgeAnchor(countdownWindowX, countdownWindowY, w, h, hostW, hostH)?.let {
                    countdownAnchors.setForOrientation(isLandscapeMode, it)
                }
            }
        }
        val editor = prefs.edit()
            .putBoolean("countdown_window_open", countdownWindowOpen)
            .putFloat("countdown_window_x", countdownWindowX)
            .putFloat("countdown_window_y", countdownWindowY)
            .putFloat("countdown_window_x_land", countdownWindowX_land)
            .putFloat("countdown_window_y_land", countdownWindowY_land)
            .putFloat("countdown_window_x_port", countdownWindowX_port)
            .putFloat("countdown_window_y_port", countdownWindowY_port)
        countdownAnchors.land?.let { editor.putString("countdown_window_anchor_land", it.encode()) }
            ?: editor.remove("countdown_window_anchor_land")
        countdownAnchors.port?.let { editor.putString("countdown_window_anchor_port", it.encode()) }
            ?: editor.remove("countdown_window_anchor_port")
        editor.apply()
    }
}

internal fun PaintViewModel.startCountdown(minutes: Long) {
    if (minutes !in 1L..999L) return
    countdownJob?.cancel()
    countdownRemainingMs = minutes * 60_000L
    countdownDeadlineElapsedMs = SystemClock.elapsedRealtime() + countdownRemainingMs
    countdownRunning = true
    launchCountdownTicker()
}

internal fun PaintViewModel.pauseCountdown() {
    if (!countdownRunning) return
    countdownRemainingMs = (countdownDeadlineElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
    countdownRunning = false
    countdownJob?.cancel()
    countdownJob = null
}

internal fun PaintViewModel.resumeCountdown() {
    if (countdownRunning || countdownRemainingMs <= 0L) return
    countdownDeadlineElapsedMs = SystemClock.elapsedRealtime() + countdownRemainingMs
    countdownRunning = true
    launchCountdownTicker()
}

internal fun PaintViewModel.resetCountdown() {
    countdownJob?.cancel()
    countdownJob = null
    countdownRunning = false
    countdownRemainingMs = 0L
    countdownDeadlineElapsedMs = 0L
}

private fun PaintViewModel.launchCountdownTicker() {
    countdownJob?.cancel()
    countdownJob = viewModelScope.launch {
        while (isActive) {
            val remaining = (countdownDeadlineElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            countdownRemainingMs = remaining
            if (remaining == 0L) {
                countdownRunning = false
                countdownJob = null
                showActionToast(R.string.countdown_finished)
                break
            }
            delay(250L)
        }
    }
}
