/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.create

import android.app.ActivityManager
import android.content.Context
import com.reverie.paint.R
import com.reverie.paint.model.CanvasUnit as SharedCanvasUnit
import com.reverie.paint.model.formatUnitValue as sharedFormatUnitValue
import com.reverie.paint.model.pxToUnit as sharedPxToUnit
import com.reverie.paint.model.unitToPx as sharedUnitToPx
import kotlin.math.*
import org.json.JSONArray
import org.json.JSONObject

const val MIN_CANVAS_SIZE = com.reverie.paint.model.MIN_CANVAS_SIZE
const val MAX_CANVAS_SIZE = com.reverie.paint.model.MAX_CANVAS_SIZE
const val MIN_CANVAS_DPI = com.reverie.paint.model.MIN_CANVAS_DPI
const val MAX_CANVAS_DPI = com.reverie.paint.model.MAX_CANVAS_DPI

// Keep the saved Android enum type and resource IDs local to the creation screen.
enum class CanvasUnit(internal val unit: SharedCanvasUnit, val labelRes: Int) {
    PX(SharedCanvasUnit.PX, R.string.create_unit_px),
    MM(SharedCanvasUnit.MM, R.string.create_unit_mm),
    CM(SharedCanvasUnit.CM, R.string.create_unit_cm),
    INCH(SharedCanvasUnit.INCH, R.string.create_unit_inch);

    val symbol: String get() = unit.symbol
}

fun pxToUnit(px: Double, unit: CanvasUnit, dpi: Int): Double = sharedPxToUnit(px, unit.unit, dpi)

fun unitToPx(value: Double, unit: CanvasUnit, dpi: Int): Int = sharedUnitToPx(value, unit.unit, dpi)

fun formatUnitValue(value: Double, unit: CanvasUnit): String = sharedFormatUnitValue(value, unit.unit)

typealias CanvasPresetItem = com.reverie.paint.studio.create.CanvasPresetItem

internal enum class CreateCanvasMode {
    Fixed, Animation, Infinite;

    fun select(item: CanvasPresetItem): CreateCanvasMode = when {
        item.isInfinite -> Infinite
        this == Animation -> Animation
        else -> Fixed
    }
}

/**
 * Calculates realistic maximum layer capacity based on device physical available RAM & JVM Heap limit.
 * Uses aggressive memory allocation budget (up to 65% availMem or 30% totalMem) and Krita's sparse tile weighting.
 */
fun calculateRealMaxLayers(context: Context, width: Int, height: Int): Int {
    val w = max(MIN_CANVAS_SIZE, width)
    val h = max(MIN_CANVAS_SIZE, height)
    // 4 bytes per RGBA pixel + 10% tile/mipmap overhead in Krita
    val bytesPerLayer = (w.toLong() * h.toLong() * 4L * 1.10).toLong().coerceAtLeast(1024L)

    val actManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val memInfo = ActivityManager.MemoryInfo()
    actManager?.getMemoryInfo(memInfo)

    val availSysMem = memInfo.availMem
    val totalSysMem = memInfo.totalMem
    val maxHeap = Runtime.getRuntime().maxMemory()

    // Aggressive layer allocation budget: 65% of available RAM or 30% of total RAM, fallback to maxHeap
    val aggressiveBudget = if (totalSysMem > 0) {
        max(
            (availSysMem * 0.65).toLong(),
            (totalSysMem * 0.30).toLong()
        )
    } else {
        (maxHeap * 1.5).toLong()
    }

    val calculated = (aggressiveBudget / bytesPerLayer).toInt()
    return calculated.coerceIn(6, 300)
}

/**
 * Dynamically resolves physical device screen resolution.
 */
fun getDeviceScreenResolution(context: Context): Pair<Int, Int> {
    val wm = context.getSystemService(Context.WINDOW_SERVICE) as? android.view.WindowManager
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R && wm != null) {
        val bounds = wm.currentWindowMetrics.bounds
        val w = bounds.width()
        val h = bounds.height()
        if (w > 0 && h > 0) return Pair(w, h)
    }
    val dm = context.resources.displayMetrics
    if (dm.widthPixels > 0 && dm.heightPixels > 0) {
        return Pair(dm.widthPixels, dm.heightPixels)
    }
    return Pair(3000, 2120)
}

/**
 * SharedPreferences JSON storage for custom presets.
 */
object CustomPresetManager {
    private const val PREFS_NAME = "reverie_custom_presets"
    private const val KEY_PRESETS = "presets_json"

    fun loadPresets(context: Context): List<CanvasPresetItem> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val jsonStr = prefs.getString(KEY_PRESETS, null) ?: return emptyList()
        return decode(jsonStr)
    }

    internal fun decode(jsonStr: String): List<CanvasPresetItem> {
        val list = mutableListOf<CanvasPresetItem>()
        try {
            val array = JSONArray(jsonStr)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                list.add(
                    CanvasPresetItem(
                        id = obj.optString("id", java.util.UUID.randomUUID().toString()),
                        name = obj.getString("name"),
                        width = obj.getInt("width"),
                        height = obj.getInt("height"),
                        defaultPpi = obj.optInt("ppi", 300),
                        description = obj.optString("desc", ""),
                        isCustom = true,
                        isInfinite = obj.optBoolean("infinite_canvas", false),
                    )
                )
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return list
    }

    fun savePresets(context: Context, presets: List<CanvasPresetItem>) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_PRESETS, encode(presets)).apply()
    }

    internal fun encode(presets: List<CanvasPresetItem>): String {
        val array = JSONArray()
        for (item in presets) {
            val obj = JSONObject()
            obj.put("id", item.id)
            obj.put("name", item.name)
            obj.put("width", item.width)
            obj.put("height", item.height)
            obj.put("ppi", item.defaultPpi)
            obj.put("desc", item.description)
            if (item.isInfinite) obj.put("infinite_canvas", true)
            array.put(obj)
        }
        return array.toString()
    }
}
