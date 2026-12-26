/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.brushstore

/** The confirmation and the importer must agree on the format of each selected file. */
internal enum class BrushFileFormat {
    PRESET, BUNDLE, PHOTOSHOP, GIMP, GIMP_PIPE, PNG, ZIP, UNKNOWN;

    val needsConfirmation get() = this != PRESET && this != BUNDLE && this != UNKNOWN

    companion object {
        fun warnings(formats: List<BrushFileFormat>) = formats.filter { it.needsConfirmation }.distinct()

        fun of(name: String): BrushFileFormat = when (name.substringAfterLast('.', "").lowercase()) {
            in BrushImportPipeline.PRESET_EXTS -> PRESET
            "bundle", ReverieBrushArchive.EXT -> BUNDLE
            "abr" -> PHOTOSHOP
            "gbr" -> GIMP
            "gih" -> GIMP_PIPE
            "png" -> PNG
            "zip" -> ZIP
            else -> UNKNOWN
        }
    }
}
