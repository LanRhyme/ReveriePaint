/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import org.junit.Assert.*
import org.junit.Test

class ViewModelStateIsolationTest {
    @Test fun `panel selection and group collapse belong to one canvas`() {
        val first = PanelSessionState()
        val second = PanelSessionState()
        first.selectedPanelId = 17L
        first.panelDefaultCollapseNames.add("A")
        first.panelDivideMode = true
        assertNull(second.selectedPanelId)
        assertTrue(second.panelDefaultCollapseNames.isEmpty())
        assertFalse(second.panelDivideMode)
    }

    @Test fun `plugin prompts and form loads are local to their owner`() {
        val first = PluginManagerState()
        val second = PluginManagerState()
        first.pluginManagerOpen = true
        first.pluginFormLoadingStoreId = "example"
        first.pendingPermissionPromptIds.add("example")
        assertFalse(second.pluginManagerOpen)
        assertNull(second.pluginFormLoadingStoreId)
        assertTrue(second.pendingPermissionPromptIds.isEmpty())
    }

    @Test fun `script and filter generations cannot invalidate another owner`() {
        val script = PluginScriptState()
        val filter = PluginFilterState()
        script.docGeneration++
        script.pluginScriptBusy = true
        filter.pfGeneration++
        filter.pfWriteTargets[0] = 9
        assertEquals(0, PluginScriptState().docGeneration)
        assertFalse(PluginScriptState().pluginScriptBusy)
        val next = PluginFilterState()
        assertEquals(0, next.pfGeneration)
        assertEquals(0, next.pfWriteTargets[0])
    }
}
