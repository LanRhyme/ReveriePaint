/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import java.net.URLEncoder
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * MirrorChyan (Mirror酱) 每日启动匿名版本查询（日活统计）纯策略与请求构造。
 */
object MirrorChyanCheckInPolicy {

    const val RESOURCE_ID = "ReveriePaint"
    const val USER_AGENT_PARAM = "ReveriePaint_Android"
    const val LATEST_ENDPOINT = "https://mirrorchyan.com/api/resources/$RESOURCE_ID/latest"

    private val CODE_ZERO_REGEX = Regex("\"code\"\\s*:\\s*0(?:[,}\\s]|$)")

    /**
     * 判断当前是否应发起今日的 MirrorChyan 日活查询。
     * Debug 构建不参与统计；同一本地自然日内已成功请求过则跳过。
     */
    fun shouldCheckInToday(
        isDebugBuild: Boolean,
        lastCheckedDay: String?,
        today: String,
    ): Boolean {
        if (isDebugBuild) return false
        if (today.isBlank()) return false
        return lastCheckedDay != today
    }

    /**
     * 计算指定时间戳对应的本地自然日键（yyyy-MM-dd）。
     */
    fun localDayKey(
        timeMs: Long,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): String {
        val cal = Calendar.getInstance(timeZone, Locale.US)
        cal.timeInMillis = timeMs
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH) + 1
        val day = cal.get(Calendar.DAY_OF_MONTH)
        return String.format(Locale.US, "%04d-%02d-%02d", year, month, day)
    }

    /**
     * 规范化传递给 MirrorChyan `current_version` 的版本号格式（统一带小写 `v` 前缀）。
     */
    fun normalizeVersionTag(versionName: String): String {
        val trimmed = versionName.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("v", ignoreCase = true)) {
            "v${trimmed.substring(1)}"
        } else {
            "v$trimmed"
        }
    }

    /**
     * 根据包名与版本后缀映射 MirrorChyan 发布通道。
     */
    fun resolveChannel(
        applicationId: String,
        versionName: String,
    ): String {
        val idLower = applicationId.trim().lowercase(Locale.US)
        val verLower = versionName.trim().lowercase(Locale.US)
        return if (
            idLower.endsWith(".beta") ||
            verLower.contains("-test") ||
            verLower.contains("-beta") ||
            verLower.contains("preview")
        ) {
            "beta"
        } else {
            "stable"
        }
    }

    /**
     * 构造 MirrorChyan `/latest` 请求 URL。
     * 注意: 不传入 `arch` 参数，该资源在 MirrorChyan 侧未拆分架构（传 `arch` 会返回 8001）。
     */
    fun buildLatestCheckInUrl(
        currentVersion: String,
        applicationId: String,
        userAgent: String = USER_AGENT_PARAM,
    ): String {
        val normalizedVersion = normalizeVersionTag(currentVersion)
        val channel = resolveChannel(applicationId, currentVersion)
        val params = buildList {
            add("os=android")
            add("channel=${encodeQuery(channel)}")
            add("user_agent=${encodeQuery(userAgent)}")
            if (normalizedVersion.isNotEmpty()) {
                add("current_version=${encodeQuery(normalizedVersion)}")
            }
        }
        return "$LATEST_ENDPOINT?${params.joinToString("&")}"
    }

    /**
     * 校验 MirrorChyan 响应是否确实命中有效资源接口（HTTP 2xx 且 JSON `code == 0`）。
     */
    fun isSuccessfulResponse(
        httpCode: Int,
        responseBody: String?,
    ): Boolean {
        if (httpCode !in 200..299) return false
        if (responseBody.isNullOrBlank()) return false
        return CODE_ZERO_REGEX.containsMatchIn(responseBody)
    }

    private fun encodeQuery(value: String): String =
        URLEncoder.encode(value, "UTF-8")
}
