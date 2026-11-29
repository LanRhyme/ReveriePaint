/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.tablet

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Android 15/16 系统级悬停防误触检测与安全分级切换助手 (参考 `LanRhyme/patch-inline-trackmotion`)。
 *
 * 注意安全边界:
 * 1. 若「USB Host 独占直连」已在运行, 内核驱动已卸载, 系统 InputDispatcher 不会拦截手指, 无需任何系统修改。
 * 2. 系统 MotionEvent 模式下, 优先通过 Root / Shizuku 执行安全系统标志 (`device_config` / `aflags`)。
 * 3. 绝不向未知 ROM 的 `system_server` 盲写内存指令; 仅当 Root 可用且严格校验命中已知安全指纹时才允许执行。
 */
internal data class AntiTouchPatchStatus(
    val isAndroid15OrAbove: Boolean,
    val sdkInt: Int,
    val shizukuInstalled: Boolean,
    val rootAvailable: Boolean,
    val multiDeviceFlagEnabled: Boolean?,
    val knownInlinePatchState: InlinePatchState,
    val libInputFlingerMd5: String?,
    val message: String,
)

internal enum class InlinePatchState {
    NOT_APPLICABLE,
    PATCHED,
    UNPATCHED_KNOWN_ROM,
    UNKNOWN_ROM,
    NO_ROOT,
}

internal object Android15AntiTouchPatcher {
    private const val KNOWN_PATCHED_MD5 = "377ebf35456887c041b51642fb2d060e"
    private const val KNOWN_SEGMENT_OFFSET = 0x62798L
    private const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
    const val RECOMMENDED_SHELL_COMMAND =
        "cmd device_config put input_native_boot enable_multi_device_same_window_stream true && " +
            "aflags enable com.android.input.flags.enable_multi_device_same_window_stream"

    fun isShizukuInstalled(context: Context): Boolean = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(SHIZUKU_PKG, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    } catch (_: Throwable) {
        false
    }

    fun checkRootAvailable(): Boolean {
        val res = runSu("id") ?: return false
        return res.contains("uid=0")
    }

    fun inspect(context: Context): AntiTouchPatchStatus {
        val sdk = Build.VERSION.SDK_INT
        val is15Plus = sdk >= 35
        val shizuku = isShizukuInstalled(context)
        val hasRoot = checkRootAvailable()
        if (!hasRoot) {
            return AntiTouchPatchStatus(
                isAndroid15OrAbove = is15Plus,
                sdkInt = sdk,
                shizukuInstalled = shizuku,
                rootAvailable = false,
                multiDeviceFlagEnabled = null,
                knownInlinePatchState = InlinePatchState.NO_ROOT,
                libInputFlingerMd5 = null,
                message = "no_root",
            )
        }

        val flagVal = runSu("cmd device_config get input_native_boot enable_multi_device_same_window_stream")?.trim()
        val flagEnabled = when {
            flagVal.equals("true", ignoreCase = true) -> true
            flagVal.equals("false", ignoreCase = true) -> false
            else -> null
        }

        val md5Out = runSu(
            "P=/system/lib64/libinputflinger.so; [ -f \"\$P\" ] || P=/apex/com.android.input/lib64/libinputflinger.so; md5sum \"\$P\" 2>/dev/null | cut -d' ' -f1",
        )?.trim()?.takeIf { it.length == 32 }

        val patchState = when {
            !is15Plus -> InlinePatchState.NOT_APPLICABLE
            md5Out == KNOWN_PATCHED_MD5 -> {
                val insn = runSu(
                    "PID=\$(pidof system_server); RXP=\$(grep 'libinputflinger' /proc/\$PID/maps 2>/dev/null | grep 'r-xp' | head -1 | cut -d'-' -f1); " +
                        "ADDR=\$(printf '%d' \$((0x\$RXP + $KNOWN_SEGMENT_OFFSET))); " +
                        "dd if=/proc/\$PID/mem bs=1 skip=\$ADDR count=4 2>/dev/null | od -tx1 -An | tr -d ' \\n'",
                )?.trim()
                when (insn) {
                    "1f2003d5" -> InlinePatchState.PATCHED
                    "005f0037" -> InlinePatchState.UNPATCHED_KNOWN_ROM
                    else -> InlinePatchState.UNKNOWN_ROM
                }
            }
            else -> InlinePatchState.UNKNOWN_ROM
        }

        return AntiTouchPatchStatus(
            isAndroid15OrAbove = is15Plus,
            sdkInt = sdk,
            shizukuInstalled = shizuku,
            rootAvailable = true,
            multiDeviceFlagEnabled = flagEnabled,
            knownInlinePatchState = patchState,
            libInputFlingerMd5 = md5Out,
            message = "ok",
        )
    }

    /**
     * 安全分级应用或恢复系统防误触绕过。
     * 返回 `(success, statusCode)`:
     * - `"applied_usb"` / `"applied_flags"` / `"applied_patch"` / `"restored"`
     * - `"flags_only_unknown_rom"` (已写标志但 ROM 未匹配已知二进制补丁指纹, 不盲写内存)
     * - `"no_root"`
     */
    fun applyBypass(context: Context, enable: Boolean): Pair<Boolean, AntiTouchPatchStatus> {
        val current = inspect(context)
        if (!current.rootAvailable) {
            return false to current
        }

        val flagStr = if (enable) "true" else "false"
        val aflagsVerb = if (enable) "enable" else "disable"
        runSu(
            "cmd device_config put input_native_boot enable_multi_device_same_window_stream $flagStr; " +
                "aflags $aflagsVerb com.android.input.flags.enable_multi_device_same_window_stream 2>/dev/null; " +
                "aflags $aflagsVerb com.android.input.flags.disable_reject_touch_on_stylus_hover 2>/dev/null",
        )

        // 仅在已知安全指纹命中且设备上存在对应 patch-inline 模块二进制时才触发二进制 patch (绝不盲写未知 ROM)
        if (enable && current.knownInlinePatchState == InlinePatchState.UNPATCHED_KNOWN_ROM) {
            runSu(
                "BIN=/data/adb/modules/patch-inline-trackmotion/system/bin/patch-inline; " +
                    "[ -x \"\$BIN\" ] && \"\$BIN\" \$(pidof system_server)",
            )
        }

        val updated = inspect(context)
        val ok = if (enable) {
            updated.multiDeviceFlagEnabled == true || updated.knownInlinePatchState == InlinePatchState.PATCHED
        } else {
            updated.multiDeviceFlagEnabled != true
        }
        return ok to updated
    }

    private fun runSu(cmd: String): String? = try {
        val proc = ProcessBuilder("su", "-c", cmd)
            .redirectErrorStream(true)
            .start()
        val out = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readText() }
        val exit = proc.waitFor()
        if (exit == 0 || out.isNotBlank()) out else null
    } catch (_: Throwable) {
        null
    }
}
