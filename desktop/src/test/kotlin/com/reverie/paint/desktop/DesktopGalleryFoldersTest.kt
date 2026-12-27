// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.studio.home.GalleryFolders
import java.io.File
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopGalleryFoldersTest {
    @Test
    fun membershipFollowsTheOriginalFileEvenWhenGalleryIndicesAreSkippedOrReordered() {
        val paths = listOf(File("/one A.ora"), File("/two B.revp"), File("/three C.png"))
        val folders = GalleryFolders()
        folders.restore(
            listOf("草稿", "草稿/🐈"), mapOf(paths[1].path to "草稿/🐈"), mapOf("草稿" to paths[1].path),
        )
        val values = Properties()
        paths.forEachIndexed { i, file -> values.setProperty("gallery_$i", file.path) }
        values.storeGalleryFolders(folders, paths)
        values.remove("gallery_0")
        values.setProperty("gallery_member_2", "99999")
        val restored = GalleryFolders()
        values.restoreGalleryFolders(restored, paths.drop(1).reversed())
        assertEquals(folders.membership, restored.membership)
        assertEquals(folders.folders, restored.folders)
        assertEquals(folders.covers, restored.covers)
        restored.retain(setOf(paths[2].path))
        assertEquals(emptyMap(), restored.membership)
        assertEquals(emptyMap(), restored.covers)
    }
}
