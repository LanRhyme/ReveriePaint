// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.atomicWrite
import com.reverie.paint.model.plugin.ResourcePack
import com.reverie.paint.model.plugin.ResourcePackArchive
import com.reverie.paint.model.plugin.resolvePluginUpgradeAuth
import com.reverie.paint.studio.StudioPalettes
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.util.Properties
import org.json.JSONArray
import org.json.JSONObject

internal val desktopHostVersion by lazy {
    val input = checkNotNull(DesktopResourcePacks::class.java.getResourceAsStream("/reverie-version.properties"))
    input.use { Properties().apply { load(it) }.getProperty("version") }.also { require(it.isNotBlank()) }
}

/** One bounded catalog. A single atomic replacement commits both content and matching user approval. */
internal class DesktopResourcePacks(private val directory: File) {
    private val file = directory.resolve("resource-packs.json")
    private val lock = directory.resolve("resource-packs.lock")

    fun restore(): List<ResourcePack> = read().map { it.pack }

    private fun read(): List<ResourcePackArchive> {
        val contents = try {
            Files.newInputStream(file.toPath(), NOFOLLOW_LINKS).use { it.readNBytes(MAX_BYTES + 1) }
        } catch (_: NoSuchFileException) {
            return emptyList()
        }
        require(contents.size <= MAX_BYTES)
        return ResourcePackArchive.storedList(
            contents.decodeToString(throwOnInvalidSequence = true), desktopHostVersion, MAX_PACKS,
        )
    }

    private fun update(
        expected: List<ResourcePack>, edit: (MutableList<ResourcePackArchive>) -> Unit,
    ): List<ResourcePack> {
        Files.createDirectories(directory.toPath())
        var result = expected
        withLibraryLock(lock) {
            val current = read()
            // Consent is for the exact version displayed by this instance, even during concurrent updates.
            require(current.map { it.pack } == expected)
            val changed = current.toMutableList().also(edit)
            require(changed.size <= MAX_PACKS)
            val bytes = JSONObject().put("version", 1).put("packs", JSONArray(changed.map { it.stored() }))
                .toString().encodeToByteArray()
            require(bytes.size <= MAX_BYTES)
            val next = changed.map { it.pack }
            atomicWrite(file) { it.write(bytes) }
            result = next
        }
        return result
    }

    fun install(expected: List<ResourcePack>, archive: ResourcePackArchive) = update(expected) { records ->
        val index = records.indexOfFirst { it.pack.id == archive.pack.id }
        val previous = records.getOrNull(index)?.pack?.auth
        val auth = resolvePluginUpgradeAuth(previous, archive.pack.auth.declared)
        if (index >= 0) records[index] = archive.withAuth(auth) else records.add(archive.withAuth(auth))
    }

    fun uninstall(expected: List<ResourcePack>, id: String) = update(expected) { records ->
        require(records.removeAll { it.pack.id == id })
    }

    fun setEnabled(
        expected: List<ResourcePack>, ids: Set<String>, enabled: Boolean, confirmPermission: Boolean = false,
    ) = update(expected) { records ->
        require(ids.isNotEmpty() && records.count { it.pack.id in ids } == ids.size)
        require(!confirmPermission || enabled && ids.size == 1)
        records.replaceAll { archive ->
            if (archive.pack.id !in ids) return@replaceAll archive
            val auth = archive.pack.auth
            val granted = if (confirmPermission) auth.declared else auth.granted
            archive.withAuth(auth.copy(enabled = enabled, granted = granted))
        }
    }

    private companion object {
        const val MAX_BYTES = 4 * 1024 * 1024
        const val MAX_PACKS = 32
    }
}

/** Stage all additions before touching either the user's swatches or the persisted palette library. */
internal fun ResourcePack.copyPalettes(source: StudioPalettes): StudioPalettes {
    require(enabled && palettes.isNotEmpty())
    val staged = StudioPalettes()
    staged.restore(source.users, source.selectedId, source.recent)
    for (palette in palettes) {
        val name = palette.name.take(StudioPalettes.MAX_NAME_LENGTH).dropLastWhile { it.isHighSurrogate() }
        val original = staged.users.find { it.name == name && it.colors == palette.colors }
        if (original != null) staged.select(original.id)
        else require(staged.create(name, palette.colors))
    }
    return staged
}
