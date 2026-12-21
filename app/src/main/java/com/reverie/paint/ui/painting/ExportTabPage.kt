/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.reverie.paint.R
import com.reverie.paint.core.TemplateManager
import kotlinx.coroutines.launch
import com.reverie.paint.core.AnimationExportOptions
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.exportAnimation
import com.reverie.paint.core.exportAnimationFramePngToGallery
import com.reverie.paint.core.exportAnimationToGallery
import com.reverie.paint.core.exportDocument
import com.reverie.paint.core.exportImageToGallery
import com.reverie.paint.core.getTimelapseFrameCount
import com.reverie.paint.core.goReplay
import com.reverie.paint.core.isCollabFullSaveRestricted
import com.reverie.paint.core.playbackEndFrame
import com.reverie.paint.core.playbackStartFrame
import com.reverie.paint.core.shareAnimation
import com.reverie.paint.core.showActionToast
import com.reverie.paint.model.AnimationExportModel
import com.reverie.paint.ui.components.ReSwitch
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.components.ReTopRightScrollIndicator
import com.reverie.paint.ui.components.verticalFeatherEdge
import com.reverie.paint.ui.components.liquidHighlight
import com.reverie.paint.ui.components.pressScale
import com.reverie.paint.ui.painting.panels.CompactColorPickerPopup
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt
import androidx.compose.ui.res.pluralStringResource

/**
 * 携带指定 MIME 类型的文档创建合约。
 */
private class CreateDocumentWithMime : ActivityResultContract<Pair<String, String>, Uri?>() {
    override fun createIntent(context: Context, input: Pair<String, String>): Intent {
        val (mime, fileName) = input
        return Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(mime)
            .putExtra(Intent.EXTRA_TITLE, fileName)
    }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
        return intent.takeIf { resultCode == Activity.RESULT_OK }?.data
    }
}

data class ExportFormatItem(
    val format: String,
    val nameRes: Int,
    val descriptionRes: Int,
    val tagRes: Int,
    val isLayered: Boolean,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExportTabPage(
    vm: PaintViewModel,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val hasAnimation = vm.anim.enabled

    // 分类状态：若从时间轴快捷跳转，优先开启「动画导出」
    var isAnimationMode by remember {
        mutableStateOf(hasAnimation && vm.targetExportAnimation)
    }

    LaunchedEffect(Unit) {
        vm.targetExportAnimation = false
    }

    val saveRestricted = vm.isCollabFullSaveRestricted()
    val restrictedMsg = stringResource(R.string.collab_own_only_in_room_blocked)

    val scrollState = rememberScrollState()
    // 面板只约束最大高度，短内容随页收起，溢出时由内部滚动。
    Box(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalFeatherEdge(scrollState)
                .verticalScroll(scrollState)
                .padding(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
        if (saveRestricted) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Theme.cornerShape(10.dp))
                    .background(Morandi.accent.copy(alpha = 0.14f))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lock),
                    contentDescription = null,
                    tint = Morandi.accent,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = restrictedMsg,
                    color = Morandi.text,
                    fontSize = 11.5.sp,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        // 顶部分类切换 (当且仅当该工程支持动画时展示)
        if (hasAnimation) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Theme.cornerShape(10.dp))
                    .background(Morandi.panelHi)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val staticInteraction = remember { MutableInteractionSource() }
                val animInteraction = remember { MutableInteractionSource() }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(Theme.cornerShape(8.dp))
                        .background(if (!isAnimationMode) Morandi.accent.copy(alpha = 0.18f) else Color.Transparent)
                        .clickable(interactionSource = staticInteraction, indication = null) {
                            isAnimationMode = false
                        }
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.export_static_image),
                        color = if (!isAnimationMode) Morandi.accent else Morandi.text,
                        fontSize = 12.sp,
                        fontWeight = if (!isAnimationMode) FontWeight.Bold else FontWeight.Medium,
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(Theme.cornerShape(8.dp))
                        .background(if (isAnimationMode) Morandi.accent.copy(alpha = 0.18f) else Color.Transparent)
                        .clickable(interactionSource = animInteraction, indication = null) {
                            isAnimationMode = true
                        }
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.export_animation_tab),
                        color = if (isAnimationMode) Morandi.accent else Morandi.text,
                        fontSize = 12.sp,
                        fontWeight = if (isAnimationMode) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
        }

        AnimatedContent(
            targetState = isAnimationMode,
            transitionSpec = {
                fadeIn(tween(180, easing = FastOutSlowInEasing))
                    .togetherWith(fadeOut(tween(120)))
            },
            label = "ExportCategoryTransition",
        ) { animMode ->
            if (animMode) {
                AnimationExportSection(vm = vm, onClose = onClose)
            } else {
                StaticExportSection(vm = vm, onClose = onClose)
            }
        }
        }
        ReTopRightScrollIndicator(scrollState = scrollState)
    }
}

/**
 * 静态图像导出模块。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StaticExportSection(
    vm: PaintViewModel,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    var selectedFormat by remember { mutableStateOf("PNG") }
    var isExporting by remember { mutableStateOf(false) }
    var embedAuthor by remember { mutableStateOf(vm.authorProfile.enabled) }
    val saveRestricted = vm.isCollabFullSaveRestricted()
    val restrictedMsg = stringResource(R.string.collab_own_only_in_room_blocked)

    val exportFormats = remember {
        listOf(
            ExportFormatItem(
                format = "PNG",
                nameRes = R.string.export_format_png_name,
                descriptionRes = R.string.export_format_png_desc,
                tagRes = R.string.export_format_png_tag,
                isLayered = false,
            ),
            ExportFormatItem(
                format = "JPEG",
                nameRes = R.string.export_format_jpeg_name,
                descriptionRes = R.string.export_format_jpeg_desc,
                tagRes = R.string.export_format_jpeg_tag,
                isLayered = false,
            ),
            ExportFormatItem(
                format = "WEBP",
                nameRes = R.string.export_format_webp_name,
                descriptionRes = R.string.export_format_webp_desc,
                tagRes = R.string.export_format_webp_tag,
                isLayered = false,
            ),
            ExportFormatItem(
                format = "PSD",
                nameRes = R.string.export_format_psd_name,
                descriptionRes = R.string.export_format_psd_desc,
                tagRes = R.string.export_format_psd_tag,
                isLayered = true,
            ),
            ExportFormatItem(
                format = "KRA",
                nameRes = R.string.export_format_kra_name,
                descriptionRes = R.string.export_format_kra_desc,
                tagRes = R.string.export_format_kra_tag,
                isLayered = true,
            ),
            ExportFormatItem(
                format = "REVP",
                nameRes = R.string.export_format_revp_name,
                descriptionRes = R.string.export_format_revp_desc,
                tagRes = R.string.export_format_revp_tag,
                isLayered = true,
            ),
            ExportFormatItem(
                format = "TIFF",
                nameRes = R.string.export_format_tiff_name,
                descriptionRes = R.string.export_format_tiff_desc,
                tagRes = R.string.export_format_tiff_tag,
                isLayered = false,
            ),
        )
    }

    val createDocLauncher = rememberLauncherForActivityResult(
        contract = remember { CreateDocumentWithMime() },
    ) { uri: Uri? ->
        if (uri != null) {
            isExporting = true
            val ext = selectedFormat.lowercase()
            val tempFile = File(context.cacheDir, "export_tmp_${System.currentTimeMillis()}.$ext")
            vm.exportDocument(
                format = ext,
                targetFile = tempFile,
                embedAuthor = embedAuthor,
                onSuccess = { file ->
                    try {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            file.inputStream().use { input -> input.copyTo(out) }
                        }
                        file.delete()
                        isExporting = false
                        val targetDesc = uri.lastPathSegment?.let { segment ->
                            if (segment.contains(":")) segment.substringAfterLast(":") else segment
                        } ?: context.getString(R.string.export_selected_location)
                        Toast.makeText(context, context.getString(R.string.export_toast_success, targetDesc), Toast.LENGTH_LONG).show()
                        onClose()
                    } catch (e: Exception) {
                        isExporting = false
                        Toast.makeText(context, context.getString(R.string.export_toast_save_failed, e.message ?: ""), Toast.LENGTH_SHORT).show()
                    }
                },
                onError = { err ->
                    isExporting = false
                    Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                },
            )
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // 格式选择控制台 (Compact Capsule Switcher)
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val row1 = exportFormats.take(4)
            val row2 = exportFormats.drop(4)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                row1.forEach { item ->
                    val isSel = selectedFormat == item.format
                    val chipInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .pressScale(chipInteraction, pressedScale = 0.94f)
                            .clip(Theme.cornerShape(10.dp))
                            .background(if (isSel) Morandi.accent.copy(alpha = 0.18f) else Morandi.panelHi.copy(alpha = 0.5f))
                            .clickable(interactionSource = chipInteraction, indication = null) {
                                selectedFormat = item.format
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = item.format,
                                color = if (isSel) Morandi.accent else Morandi.text,
                                fontSize = 12.sp,
                                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                            )
                            if (item.isLayered) {
                                Spacer(Modifier.width(3.dp))
                                Box(
                                    modifier = Modifier
                                        .size(4.dp)
                                        .clip(CircleShape)
                                        .background(if (isSel) Morandi.accent else Morandi.subText),
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                row2.forEach { item ->
                    val isSel = selectedFormat == item.format
                    val chipInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .pressScale(chipInteraction, pressedScale = 0.94f)
                            .clip(Theme.cornerShape(10.dp))
                            .background(if (isSel) Morandi.accent.copy(alpha = 0.18f) else Morandi.panelHi.copy(alpha = 0.5f))
                            .clickable(interactionSource = chipInteraction, indication = null) {
                                selectedFormat = item.format
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = item.format,
                                color = if (isSel) Morandi.accent else Morandi.text,
                                fontSize = 12.sp,
                                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                            )
                            if (item.isLayered) {
                                Spacer(Modifier.width(3.dp))
                                Box(
                                    modifier = Modifier
                                        .size(4.dp)
                                        .clip(CircleShape)
                                        .background(if (isSel) Morandi.accent else Morandi.subText),
                                )
                            }
                        }
                    }
                }
            }
        }

        // 格式参数与属性控制台卡片 (Unified Console Parameters Card - Zero Border)
        val detail = exportFormats.firstOrNull { it.format == selectedFormat } ?: exportFormats.first()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(Theme.cornerShape(14.dp))
                .background(Morandi.panelHi.copy(alpha = 0.5f))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Row 1: Format Details
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(Theme.cornerShape(6.dp))
                        .background(Morandi.accent.copy(alpha = 0.14f))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(stringResource(detail.tagRes), color = Morandi.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(detail.nameRes),
                        color = Morandi.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = stringResource(detail.descriptionRes),
                        color = Morandi.subText,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
                if (detail.isLayered) {
                    Icon(
                        painter = painterResource(R.drawable.ic_layerstack),
                        contentDescription = stringResource(R.string.export_has_layers),
                        tint = Morandi.accent,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Spacer(Modifier.height(2.dp))

            // Row 2: 紧凑两栏设置项 (Specs + Optional Author Profile)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.export_select_format), color = Morandi.subText, fontSize = 11.sp)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        stringResource(R.string.export_pixel_dimension, vm.coreW, vm.coreH),
                        color = Morandi.text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }

                if (vm.authorProfile.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.export_author_meta),
                            color = Morandi.text,
                            fontSize = 12.sp,
                        )
                        ReSwitch(
                            checked = embedAuthor,
                            onChecked = { embedAuthor = it },
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(2.dp))

        // 主操作：导出到文件 (自定义保存位置)
        val currentItem = exportFormats.firstOrNull { it.format == selectedFormat } ?: exportFormats.first()
        val exportInteraction = remember { MutableInteractionSource() }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressScale(exportInteraction, pressedScale = 0.97f)
                .height(44.dp)
                .clip(Theme.cornerShape(12.dp))
                .liquidHighlight(exportInteraction, Color.White, radius = 80.dp)
                .background(
                    when {
                        saveRestricted -> Morandi.panelHi.copy(alpha = 0.55f)
                        isExporting -> Morandi.accent.copy(alpha = 0.6f)
                        else -> Morandi.accent
                    },
                )
                .clickable(interactionSource = exportInteraction, indication = null, enabled = !isExporting) {
                    if (saveRestricted) {
                        vm.showActionToast(restrictedMsg, R.drawable.ic_lock)
                        return@clickable
                    }
                    val ext = selectedFormat.lowercase()
                    val mime = when (selectedFormat.uppercase()) {
                        "PNG" -> "image/png"
                        "JPEG", "JPG" -> "image/jpeg"
                        "WEBP" -> "image/webp"
                        "PSD" -> "application/vnd.adobe.photoshop"
                        "TIFF" -> "image/tiff"
                        "KRA" -> "application/x-krita"
                        "REVP" -> "application/x-reveriepaint"
                        else -> "*/*"
                    }
                    createDocLauncher.launch(mime to "${vm.docName}_export.$ext")
                },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(if (saveRestricted) R.drawable.ic_lock else R.drawable.ic_export),
                contentDescription = null,
                tint = if (saveRestricted) Morandi.subText else Morandi.onAccent,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (isExporting) stringResource(R.string.export_exporting) else stringResource(R.string.export_to_file_format, currentItem.format),
                color = if (saveRestricted) Morandi.subText else Morandi.onAccent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }

        // 次级操作栏：存入相册与分享
        val supportsGallery = selectedFormat == "PNG" || selectedFormat == "JPEG" || selectedFormat == "WEBP"
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (supportsGallery) {
                val galleryInteraction = remember { MutableInteractionSource() }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .pressScale(galleryInteraction, pressedScale = 0.97f)
                        .height(38.dp)
                        .clip(Theme.cornerShape(10.dp))
                        .liquidHighlight(galleryInteraction, Color.White, radius = 60.dp)
                        .background(Morandi.panelHi.copy(alpha = if (saveRestricted) 0.45f else 1f))
                        .clickable(interactionSource = galleryInteraction, indication = null, enabled = !isExporting) {
                            if (saveRestricted) {
                                vm.showActionToast(restrictedMsg, R.drawable.ic_lock)
                                return@clickable
                            }
                            isExporting = true
                            vm.exportImageToGallery(
                                format = selectedFormat.lowercase(),
                                embedAuthor = embedAuthor,
                                onSuccess = { _ ->
                                    isExporting = false
                                    Toast.makeText(context, context.getString(R.string.export_toast_saved_to_gallery), Toast.LENGTH_LONG).show()
                                    onClose()
                                },
                                onError = { err ->
                                    isExporting = false
                                    Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                },
                            )
                        },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_save_as),
                        contentDescription = null,
                        tint = (if (saveRestricted) Morandi.subText else Morandi.accent),
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(R.string.export_save_to_gallery),
                        color = if (saveRestricted) Morandi.subText else Morandi.text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            val shareInteraction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .pressScale(shareInteraction, pressedScale = 0.97f)
                    .height(38.dp)
                    .clip(Theme.cornerShape(10.dp))
                    .liquidHighlight(shareInteraction, Color.White, radius = 60.dp)
                    .background(Morandi.panelHi.copy(alpha = if (saveRestricted) 0.45f else 1f))
                    .clickable(interactionSource = shareInteraction, indication = null, enabled = !isExporting) {
                        if (saveRestricted) {
                            vm.showActionToast(restrictedMsg, R.drawable.ic_lock)
                            return@clickable
                        }
                        isExporting = true
                        val ext = selectedFormat.lowercase()
                        val shareDir = File(context.cacheDir, "share")
                        shareDir.mkdirs()
                        val shareFile = File(shareDir, "${vm.docName}.$ext")
                        vm.exportDocument(
                            format = ext,
                            targetFile = shareFile,
                            embedAuthor = embedAuthor,
                            onSuccess = { file ->
                                isExporting = false
                                try {
                                    val uri = FileProvider.getUriForFile(
                                        context,
                                        "${context.packageName}.fileprovider",
                                        file,
                                    )
                                    val mime = when (ext) {
                                        "png" -> "image/png"
                                        "jpg", "jpeg" -> "image/jpeg"
                                        "webp" -> "image/webp"
                                        "psd" -> "image/vnd.adobe.photoshop"
                                        "tiff", "tif" -> "image/tiff"
                                        "kra" -> "application/x-krita"
                                        "revp" -> "application/x-reveriepaint"
                                        else -> "*/*"
                                    }
                                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = mime
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(sendIntent, context.getString(R.string.export_share_artwork)))
                                } catch (e: Exception) {
                                    Toast.makeText(context, context.getString(R.string.export_toast_share_failed, e.message ?: ""), Toast.LENGTH_SHORT).show()
                                }
                                onClose()
                            },
                            onError = { err ->
                                isExporting = false
                                Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                            },
                        )
                    },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_share),
                    contentDescription = null,
                    tint = Morandi.text,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.export_share_artwork), color = Morandi.text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }

        HorizontalDivider(color = Morandi.hairline, thickness = 0.8.dp)

        // 存为模板卡片 (Issue #101)
        var showSaveTemplateDialog by remember { mutableStateOf(false) }
        val templateInteraction = remember { MutableInteractionSource() }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressScale(templateInteraction, pressedScale = 0.98f)
                .clip(Theme.cornerShape(12.dp))
                .background(Morandi.panelHi.copy(alpha = if (saveRestricted) 0.35f else 0.6f))
                .clickable(interactionSource = templateInteraction, indication = null) {
                    if (saveRestricted) {
                        vm.showActionToast(restrictedMsg, R.drawable.ic_lock)
                    } else {
                        showSaveTemplateDialog = true
                    }
                }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(Theme.cornerShape(8.dp))
                    .background(Morandi.accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_layers),
                    contentDescription = null,
                    tint = Morandi.accent,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.template_save_as_template),
                    color = Morandi.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.template_save_as_template_desc),
                    color = Morandi.subText,
                    fontSize = 11.sp,
                )
            }
            Icon(
                painter = painterResource(R.drawable.ic_chevron),
                contentDescription = null,
                tint = Morandi.subText,
                modifier = Modifier.size(16.dp),
            )
        }

        if (showSaveTemplateDialog) {
            SaveAsTemplateDialog(
                vm = vm,
                onDismiss = { showSaveTemplateDialog = false },
                onSuccess = {
                    showSaveTemplateDialog = false
                    Toast.makeText(context, context.resources.getString(R.string.template_save_success), Toast.LENGTH_SHORT).show()
                    onClose()
                },
            )
        }

        // 延时摄影录制与回放卡片
        val timelapseInteraction = remember { MutableInteractionSource() }
        val frameCount = vm.getTimelapseFrameCount()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressScale(timelapseInteraction, pressedScale = 0.98f)
                .clip(Theme.cornerShape(12.dp))
                .background(Morandi.panelHi.copy(alpha = 0.6f))
                .clickable(interactionSource = timelapseInteraction, indication = null) {
                    onClose()
                    vm.goReplay()
                }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(Theme.cornerShape(8.dp))
                    .background(Morandi.accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_play),
                    contentDescription = null,
                    tint = Morandi.accent,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.timelapse_export_title),
                    color = Morandi.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = if (frameCount > 0) {
                        pluralStringResource(R.plurals.timelapse_export_frame_counter, frameCount, frameCount, frameCount)
                    } else {
                        stringResource(R.string.timelapse_export_desc)
                    },
                    color = Morandi.subText,
                    fontSize = 11.sp,
                )
            }
            Icon(
                painter = painterResource(R.drawable.ic_chevron),
                contentDescription = null,
                tint = Morandi.subText.copy(alpha = 0.6f),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** 保存为模板对话框 */
@Composable
private fun SaveAsTemplateDialog(
    vm: PaintViewModel,
    onDismiss: () -> Unit,
    onSuccess: () -> Unit,
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val defaultTemplateName = vm.docName.ifEmpty { stringResource(R.string.template_default_name) }
    val defaultCategory = stringResource(R.string.export_default_category)
    var templateName by remember { mutableStateOf(defaultTemplateName) }
    var selectedCategory by remember { mutableStateOf(defaultCategory) }
    var customCategory by remember { mutableStateOf("") }
    var isCustomCat by remember { mutableStateOf(false) }
    var description by remember { mutableStateOf("") }
    var isSaving by remember { mutableStateOf(false) }

    val categories = remember {
        val (cats, _) = TemplateManager.loadTemplateData(context)
        cats.filter { it != TemplateManager.CATEGORY_ALL }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .width(360.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .clip(Theme.cornerShape(18.dp))
                    .background(Morandi.panel)
                    .border(0.8.dp, Morandi.hairline, Theme.cornerShape(18.dp))
                    .padding(22.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                        text = stringResource(R.string.template_save_dialog_title),
                        color = Morandi.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )

                    // 模板名称输入
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.template_save_name_label),
                            color = Morandi.subText,
                            fontSize = 12.sp,
                        )
                        BasicTextField(
                            value = templateName,
                            onValueChange = { templateName = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(38.dp)
                                .clip(Theme.cornerShape(8.dp))
                                .background(Morandi.panelHi)
                                .border(0.8.dp, Morandi.hairline, Theme.cornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            singleLine = true,
                            textStyle = LocalTextStyle.current.copy(color = Morandi.text, fontSize = 13.sp),
                            cursorBrush = SolidColor(Morandi.accent),
                        )
                    }

                    // 分类标签选择
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.template_save_category_label),
                            color = Morandi.subText,
                            fontSize = 12.sp,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            categories.take(3).forEach { cat ->
                                val isSel = !isCustomCat && selectedCategory == cat
                                Box(
                                    modifier = Modifier
                                        .clip(Theme.cornerShape(6.dp))
                                        .background(if (isSel) Morandi.accent.copy(alpha = 0.18f) else Morandi.panelHi)
                                        .clickable {
                                            isCustomCat = false
                                            selectedCategory = cat
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        text = cat,
                                        color = if (isSel) Morandi.accent else Morandi.text,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                    )
                                }
                            }
                            val isCustomSel = isCustomCat
                            Box(
                                modifier = Modifier
                                    .clip(Theme.cornerShape(6.dp))
                                    .background(if (isCustomSel) Morandi.accent.copy(alpha = 0.18f) else Morandi.panelHi)
                                    .clickable { isCustomCat = true }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.export_custom_category),
                                    color = if (isCustomSel) Morandi.accent else Morandi.subText,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                        if (isCustomCat) {
                            Spacer(Modifier.height(2.dp))
                            BasicTextField(
                                value = customCategory,
                                onValueChange = { customCategory = it },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(34.dp)
                                    .clip(Theme.cornerShape(8.dp))
                                    .background(Morandi.panelHi)
                                    .border(0.8.dp, Morandi.hairline, Theme.cornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                singleLine = true,
                                textStyle = LocalTextStyle.current.copy(color = Morandi.text, fontSize = 12.sp),
                                cursorBrush = SolidColor(Morandi.accent),
                                decorationBox = { inner ->
                                    if (customCategory.isEmpty()) {
                                        Text(stringResource(R.string.template_category_input_hint), color = Morandi.subText, fontSize = 12.sp)
                                    }
                                    inner()
                                },
                            )
                        }
                    }

                    // 描述输入
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.template_save_desc_label),
                            color = Morandi.subText,
                            fontSize = 12.sp,
                        )
                        BasicTextField(
                            value = description,
                            onValueChange = { description = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(38.dp)
                                .clip(Theme.cornerShape(8.dp))
                                .background(Morandi.panelHi)
                                .border(0.8.dp, Morandi.hairline, Theme.cornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            singleLine = true,
                            textStyle = LocalTextStyle.current.copy(color = Morandi.text, fontSize = 13.sp),
                            cursorBrush = SolidColor(Morandi.accent),
                        )
                    }

                    // 规格说明展示
                    Text(
                        text = "${vm.docWidth} × ${vm.docHeight} • ${vm.docDpi} DPI • " +
                            pluralStringResource(R.plurals.export_layer_count, vm.layers.size, vm.layers.size),
                        color = Morandi.subText,
                        fontSize = 11.sp,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ReTextButton(
                            text = stringResource(R.string.common_cancel),
                            onClick = onDismiss,
                            enabled = !isSaving,
                            textColor = Morandi.subText,
                            fontSize = 14.sp,
                        )
                        Spacer(Modifier.width(8.dp))
                        ReTextButton(
                            text = stringResource(R.string.common_confirm),
                            onClick = {
                                val finalCat = if (isCustomCat) customCategory.trim().ifEmpty { TemplateManager.CATEGORY_UNCATEGORIZED } else selectedCategory
                                isSaving = true
                                coroutineScope.launch {
                                    val result = TemplateManager.saveCurrentAsTemplate(
                                        context = context,
                                        vm = vm,
                                        name = templateName.trim(),
                                        category = finalCat,
                                        description = description.trim(),
                                    )
                                    isSaving = false
                                    if (result != null) {
                                        onSuccess()
                                    } else {
                                        Toast.makeText(context, context.resources.getString(R.string.template_save_failed), Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            enabled = !isSaving && templateName.isNotBlank(),
                            primary = true,
                            containerColor = Morandi.accent,
                            contentColor = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 动画导出专区模块。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnimationExportSection(
    vm: PaintViewModel,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val saveRestricted = vm.isCollabFullSaveRestricted()
    val restrictedMsg = stringResource(R.string.collab_own_only_in_room_blocked)

    val animFormats = remember {
        listOf(
            ExportFormatItem(
                format = "GIF",
                nameRes = R.string.export_format_gif_name,
                descriptionRes = R.string.export_format_gif_desc,
                tagRes = R.string.export_format_gif_tag,
                isLayered = false,
            ),
            ExportFormatItem(
                format = "MP4",
                nameRes = R.string.export_format_mp4_name,
                descriptionRes = R.string.export_format_mp4_desc,
                tagRes = R.string.export_format_mp4_tag,
                isLayered = false,
            ),
            ExportFormatItem(
                format = "ZIP",
                nameRes = R.string.export_format_png_seq_name,
                descriptionRes = R.string.export_format_png_seq_desc,
                tagRes = R.string.export_format_png_seq_tag,
                isLayered = false,
            ),
            ExportFormatItem(
                format = "WEBP",
                nameRes = R.string.export_anim_webp_name,
                descriptionRes = R.string.export_anim_webp_desc,
                tagRes = R.string.export_anim_webp_tag,
                isLayered = false,
            ),
        )
    }

    var selectedFormat by remember { mutableStateOf("GIF") }
    val isLargeCanvas = (vm.coreW * vm.coreH) > 1920 * 1080
    var scaleRatio by remember { mutableFloatStateOf(if (isLargeCanvas) 0.5f else 1.0f) }
    var rangeMode by remember { mutableStateOf("all") } // "all", "playback", "custom"
    val totalDrawn = maxOf(1, vm.anim.length, vm.playbackEndFrame() + 1)
    var customStartFrame by remember { mutableIntStateOf(1) }
    var customEndFrame by remember(totalDrawn) { mutableIntStateOf(totalDrawn) }
    var transparentBg by remember { mutableStateOf(false) }
    var exportBgColor by remember { mutableStateOf<Color?>(null) }
    var showBgColorPicker by remember { mutableStateOf(false) }
    var gifLoopCount by remember { mutableIntStateOf(if (vm.anim.loopPlayback) 0 else 1) }
    var gifDither by remember { mutableStateOf(false) }
    var webpLossless by remember { mutableStateOf(false) }

    // 导出进度对话框状态
    var isExporting by remember { mutableStateOf(false) }
    var isFrameExporting by remember { mutableStateOf(false) }
    var exportCurrentFrame by remember { mutableIntStateOf(0) }
    var exportTotalFrames by remember { mutableIntStateOf(1) }
    var exportStage by remember { mutableStateOf("") }
    var exportCancelled by remember { mutableStateOf(false) }

    val currentItem = animFormats.firstOrNull { it.format == selectedFormat } ?: animFormats.first()

    val computedWidth = max(2, (vm.coreW * scaleRatio).roundToInt())
    val computedHeight = max(2, (vm.coreH * scaleRatio).roundToInt())
    val finalWidth = if (selectedFormat == "MP4" && computedWidth % 2 != 0) computedWidth - 1 else computedWidth
    val finalHeight = if (selectedFormat == "MP4" && computedHeight % 2 != 0) computedHeight - 1 else computedHeight

    val playbackStart = vm.playbackStartFrame()
    val playbackEnd = vm.playbackEndFrame()
    val exportRange = AnimationExportModel.resolveFrameRange(
        mode = rangeMode,
        totalFrames = totalDrawn,
        playbackStart = playbackStart,
        playbackEnd = playbackEnd,
        customStart = customStartFrame - 1,
        customEnd = customEndFrame - 1,
    )
    val finalStartFrame = exportRange.first
    val finalEndFrame = exportRange.last

    val effectiveTransparentBg = transparentBg && selectedFormat != "MP4"
    val exportOptions = AnimationExportOptions(
        format = selectedFormat.lowercase(),
        scale = scaleRatio,
        startFrame = finalStartFrame,
        endFrame = finalEndFrame,
        transparentBg = effectiveTransparentBg,
        backgroundColor = if (effectiveTransparentBg) null else exportBgColor?.toArgb(),
        gifRepeatCount = if (selectedFormat == "GIF") gifLoopCount else null,
        gifDither = selectedFormat == "GIF" && gifDither,
        webpLossless = selectedFormat == "WEBP" && webpLossless,
    )

    val createDocLauncher = rememberLauncherForActivityResult(
        contract = remember { CreateDocumentWithMime() },
    ) { uri: Uri? ->
        if (uri != null) {
            isExporting = true
            exportCancelled = false
            val ext = selectedFormat.lowercase()
            val tempFile = File(context.cacheDir, "export_anim_tmp_${System.currentTimeMillis()}.$ext")

            vm.exportAnimation(
                options = exportOptions,
                targetFile = tempFile,
                isCancelled = { exportCancelled },
                onProgress = { cur, tot, stage ->
                    exportCurrentFrame = cur
                    exportTotalFrames = tot
                    exportStage = stage
                },
                onSuccess = { file ->
                    try {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            file.inputStream().use { input -> input.copyTo(out) }
                        }
                        file.delete()
                        isExporting = false
                        val targetDesc = uri.lastPathSegment?.let { segment ->
                            if (segment.contains(":")) segment.substringAfterLast(":") else segment
                        } ?: context.getString(R.string.export_selected_location)
                        Toast.makeText(context, context.getString(R.string.export_anim_toast_success, targetDesc), Toast.LENGTH_LONG).show()
                        onClose()
                    } catch (e: Exception) {
                        isExporting = false
                        Toast.makeText(context, context.getString(R.string.export_toast_save_failed, e.message ?: ""), Toast.LENGTH_SHORT).show()
                    }
                },
                onError = { err ->
                    isExporting = false
                    Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                },
            )
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // 动画格式胶囊切换栏 (Compact Capsule Switcher)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            animFormats.forEach { item ->
                val isSel = selectedFormat == item.format
                val chipInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .pressScale(chipInteraction, pressedScale = 0.94f)
                        .clip(Theme.cornerShape(10.dp))
                        .background(if (isSel) Morandi.accent.copy(alpha = 0.18f) else Morandi.panelHi.copy(alpha = 0.5f))
                        .clickable(interactionSource = chipInteraction, indication = null) {
                            selectedFormat = item.format
                        }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = item.format,
                        color = if (isSel) Morandi.accent else Morandi.text,
                        fontSize = 12.sp,
                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
        }

        // 选中格式介绍卡 (Unified Card - Zero Border)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(Theme.cornerShape(14.dp))
                .background(Morandi.panelHi.copy(alpha = 0.5f))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(Theme.cornerShape(6.dp))
                    .background(Morandi.accent.copy(alpha = 0.14f))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            ) {
                Text(stringResource(currentItem.tagRes), color = Morandi.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(currentItem.nameRes),
                    color = Morandi.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = stringResource(currentItem.descriptionRes),
                    color = Morandi.subText,
                    fontSize = 11.sp,
                    maxLines = 1,
                )
            }
            Text(
                pluralStringResource(R.plurals.export_anim_fps_frames_format, totalDrawn, vm.anim.framerate, totalDrawn),
                color = Morandi.subText,
                fontSize = 11.sp,
            )
        }

        // 参数配置卡片 (Zero Border)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(Theme.cornerShape(14.dp))
                .background(Morandi.panelHi.copy(alpha = 0.5f))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 分辨率缩放
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(stringResource(R.string.export_anim_scale_ratio), color = Morandi.text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = stringResource(R.string.export_dimensions_pixels_format, finalWidth, finalHeight),
                        color = Morandi.subText,
                        fontSize = 10.sp,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1.0f to "100%", 0.5f to "50%", 0.25f to "25%").forEach { (ratio, label) ->
                        val isSel = scaleRatio == ratio
                        Box(
                            modifier = Modifier
                                .clip(Theme.cornerShape(6.dp))
                                .background(if (isSel) Morandi.accent else Morandi.panel)
                                .clickable { scaleRatio = ratio }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = label,
                                color = if (isSel) Morandi.onAccent else Morandi.text,
                                fontSize = 11.sp,
                                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }

            // 帧范围选择卡片
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.export_anim_frame_range),
                        color = Morandi.text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    val countText = when (rangeMode) {
                        "all" -> pluralStringResource(R.plurals.export_anim_all_frames_range_format, totalDrawn, totalDrawn)
                        "playback" -> stringResource(
                            R.string.export_anim_playback_range_format,
                            playbackStart + 1,
                            playbackEnd + 1,
                            playbackEnd - playbackStart + 1,
                        )
                        else -> {
                            val count = max(1, customEndFrame - customStartFrame + 1)
                            pluralStringResource(R.plurals.export_anim_custom_frames_range_format, count, customStartFrame, customEndFrame, count)
                        }
                    }
                    Text(countText, color = Morandi.subText, fontSize = 10.sp)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        "all" to stringResource(R.string.export_anim_range_all),
                        "playback" to stringResource(R.string.export_anim_range_playback),
                        "custom" to stringResource(R.string.export_anim_range_custom),
                    ).forEach { (mode, label) ->
                        val isSel = rangeMode == mode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(Theme.cornerShape(6.dp))
                                .background(if (isSel) Morandi.accent else Morandi.panel)
                                .clickable { rangeMode = mode }
                                .padding(horizontal = 4.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                color = if (isSel) Morandi.onAccent else Morandi.text,
                                fontSize = 11.sp,
                                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                            )
                        }
                    }
                }

                // 自定义起止帧调节器
                if (rangeMode == "custom") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(Theme.cornerShape(8.dp))
                            .background(Morandi.panel)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.export_anim_start_end_frame), color = Morandi.subText, fontSize = 11.sp)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.export_anim_from), color = Morandi.subText, fontSize = 11.sp)
                                FrameStepper(
                                    value = customStartFrame,
                                    onValueChange = { customStartFrame = it.coerceIn(1, customEndFrame) },
                                    min = 1,
                                    max = customEndFrame,
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.export_anim_to), color = Morandi.subText, fontSize = 11.sp)
                                FrameStepper(
                                    value = customEndFrame,
                                    onValueChange = { customEndFrame = it.coerceAtLeast(customStartFrame) },
                                    min = customStartFrame,
                                    max = 9999,
                                )
                            }
                        }
                    }
                }

                // 提示说明卡片
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Theme.cornerShape(8.dp))
                        .background(Morandi.panel.copy(alpha = 0.5f))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_info_circle),
                        contentDescription = null,
                        tint = Morandi.subText,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = stringResource(R.string.export_anim_frames_unlimited_tip),
                        color = Morandi.subText,
                        fontSize = 10.sp,
                    )
                }
            }

            // 透明背景开关 (仅 GIF / 序列帧有效)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(stringResource(R.string.export_anim_transparent_bg), color = Morandi.text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = if (selectedFormat == "MP4") stringResource(R.string.export_mp4_no_alpha_tip) else stringResource(R.string.export_alpha_channel_tip),
                        color = Morandi.subText,
                        fontSize = 10.sp,
                    )
                }
                ReSwitch(
                    checked = effectiveTransparentBg,
                    onChecked = { transparentBg = it },
                )
            }

            // 背景色 (与透明背景互斥; MP4 不支持透明, 始终可选)
            if (!effectiveTransparentBg) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.export_anim_bg_color),
                            color = Morandi.text,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = stringResource(R.string.export_anim_bg_color_tip),
                            color = Morandi.subText,
                            fontSize = 10.sp,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (exportBgColor != null) {
                            Box(
                                modifier = Modifier
                                    .clip(Theme.cornerShape(6.dp))
                                    .background(Morandi.panel)
                                    .clickable { exportBgColor = null }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.export_anim_bg_reset),
                                    color = Morandi.subText,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(exportBgColor ?: Morandi.panel)
                                .border(1.dp, Morandi.hairline, CircleShape)
                                .clickable { showBgColorPicker = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (exportBgColor == null) {
                                Text(
                                    text = stringResource(R.string.export_anim_bg_default),
                                    color = Morandi.subText,
                                    fontSize = 8.sp,
                                )
                            }
                        }
                    }
                }
            }

            // GIF 专属: 循环次数与误差扩散抖动
            if (selectedFormat == "GIF") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.export_anim_gif_loop),
                            color = Morandi.text,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = stringResource(R.string.export_anim_gif_loop_tip),
                            color = Morandi.subText,
                            fontSize = 10.sp,
                        )
                    }
                    FrameStepper(
                        value = gifLoopCount,
                        onValueChange = { gifLoopCount = it.coerceIn(0, 99) },
                        min = 0,
                        max = 99,
                        valueLabel = if (gifLoopCount == 0) "∞" else null,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.export_anim_gif_dither),
                            color = Morandi.text,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = stringResource(R.string.export_anim_gif_dither_tip),
                            color = Morandi.subText,
                            fontSize = 10.sp,
                        )
                    }
                    ReSwitch(
                        checked = gifDither,
                        onChecked = { gifDither = it },
                    )
                }
            }
            if (selectedFormat == "WEBP") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.export_anim_webp_lossless),
                        color = Morandi.text,
                        fontSize = 12.sp,
                    )
                    ReSwitch(checked = webpLossless, onChecked = { webpLossless = it })
                }
            }
        }

        Spacer(Modifier.height(2.dp))

        // 主操作：导出动画到文件 (自定义保存位置)
        val currentItem = animFormats.firstOrNull { it.format == selectedFormat } ?: animFormats.first()
        val exportInteraction = remember { MutableInteractionSource() }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressScale(exportInteraction, pressedScale = 0.97f)
                .height(44.dp)
                .clip(Theme.cornerShape(12.dp))
                .liquidHighlight(exportInteraction, Color.White, radius = 80.dp)
                .background(
                    when {
                        saveRestricted -> Morandi.panelHi.copy(alpha = 0.55f)
                        isExporting -> Morandi.accent.copy(alpha = 0.6f)
                        else -> Morandi.accent
                    },
                )
                .clickable(
                    interactionSource = exportInteraction,
                    indication = null,
                    enabled = !isExporting && !isFrameExporting,
                ) {
                    if (saveRestricted) {
                        vm.showActionToast(restrictedMsg, R.drawable.ic_lock)
                        return@clickable
                    }
                    val ext = selectedFormat.lowercase()
                    val mime = when (selectedFormat.uppercase()) {
                        "MP4" -> "video/mp4"
                        "GIF" -> "image/gif"
                        "WEBP" -> "image/webp"
                        "ZIP" -> "application/zip"
                        else -> "*/*"
                    }
                    createDocLauncher.launch(mime to "${vm.docName}_anim.$ext")
                },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(if (saveRestricted) R.drawable.ic_lock else R.drawable.ic_export),
                contentDescription = null,
                tint = if (saveRestricted) Morandi.subText else Morandi.onAccent,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (isExporting) stringResource(R.string.export_exporting) else stringResource(R.string.export_to_file_format, currentItem.format),
                color = if (saveRestricted) Morandi.subText else Morandi.onAccent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }

        // 次级操作栏：存入相册与分享
        val supportsGallery = selectedFormat == "GIF" || selectedFormat == "MP4" || selectedFormat == "WEBP"
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (supportsGallery) {
                val galleryInteraction = remember { MutableInteractionSource() }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .pressScale(galleryInteraction, pressedScale = 0.97f)
                        .height(38.dp)
                        .clip(Theme.cornerShape(10.dp))
                        .liquidHighlight(galleryInteraction, Color.White, radius = 60.dp)
                        .background(Morandi.panelHi.copy(alpha = if (saveRestricted) 0.45f else 1f))
                        .clickable(
                            interactionSource = galleryInteraction,
                            indication = null,
                            enabled = !isExporting && !isFrameExporting,
                        ) {
                            if (saveRestricted) {
                                vm.showActionToast(restrictedMsg, R.drawable.ic_lock)
                                return@clickable
                            }
                            isExporting = true
                            exportCancelled = false

                            vm.exportAnimationToGallery(
                                options = exportOptions,
                                isCancelled = { exportCancelled },
                                onProgress = { cur, tot, stage ->
                                    exportCurrentFrame = cur
                                    exportTotalFrames = tot
                                    exportStage = stage
                                },
                                onSuccess = { _ ->
                                    isExporting = false
                                    Toast.makeText(context, context.getString(R.string.export_toast_saved_to_gallery), Toast.LENGTH_LONG).show()
                                    onClose()
                                },
                                onError = { err ->
                                    isExporting = false
                                    Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                },
                            )
                        },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_save_as),
                        contentDescription = null,
                        tint = if (saveRestricted) Morandi.subText else Morandi.accent,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(R.string.export_save_to_gallery),
                        color = if (saveRestricted) Morandi.subText else Morandi.text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            val shareInteraction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .pressScale(shareInteraction, pressedScale = 0.97f)
                    .height(38.dp)
                    .clip(Theme.cornerShape(10.dp))
                    .liquidHighlight(shareInteraction, Color.White, radius = 60.dp)
                    .background(Morandi.panelHi.copy(alpha = if (saveRestricted) 0.45f else 1f))
                    .clickable(
                        interactionSource = shareInteraction,
                        indication = null,
                        enabled = !isExporting && !isFrameExporting,
                    ) {
                        if (saveRestricted) {
                            vm.showActionToast(restrictedMsg, R.drawable.ic_lock)
                            return@clickable
                        }
                        isExporting = true
                        exportCancelled = false

                        vm.shareAnimation(
                            options = exportOptions,
                            isCancelled = { exportCancelled },
                            onProgress = { cur, tot, stage ->
                                exportCurrentFrame = cur
                                exportTotalFrames = tot
                                exportStage = stage
                            },
                            onSuccess = { file ->
                                isExporting = false
                                try {
                                    val uri = FileProvider.getUriForFile(
                                        context,
                                        "${context.packageName}.fileprovider",
                                        file,
                                    )
                                    val mime = when (selectedFormat.lowercase()) {
                                        "gif" -> "image/gif"
                                        "mp4" -> "video/mp4"
                                        "webp" -> "image/webp"
                                        "zip" -> "application/zip"
                                        else -> "*/*"
                                    }
                                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = mime
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(sendIntent, context.getString(R.string.export_share_animation)))
                                } catch (e: Exception) {
                                    Toast.makeText(context, context.getString(R.string.export_toast_share_failed, e.message ?: ""), Toast.LENGTH_SHORT).show()
                                }
                                onClose()
                            },
                            onError = { err ->
                                isExporting = false
                                Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                            },
                        )
                    },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_share),
                    contentDescription = null,
                    tint = Morandi.text,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.export_share_artwork), color = Morandi.text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }
        // 单帧导出: 当前帧全分辨率 PNG 存入系统相册
        val frameInteraction = remember { MutableInteractionSource() }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressScale(frameInteraction, pressedScale = 0.97f)
                .height(38.dp)
                .clip(Theme.cornerShape(10.dp))
                .liquidHighlight(frameInteraction, Color.White, radius = 60.dp)
                .background(Morandi.panelHi.copy(alpha = if (saveRestricted) 0.45f else 1f))
                .clickable(
                    interactionSource = frameInteraction,
                    indication = null,
                    enabled = !isExporting && !isFrameExporting,
                ) {
                    if (saveRestricted) {
                        vm.showActionToast(restrictedMsg, R.drawable.ic_lock)
                        return@clickable
                    }
                    isFrameExporting = true
                    vm.exportAnimationFramePngToGallery(
                        onSuccess = { _ ->
                            isFrameExporting = false
                            Toast.makeText(
                                context,
                                context.getString(R.string.export_toast_saved_to_gallery),
                                Toast.LENGTH_LONG,
                            ).show()
                        },
                        onError = { err ->
                            isFrameExporting = false
                            Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                        },
                    )
                },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_save_as),
                contentDescription = null,
                tint = if (saveRestricted) Morandi.subText else Morandi.text,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = if (isFrameExporting) {
                    stringResource(R.string.export_exporting)
                } else {
                    stringResource(R.string.export_anim_frame_png)
                },
                color = if (saveRestricted) Morandi.subText else Morandi.text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }

    // 导出背景色取色浮窗
    if (showBgColorPicker) {
        CompactColorPickerPopup(
            title = stringResource(R.string.export_anim_bg_color),
            initialColor = exportBgColor ?: Color.White,
            onColorSelected = { picked ->
                exportBgColor = picked
                showBgColorPicker = false
            },
            onDismiss = { showBgColorPicker = false },
            onResetToAuto = { exportBgColor = null },
            resetToAutoText = stringResource(R.string.export_anim_bg_default),
        )
    }

    // 导出动画时的模态进度弹窗
    if (isExporting) {
        val cancelingText = stringResource(R.string.export_anim_canceling)
        Dialog(
            onDismissRequest = {
                exportCancelled = true
                exportStage = cancelingText
            },
        ) {
            Column(
                modifier = Modifier
                    .width(260.dp)
                    .clip(Theme.cornerShape(16.dp))
                    .background(Morandi.panelHi)
                    .border(1.dp, Morandi.hairline, Theme.cornerShape(16.dp))
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.export_anim_progress_title),
                    color = Morandi.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = exportStage.ifBlank { stringResource(R.string.export_anim_preparing) },
                    color = Morandi.subText,
                    fontSize = 12.sp,
                )
                val progress = if (exportTotalFrames > 0) {
                    (exportCurrentFrame.toFloat() / exportTotalFrames).coerceIn(0f, 1f)
                } else 0f

                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape),
                    color = Morandi.accent,
                    trackColor = Morandi.panel,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = pluralStringResource(R.plurals.export_anim_frame_progress_format, exportTotalFrames, exportCurrentFrame, exportTotalFrames),
                        color = Morandi.subText,
                        fontSize = 11.sp,
                    )
                    Text(
                        text = "${(progress * 100).roundToInt()}%",
                        color = Morandi.accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(Modifier.height(4.dp))
                ReTextButton(
                    text = if (exportCancelled) cancelingText else stringResource(R.string.export_anim_cancel_btn),
                    textColor = if (exportCancelled) Morandi.subText.copy(alpha = 0.5f) else Morandi.subText,
                    onClick = {
                        exportCancelled = true
                        exportStage = cancelingText
                    },
                )
            }
        }
    }
}

/**
 * 帧数步进微调组件。
 */
@Composable
private fun FrameStepper(
    value: Int,
    onValueChange: (Int) -> Unit,
    min: Int,
    max: Int,
    valueLabel: String? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(Theme.cornerShape(4.dp))
                .background(Morandi.panelHi)
                .clickable(enabled = value > min) { onValueChange(value - 1) },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "-",
                color = if (value > min) Morandi.text else Morandi.subText.copy(alpha = 0.3f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Text(
            text = valueLabel ?: "$value",
            color = Morandi.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(Theme.cornerShape(4.dp))
                .background(Morandi.panelHi)
                .clickable(enabled = value < max) { onValueChange(value + 1) },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "+",
                color = if (value < max) Morandi.text else Morandi.subText.copy(alpha = 0.3f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
