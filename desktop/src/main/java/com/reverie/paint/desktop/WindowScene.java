// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop;

import androidx.compose.runtime.ProvidableCompositionLocal;
import androidx.compose.ui.scene.ComposeScene;
import androidx.compose.ui.scene.ComposeScene_skikoKt;

/**
 * Compose Desktop 1.11 exposes the scene local in its JVM ABI. Its replacement
 * ComposeSceneContext has no pointer dispatcher. Keep this dependency here so
 * a changed ABI leaves the normal AWT path active on an upgrade.
 */
final class WindowScene {
    private WindowScene() {}

    @SuppressWarnings("deprecation")
    static ProvidableCompositionLocal<ComposeScene> local() {
        try {
            return ComposeScene_skikoKt.getLocalComposeScene();
        } catch (LinkageError unavailable) {
            return null;
        }
    }
}
