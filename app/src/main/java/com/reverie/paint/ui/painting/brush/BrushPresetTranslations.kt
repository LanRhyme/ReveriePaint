/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import android.content.Context
import androidx.core.os.ConfigurationCompat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 官方 Krita 自带笔刷预设译名。
 *
 * 译名表不在代码里，按当前应用语言从 `assets/i18n/brush_names/<locale>.json` 加载并缓存；
 * 用户导入的自定义笔刷查不到译名时保留原名，绝不强行改写。
 * 生成/同步脚本：`scripts/sync_brush_names.py`（支持从 Krita `.po` 提取）。
 */
object BrushPresetTranslations {
    private val cache = ConcurrentHashMap<String, Map<String, String>>()

    @Volatile
    private var loadedTag: String? = null

    @Volatile
    private var loadedNames: Map<String, String> = emptyMap()

    /** 按当前应用语言加载（语言切换后自动重载）。 */
    fun ensureLoaded(context: Context) {
        val locale = currentLocale(context)
        val tag = BrushNameTranslationTable.localeTag(locale)
        if (tag == loadedTag) return
        synchronized(this) {
            if (tag == loadedTag) return
            loadedNames = cache[tag] ?: load(context, tag).also { cache[tag] = it }
            loadedTag = tag
        }
    }

    private fun currentLocale(context: Context): Locale =
        ConfigurationCompat.getLocales(context.resources.configuration)[0] ?: Locale.getDefault()

    private fun load(context: Context, tag: String): Map<String, String> {
        for (candidate in BrushNameTranslationTable.candidates(tag)) {
            val json = runCatching {
                context.assets.open("${BrushNameTranslationTable.ASSET_ROOT}/$candidate.json")
                    .bufferedReader(Charsets.UTF_8)
                    .use { it.readText() }
            }.getOrNull() ?: continue
            val names = BrushNameTranslationTable.parse(json)
            if (names.isNotEmpty() || candidate == "en") return names
        }
        return emptyMap()
    }

    /** 预设名的当前语言译名；没有译名（含用户自定义笔刷）返回 null。 */
    fun translation(context: Context?, presetName: String): String? {
        if (context != null) ensureLoaded(context)
        return BrushNameTranslationTable.lookup(loadedNames, presetName)
    }

    /** 展示用译名；未加载或无译名返回 null，调用侧回落到原名。 */
    fun getTranslatedDisplayName(context: Context?, presetName: String): String? =
        translation(context, presetName)

    fun isChineseLanguage(context: Context? = null): Boolean {
        val locale = if (context != null) currentLocale(context) else Locale.getDefault()
        return locale.language.equals("zh", ignoreCase = true)
    }
}
