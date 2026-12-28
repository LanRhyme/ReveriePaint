// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.jetbrains.skiko.GraphicsApi

class DesktopDialogRenderingTest {
    private fun option(os: String, api: GraphicsApi, explicit: String? = null): String? {
        val properties = Properties()
        properties.setProperty("os.name", os)
        if (explicit != null) properties.setProperty("sun.java2d.d3d", explicit)
        configureDialogRendering(properties, api)
        return properties.getProperty("sun.java2d.d3d")
    }

    @Test fun windowsSoftwareModeAvoidsDirect3dForDialogsAndHonorsExplicitOverrides() {
        for (api in listOf(GraphicsApi.SOFTWARE_COMPAT, GraphicsApi.SOFTWARE_FAST)) {
            assertEquals("false", option("Windows 11", api))
            assertEquals("true", option("Windows 10", api, "true"))
            assertNull(option("Linux", api))
        }
        assertNull(option("Windows 11", GraphicsApi.DIRECT3D))
        assertNull(option("Windows 11", GraphicsApi.OPENGL))
    }
}
