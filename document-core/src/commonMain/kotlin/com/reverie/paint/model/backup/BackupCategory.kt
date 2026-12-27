/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model.backup

enum class BackupCategory(val id: String) {
    PROJECTS("projects"),
    AUTOSAVE("autosave"),
    BRUSHES("brushes"),
    PALETTES("palettes"),
    SETTINGS_LAYOUT("settings_layout"),
    SHORTCUTS_STYLUS("shortcuts_stylus"),
    REFERENCES_FONTS("references_fonts"),
    TIMELAPSE("timelapse");

    companion object {
        fun fromIdOrNull(id: String): BackupCategory? = values().firstOrNull { it.id == id }

        /** 默认导出选中的分类: 延时摄影默认不勾选，避免导出体积过大。 */
        fun defaultExportSelection(): Set<BackupCategory> =
            values().filterTo(LinkedHashSet()) { it != TIMELAPSE }
    }
}
