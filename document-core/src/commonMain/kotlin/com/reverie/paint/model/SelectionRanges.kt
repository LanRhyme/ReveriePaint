/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

/** Document pixels, matching applySelectionModifierPipeline in ReverieCoreInternal.h. */
val SELECTION_SMOOTH_RANGE = 0..32

/** Standalone shortcuts edit the current mask. These distances are independent of display zoom. */
const val SELECTION_STEP_PX = 4
const val SELECTION_FEATHER_PX = 8

fun selectionSmoothingStep(radius: Int): Int = radius.takeIf { it > 0 } ?: SELECTION_STEP_PX
