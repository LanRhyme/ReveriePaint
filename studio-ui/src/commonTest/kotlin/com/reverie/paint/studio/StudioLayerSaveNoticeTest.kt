// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.studio.resources.*
import kotlin.test.*

class StudioLayerSaveNoticeTest {
    @Test fun maskPaddingWarningPreservesEveryLinkNoticeAndOnlyAppearsForExplicitDefaults() {
        for (clones in listOf(false, true)) for (local in listOf(false, true)) {
            val actions = StudioActions()
            val links = when {
                clones && local -> Res.string.tree_links_saved
                clones -> Res.string.tree_clone_saved
                local -> Res.string.tree_local_saved
                else -> null
            }
            actions.revpSaved(clones, local)
            assertEquals(links, actions.message)
            assertNull(actions.argument)
            actions.revpSaved(clones, local, maskDefaults = true)
            assertEquals(Res.string.tree_mask_defaults_saved, actions.message)
            assertEquals(links, actions.argument)
            assertEquals(Res.drawable.ic_save, actions.icon)
            actions.templateSaved()
            assertEquals(Res.string.template_save_success, actions.message)
            assertNull(actions.argument)
        }
    }
}
