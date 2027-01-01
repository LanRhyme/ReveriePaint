/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

/** The catalog comes from the toolbar editor, including tools that are currently unpinned. */
class ToolIconPack(ids: Collection<String>) {
    private val byFilename = ids.associateBy(::filename)

    companion object {
        fun filename(id: String) = "$id.png"
    }

    class TooLarge : Exception()
    enum class Reason { UNKNOWN, DUPLICATE, INVALID, TOO_LARGE }
    data class Skipped(val path: String, val reason: Reason)
    data class Match<T>(val id: String, val path: String, val image: T)
    data class Preview<T>(val matches: List<Match<T>>, val skipped: List<Skipped>)

    internal fun target(name: String): String? {
        val path = name.replace('\\', '/')
        if (path.startsWith('/') || ':' in path || path.split('/').any { it == ".." || it == "__MACOSX" }) {
            return null
        }
        return byFilename[path.substringAfterLast('/').lowercase()]
    }
}
