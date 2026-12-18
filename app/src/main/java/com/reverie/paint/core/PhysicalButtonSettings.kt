/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.reverie.paint.core.stylus.StylusBrand
import com.reverie.paint.model.ButtonMapping
import com.reverie.paint.model.GenericButtonKind
import com.reverie.paint.model.findShortcutDefinitionForKey
import org.json.JSONObject

/** Keep the original click and barrel gesture settings readable by plugins and old backups. */
internal class PhysicalButtonSettings(private val vm: PaintViewModel) {
    private var pen by mutableStateOf(GenericButtonKind.entries.map { ButtonMapping(hold = "erase") })
    private var volume by mutableStateOf(listOf(ButtonMapping.volume(true), ButtonMapping.volume(false)))

    private var brandHolds by mutableStateOf<Map<StylusBrand, List<ButtonMapping>>>(emptyMap())

    fun brandMapping(brand: StylusBrand, secondary: Boolean = false): ButtonMapping {
        brandHolds[brand]?.get(if (secondary) 1 else 0)?.let { return it }
        val erase = when (brand) {
            StylusBrand.SAMSUNG_SPEN -> vm.samsungSideButtonErase
            StylusBrand.HUAWEI_MPENCIL -> vm.huaweiSideButtonErase
            StylusBrand.HONOR_MAGIC_PENCIL -> vm.honorSideButtonErase
            StylusBrand.XIAOMI_STYLUS -> vm.xiaomiSideButtonErase
            StylusBrand.VIVO_PENCIL -> vm.vivoSideButtonErase
            else -> false
        }
        return if (erase) eraseMapping else emptyMapping
    }

    fun updateBrandHold(brand: StylusBrand, secondary: Boolean, hold: String) {
        val first = if (secondary) brandMapping(brand) else ButtonMapping(hold = hold)
        val second = when {
            secondary -> ButtonMapping(hold = hold)
            brand == StylusBrand.XIAOMI_STYLUS || brand == StylusBrand.VIVO_PENCIL -> brandMapping(brand, true)
            else -> first
        }
        brandHolds = brandHolds + (brand to listOf(first, second))
        val erase = first.hold == "erase" || second.hold == "erase"
        when (brand) {
            StylusBrand.SAMSUNG_SPEN -> vm.updateSamsungSideButtonErase(erase, applyToAll = false)
            StylusBrand.HUAWEI_MPENCIL -> vm.updateHuaweiSideButtonErase(erase, applyToAll = false)
            StylusBrand.HONOR_MAGIC_PENCIL -> vm.updateHonorSideButtonErase(erase, applyToAll = false)
            StylusBrand.XIAOMI_STYLUS -> vm.updateXiaomiSideButtonErase(erase, applyToAll = false)
            StylusBrand.VIVO_PENCIL -> vm.updateVivoSideButtonErase(erase, applyToAll = false)
            else -> return
        }
        save()
    }

    fun clearBrandHold(brand: StylusBrand) {
        if (brand !in brandHolds) return
        brandHolds = brandHolds - brand
        save()
    }

    private val eraseMapping = ButtonMapping(hold = "erase")
    private val emptyMapping = ButtonMapping()

    fun hold(kind: GenericButtonKind) = pen[kind.ordinal].temporaryTool

    fun pen(kind: GenericButtonKind): ButtonMapping {
        val row = pen[kind.ordinal]
        return when (kind) {
            GenericButtonKind.PRIMARY -> row.copy(
                click = vm.genericPrimaryButtonAction,
                doubleClick = vm.genericDoubleTapAction,
                hover = vm.genericLongPressAction,
            )
            GenericButtonKind.SECONDARY -> row.copy(click = vm.genericSecondaryButtonAction)
            GenericButtonKind.TERTIARY -> row.copy(click = vm.genericTertiaryButtonAction)
        }
    }

    fun setLegacyErase(enabled: Boolean) {
        pen = pen.map { it.copy(hold = if (enabled) "erase" else "none") }
        save()
    }

    fun volume(up: Boolean): ButtonMapping = volume[if (up) 0 else 1]
    fun shortcut(up: Boolean) = findShortcutDefinitionForKey(vm.shortcutBindings, if (up) "VolumeUp" else "VolumeDown")

    fun load() {
        val data = runCatching { JSONObject(vm.prefs.getString("physical_button_mappings", null) ?: "{}") }
            .getOrElse { JSONObject() }
        brandHolds = buildMap {
            for (brand in StylusBrand.entries) {
                val row = data.optJSONObject(brand.name) ?: continue
                val primary = ButtonMapping(hold = row.optString("first", "none"))
                val secondary = ButtonMapping(hold = row.optString("second", primary.hold))
                put(brand, listOf(primary, secondary))
            }
        }
        val fallback = if (vm.genericSideButtonErase) "erase" else "none"
        pen = GenericButtonKind.entries.map { kind ->
            val row = data.optJSONObject(kind.name)
            ButtonMapping(
                doubleClick = row?.optString("double", "none") ?: "none",
                hold = row?.optString("hold", fallback) ?: fallback,
                hover = row?.optString("hover", "none") ?: "none",
            )
        }
        volume = listOf(true, false).map { up ->
            val base = ButtonMapping.volume(up)
            val row = data.optJSONObject(if (up) "up" else "down") ?: return@map base
            base.copy(
                click = row.optString("click", base.click),
                doubleClick = row.optString("double", "none"),
                hold = row.optString("hold", base.hold),
                enabled = row.optBoolean("enabled", false),
            )
        }
    }

    fun update(kind: GenericButtonKind, value: ButtonMapping) {
        val old = pen(kind)
        if (value.click != old.click) when (kind) {
            GenericButtonKind.PRIMARY -> vm.updateGenericPrimaryButtonAction(value.click)
            GenericButtonKind.SECONDARY -> vm.updateGenericSecondaryButtonAction(value.click)
            GenericButtonKind.TERTIARY -> vm.updateGenericTertiaryButtonAction(value.click)
        }
        if (kind == GenericButtonKind.PRIMARY) {
            if (old.doubleClick != value.doubleClick) vm.updateGenericDoubleTapAction(value.doubleClick)
            if (old.hover != value.hover) vm.updateGenericLongPressAction(value.hover)
        }
        pen = pen.toMutableList().also { it[kind.ordinal] = value }
        vm.updateGenericSideButtonErase(pen.any { it.hold == "erase" }, applyToAll = false)
        save()
    }

    fun updateVolume(up: Boolean, value: ButtonMapping) {
        vm.volumeKeys.reset()
        volume = volume.toMutableList().also { it[if (up) 0 else 1] = value }
        save()
    }

    fun removePlugin(belongs: (String) -> Boolean) {
        for (kind in GenericButtonKind.entries) {
            val old = pen(kind)
            val cleaned = old.copy(
                click = old.click.takeUnless(belongs) ?: "none",
                doubleClick = old.doubleClick.takeUnless(belongs) ?: "none",
                hover = old.hover.takeUnless(belongs) ?: "none",
            )
            if (old != cleaned) update(kind, cleaned)
        }
    }

    private fun save() {
        if (!vm.isAppContextReady()) return
        val json = JSONObject()
        for (kind in GenericButtonKind.entries) {
            val value = pen(kind)
            val row = JSONObject().put("hold", value.hold)
            if (kind != GenericButtonKind.PRIMARY) {
                row.put("double", value.doubleClick).put("hover", value.hover)
            }
            json.put(kind.name, row)
        }
        for ((brand, buttons) in brandHolds) {
            json.put(brand.name, JSONObject().put("first", buttons[0].hold).put("second", buttons[1].hold))
        }
        volume.forEachIndexed { index, value ->
            val row = JSONObject().put("enabled", value.enabled).put("click", value.click)
                .put("double", value.doubleClick).put("hold", value.hold)
            json.put(if (index == 0) "up" else "down", row)
        }
        vm.prefs.edit().putString("physical_button_mappings", json.toString()).apply()
    }
}
