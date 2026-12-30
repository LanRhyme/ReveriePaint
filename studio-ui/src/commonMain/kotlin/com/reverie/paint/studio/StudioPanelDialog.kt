// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.resolve
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

/** Local undo is independent of the document. A drag, split or complete slider gesture is one step. */
@Stable
internal class PanelEditor(initial: StudioPanelDraft) {
    var draft by mutableStateOf(initial)
        private set
    var dividing by mutableStateOf(false)
    var gap by mutableFloatStateOf(initial.defaults.hGap.coerceIn(0f, PANEL_GAP_LIMIT))
    var rejected by mutableStateOf(false)
    private val past = mutableStateListOf<StudioPanelDraft>()
    private val future = mutableStateListOf<StudioPanelDraft>()
    private var sliding: StringResource? = null

    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    fun change(next: StudioPanelDraft, slider: StringResource? = null) {
        rejected = false
        if (next == draft) return
        if (next.creating || next.panels != draft.panels) {
            if (slider == null || sliding != slider) {
                if (past.size >= 32) past.removeAt(0)
                past += draft
            }
            future.clear()
        }
        sliding = slider
        draft = next
        if (!next.canSplit) dividing = false
    }

    fun endSlider() {
        sliding = null
    }

    fun undo(redo: Boolean = false) {
        val source = if (redo) future else past
        val target = if (redo) past else future
        if (source.isEmpty()) return
        target += draft
        draft = source.removeAt(source.lastIndex)
        sliding = null
        rejected = false
        if (!draft.canSplit) dividing = false
    }
}

internal enum class PanelColor(val label: StringResource) {
    Border(Res.string.panel_tool_border_color), Fill(Res.string.panel_tool_fill_color),
}

/** The host owns the page snapshot, document history and closing the dialog after submission. */
@Composable
fun StudioPanelDialog(
    state: StudioState,
    page: StudioPanelPage,
    submit: (StudioPanelEdit) -> Unit,
    dismiss: () -> Unit,
) {
    StudioInputDialogEffect(state)
    var target by remember(page) { mutableStateOf(page.activeGroupId) }
    val editor = remember(page, target) { PanelEditor(page.panelDraft(target)) }
    val draft = editor.draft
    val scroll = remember(editor) { ScrollState(0) }
    var discard by remember(editor) { mutableStateOf<(() -> Unit)?>(null) }
    var apply by remember(editor) { mutableStateOf<StudioPanelEdit.Update?>(null) }
    var picker by remember(editor) { mutableStateOf<PanelColor?>(null) }

    fun leave(action: () -> Unit) {
        if (draft.dirty) discard = action else action()
    }
    fun back() {
        when {
            picker != null -> picker = null
            discard != null -> discard = null
            apply != null -> apply = null
            else -> leave(dismiss)
        }
    }
    DismissBeforeLeaving { back() }

    val pending = apply
    val replacing = discard
    val color = picker
    if (pending != null || replacing != null) {
        RevoConfirmDialog(
            title = stringResource(Res.string.panel_tool_title),
            message = stringResource(
                if (pending != null) Res.string.panel_tool_rebuild else Res.string.panel_tool_discard,
            ),
            confirmText = stringResource(
                if (pending != null) Res.string.common_apply else Res.string.common_discard,
            ),
            cancelText = stringResource(Res.string.common_cancel),
            isDestructive = true,
            onConfirm = {
                if (pending != null) {
                    apply = null
                    if (!state.busy) submit(pending)
                } else {
                    discard = null
                    replacing?.invoke()
                }
            },
            onDismissRequest = ::back,
        )
        return
    }
    if (color != null) {
        val style = draft.style.resolve(draft.defaults)
        StudioColorPicker(
            state, stringResource(color.label),
            Color(if (color == PanelColor.Border) style.borderColor else style.fillColor),
            onConfirm = { value ->
                val next = if (color == PanelColor.Border) draft.style.copy(borderColor = value.toArgb())
                    else draft.style.copy(fillColor = value.toArgb())
                editor.change(draft.styled(next))
                picker = null
            },
            onDismiss = { picker = null }, editOpacity = true,
        )
        return
    }

    val edit = draft.edit()
    val choose: (Long?) -> Unit = { id -> if (id != draft.group?.id) leave { target = id } }
    RevoDialogSurface(::back, maxWidth = 884.dp) {
        PanelTitle(editor, choose)
        Spacer(Modifier.height(10.dp))
        PanelBody(editor, scroll, Modifier.fillMaxWidth().weight(1f, fill = false)) {
            PanelControls(editor, choose) { picker = it }
        }
        val warning = when {
            draft.overCapacity -> stringResource(
                Res.string.panel_tool_capacity, draft.rows * draft.columns, page.capacity.coerceAtLeast(0),
            )
            draft.creating && draft.quads.isEmpty() -> stringResource(Res.string.panel_tool_too_small)
            editor.rejected -> stringResource(
                if (editor.dividing) Res.string.panel_tool_missed else Res.string.panel_tool_invalid,
            )
            else -> null
        }
        if (warning != null) Text(
            warning, color = RevoTheme.colors.error, fontSize = 12.sp,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RevoTextButton(::back) {
                Text(stringResource(if (draft.editable) Res.string.common_cancel else Res.string.common_close))
            }
            if (draft.editable) {
                RevoButton(
                    onClick = {
                        when (edit) {
                            is StudioPanelEdit.Create -> submit(edit)
                            is StudioPanelEdit.Update -> apply = edit
                            null -> Unit
                        }
                    },
                    enabled = edit != null && !state.busy,
                ) {
                    Text(stringResource(if (draft.creating) Res.string.common_create else Res.string.common_apply))
                }
            }
        }
    }
}

@Composable
private fun PanelTitle(editor: PanelEditor, choose: (Long?) -> Unit) {
    val draft = editor.draft
    val page = draft.page
    val modes: @Composable (Modifier) -> Unit = { modifier ->
        RevoSegmentedBar(
            listOf(stringResource(Res.string.common_create), stringResource(Res.string.common_edit)),
            if (draft.creating) 0 else 1,
            { tab ->
                val active = page.groups.firstOrNull { it.id == page.activeGroupId } ?: page.groups.first()
                if ((tab == 0) != draft.creating) choose(if (tab == 0) null else active.id)
            },
            modifier,
        )
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 550.dp
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(Res.string.panel_tool_title), Modifier.weight(1f),
                    color = RevoTheme.colors.text, fontWeight = FontWeight.SemiBold,
                    fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (wide && page.groups.isNotEmpty()) {
                    modes(Modifier.width(210.dp))
                    Spacer(Modifier.width(12.dp))
                }
                ActionIcon(Icons.AutoMirrored.Rounded.Undo, stringResource(Res.string.undo), editor.canUndo) {
                    editor.undo()
                }
                ActionIcon(Icons.AutoMirrored.Rounded.Redo, stringResource(Res.string.redo), editor.canRedo) {
                    editor.undo(redo = true)
                }
            }
            if (!wide && page.groups.isNotEmpty()) modes(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun PanelBody(
    editor: PanelEditor, scroll: ScrollState, modifier: Modifier, controls: @Composable () -> Unit,
) {
    val preview: @Composable (Modifier) -> Unit = {
        StudioPanelPreview(editor.draft, editor.dividing, editor.gap, it, editor::change) {
            editor.rejected = true
        }
    }
    val spacing = Arrangement.spacedBy(5.dp)
    @Composable
    fun Inspector(modifier: Modifier, includePreview: Boolean = false) {
        Box(modifier) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(scroll).padding(end = 10.dp), verticalArrangement = spacing,
            ) {
                if (includePreview) preview(Modifier.fillMaxWidth().height(110.dp))
                controls()
            }
            RevoTopRightScrollIndicator(scrollState = scroll, endPadding = 0.dp, alwaysVisible = true)
        }
    }
    BoxWithConstraints(modifier) {
        val controlWidth = (maxWidth * .44f).coerceIn(264.dp, 355.dp)
        val previewHeight = (maxHeight * .4f).coerceIn(110.dp, 255.dp)
        when {
            maxWidth >= 550.dp || (maxWidth >= 460.dp && maxHeight < 345.dp) -> Row(
                Modifier.fillMaxWidth().height(maxHeight.coerceAtMost(530.dp)),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                preview(Modifier.weight(1f).fillMaxHeight())
                Inspector(Modifier.width(controlWidth).fillMaxHeight())
            }
            maxHeight >= 272.dp -> Column(
                Modifier.fillMaxWidth().height(maxHeight.coerceAtMost(705.dp)), verticalArrangement = spacing,
            ) {
                preview(Modifier.fillMaxWidth().height(previewHeight))
                Inspector(Modifier.weight(1f))
            }
            else -> Inspector(Modifier.fillMaxWidth(), includePreview = true)
        }
    }
}
