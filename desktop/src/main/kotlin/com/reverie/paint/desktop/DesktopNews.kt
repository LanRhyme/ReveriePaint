// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.community.ProjectCommunity
import com.reverie.paint.desktop.files.atomicWrite
import com.reverie.paint.desktop.files.withImageReader
import com.reverie.paint.model.*
import com.reverie.paint.studio.home.HomePalette
import com.reverie.paint.studio.home.ReleaseNotesDialog
import com.reverie.paint.studio.home.StudioNews
import com.reverie.paint.studio.home.StudioNewsSource
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.Locale
import javax.imageio.stream.MemoryCacheImageInputStream

internal class DesktopNewsStore(
    directory: File,
    private val fetch: (String) -> ByteArray? = ProjectCommunity::news,
    private val clock: () -> Long = System::currentTimeMillis,
    private val enabled: Boolean = true,
) {
    private val file = directory.resolve("studio_news.json")
    private var lastAttempt: Long? = null

    fun source(locale: Locale): StudioNewsSource {
        val chinese = ReleaseNotesLocalizer.shouldPreferChinese(locale)
        return StudioNewsSource(
            version = desktopHostVersion, locale = locale,
            changelog = { desktopBundledChangelog(locale) },
            cached = { cached(chinese) },
            refresh = { refresh(chinese, it) },
            cover = { url ->
                if (!enabled) null else ProjectCommunity.newsCover(url)?.let { bytes ->
                    MemoryCacheImageInputStream(bytes.inputStream()).use { input ->
                        withImageReader(input, bytes.firstOrNull() == 0x89.toByte(), 4096, 4096) { reader, w, h ->
                            val step = (maxOf(w, h) + 959) / 960
                            val options = reader.defaultReadParam.apply { setSourceSubsampling(step, step, 0, 0) }
                            reader.read(0, options).toComposeImageBitmap()
                        }
                    }
                }
            },
        )
    }

    private fun parse(raw: ByteArray, chinese: Boolean, fetchedAt: Long): CachedStudioNewsState {
        require(raw.size <= ProjectCommunity.NEWS_LIMIT)
        val feed = StudioNewsFeedParser.parseFeed(
            raw.decodeToString(throwOnInvalidSequence = true), chinese, desktopHostVersion, clock(),
        )
        // Desktop cannot install Android updates or launch the Android plugin market.
        val items = feed.items.map {
            when (it.action.type) {
                StudioNewsActionType.PLUGIN_MARKET, StudioNewsActionType.CHECK_UPDATE ->
                    it.copy(action = StudioNewsAction())
                else -> it
            }
        }
        return CachedStudioNewsState(feed.copy(items = items), fetchedAt)
    }

    @Synchronized
    fun cached(chinese: Boolean): CachedStudioNewsState? = runCatching {
        if (!enabled) return null
        val path = file.toPath()
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return null
        val raw = Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readNBytes(ProjectCommunity.NEWS_LIMIT + 1) }
        parse(raw, chinese, file.lastModified()).also { if (lastAttempt == null) lastAttempt = it.fetchedAtMs }
    }.getOrNull()

    @Synchronized
    fun refresh(chinese: Boolean, force: Boolean): CachedStudioNewsState? {
        if (!enabled) return null
        val now = clock()
        if (!force && lastAttempt?.let { now - it in 0 until StudioNewsFeed.AUTO_REFRESH_COOLDOWN_MS } == true) {
            return null
        }
        lastAttempt = now
        val endpoints = listOf(StudioNewsFeed.DEFAULT_PRIMARY_FEED_URL, StudioNewsFeed.DEFAULT_PAGES_FALLBACK_URL)
        for (endpoint in endpoints) {
            val raw = runCatching { fetch(if (force) "$endpoint?t=$now" else endpoint) }.getOrNull() ?: continue
            val result = runCatching { parse(raw, chinese, now) }.getOrNull() ?: continue
            runCatching {
                file.parentFile.mkdirs()
                atomicWrite(file) { it.write(raw) }
            }
            return result
        }
        return null
    }
}

@Composable
internal fun DesktopStudioNews(store: DesktopNewsStore, colors: HomePalette, speed: UiAnimationSpeed, editing: Boolean) {
    val tag = androidx.compose.ui.text.intl.Locale.current.toLanguageTag()
    val source = remember(store, tag) { store.source(Locale.forLanguageTag(tag)) }
    var notes by remember { mutableStateOf(false) }
    StudioNews(source, colors, null, speed, editing, onChangelog = { notes = true })
    if (notes) ReleaseNotesDialog(remember(source) { desktopAboutData(source.locale) }) { notes = false }
}
