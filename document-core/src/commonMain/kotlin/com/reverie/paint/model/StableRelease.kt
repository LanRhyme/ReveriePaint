// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** The public updater follows stable releases only. Atom and mirror responses lack GitHub's flags. */
object StableRelease {
    private val tagPattern = Regex("""[vV]?[0-9]+\.[0-9]+\.[0-9]+""")

    fun tag(raw: String, draft: Boolean = false, prerelease: Boolean = false): String? =
        raw.trim().takeIf { !draft && !prerelease && tagPattern.matches(it) }

    // A release title can be arbitrary. Prefer the tag in the alternate link when present.
    fun atomTag(title: String, link: String): String? {
        val path = link.substringBefore('?').substringBefore('#').trimEnd('/')
        return tag(path.substringAfter("/releases/tag/", title))
    }
}
