/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.content.Context
import android.content.Intent

/** 由 Application 提供，桌面小组件冷启动时也可用。 */
internal interface AppServices {
    fun mainActivityIntent(): Intent
    fun refreshRecentProjectWidget()
    fun refreshCreationStatsWidget()
}

internal val Context.appServices: AppServices?
    get() = applicationContext as? AppServices
