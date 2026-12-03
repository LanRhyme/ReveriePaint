/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.animation

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.animationImportSrt
import com.reverie.paint.core.animationImportText
import com.reverie.paint.core.animationPause
import com.reverie.paint.core.animationRemoveStoryboardCue
import com.reverie.paint.core.animationRemoveStoryboardReference
import com.reverie.paint.core.animationExportStoryboardPdf
import com.reverie.paint.core.animationSeek
import com.reverie.paint.core.animationSplitStoryboardCue
import com.reverie.paint.core.animationUpdateStoryboardCue
import com.reverie.paint.model.SrtStoryboard
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.glassBorder

@Composable
internal fun StoryboardImportButton(vm: PaintViewModel) {
    var confirm by remember { mutableStateOf(false) }
    var showTextImport by remember { mutableStateOf(false) }
    var pastedText by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.animationImportSrt(uri)
    }
    ReTextButton(
        text = stringResource(if (vm.anim.storyboard.importing) R.string.anim_importing else R.string.srt_import_title),
        textColor = Morandi.text,
        fontSize = 12.sp,
        onClick = { if (!vm.anim.storyboard.importing && !vm.isImportingMedia) confirm = true },
        enabled = !vm.anim.storyboard.importing && !vm.isImportingMedia,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    )
    if (confirm) {
        val dlgShape = Theme.cornerShape(16.dp)
        Dialog(onDismissRequest = { confirm = false }) {
            Column(
                modifier = Modifier
                    .width(310.dp)
                    .clip(dlgShape)
                    .background(Morandi.panel)
                    .glassBorder(dlgShape)
                    .padding(20.dp),
            ) {
                Text(
                    text = stringResource(R.string.srt_import_title),
                    color = Morandi.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.srt_import_description),
                    color = Morandi.subText,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(14.dp))
                ReTextButton(
                    text = stringResource(R.string.srt_import_text),
                    textColor = Morandi.text,
                    fontSize = 13.sp,
                    onClick = {
                        confirm = false
                        pastedText = ""
                        showTextImport = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    ReTextButton(
                        text = stringResource(R.string.srt_close),
                        onClick = { confirm = false },
                        textColor = Morandi.subText,
                    )
                    Spacer(Modifier.width(8.dp))
                    ReTextButton(
                        text = stringResource(R.string.srt_choose_file),
                        onClick = {
                            confirm = false
                            // Many Android document providers label .srt as application/octet-stream.
                            picker.launch(arrayOf("*/*"))
                        },
                        primary = true,
                    )
                }
            }
        }
    }
    if (showTextImport) {
        val dlgShape = Theme.cornerShape(16.dp)
        Dialog(onDismissRequest = { showTextImport = false }) {
            Column(
                modifier = Modifier
                    .width(320.dp)
                    .clip(dlgShape)
                    .background(Morandi.panel)
                    .glassBorder(dlgShape)
                    .padding(20.dp),
            ) {
                Text(
                    text = stringResource(R.string.srt_import_text_title),
                    color = Morandi.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = pastedText,
                    onValueChange = { pastedText = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 280.dp),
                    placeholder = {
                        Text(stringResource(R.string.srt_import_text_hint), color = Morandi.subText)
                    },
                    minLines = 5,
                    maxLines = 10,
                    textStyle = TextStyle(color = Morandi.text, fontSize = 14.sp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Morandi.text,
                        unfocusedTextColor = Morandi.text,
                        focusedBorderColor = Morandi.accent,
                        unfocusedBorderColor = Morandi.border,
                        focusedContainerColor = Morandi.panelHi.copy(alpha = 0.55f),
                        unfocusedContainerColor = Morandi.panelHi.copy(alpha = 0.55f),
                        cursorColor = Morandi.accent,
                        focusedPlaceholderColor = Morandi.subText,
                        unfocusedPlaceholderColor = Morandi.subText,
                    ),
                )
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    ReTextButton(
                        text = stringResource(R.string.srt_close),
                        onClick = { showTextImport = false },
                        textColor = Morandi.subText,
                    )
                    Spacer(Modifier.width(8.dp))
                    ReTextButton(
                        text = stringResource(R.string.srt_import_text_confirm),
                        enabled = pastedText.isNotBlank() && !vm.anim.storyboard.importing && !vm.isImportingMedia,
                        onClick = {
                            vm.animationImportText(pastedText)
                            showTextImport = false
                        },
                        primary = true,
                    )
                }
            }
        }
    }
}

@Composable
internal fun StoryboardPdfExportButton(vm: PaintViewModel) {
    val state = vm.anim.storyboard
    if (state.cues.isEmpty()) return
    var chooseLayout by remember { mutableStateOf(false) }
    var pendingCells by remember { mutableIntStateOf(4) }
    val landscapeName = stringResource(R.string.srt_pdf_filename_landscape)
    val portraitName = stringResource(R.string.srt_pdf_filename_portrait)
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { uri ->
        if (uri != null) vm.animationExportStoryboardPdf(uri, pendingCells)
    }
    ReTextButton(
        text = stringResource(if (state.exportingPdf) R.string.srt_pdf_exporting else R.string.srt_pdf_export),
        textColor = Morandi.text,
        fontSize = 12.sp,
        onClick = { if (!state.exportingPdf) chooseLayout = true },
        enabled = !state.exportingPdf,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    )
    if (chooseLayout) {
        val dlgShape = Theme.cornerShape(16.dp)
        Dialog(onDismissRequest = { chooseLayout = false }) {
            Column(
                modifier = Modifier
                    .width(300.dp)
                    .clip(dlgShape)
                    .background(Morandi.panel)
                    .glassBorder(dlgShape)
                    .padding(20.dp),
            ) {
                Text(
                    text = stringResource(R.string.srt_pdf_layout_title),
                    color = Morandi.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.srt_pdf_layout_description),
                    color = Morandi.subText,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(14.dp))
                ReTextButton(
                    text = stringResource(R.string.srt_pdf_four),
                    primary = true,
                    onClick = {
                        chooseLayout = false
                        pendingCells = 4
                        picker.launch(landscapeName)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                ReTextButton(
                    text = stringResource(R.string.srt_pdf_six),
                    textColor = Morandi.text,
                    onClick = {
                        chooseLayout = false
                        pendingCells = 6
                        picker.launch(portraitName)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    ReTextButton(
                        text = stringResource(R.string.srt_close),
                        onClick = { chooseLayout = false },
                        textColor = Morandi.subText,
                    )
                }
            }
        }
    }
}

@Composable
internal fun StoryboardReferenceBar(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
) {
    val state = vm.anim.storyboard
    val cues = state.cues
    if (cues.isEmpty()) return
    var showList by remember { mutableStateOf(false) }
    var showRemove by remember { mutableStateOf(false) }
    var pendingDeleteIndex by remember { mutableIntStateOf(-1) }
    var pendingFocusIndex by remember { mutableIntStateOf(-1) }
    var pendingFocusCueCount by remember { mutableIntStateOf(-1) }
    var focusReadyIndex by remember { mutableIntStateOf(-1) }
    val listState = rememberLazyListState()
    val frames = state.frames
    val mappingMissing = state.singleFrameMode && frames.size != cues.size
    val active = SrtStoryboard.findActiveFrameIndex(frames, vm.anim.currentTime)
    val isFloating = vm.floatingUiConfig.enabled
    val shape = if (isFloating) Theme.cornerShape(14.dp) else RoundedCornerShape(0.dp)
    LaunchedEffect(cues.size, state.adding, pendingFocusIndex, pendingFocusCueCount) {
        if (pendingFocusIndex in cues.indices && cues.size >= pendingFocusCueCount && !state.adding) {
            // 先把新帧滚进可视区, 再放行聚焦, 避免 LazyColumn 尚未组合该行导致焦点丢失。
            listState.animateScrollToItem(pendingFocusIndex)
            focusReadyIndex = pendingFocusIndex
        }
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (isFloating) {
                    Modifier
                        .padding(bottom = 6.dp)
                        .clip(shape)
                } else {
                    Modifier
                },
            )
            .background(Morandi.panel)
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { showList = true },
                    onLongPress = { showRemove = true },
                )
            }
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (active >= 0) stringResource(R.string.srt_reference_count, active + 1, cues.size)
                    else stringResource(if (mappingMissing) R.string.srt_mapping_changed else R.string.srt_reference_gap),
                color = Morandi.subText, fontSize = 11.sp,
            )
            if (state.singleFrameMode) {
                Text(stringResource(R.string.srt_single_frame_hint), color = Morandi.subText, fontSize = 11.sp)
            }
            Text(
                text = cues.getOrNull(active)?.text ?: stringResource(R.string.srt_open_list),
                color = Morandi.text, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (showList) {
        val dlgShape = Theme.cornerShape(16.dp)
        Dialog(onDismissRequest = { showList = false }) {
            Column(
                modifier = Modifier
                    .width(330.dp)
                    .clip(dlgShape)
                    .background(Morandi.panel)
                    .glassBorder(dlgShape)
                    .padding(20.dp),
            ) {
                Text(
                    text = if (state.singleFrameMode) stringResource(R.string.srt_single_frame_title)
                    else stringResource(R.string.srt_list_title, state.fps),
                    color = Morandi.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(10.dp))
                if (state.singleFrameMode) {
                    Text(
                        text = stringResource(R.string.srt_add_frame_hint),
                        color = Morandi.subText,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                ) {
                    itemsIndexed(
                        items = cues,
                        key = { _, cue -> "${cue.startMs}:${cue.endMs}" },
                    ) { index, cue ->
                        val targetFrame = frames.getOrNull(index)
                        val focusRequester = remember(index) { FocusRequester() }
                        val autoFocus = state.singleFrameMode && index == focusReadyIndex &&
                            cues.size >= pendingFocusCueCount && !state.adding
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                            ) {
                                Text(
                                    stringResource(R.string.srt_shot_header, index + 1),
                                    fontSize = 11.sp,
                                    color = Morandi.subText,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable(enabled = !mappingMissing && targetFrame != null) {
                                            targetFrame?.let { frame ->
                                                vm.animationPause()
                                                vm.animationSeek(frame.start)
                                                vm.anim.scrollPx = frame.start * vm.anim.frameWidthPx
                                                vm.anim.toolbarExpanded = false
                                                showList = false
                                            }
                                        },
                                )
                                ReTextButton(
                                    text = stringResource(R.string.srt_delete_cue),
                                    textColor = Morandi.error,
                                    fontSize = 11.5.sp,
                                    enabled = state.singleFrameMode && !mappingMissing &&
                                        !state.adding && !state.importing,
                                    onClick = {
                                        pendingDeleteIndex = index
                                        showList = false
                                    },
                                )
                            }
                            StoryboardCueEditor(
                                vm = vm,
                                index = index,
                                cueText = cue.text,
                                focusRequester = focusRequester,
                                autoFocus = autoFocus,
                                allowSplit = state.singleFrameMode && !mappingMissing && !state.adding,
                                onSplit = { left, right ->
                                    val added = vm.animationSplitStoryboardCue(
                                        index = index,
                                        leftText = left,
                                        rightText = right,
                                    )
                                    if (added) {
                                        pendingFocusIndex = index + 1
                                        pendingFocusCueCount = cues.size + 1
                                    }
                                    added
                                },
                                onAutoFocus = {
                                    focusReadyIndex = -1
                                    pendingFocusIndex = -1
                                    pendingFocusCueCount = -1
                                },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    ReTextButton(
                        text = stringResource(R.string.srt_close),
                        onClick = { showList = false },
                        primary = true,
                    )
                }
            }
        }
    }
    if (pendingDeleteIndex in cues.indices) {
        val dlgShape = Theme.cornerShape(16.dp)
        Dialog(onDismissRequest = { pendingDeleteIndex = -1 }) {
            Column(
                modifier = Modifier
                    .width(300.dp)
                    .clip(dlgShape)
                    .background(Morandi.panel)
                    .glassBorder(dlgShape)
                    .padding(20.dp),
            ) {
                Text(
                    text = stringResource(R.string.srt_delete_cue_title),
                    color = Morandi.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.srt_delete_cue_message),
                    color = Morandi.subText,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    ReTextButton(
                        text = stringResource(R.string.srt_close),
                        onClick = { pendingDeleteIndex = -1 },
                        textColor = Morandi.subText,
                    )
                    Spacer(Modifier.width(8.dp))
                    ReTextButton(
                        text = stringResource(R.string.srt_delete_cue_confirm),
                        onClick = {
                            val index = pendingDeleteIndex
                            pendingDeleteIndex = -1
                            vm.animationRemoveStoryboardCue(index)
                        },
                        containerColor = Morandi.error,
                        contentColor = androidx.compose.ui.graphics.Color.White,
                    )
                }
            }
        }
    }
    if (showRemove) {
        val dlgShape = Theme.cornerShape(16.dp)
        Dialog(onDismissRequest = { showRemove = false }) {
            Column(
                modifier = Modifier
                    .width(300.dp)
                    .clip(dlgShape)
                    .background(Morandi.panel)
                    .glassBorder(dlgShape)
                    .padding(20.dp),
            ) {
                Text(
                    text = stringResource(R.string.srt_remove_title),
                    color = Morandi.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.srt_remove_message),
                    color = Morandi.subText,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    ReTextButton(
                        text = stringResource(R.string.srt_close),
                        onClick = { showRemove = false },
                        textColor = Morandi.subText,
                    )
                    Spacer(Modifier.width(8.dp))
                    ReTextButton(
                        text = stringResource(R.string.srt_remove_confirm),
                        onClick = {
                            showRemove = false
                            vm.animationRemoveStoryboardReference()
                        },
                        containerColor = Morandi.error,
                        contentColor = androidx.compose.ui.graphics.Color.White,
                    )
                }
            }
        }
    }
}

@Composable
private fun StoryboardCueEditor(
    vm: PaintViewModel,
    index: Int,
    cueText: String,
    focusRequester: FocusRequester,
    autoFocus: Boolean,
    allowSplit: Boolean,
    onSplit: (String, String) -> Boolean,
    onAutoFocus: () -> Unit,
) {
    var value by remember(cueText) {
        mutableStateOf(
            TextFieldValue(cueText, selection = TextRange(if (autoFocus) 0 else cueText.length)),
        )
    }
    var hadFocus by remember { mutableStateOf(false) }
    var splitHandled by remember(cueText) { mutableStateOf(false) }

    fun commit() {
        if (splitHandled) return
        if (value.text != cueText && value.text.isNotBlank()) {
            vm.animationUpdateStoryboardCue(index, value.text)
        }
    }

    fun splitAt(left: String, right: String): Boolean {
        if (splitHandled) return true
        val handled = onSplit(left, right)
        if (handled) {
            splitHandled = true
            // 立刻把当前行同步为光标左侧文本, 避免随后失焦时把旧全文提交回去。
            value = TextFieldValue(left, selection = TextRange(left.length))
        }
        return handled
    }

    fun splitAtCaret(): Boolean {
        val caret = value.selection.start.coerceIn(0, value.text.length)
        return splitAt(value.text.substring(0, caret), value.text.substring(caret))
    }

    LaunchedEffect(autoFocus) {
        if (autoFocus) {
            value = value.copy(selection = TextRange(0))
            focusRequester.requestFocus()
            onAutoFocus()
        }
    }

    OutlinedTextField(
        value = value,
        onValueChange = { newValue ->
            // 用户重新输入 = 新的一次编辑, 允许失焦提交。
            splitHandled = false
            val newline = if (allowSplit) newValue.text.indexOf('\n') else -1
            if (newline >= 0 && splitAt(
                    newValue.text.substring(0, newline),
                    newValue.text.substring(newline + 1),
                )
            ) {
                // 已按换行位置拆帧; 不再把换行写回当前输入框。
            } else {
                value = newValue
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .onFocusChanged { focusState ->
                if (hadFocus && !focusState.isFocused) commit()
                hadFocus = focusState.isFocused
            }
            .onPreviewKeyEvent { event ->
                if (allowSplit && event.key == Key.Enter && event.type == KeyEventType.KeyDown) {
                    splitAtCaret()
                } else {
                    false
                }
            },
        minLines = 1,
        maxLines = 4,
        keyboardOptions = KeyboardOptions(imeAction = if (allowSplit) ImeAction.Done else ImeAction.Default),
        keyboardActions = KeyboardActions(
            onDone = {
                if (!allowSplit || !splitAtCaret()) commit()
            },
        ),
        textStyle = TextStyle(color = Morandi.text, fontSize = 14.sp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Morandi.text,
            unfocusedTextColor = Morandi.text,
            focusedBorderColor = Morandi.accent,
            unfocusedBorderColor = Morandi.border,
            focusedContainerColor = Morandi.panel,
            unfocusedContainerColor = Morandi.panel,
            cursorColor = Morandi.accent,
        ),
    )
}
