/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.Process
import android.os.SystemClock
import androidx.annotation.RequiresApi
import com.reverie.paint.BuildConfig
import com.reverie.paint.core.telemetry.MainThreadWatchdog
import com.reverie.paint.core.telemetry.TelemetryScrubber
import com.reverie.paint.model.Tool
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Local, user-requested diagnostics only. Android associates each summary with its own exit record. */
internal object ProcessExitDiagnostics {
    private const val MAX_EXITS = 10
    private const val MIN_INTERVAL_MS = 5_000L
    private const val PAINT_INTERVAL_MS = 15_000L

    // Main-thread only. Keep the limit across page switches and Activity recreation.
    private var nextAllowedMs = 0L
    private var lastState: ExitSnapshot.State? = null
    @Volatile private var summaryUnavailable = false

    /** Called from a lifecycle-bound effect, cancelled on stop or page change. */
    suspend fun recordWhileVisible(vm: PaintViewModel) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || summaryUnavailable) return
        try {
            while (true) {
                delay(nextAllowedMs - SystemClock.elapsedRealtime())
                val state = captureState(vm)
                if (state != lastState) {
                    nextAllowedMs = SystemClock.elapsedRealtime() + MIN_INTERVAL_MS
                    // A page change may cancel our coroutine after the system has accepted the write.
                    lastState = null
                    val context = vm.appContext
                    withContext(Dispatchers.IO) {
                        val manager = context.getSystemService(ActivityManager::class.java)
                        checkNotNull(manager).setProcessStateSummary(sample(state).encode())
                    }
                    lastState = state
                }
                if (state.page != Page.PAINTING) return
                delay(PAINT_INTERVAL_MS)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Some ROMs rate-limit or reject summaries. Do not retry for every stroke or page.
            summaryUnavailable = true
        }
    }

    private fun captureState(vm: PaintViewModel): ExitSnapshot.State = with(vm) {
        if (currentPage != Page.PAINTING) return ExitSnapshot.State(currentPage, renderHints.status)
        ExitSnapshot.State(
            currentPage, renderHints.status, Tool.fromIdOrNull(currentToolId),
            docWidth, docHeight, layers.size, totalStrokes, pendingCoreOps.get(), isAutoSaving,
        )
    }

    private fun sample(state: ExitSnapshot.State): ExitSnapshot {
        val rt = Runtime.getRuntime()
        return ExitSnapshot(
            System.currentTimeMillis(), BuildConfig.VERSION_CODE, state,
            ((rt.totalMemory() - rt.freeMemory()) / 1048576L).toInt(),
            (Debug.getNativeHeapAllocatedSize() / 1048576L).toInt(),
            Debug.getBinderLocalObjectCount(), Debug.getBinderProxyObjectCount(),
        )
    }

    fun report(context: Context): String = buildString {
        appendLine("\n--- [Process Exit History / newest first] ---")
        append("Current pid=${Process.myPid()} ADPF=${PaintViewModel.currentInstance?.renderHints?.status ?: "n/a"}")
        appendLine(" localBinders=${Debug.getBinderLocalObjectCount()} proxyBinders=${Debug.getBinderProxyObjectCount()}")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            appendLine("Exit history requires Android 11 or later")
            return@buildString
        }
        if (summaryUnavailable) appendLine("System state summaries unavailable for this process")
        val exits = runCatching {
            context.getSystemService(ActivityManager::class.java)?.getHistoricalProcessExitReasons(null, 0, MAX_EXITS)
        }.getOrNull()
        if (exits == null) appendLine("System exit history unavailable")
        else if (exits.isEmpty()) appendLine("No system exit records")
        else {
            val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US)
            for (exit in exits) {
                append(format.format(Date(exit.timestamp)))
                append(" pid=${exit.pid} reason=${reasonLabel(exit.reason)}(${exit.reason})")
                appendLine(" status=${exit.status} importance=${exit.importance} pssKiB=${exit.pss} rssKiB=${exit.rss}")
                appendLine("  description=${description(exit.description)}")
                ExitSnapshot.decode(exit.processStateSummary)?.let {
                    appendLine("  ${it.describe(exit.timestamp)}")
                }
                if (exit.reason == ApplicationExitInfo.REASON_ANR) {
                    MainThreadWatchdog.lastStallLineFor(context, exit.timestamp)?.let { appendLine("  $it") }
                }
            }
        }
    }

    internal fun description(value: String?): String {
        if (value.isNullOrBlank()) return "<empty>"
        return TelemetryScrubber.scrub(value.replace('\r', ' ').replace('\n', ' ').trim()).take(512)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    internal fun reasonLabel(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_UNKNOWN -> "UNKNOWN"
        ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
        ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
        ApplicationExitInfo.REASON_OTHER -> "OTHER"
        ApplicationExitInfo.REASON_FREEZER -> "FREEZER"
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> "PACKAGE_STATE_CHANGE"
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "PACKAGE_UPDATED"
        else -> "UNMAPPED"
    }
}
