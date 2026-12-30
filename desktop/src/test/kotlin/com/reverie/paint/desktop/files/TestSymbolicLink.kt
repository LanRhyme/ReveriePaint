// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue

/** Some Windows hosts lack the link privilege. Wine may even return success without a directory entry. */
internal fun createTestSymbolicLink(link: File, target: File) {
    val path = link.toPath()
    try {
        Files.createSymbolicLink(path, target.toPath())
    } catch (error: IOException) {
        if (File.separatorChar != '\\') throw error
        assumeTrue("Symbolic link unavailable", false)
    } catch (_: UnsupportedOperationException) {
        assumeTrue("File system lacks symbolic link support", false)
    }
    if (File.separatorChar == '\\') {
        assumeTrue("Symbolic link unavailable", !Files.notExists(path, NOFOLLOW_LINKS))
    }
    assertTrue(Files.isSymbolicLink(path))
}
