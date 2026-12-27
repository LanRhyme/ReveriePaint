// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

enum class StudioNewsTone(val wire: String) {
    DEFAULT("default"),
    ACCENT("accent"),
    WARNING("warning"),
    ;

    companion object {
        fun fromWire(wire: String?): StudioNewsTone =
            entries.firstOrNull { it.wire == wire?.trim()?.lowercase() } ?: DEFAULT
    }
}

enum class StudioNewsActionType(val wire: String) {
    NONE("none"),
    URL("url"),
    PLUGIN_MARKET("plugin_market"),
    CHANGELOG("changelog"),
    CHECK_UPDATE("check_update"),
    ;

    companion object {
        fun fromWire(wire: String?): StudioNewsActionType =
            entries.firstOrNull { it.wire == wire?.trim()?.lowercase() } ?: NONE
    }
}

data class StudioNewsAction(
    val type: StudioNewsActionType = StudioNewsActionType.NONE,
    val label: String = "",
    val target: String? = null,
)

data class StudioNewsItem(
    val id: String,
    val tag: String,
    val title: String,
    val summary: String,
    val bodyMarkdown: String = "",
    val coverUrl: String? = null,
    val publishedAt: String = "",
    val tone: StudioNewsTone = StudioNewsTone.DEFAULT,
    val pinned: Boolean = false,
    val priority: Int = 0,
    val action: StudioNewsAction = StudioNewsAction(),
    val isLocalFallback: Boolean = false,
)

data class CachedStudioNewsState(val feed: StudioNewsFeed, val fetchedAtMs: Long)

data class StudioNewsFeed(
    val enabled: Boolean = true,
    val updatedAt: String = "",
    val carouselIntervalMs: Long = DEFAULT_CAROUSEL_INTERVAL_MS,
    val items: List<StudioNewsItem> = emptyList(),
) {
    companion object {
        const val DEFAULT_CAROUSEL_INTERVAL_MS = 6000L
        const val AUTO_REFRESH_COOLDOWN_MS = 5 * 60 * 1000L
        const val DEFAULT_PRIMARY_FEED_URL = "https://revp-news.lanrhyme.top/feed.json"
        const val DEFAULT_PAGES_FALLBACK_URL = "https://reveriepaint-news.pages.dev/feed.json"
    }
}

/** Keep the bundled release visible when the news service is offline or has no active articles. */
fun localStudioNews(
    rawText: String, version: String, badge: String, fallbackSummary: String,
    changelogActionLabel: String, title: (String) -> String,
): StudioNewsItem {
    val lines = rawText.lines()
    val versionLine = lines.firstOrNull { it.trim().startsWith("## ") }
    val versionTag = versionLine
        ?.let { Regex("""\[([^\]]+)]""").find(it)?.groupValues?.getOrNull(1) }
        ?.takeIf { it.isNotBlank() }
        ?: "v${version}"

    val sectionLines = lines
        .asSequence()
        .dropWhile { it != versionLine }
        .drop(1)
        .takeWhile { !it.trim().startsWith("## ") }
        .toList()

    val highlights = sectionLines
        .asSequence()
        .map { it.trim() }
        .filter { it.startsWith("- ") }
        .map { line ->
            val cleaned = line.removePrefix("- ").trim()
            val boldTitle = Regex("""^\*\*([^*]+)\*\*[:\uFF1A]?""").find(cleaned)?.groupValues?.getOrNull(1)
            boldTitle ?: cleaned
                .replace("**", "")
                .replace("`", "")
                .replace(Regex("""\[([^\]]+)]\([^)]+\)"""), "$1")
        }
        .filter { it.isNotBlank() }
        .take(3)
        .toList()

    val summary = if (highlights.isNotEmpty()) {
        highlights.joinToString(" · ")
    } else {
        fallbackSummary
    }

    val bodyMarkdown = sectionLines.joinToString("\n").trim().ifEmpty { summary }

    return StudioNewsItem(
        id = "release_$versionTag",
        tag = badge,
        title = title(versionTag),
        summary = summary,
        bodyMarkdown = bodyMarkdown,
        tone = StudioNewsTone.DEFAULT,
        action = StudioNewsAction(
            type = StudioNewsActionType.CHANGELOG,
            label = changelogActionLabel,
        ),
        isLocalFallback = true,
    )
}
