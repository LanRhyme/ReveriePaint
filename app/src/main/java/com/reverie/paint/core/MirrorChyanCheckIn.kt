/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.content.Context
import android.util.Log
import com.reverie.paint.BuildConfig
import com.reverie.paint.model.MirrorChyanCheckInPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * MirrorChyan (Mirror酱) 每日启动静默签到器。
 *
 * 仅在非 Debug 构建中生效: 每天首个本地自然日首次进入前台时向 MirrorChyan `/latest`
 * 接口发起一次轻量级只读 GET 请求，用于其按 IP 去重的日活 (DAU) 统计。
 * 完全在 IO 线程静默执行，不弹更新提示、不阻塞启动与 UI。
 */
object MirrorChyanCheckIn {

    private const val TAG = "MirrorChyanCheckIn"
    private const val PREFS_NAME = "paint_prefs"
    private const val PREF_LAST_CHECKED_DAY = "mirrorchyan_last_checkin_day"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = AtomicBoolean(false)

    @Volatile
    private var lastCheckedDayCache: String? = null

    private val okHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    /**
     * 在应用进入前台时调用；若当天尚未成功请求过，则在后台发起一次静默请求。
     */
    fun pingIfNeeded(context: Context) {
        if (BuildConfig.DEBUG) return

        val today = MirrorChyanCheckInPolicy.localDayKey(System.currentTimeMillis())
        if (lastCheckedDayCache == today) return
        if (inFlight.get()) return

        val appContext = context.applicationContext
        scope.launch {
            if (!inFlight.compareAndSet(false, true)) return@launch
            try {
                val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val persistedDay = prefs.getString(PREF_LAST_CHECKED_DAY, null)
                if (!MirrorChyanCheckInPolicy.shouldCheckInToday(BuildConfig.DEBUG, persistedDay, today)) {
                    lastCheckedDayCache = today
                    return@launch
                }

                val url = MirrorChyanCheckInPolicy.buildLatestCheckInUrl(
                    currentVersion = BuildConfig.VERSION_NAME,
                    applicationId = BuildConfig.APPLICATION_ID,
                )
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "ReveriePaint-Android/${BuildConfig.VERSION_NAME}")
                    .build()

                okHttpClient.newCall(request).execute().use { response ->
                    val body = response.body?.string()
                    if (MirrorChyanCheckInPolicy.isSuccessfulResponse(response.code, body)) {
                        prefs.edit().putString(PREF_LAST_CHECKED_DAY, today).apply()
                        lastCheckedDayCache = today
                    } else {
                        Log.d(TAG, "Check-in skipped/non-success: http=${response.code}")
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "Check-in failed silently: ${e.javaClass.simpleName}")
            } finally {
                inFlight.set(false)
            }
        }
    }
}
