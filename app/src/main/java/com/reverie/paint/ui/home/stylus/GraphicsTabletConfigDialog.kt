/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home.stylus

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.getOrCreateTabletManager
import com.reverie.paint.core.tablet.Android15AntiTouchPatcher
import com.reverie.paint.core.tablet.AntiTouchPatchStatus
import com.reverie.paint.core.tablet.InlinePatchState
import com.reverie.paint.core.updateTabletAdapterEnabled
import com.reverie.paint.core.updateTabletAntiTouchBypassEnabled
import com.reverie.paint.core.updateTabletAspectMode
import com.reverie.paint.core.updateTabletDriverMode
import com.reverie.paint.core.updateTabletMappingScope
import com.reverie.paint.ui.components.reDialogSurface
import com.reverie.paint.core.updateTabletRotationMode
import com.reverie.paint.ui.theme.Theme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun TabletStatusRow(
    label: String,
    value: String,
    highlight: Boolean = false,
) {
    val colors = Theme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            color = colors.subText,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            color = if (highlight) colors.accent else colors.text,
            fontSize = 12.5.sp,
            fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun GraphicsTabletConfigDialog(
    vm: PaintViewModel,
    onDismiss: () -> Unit,
) {
    val colors = Theme.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val manager = remember { vm.getOrCreateTabletManager(context) }

    val _rev = vm.tabletStatusRevision
    val snap = remember(_rev, vm.tabletUsbStreaming) { manager.refreshSnapshot() }

    var antiTouchStatus by remember { mutableStateOf<AntiTouchPatchStatus?>(null) }
    var isPatchBusy by remember { mutableStateOf(false) }

    LaunchedEffect(vm.tabletStatusRevision, vm.tabletUsbStreaming) {
        val checked = withContext(Dispatchers.IO) { Android15AntiTouchPatcher.inspect(context) }
        antiTouchStatus = checked
        if (checked.multiDeviceFlagEnabled == true || checked.knownInlinePatchState == InlinePatchState.PATCHED) {
            vm.updateTabletAntiTouchBypassEnabled(true)
        }
    }

    val driverOptions = listOf(
        "SYSTEM_MOTION" to R.string.tablet_driver_system,
        "AUTO" to R.string.tablet_driver_auto,
        "USB_DIRECT" to R.string.tablet_driver_usb,
    )
    val driverLabels = driverOptions.map { stringResource(it.second) }
    val curDriverLabel = driverOptions.indexOfFirst { it.first == vm.tabletDriverMode }
        .takeIf { it >= 0 }?.let { driverLabels[it] } ?: driverLabels[0]

    val rotOptions = listOf(
        "AUTO" to R.string.tablet_rotation_auto,
        "DEG_0" to R.string.tablet_rotation_0,
        "DEG_90" to R.string.tablet_rotation_90,
        "DEG_180" to R.string.tablet_rotation_180,
        "DEG_270" to R.string.tablet_rotation_270,
    )
    val rotLabels = rotOptions.map { stringResource(it.second) }
    val curRotLabel = rotOptions.indexOfFirst { it.first == vm.tabletRotationMode }
        .takeIf { it >= 0 }?.let { rotLabels[it] } ?: rotLabels[0]

    val scopeOptions = listOf(
        "FULL_WINDOW" to R.string.tablet_scope_full,
        "CANVAS_ONLY" to R.string.tablet_scope_canvas,
    )
    val scopeLabels = scopeOptions.map { stringResource(it.second) }
    val curScopeLabel = scopeOptions.indexOfFirst { it.first == vm.tabletMappingScope }
        .takeIf { it >= 0 }?.let { scopeLabels[it] } ?: scopeLabels[0]

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .widthIn(max = 450.dp)
                .fillMaxWidth()
                .reDialogSurface(
                    shape = RoundedCornerShape(Theme.corners.dialog),
                    containerColor = colors.panel,
                )
                .padding(20.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                StylusDialogHeader(
                    iconRes = R.drawable.ic_pen_tablet,
                    title = stringResource(R.string.tablet_dialog_title),
                    onClose = onDismiss,
                )

                Spacer(Modifier.height(8.dp))

                // 1. 总开关
                StylusDialogCard {
                    StylusDialogSwitchItem(
                        title = stringResource(R.string.tablet_enable_title),
                        summary = stringResource(R.string.tablet_enable_desc),
                        checked = vm.tabletAdapterEnabled,
                        onCheckedChange = { vm.updateTabletAdapterEnabled(it) },
                    )
                }

                // 2. 连接状态与驱动通道
                StylusDialogSectionTitle(stringResource(R.string.tablet_status_section))
                StylusDialogCard {
                    if (!snap.connected) {
                        Text(
                            text = stringResource(R.string.tablet_status_none),
                            color = colors.subText,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                        )
                    } else {
                        val idHex = if (snap.vendorId != null && snap.productId != null) {
                            " (%04X:%04X)".format(snap.vendorId, snap.productId)
                        } else ""
                        TabletStatusRow(
                            label = stringResource(R.string.tablet_status_device),
                            value = (snap.displayName ?: snap.vendorFamily.displayName) + idHex,
                            highlight = true,
                        )
                        StylusDialogDivider()
                        val channelText = if (vm.tabletUsbStreaming) {
                            stringResource(R.string.tablet_channel_usb_active)
                        } else {
                            stringResource(R.string.tablet_channel_motion, snap.vendorFamily.displayName)
                        }
                        TabletStatusRow(
                            label = stringResource(R.string.tablet_status_channel),
                            value = channelText,
                            highlight = vm.tabletUsbStreaming,
                        )
                    }

                    if (vm.tabletAdapterEnabled) {
                        StylusDialogDivider()
                        StylusDialogDropdownItem(
                            title = stringResource(R.string.tablet_driver_mode),
                            currentText = curDriverLabel,
                            options = driverLabels,
                            onSelect = { idx -> vm.updateTabletDriverMode(driverOptions[idx].first) },
                        )
                        val usbNeeded = vm.tabletDriverMode == "USB_DIRECT" ||
                            (vm.tabletDriverMode == "AUTO" && !snap.isMotionEventSource)
                        if (snap.usbDevice != null && !snap.hasUsbPermission && usbNeeded) {
                            StylusDialogDivider()
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 8.dp)
                                    .clip(Theme.cornerShape(10.dp))
                                    .background(colors.accent.copy(alpha = 0.14f))
                                    .clickable { manager.requestUsbPermission() }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(R.string.tablet_usb_grant_btn),
                                    color = colors.accent,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        val statusDetail = manager.usbSessionStatusDetail
                        val errorMessage = when (statusDetail) {
                            "unsupported_report_format" -> stringResource(R.string.tablet_usb_error_unsupported)
                            "claim_failed", "no_hid_endpoint" -> stringResource(R.string.tablet_usb_error_claim, statusDetail)
                            "usb_permission_denied" -> stringResource(R.string.tablet_usb_error_denied)
                            else -> null
                        }
                        if (errorMessage != null && !vm.tabletUsbStreaming && vm.tabletDriverMode != "SYSTEM_MOTION") {
                            StylusDialogDivider()
                            Text(
                                text = errorMessage,
                                color = colors.error,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(colors.error.copy(alpha = 0.08f))
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                            )
                        }
                    }
                }

                // 3. 横向/竖向旋转与区域映射
                if (vm.tabletAdapterEnabled) {
                    StylusDialogSectionTitle(stringResource(R.string.tablet_mapping_section))
                    StylusDialogCard {
                        StylusDialogDropdownItem(
                            title = stringResource(R.string.tablet_rotation_mode),
                            currentText = curRotLabel,
                            options = rotLabels,
                            onSelect = { idx -> vm.updateTabletRotationMode(rotOptions[idx].first) },
                        )
                        StylusDialogDivider()
                        StylusDialogDropdownItem(
                            title = stringResource(R.string.tablet_scope_mode),
                            currentText = curScopeLabel,
                            options = scopeLabels,
                            onSelect = { idx -> vm.updateTabletMappingScope(scopeOptions[idx].first) },
                        )
                        StylusDialogDivider()
                        StylusDialogSwitchItem(
                            title = stringResource(R.string.tablet_aspect_keep),
                            summary = stringResource(R.string.tablet_aspect_keep_desc),
                            checked = vm.tabletAspectMode == "KEEP_RATIO",
                            onCheckedChange = { keep ->
                                vm.updateTabletAspectMode(if (keep) "KEEP_RATIO" else "STRETCH_FILL")
                            },
                        )
                    }
                }

                // 4. Android 15+ 系统级悬停防误触处理
                StylusDialogSectionTitle(stringResource(R.string.tablet_android15_section))
                StylusDialogCard {
                    when {
                        vm.tabletUsbStreaming -> {
                            Text(
                                text = stringResource(R.string.tablet_android15_bypassed_usb),
                                color = colors.accent,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                            )
                        }
                        Build.VERSION.SDK_INT < 35 -> {
                            Text(
                                text = stringResource(R.string.tablet_android15_legacy, Build.VERSION.RELEASE),
                                color = colors.subText,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                            )
                        }
                        else -> {
                            val st = antiTouchStatus
                            val stateText = when {
                                st == null -> "..."
                                st.multiDeviceFlagEnabled == true || st.knownInlinePatchState == InlinePatchState.PATCHED ->
                                    stringResource(R.string.tablet_android15_state_patched)
                                st.rootAvailable && st.knownInlinePatchState == InlinePatchState.UNKNOWN_ROM ->
                                    stringResource(
                                        R.string.tablet_android15_state_unknown_rom,
                                        st.libInputFlingerMd5?.take(8) ?: "unknown",
                                    )
                                !st.rootAvailable ->
                                    stringResource(
                                        R.string.tablet_android15_state_no_root,
                                        if (st.shizukuInstalled) "✓" else "—",
                                    )
                                else ->
                                    stringResource(
                                        R.string.tablet_android15_state_no_root,
                                        if (st.shizukuInstalled) "✓" else "—",
                                    )
                            }
                            TabletStatusRow(
                                label = stringResource(R.string.tablet_android15_state_label),
                                value = stateText,
                                highlight = st?.multiDeviceFlagEnabled == true ||
                                    st?.knownInlinePatchState == InlinePatchState.PATCHED,
                            )
                            StylusDialogDivider()
                            StylusDialogSwitchItem(
                                title = stringResource(R.string.tablet_android15_toggle),
                                summary = stringResource(R.string.tablet_android15_toggle_desc),
                                checked = vm.tabletAntiTouchBypassEnabled,
                                enabled = !isPatchBusy && st?.rootAvailable == true,
                                onCheckedChange = { enable ->
                                    isPatchBusy = true
                                    scope.launch {
                                        val (ok, updated) = withContext(Dispatchers.IO) {
                                            Android15AntiTouchPatcher.applyBypass(context, enable)
                                        }
                                        antiTouchStatus = updated
                                        vm.updateTabletAntiTouchBypassEnabled(
                                            updated.multiDeviceFlagEnabled == true ||
                                                updated.knownInlinePatchState == InlinePatchState.PATCHED,
                                        )
                                        isPatchBusy = false
                                        val toastRes = if (ok) {
                                            R.string.tablet_android15_toast_ok
                                        } else {
                                            R.string.tablet_android15_toast_fail
                                        }
                                        Toast.makeText(context, resources.getString(toastRes), Toast.LENGTH_SHORT).show()
                                    }
                                },
                            )
                            StylusDialogDivider()
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(
                                            ClipData.newPlainText(
                                                "ReveriePaint ADB",
                                                Android15AntiTouchPatcher.RECOMMENDED_SHELL_COMMAND,
                                            ),
                                        )
                                        Toast.makeText(
                                            context,
                                            resources.getString(R.string.tablet_android15_copied),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.tablet_android15_copy_cmd),
                                    color = colors.accent,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // 提示卡片
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Theme.corners.md))
                        .background(colors.accent.copy(alpha = 0.08f))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_help_circle),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier
                            .size(16.dp)
                            .padding(top = 1.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.tablet_keys_hint),
                        color = colors.subText,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                    )
                }

                Spacer(Modifier.height(18.dp))

                StylusDialogDoneButton(onClick = onDismiss)
            }
        }
    }
}
