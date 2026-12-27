// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.home

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.reverie.paint.model.CachedDailyQuote
import com.reverie.paint.studio.home.DailyQuoteActions
import com.reverie.paint.studio.home.persistentDailyQuotes

@Composable
internal fun rememberAndroidQuotes(): DailyQuoteActions {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        fun prefs() = context.getSharedPreferences("home_quote_cache", Context.MODE_PRIVATE)
        persistentDailyQuotes(
            load = { chinese ->
                val cache = prefs()
                CachedDailyQuote.read(chinese) { cache.getString(it, null) }
            },
            save = { fields ->
                val editor = prefs().edit()
                for ((key, value) in fields) editor.putString(key, value)
                editor.apply()
            },
        )
    }
}
