/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity

/**
 * 应用级 UI 宿主引用 (由 MainActivity 安装)。
 *
 * core 层通过这里读取前台 Activity / 主 ViewModel / 入口 Activity 类,
 * 不反向依赖 MainActivity。
 */
object AppRuntime {
    @Volatile
    var activity: ComponentActivity? = null

    @Volatile
    var viewModel: PaintViewModel? = null

    @Volatile
    var mainActivityClass: Class<*>? = null

    fun mainActivityIntent(context: Context): Intent? =
        mainActivityClass?.let { Intent(context, it) }
}
