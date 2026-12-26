// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.util.UUID

/** A sibling stays locked even when the library itself is replaced atomically. Never block the EDT on a lock. */
internal fun withLibraryLock(file: File, update: () -> Unit) {
    try {
        FileChannel.open(file.toPath(), CREATE, WRITE, NOFOLLOW_LINKS).use { channel ->
            val lock = channel.tryLock() ?: throw IOException("Library is busy")
            lock.use { update() }
        }
    } catch (busy: OverlappingFileLockException) {
        throw IOException("Library is busy", busy)
    }
}

internal class LibraryUpdate<T>(val items: List<T>, val selectedId: String?)

/** Three-way merge for ordered, individually editable assets with stable IDs. */
internal fun <T : Any> mergeLibrary(
    loaded: List<T>, remote: List<T>, current: List<T>, selection: String?, limit: Int,
    key: (T) -> String, renameId: (T, String) -> T,
): LibraryUpdate<T> {
    val before = loaded.associateBy(key)
    val saved = remote.associateBy(key)
    val local = current.associateBy(key)
    val ids = saved.keys + local.keys
    var selected = selection
    val merged = mutableListOf<T>()
    for (id in ids) {
        val theirs = saved[id]
        val ours = local[id]
        when {
            theirs == ours || ours == before[id] -> theirs?.let(merged::add)
            theirs == before[id] -> ours?.let(merged::add)
            // An edit survives a concurrent deletion. Keep divergent edits, including when two
            // instances independently assigned the same ID to two different additions.
            ours == null -> merged.add(checkNotNull(theirs))
            theirs == null -> merged.add(ours)
            else -> {
                merged.add(theirs)
                val replacement = UUID.randomUUID().toString()
                merged.add(renameId(ours, replacement))
                if (selected == id) selected = replacement
            }
        }
    }
    if (merged.size > limit) throw IOException("Library capacity exceeded")
    return LibraryUpdate(merged, selected)
}
