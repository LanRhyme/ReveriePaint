/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

/** Once per setup revision, independent of the build number or automatic update checks. */
internal enum class WorkspaceSetupStage {
    FIRST_RUN, UPGRADE, DONE;

    companion object {
        fun fromPrefs(previouslySetUp: Boolean, completed: Boolean) = when {
            completed -> DONE
            previouslySetUp -> UPGRADE
            else -> FIRST_RUN
        }
    }
}

/**
 * 首页默认入口模式：画室主页 / 画廊 / 隐藏主页。
 */
enum class HomeEntryMode(val id: Int) {
    STUDIO(0),
    GALLERY(1),
    HIDDEN(2),
    ;

    val studioHomeVisible: Boolean
        get() = this != HIDDEN

    val defaultTab: Int
        get() = if (this == STUDIO) 0 else 1

    // Setup only changes visibility. Do not replace an existing Gallery start tab with Studio.
    internal fun withHomeVisible(visible: Boolean): HomeEntryMode = when {
        !visible -> HIDDEN
        this == HIDDEN -> STUDIO
        else -> this
    }

    fun sanitizeSelectedTab(tab: Int): Int {
        val clamped = tab.coerceIn(0, 2)
        return if (this == HIDDEN && clamped == 0) 1 else clamped
    }

    fun backTargetTab(): Int = if (this == STUDIO) 0 else 1

    companion object {
        fun fromPrefs(studioHomeVisible: Boolean, defaultTab: Int): HomeEntryMode = when {
            !studioHomeVisible -> HIDDEN
            defaultTab == 0 -> STUDIO
            else -> GALLERY
        }

        fun fromId(id: Int): HomeEntryMode =
            entries.firstOrNull { it.id == id } ?: STUDIO
    }
}
