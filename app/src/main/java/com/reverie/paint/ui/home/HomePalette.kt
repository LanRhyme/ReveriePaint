// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.home

import com.reverie.paint.studio.home.HomePalette
import com.reverie.paint.ui.theme.AppColors

internal fun AppColors.homePalette() =
    HomePalette(bg, panel, panelHi, text, subText, icon, accent, accentHi, onAccent, hairline)
