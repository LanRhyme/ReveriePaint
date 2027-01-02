// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.theme;

import androidx.compose.runtime.ProvidableCompositionLocal;
import top.reverienook.revo.ui.RevoColors;
import top.reverienook.revo.ui.RevoThemeKt;

// Maven 0.1.3 与新版的 JVM getter 相同，但 0.1.3 的 Kotlin 声明仍为 internal。
// 升级到公开该属性的版本后，直接在 PaintRevoTheme 中导入 LocalRevoColors 即可。
final class RevoPaletteCompat {
    static final ProvidableCompositionLocal<RevoColors> LOCAL_COLORS = RevoThemeKt.getLocalRevoColors();

    private RevoPaletteCompat() {}
}
