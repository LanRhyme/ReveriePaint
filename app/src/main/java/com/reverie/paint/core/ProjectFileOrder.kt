// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import java.io.File

/** A concurrent save can change file times mid-sort. Compare one snapshot per entry. */
internal fun Array<File>.newestProjectsFirst(): List<File> =
    map { it to it.lastModified() }.sortedByDescending { it.second }.map { it.first }
