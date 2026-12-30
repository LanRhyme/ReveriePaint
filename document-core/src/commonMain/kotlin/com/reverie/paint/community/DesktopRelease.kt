// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.community

import com.reverie.paint.model.StableRelease
import com.reverie.paint.model.VersionComparator

/** A stable GitHub release. Only a verified portable archive for the requested platform enables the link. */
data class DesktopRelease(val tag: String, val available: Boolean) {
    init {
        require(validDesktopTag(tag))
    }

    val url: String? = if (available) "https://github.com/LanRhyme/ReveriePaint/releases/tag/$tag" else null

    fun isNewerThan(currentVersion: String): Boolean =
        available && validInstalledVersion(currentVersion) && VersionComparator.isNewerVersion(tag, currentVersion)
}

// CI publishes vX.Y.Z and preserves the lowercase prefix in both portable archive names.
internal fun validDesktopTag(tag: String, draft: Boolean = false, prerelease: Boolean = false): Boolean =
    tag.startsWith('v') && validCore(tag, draft, prerelease)

// VersionComparator tolerates irregular input by defaulting invalid or overflowing components to zero.
// A failed parse must never turn a downgrade into an update offer.
private fun validCore(core: String, draft: Boolean = false, prerelease: Boolean = false): Boolean =
    StableRelease.tag(core, draft, prerelease) == core &&
        core.trimStart('v', 'V').split('.').all { it.toIntOrNull()?.toString() == it }

private val localSuffix = Regex("""[A-Za-z]+(?:[._-]?([0-9]+))?""")

private fun validInstalledVersion(version: String): Boolean {
    val core = version.substringBefore('-')
    if (!validCore(core)) return false
    if (version == core) return true
    val match = localSuffix.matchEntire(version.substringAfter('-')) ?: return false
    val number = match.groupValues[1]
    return number.isEmpty() || number.toIntOrNull() != null
}
