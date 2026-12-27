/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import com.reverie.paint.core.backup.BackupCategory
import com.reverie.paint.core.sync.ManifestEntry
import com.reverie.paint.model.sync.RemoteEntry
import com.reverie.paint.core.sync.SyncCategory
import com.reverie.paint.model.sync.SyncClient
import com.reverie.paint.core.sync.SyncConfigSnapshots
import com.reverie.paint.core.sync.SyncEngine
import com.reverie.paint.model.sync.SyncException
import com.reverie.paint.core.sync.SyncSource
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncConfigSnapshotsTest {

    private class FakeSyncClient : SyncClient {
        val files = LinkedHashMap<String, ByteArray>()
        private var versionSeq = 0
        val etags = LinkedHashMap<String, String>()

        override fun list(remotePath: String): List<RemoteEntry> {
            val prefix = if (remotePath.isEmpty()) "" else "$remotePath/"
            val dirs = LinkedHashSet<String>()
            val out = ArrayList<RemoteEntry>()
            for ((path, data) in files) {
                if (!path.startsWith(prefix)) continue
                val rest = path.substring(prefix.length)
                if (rest.isEmpty()) continue
                val slash = rest.indexOf('/')
                if (slash >= 0) {
                    dirs.add(prefix + rest.substring(0, slash))
                } else {
                    out.add(RemoteEntry(path, false, data.size.toLong(), 0L, etags[path]))
                }
            }
            for (d in dirs) out.add(RemoteEntry(d, true, 0L, 0L, null))
            return out
        }

        override fun stat(remotePath: String): RemoteEntry? {
            val data = files[remotePath] ?: return null
            return RemoteEntry(remotePath, false, data.size.toLong(), 0L, etags[remotePath])
        }

        override fun mkdir(remotePath: String) = Unit
        override fun putFile(remotePath: String, file: File) {
            files[remotePath] = file.readBytes()
            etags[remotePath] = "v${++versionSeq}"
        }

        override fun getToFile(remotePath: String, target: File) {
            val data = files[remotePath] ?: throw SyncException(SyncException.Kind.NOT_FOUND, "missing")
            target.parentFile?.mkdirs()
            target.writeBytes(data)
        }

        override fun getText(remotePath: String): String {
            val data = files[remotePath] ?: throw SyncException(SyncException.Kind.NOT_FOUND, "missing")
            return String(data, Charsets.UTF_8)
        }

        override fun putText(remotePath: String, text: String) {
            files[remotePath] = text.toByteArray(Charsets.UTF_8)
            etags[remotePath] = "v${++versionSeq}"
        }

        override fun delete(remotePath: String) {
            files.remove(remotePath)
            etags.remove(remotePath)
        }

        override fun conflictRename(remotePath: String, suffix: String): String = "$remotePath$suffix"
    }

    @Test
    fun `isSyncable rejects reserved root categories`() {
        assertTrue(SyncEngine.isSyncable("art.revp"))
        assertTrue(SyncEngine.isSyncable("folder/art.revp"))
        assertFalse(SyncEngine.isSyncable("timelapse/x.revp"))
        assertFalse(SyncEngine.isSyncable("references/x.revp"))
        assertFalse(SyncEngine.isSyncable("config/x.revp"))
        assertFalse(SyncEngine.isSyncable("brushes/x.revp"))
        assertFalse(SyncEngine.isSyncable("autosave_history/x.revp"))
        assertFalse(SyncEngine.isSyncable("autosave/x.revp"))
    }

    @Test
    fun `listRemote for ARTWORKS ignores disabled reserved root directories`() {
        val root = Files.createTempDirectory("sync-reserved").toFile()
        try {
            val client = FakeSyncClient()
            client.putText("work.revp", "ok")
            client.putText("timelapse/proj/frame.png", "frame")
            client.putText("references/ref_images/r.png", "ref")
            client.putText("config/preferences.json", "{}")
            client.putText("autosave_history/snap.revp", "snap")

            // Only ARTWORKS with root "" is enabled (AUTOSAVE/TIMELAPSE/REFERENCES are disabled)
            val sources = listOf(SyncSource(SyncCategory.ARTWORKS, root, "") { SyncEngine.isSyncable(it) })
            val listed = SyncEngine.listRemote(client, sources, SyncCategory.ARTWORKS).map { it.path }
            assertEquals(listOf("work.revp"), listed)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `SyncConfigSnapshots supports UPLOAD RESTORE and TWO_WAY merge`() {
        val client = FakeSyncClient()
        var localSet = linkedSetOf("A")

        val item = SyncConfigSnapshots.SnapshotItem(
            category = BackupCategory.PALETTES,
            remotePath = "config/palettes.json",
            readLocalBytes = { localSet.joinToString(",").toByteArray(Charsets.UTF_8) },
            applyRemoteBytes = { bytes ->
                val incoming = String(bytes, Charsets.UTF_8).split(',').filter { it.isNotEmpty() }
                localSet.addAll(incoming)
            },
        )

        // 1. UPLOAD initial local state
        val up1 = SyncConfigSnapshots.sync(client, listOf(item), emptyMap(), SyncConfigSnapshots.Mode.UPLOAD)
        assertEquals(1, up1.uploaded)
        assertEquals("A", client.getText("config/palettes.json"))

        // 2. Simulate another device updating remote to include "B" while local also adds "C"
        client.putText("config/palettes.json", "A,B")
        localSet = linkedSetOf("A", "C")

        // 3. TWO_WAY pulls "B", merges to "A,C,B", and re-uploads merged snapshot
        val twoWay = SyncConfigSnapshots.sync(client, listOf(item), up1.manifest, SyncConfigSnapshots.Mode.TWO_WAY)
        assertEquals(1, twoWay.updated)
        assertEquals(1, twoWay.uploaded)
        assertTrue(BackupCategory.PALETTES in twoWay.appliedCategories)
        assertEquals(setOf("A", "B", "C"), localSet)
        assertEquals("A,C,B", client.getText("config/palettes.json"))

        // 4. Subsequent RESTORE when remote changed applies cleanly
        client.putText("config/palettes.json", "A,B,C,D")
        val restore = SyncConfigSnapshots.sync(client, listOf(item), twoWay.manifest, SyncConfigSnapshots.Mode.RESTORE)
        assertEquals(1, restore.updated)
        assertTrue("D" in localSet)
        assertEquals(ManifestEntry(SyncEngine.sha256("A,C,B,D".toByteArray()), client.stat("config/palettes.json")!!.etag!!), restore.manifest["config/palettes.json"])
    }
}
