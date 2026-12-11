/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginExportHost.kt - 脚本 export.request 的 SAF 确认宿主 (EXPORT 权限最终由用户确认目标)
 */
package com.reverie.paint.ui.painting.plugin

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.exportPluginDocumentToUri
import com.reverie.paint.core.pluginExportRequest
import com.reverie.paint.core.pluginExportRequestConsumed

@Composable
internal fun PluginExportHost(vm: PaintViewModel) {
    val request = vm.pluginExportRequest ?: return
    val mime = when (request) {
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "kra" -> "application/x-krita"
        "psd" -> "image/vnd.adobe.photoshop"
        else -> "image/png"
    }
    val contract = remember(request) { ActivityResultContracts.CreateDocument(mime) }
    val launcher = rememberLauncherForActivityResult(contract) { uri ->
        vm.pluginExportRequest = null
        vm.pluginExportRequestConsumed = false
        if (uri != null) vm.exportPluginDocumentToUri(uri, request)
    }
    // 一次性消费: 页面重挂载 (旋转/切回) 时请求仍在, 不加标记会重复弹 SAF
    val consumed = vm.pluginExportRequestConsumed
    LaunchedEffect(request, consumed) {
        if (!consumed) {
            vm.pluginExportRequestConsumed = true
            launcher.launch("${vm.docName}_plugin.$request")
        }
    }
}