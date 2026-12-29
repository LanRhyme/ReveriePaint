// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import com.reverie.paint.model.EyedropperLoupeStyle
import com.reverie.paint.model.EyedropperOffsetDirection
import com.reverie.paint.model.GestureConfig
import com.reverie.paint.model.LayerSampling
import com.reverie.paint.model.PickerAfterAction
import com.reverie.paint.model.eyedropperHoldMillis
import com.reverie.paint.model.eyedropperHoldSlopDp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource

enum class CanvasLongPress(val id: String) {
    None("none"), Eyedropper("eyedropper"), QuickMenu("quick_menu"), SelectLayer("select_layer_at_point"),
    RotateHold("rotate_hold");

    companion object {
        fun fromId(id: String?): CanvasLongPress? = entries.firstOrNull { it.id == id }
    }
}

enum class CanvasDoubleTap(val id: String) {
    SelectLayer("select_layer_at_point"),
    Eyedropper("eyedropper"),
    FitCanvas("fit_canvas"),
    ResetRotation("reset_rotation"),
    None("none");

    companion object {
        fun fromId(id: String?): CanvasDoubleTap? = entries.firstOrNull { it.id == id }
    }
}

/** Each tool remembers its own fallback source. A reference is meaningful only in its document. */
class StudioSampling {
    private var referenceId: Long? = null
    private var selectionSource by mutableStateOf(LayerSampling())
    private var fillSource by mutableStateOf(LayerSampling())
    private var encloseSource by mutableStateOf(LayerSampling())
    private var pickerSource by mutableStateOf(LayerSampling())
    private var selectionValues by mutableStateOf(SelectionOptions())
    private var fillValues by mutableStateOf(FillOptions())
    private var encloseValues by mutableStateOf(EncloseFillOptions())

    val selectionBase get() = selectionSource.base
    val fillBase get() = fillSource.base
    val encloseBase get() = encloseSource.base
    val pickerBase get() = pickerSource.base

    var selection: SelectionOptions
        get() = selectionValues
        set(value) {
            val options = value.normalized(allowReference = true)
            selectionSource = select(selectionSource, options.sampleLayers)
            selectionValues = options.copy(sampleLayers = selectionSource.mode)
        }

    internal fun cycleSelectionSource() {
        selection = selection.copy(sampleLayers = selectionSource.next(referenceId != null))
    }

    var fill: FillOptions
        get() = fillValues
        set(value) {
            val options = value.normalized(allowReference = true)
            fillSource = select(fillSource, options.sampleLayers)
            fillValues = options.copy(sampleLayers = fillSource.mode)
        }

    var enclose: EncloseFillOptions
        get() = encloseValues
        set(value) {
            val options = value.normalized()
            encloseSource = select(encloseSource, options.sampleLayers)
            encloseValues = options.copy(sampleLayers = encloseSource.mode)
        }

    var picker: Int
        get() = pickerSource.mode
        set(value) { pickerSource = select(pickerSource, value) }

    var picked by mutableStateOf<Color?>(null)
    var longPressAction by mutableStateOf(CanvasLongPress.Eyedropper)
    var doubleTapAction by mutableStateOf(CanvasDoubleTap.SelectLayer)
    var multiFinger by mutableStateOf(GestureConfig())
    var continuousUndo by mutableStateOf(true)
    var brushSlideAdjustEnabled by mutableStateOf(true)

    // The color settings switch and the gesture picker edit the same binding.
    var longPressEnabled: Boolean
        get() = longPressAction == CanvasLongPress.Eyedropper
        set(enabled) {
            if (enabled) longPressAction = CanvasLongPress.Eyedropper
            else if (longPressEnabled) longPressAction = CanvasLongPress.None
        }
    private var sensitivityLevel by mutableIntStateOf(3)
    var sensitivity: Int
        get() = sensitivityLevel
        set(value) { sensitivityLevel = value.coerceIn(1, 5) }

    // Match CanvasTouchViewTouchDispatch for both the hold time and the distance that starts a stroke.
    val longPressDelayMs: Long get() = eyedropperHoldMillis(sensitivity)
    val longPressSlopDp: Float get() = eyedropperHoldSlopDp(sensitivity)

    var loupe by mutableStateOf(EyedropperLoupeStyle.CENTERED)
    var offset by mutableStateOf(EyedropperOffsetDirection.TOP)
    internal var samplePoint by mutableStateOf(Offset.Unspecified)
    var after by mutableStateOf<PickerAfterAction?>(null)
    internal var previousTool = StudioTool.Brush
    internal var fillOffset by mutableStateOf(Offset.Zero)
    internal var encloseOffset by mutableStateOf(Offset.Zero)
    internal var pickerOffset by mutableStateOf(Offset.Zero)
    var patterns by mutableStateOf<FillPatternLibrary<ImageBitmap>?>(null)
    var pattern by mutableStateOf<ImageBitmap?>(null)
    internal var notice by mutableStateOf<StringResource?>(null)
    internal var layerName = ""
    internal var serial by mutableLongStateOf(0L)

    private fun select(old: LayerSampling, source: Int): LayerSampling {
        if (source == LayerSampling.REFERENCE && referenceId == null) {
            notify(Res.string.layer_reference_required)
        }
        return old.select(source, referenceId != null)
    }

    private fun notify(message: StringResource) {
        notice = message
        serial++
    }

    fun marked(name: String) {
        layerName = name
        notify(Res.string.layer_reference_set)
    }

    /** Opening another file must clear manual reference choices even if both files reused the same layer ID. */
    fun syncReference(id: Long?, reset: Boolean = false) {
        if (reset) {
            notice = null
            selectionSource = selectionSource.referenceChanged(false)
            pickerSource = pickerSource.referenceChanged(false)
        } else if (id == referenceId) return
        referenceId = id
        fillSource = fillSource.referenceChanged(id != null, autoSelect = true)
        encloseSource = encloseSource.referenceChanged(id != null, autoSelect = true)
        selectionSource = selectionSource.referenceChanged(id != null)
        pickerSource = pickerSource.referenceChanged(id != null)
        selectionValues = selectionValues.copy(sampleLayers = selectionSource.mode)
        fillValues = fillValues.copy(sampleLayers = fillSource.mode)
        encloseValues = encloseValues.copy(sampleLayers = encloseSource.mode)
    }

    fun afterPick(temporary: Boolean, previous: StudioTool): StudioTool? {
        val action = after ?: PickerAfterAction.defaultFor(temporary)
        val tool = if (temporary) previous else previousTool
        val id = action.targetTool(tool.bindingId.removePrefix("tool_"), sampled = true, temporary = temporary)
        if (id == null) return StudioTool.Picker.takeIf { temporary }
        return StudioTool.entries.firstOrNull { it.bindingId == "tool_$id" }
    }
}
