// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.plugin.ResourcePack
import com.reverie.paint.model.plugin.ResourcePackArchive
import com.reverie.paint.studio.home.ResourcePackActions
import com.reverie.paint.studio.home.ResourcePackImport
import com.reverie.paint.studio.resources.*

internal fun DesktopController.resourcePackActions(): ResourcePackActions {
    val store = prefs.resourcePacks
    fun change(
        edit: (List<ResourcePack>) -> List<ResourcePack>, done: (List<ResourcePack>) -> Unit = {},
    ) {
        val expected = state.resourcePacks
        transferAsset({ edit(expected) }, failureMessage = Res.string.plugin_pack_store_error) { changed ->
            state.resourcePacks = changed
            done(changed)
        }
    }

    return ResourcePackActions(
        loadError = prefs.resourcePackLoadError,
        inspect = { title, ready ->
            assetFile(title, listOf("revplugin"), save = false, transfer = { file ->
                try {
                    Result.success(ResourcePackArchive.read(file, desktopHostVersion))
                } catch (failure: Exception) {
                    Result.failure(failure)
                }
            }) { result ->
                result.fold(
                    onSuccess = { archive ->
                        ready(ResourcePackImport(archive.pack) { installed ->
                            change({ store.install(it, archive) }) { items ->
                                installed(items.first { it.id == archive.pack.id })
                            }
                        })
                    },
                    onFailure = { failure ->
                        val message = when (failure) {
                            is UnsupportedOperationException -> Res.string.plugin_pack_support
                            is ResourcePackArchive.IncompatibleVersion -> Res.string.plugin_pack_version
                            else -> Res.string.plugin_pack_invalid
                        }
                        session.error = SessionError(Res.string.plugin_install_error_title, description = message)
                    },
                )
            }
        },
        uninstall = { id -> change({ store.uninstall(it, id) }) },
        setEnabled = { ids, enabled, approved -> change({ store.setEnabled(it, ids, enabled, approved) }) },
        copyPalettes = { pack, copied ->
            val staged = try {
                require(pack in state.resourcePacks)
                pack.copyPalettes(state.palettes)
            } catch (_: IllegalArgumentException) {
                session.error = SessionError(Res.string.palettes_full)
                null
            }
            if (staged != null) {
                transferAsset(
                    { prefs.paletteStore.save(staged) }, failureMessage = Res.string.plugin_pack_store_error,
                ) {
                    state.palettes.restore(staged.users, staged.selectedId, state.palettes.recent)
                    copied()
                }
            }
        },
    )
}
