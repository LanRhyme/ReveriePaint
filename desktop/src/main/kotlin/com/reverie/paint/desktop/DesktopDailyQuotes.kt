// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.atomicWrite
import com.reverie.paint.model.CachedDailyQuote
import com.reverie.paint.studio.home.persistentDailyQuotes
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.Properties

internal class DesktopDailyQuotes(directory: File) {
    private val cache = directory.resolve("daily-quote.properties")
    val actions = persistentDailyQuotes(load = ::read, save = ::write)

    internal fun read(chinese: Boolean): CachedDailyQuote? {
        if (!Files.isRegularFile(cache.toPath(), NOFOLLOW_LINKS)) return null
        val fields = Properties()
        val bytes = Files.newInputStream(cache.toPath(), NOFOLLOW_LINKS).use { it.readNBytes(16_385) }
        if (bytes.size > 16_384) return null
        bytes.inputStream().use { fields.load(it) }
        return CachedDailyQuote.read(chinese) { fields.getProperty(it) }
    }

    internal fun write(fields: Map<String, String>) {
        Files.createDirectories(cache.parentFile.toPath())
        atomicWrite(cache) { out -> Properties().apply { putAll(fields) }.writeSettings(out) }
    }
}
