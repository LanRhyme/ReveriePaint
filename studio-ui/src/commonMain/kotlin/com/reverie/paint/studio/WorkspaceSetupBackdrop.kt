// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.HomeShaderPerfPolicy
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSwitch
import top.reverienook.revo.ui.RevoTheme

@Stable
class SetupBackdrop internal constructor(enabled: Boolean, suggestOff: Boolean, touched: Boolean = false) {
    var enabled by mutableStateOf(enabled)
        private set
    var suggestOff by mutableStateOf(suggestOff)
        private set
    private var touched = touched

    fun choose(value: Boolean) {
        touched = true
        enabled = value
    }

    internal fun recommendOff() {
        suggestOff = true
        if (!touched) enabled = false
    }

    internal companion object {
        val saver = listSaver<SetupBackdrop, Boolean>(
            save = { listOf(it.enabled, it.suggestOff, it.touched) },
            restore = { SetupBackdrop(it[0], it[1], it[2]) },
        )
    }
}

@Composable
fun rememberSetupBackdrop(
    enabled: Boolean,
    expectedFrameMs: Float,
    upgrade: Boolean = false,
    recommended: Boolean = true,
): SetupBackdrop {
    val draft = rememberSaveable(saver = SetupBackdrop.saver) {
        SetupBackdrop(enabled && (upgrade || recommended), !upgrade && !recommended)
    }
    LaunchedEffect(upgrade, recommended, expectedFrameMs) {
        if (upgrade) return@LaunchedEffect
        if (recommended) {
            var last = withFrameNanos { it }
            val samples = ArrayList<Float>(14)
            repeat(14) {
                val now = withFrameNanos { it }
                samples.add((now - last) / 1_000_000f)
                last = now
            }
            if (HomeShaderPerfPolicy.evaluatePrecheckSamples(samples, expectedFrameMs)) return@LaunchedEffect
        }
        draft.recommendOff()
    }
    return draft
}

@Composable
fun ShaderPreference(shader: Boolean, perfSuggestedOff: Boolean, onShader: (Boolean) -> Unit) {
    val colors = RevoTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(top = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(Res.string.workspace_setup_shader_title),
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.text,
            )
            val hint = if (perfSuggestedOff) Res.string.workspace_setup_shader_desc_perf_off
            else Res.string.workspace_setup_shader_desc
            Text(stringResource(hint), fontSize = 12.sp, lineHeight = 17.sp, color = colors.subText)
        }
        RevoSwitch(checked = shader, onCheckedChange = onShader)
    }
}
