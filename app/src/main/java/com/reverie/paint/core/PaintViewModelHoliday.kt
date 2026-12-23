// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import androidx.lifecycle.viewModelScope
import com.reverie.paint.R
import com.reverie.paint.core.brushstore.BrushIdentity
import com.reverie.paint.core.brushstore.BrushStoreBootstrap
import com.reverie.paint.core.brushstore.ResourceDirs
import com.reverie.paint.core.brushstore.ResourceStore
import com.reverie.paint.model.HolidayGiftAction
import com.reverie.paint.model.StudioHoliday
import com.reverie.paint.model.UiAnimationSpeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal const val HOLIDAY_EFFECTS_KEY = "home_holiday_effects"
internal const val HOLIDAY_SNOW_KEY = "home_holiday_snow"
private const val APRIL_CHASE_KEY = "home_april_chase_day"

internal fun PaintViewModel.canPlayAprilChase(day: String): Boolean =
    holidayEffectsEnabled && uiAnimationSpeed != UiAnimationSpeed.OFF && isAppContextReady() &&
        StudioHoliday.onDate(day) == StudioHoliday.APRIL && prefs.getString(APRIL_CHASE_KEY, null) != day

internal fun PaintViewModel.startAprilChase(day: String): Boolean {
    // The day displayed on the home screen can lag behind midnight by up to a minute.
    if (!canPlayAprilChase(day) || CreationStatsManager.getTodayString() != day) return false
    prefs.edit().putString(APRIL_CHASE_KEY, day).apply()
    return true
}

internal fun PaintViewModel.updateHolidaySnow(enabled: Boolean) {
    prefs.edit().putBoolean(HOLIDAY_SNOW_KEY, enabled).apply()
    holidaySnowEnabled = enabled
}

internal fun PaintViewModel.updateHolidayEffects(enabled: Boolean) {
    prefs.edit().putBoolean(HOLIDAY_EFFECTS_KEY, enabled).apply()
    holidayEffectsEnabled = enabled
}

private val StudioHoliday.brushKey: String?
    get() = when (this) {
        StudioHoliday.APRIL -> "holiday_paw_brush_id"
        StudioHoliday.NEW_YEAR -> "holiday_fireworks_brush_id"
        else -> null
    }

internal fun PaintViewModel.holidayGiftAction(holiday: StudioHoliday): HolidayGiftAction {
    val key = holiday.brushKey
    val id = if (key != null && isAppContextReady()) prefs.getString(key, null) else null
    // The group assignment is visible immediately, before the asynchronous native reload finishes.
    val hasBrush = id != null && (brushPresets.any { it.id == id } ||
        (id in userBrushGroups && BrushIdentity.entry(id) != null))
    return holiday.giftAction(userPalettes.any { it.id == holiday.paletteId }, hasBrush)
}

internal fun PaintViewModel.collectHolidayGift(
    holiday: StudioHoliday,
    name: String,
    onComplete: (Boolean) -> Unit,
) {
    // Keep an accepted save alive if the user closes the menu or rotates the device.
    viewModelScope.launch {
        val saved = try {
            if (holiday.tip == null) saveHolidayPalette(holiday, name)
            else brushImportMutex.withLock {
                // Recheck after waiting for another import or a second tap from a reopened menu.
                if (!isAppContextReady() || !holidayEffectsEnabled) return@withLock false
                when (holidayGiftAction(holiday)) {
                    HolidayGiftAction.SAVED -> true
                    HolidayGiftAction.SAVE_PALETTE -> saveHolidayPalette(holiday, name)
                    HolidayGiftAction.SAVE_BRUSH -> saveHolidayBrush(holiday, name)
                    HolidayGiftAction.SAVE_BOTH -> saveHolidayBrush(holiday, name) && saveHolidayPalette(holiday, name)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        onComplete(saved)
    }
}

private suspend fun PaintViewModel.saveHolidayBrush(holiday: StudioHoliday, name: String): Boolean {
    val filename = holiday.tip ?: return false
    val key = holiday.brushKey ?: return false
    if (isBrushPresetsLoading || !brushPresetsLoaded || BrushStoreBootstrap.readOnly) return false
    val baseId = newBrushBaseId()
    val author = getString(R.string.brush_author_original)
    val created = withContext(Dispatchers.IO) {
        val bytes = appContext.assets.open("holiday/$filename").use { it.readBytes() }
        val store = BrushStoreBootstrap.resourceStore(appContext.filesDir)
        val tip = store.register(bytes, ResourceStore.Kind.TIP, filename)
        createBrushPresetFiles(
            dir = ResourceDirs.presets(appContext.filesDir),
            name = name,
            basePresetId = baseId,
            tipAsset = tip.file,
            author = author,
            spacing = 1.25,
        )
    } ?: return false
    prefs.edit().putString(key, created.id).apply()
    assignCreatedBrush(created.id, BrushGroupIds.CUSTOM)
    reloadBrushPresets()
    return true
}

private fun PaintViewModel.saveHolidayPalette(holiday: StudioHoliday, name: String): Boolean {
    if (!isAppContextReady() || !holidayEffectsEnabled) return false
    if (userPalettes.any { it.id == holiday.paletteId }) return true
    val updated = userPalettes + PaintViewModel.ColorPaletteItem(holiday.paletteId, name, holiday.swatches)
    if (!savePaletteList(updated)) return false
    userPalettes = updated
    return true
}
