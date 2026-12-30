// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.SrtImportException
import com.reverie.paint.model.SrtStoryboard
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

/** Check a paste before dismissing the editor, so a malformed timestamp does not cost the typed script. */
internal fun storyboardPasteError(text: String): StringResource? {
    if (text.length > SrtStoryboard.MAX_BYTES) return Res.string.srt_error_large
    return try {
        val cues = SrtStoryboard.parseImport(text)
        when {
            '\u0000' in text -> Res.string.srt_error_invalid
            SrtStoryboard.encode(cues).size > SrtStoryboard.MAX_BYTES -> Res.string.srt_error_large
            else -> null
        }
    } catch (error: SrtImportException) {
        when (error.reason) {
            SrtImportException.Reason.INVALID -> Res.string.srt_error_invalid
            SrtImportException.Reason.TOO_LARGE -> Res.string.srt_error_large
            SrtImportException.Reason.OVERLAP -> Res.string.srt_error_overlap
            SrtImportException.Reason.FRAME_COLLISION -> Res.string.srt_error_frames
        }
    }
}

@Composable
internal fun StoryboardImportDialog(state: StudioState, replacing: Boolean, back: () -> Unit, dismiss: () -> Unit) {
    val colors = RevoTheme.colors
    val ready = state.timelineReady() && state.animation.onImportStoryboard != null
    val base = stringResource(Res.string.srt_layer_name)
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<StringResource?>(null) }
    val hint = stringResource(Res.string.srt_import_text_hint)
    val input = stringResource(Res.string.srt_import_text)
    RevoDialogSurface(back, maxWidth = 476.dp) {
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(Res.string.srt_import_title), color = colors.text,
                fontWeight = FontWeight.SemiBold, fontSize = 18.sp,
            )
            Text(stringResource(Res.string.storyboard_import_info), color = colors.subText, fontSize = 13.sp)
            if (replacing) {
                Text(stringResource(Res.string.storyboard_replace), color = colors.error, fontSize = 13.sp)
            }
            RevoTextInput(
                text, { text = it; error = null }, hint,
                Modifier.fillMaxWidth().semantics { contentDescription = input },
                enabled = ready, maxLines = 7, label = input,
            )
        }
        error?.let {
            Text(stringResource(it), Modifier.padding(top = 6.dp), color = colors.error, fontSize = 12.sp)
        }
        FlowRow(
            Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End,
        ) {
            RevoTextButton(back) { Text(stringResource(Res.string.cancel)) }
            RevoTextButton(
                { if (state.importStoryboard(null, base)) dismiss() }, enabled = ready,
            ) { Text(stringResource(Res.string.srt_choose_file)) }
            RevoButton(
                {
                    error = storyboardPasteError(text)
                    if (error == null && state.importStoryboard(text, base)) dismiss()
                },
                enabled = ready && text.isNotBlank(),
            ) { Text(stringResource(Res.string.srt_import_text_confirm)) }
        }
    }
}

internal fun shouldSplitCaption(
    key: Key, down: Boolean, modified: Boolean, value: TextFieldValue,
): Boolean = down && !modified && value.composition == null && (key == Key.Enter || key == Key.NumPadEnter)

/** Shift+Enter writes a line break. A commit during IME composition belongs to the input method. */
@Composable
internal fun StoryboardCaptionDialog(
    state: StudioState, actions: StoryboardActions, position: Int, start: Boolean, back: () -> Unit,
    next: () -> Unit,
) {
    val colors = RevoTheme.colors
    val original = remember { actions.list.board }
    val cue = remember { actions.list.cue(position) }
    var pending by remember { mutableStateOf<TimelineEdit?>(null) }
    val board = actions.list.board
    if (board != original || cue == null) {
        LaunchedEffect(board) {
            val edit = pending as? TimelineEdit.SplitCaption
            if (edit != null && actions.list.indices.getOrNull(position + 1) == edit.index + 1 &&
                board.cues == SrtStoryboard.splitCue(original.cues, edit.index, edit.left, edit.right)
            ) next() else back()
        }
        return
    }
    val title = stringResource(Res.string.storyboard_edit, position + 1)
    val ready = state.timelineReady() && actions.canWrite
    var value by remember {
        mutableStateOf(TextFieldValue(cue.text, selection = TextRange(if (start) 0 else cue.text.length)))
    }
    var invalid by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val caption = remember(actions, value.text) { actions.caption(position, value.text) }
    fun submit(edit: TimelineEdit?) {
        if (edit == null) {
            invalid = true
        } else if (actions.source.dispatch(state, edit)) {
            // Wait for the host snapshot. Never commit the old full text on blur after a split.
            pending = edit
        }
    }
    RevoDialogSurface(back, maxWidth = 474.dp) {
        LaunchedEffect(ready) { if (ready) focus.requestFocus() }
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(title, color = colors.text, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            if (actions.canSplit) {
                Text(stringResource(Res.string.storyboard_split_hint), color = colors.subText, fontSize = 13.sp)
            }
            val shape = RevoTheme.current.cardShape
            BasicTextField(
                value, { value = it; invalid = false },
                Modifier.fillMaxWidth().background(colors.panelHi, shape).border(1.dp, colors.hairline, shape)
                    .padding(12.dp).semantics { contentDescription = title }.focusRequester(focus)
                    .onPreviewKeyEvent { event ->
                        val modified = event.isCtrlPressed || event.isShiftPressed ||
                            event.isMetaPressed || event.isAltPressed
                        if (ready && actions.canSplit &&
                            shouldSplitCaption(event.key, event.type == KeyEventType.KeyDown, modified, value)
                        ) {
                            submit(actions.split(position, value))
                            true
                        } else false
                    },
                enabled = ready, minLines = 2, maxLines = 7, cursorBrush = SolidColor(colors.accent),
                textStyle = TextStyle(color = colors.text, fontSize = 15.sp),
            )
            if (invalid || (value.text.isNotBlank() && !value.text.canStoreCaption())) {
                val error = if (invalid) Res.string.srt_error_split else Res.string.storyboard_line
                Text(stringResource(error), color = colors.error, fontSize = 12.sp)
            }
        }
        FlowRow(
            Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            RevoTextButton(back) { Text(stringResource(Res.string.cancel)) }
            if (actions.canSplit) {
                RevoTextButton(
                    { submit(actions.split(position, value)) },
                    enabled = ready && value.text.isNotBlank() && value.composition == null,
                ) { Text(stringResource(Res.string.storyboard_split)) }
            }
            RevoButton(
                { submit(caption) }, enabled = ready && caption != null && value.composition == null,
            ) { Text(stringResource(Res.string.confirm)) }
        }
    }
}
