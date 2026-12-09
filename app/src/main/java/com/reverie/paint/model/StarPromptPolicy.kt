/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

/**
 * 更新后弹出的 GitHub Star 提示决策结果（纯逻辑，无 Android 依赖）。
 */
enum class StarPromptDecision {
    /** 弹出提示弹窗 */
    SHOW,

    /** 仅记录当前版本号为基线，本次不弹（例如全新安装首开） */
    RECORD_BASELINE_ONLY,

    /** 本次启动已有更高优先级弹窗（如赞助弹窗），暂不消耗版本升级记录，延后到下次进入主页再弹 */
    DEFER_FOR_HIGHER_PRIORITY,

    /** 跳过 */
    SKIP,
}

/**
 * 判断应用在版本更新后是否应弹出 GitHub Star 引导弹窗。
 */
object StarPromptPolicy {
    const val UNSET_VERSION_CODE = -1

    fun evaluate(
        currentVersionCode: Int,
        lastSeenVersionCode: Int,
        suppressed: Boolean,
        launchCount: Int,
        legacyInstalledVersionCode: Int,
        sponsorPromptShowing: Boolean,
    ): StarPromptDecision {
        if (suppressed || currentVersionCode <= 0) return StarPromptDecision.SKIP

        val isUpgrade = when {
            lastSeenVersionCode != UNSET_VERSION_CODE -> currentVersionCode > lastSeenVersionCode
            legacyInstalledVersionCode > 0 && currentVersionCode > legacyInstalledVersionCode -> true
            else -> launchCount > 1
        }
        if (!isUpgrade) {
            return if (lastSeenVersionCode == UNSET_VERSION_CODE) {
                StarPromptDecision.RECORD_BASELINE_ONLY
            } else {
                StarPromptDecision.SKIP
            }
        }
        if (sponsorPromptShowing) {
            return StarPromptDecision.DEFER_FOR_HIGHER_PRIORITY
        }
        return StarPromptDecision.SHOW
    }
}
