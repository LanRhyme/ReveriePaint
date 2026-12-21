/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.annotation.StringRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.BuildConfig
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.UpdateManager
import com.reverie.paint.ui.dialog.ChangelogDialog
import com.reverie.paint.ui.dialog.ContributorsDialog
import com.reverie.paint.ui.dialog.SponsorsDialog
import kotlin.math.sin
import top.reverienook.revo.ui.RevoBadge
import top.reverienook.revo.ui.RevoColors
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoSettingGroup
import top.reverienook.revo.ui.RevoSettingInfoCard
import top.reverienook.revo.ui.RevoSettingNavigation
import top.reverienook.revo.ui.RevoSettingSwitch
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.RevoTopRightScrollIndicator

/**
 * Bespoke Artistic About Page for ReveriePaint
 */
@Composable
fun AboutSettingsSubPage(
    onBack: () -> Unit,
    vm: PaintViewModel? = null,
    compact: Boolean = false,
    showBackButton: Boolean = true,
) {
    val colors = RevoTheme.colors
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current


    var showContributorsDialog by remember { mutableStateOf(false) }
    var showSponsorsDialog by remember { mutableStateOf(false) }
    var showLicensesDialog by remember { mutableStateOf(false) }
    var showDisclaimerDialog by remember { mutableStateOf(false) }
    var showChangelogDialog by remember { mutableStateOf(false) }
    var showDiagnosticsDialog by remember { mutableStateOf(false) }
    var autoCheckUpdates by remember { mutableStateOf(UpdateManager.isAutoCheckEnabled(context)) }

    val wave = if (RevoTheme.motion == RevoMotion.Off) {
        null
    } else {
        rememberInfiniteTransition(label = "artHeader").animateFloat(
            initialValue = 0f,
            targetValue = 6.28318f,
            animationSpec = infiniteRepeatable(tween(10000, easing = LinearEasing)),
            label = "phase",
        )
    }

    PaintSettingsPage(
        title = R.string.settings_about,
        showBackButton = showBackButton,
        compact = compact,
        onBack = onBack,
    ) {
        // 保留关于页的画布波纹，关闭动效时显示静态画面
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (compact) 110.dp else 135.dp)
                .clip(RevoTheme.corners.shape(22.dp))
                .background(colors.panel),
        ) {
            // Painterly fluid acrylic & watercolor waves
            ComposeCanvas(modifier = Modifier.fillMaxSize()) {
                if (size.isEmpty()) return@ComposeCanvas
                val phase = wave?.value ?: 0f
                val w = size.width
                val h = size.height

                // Ambient glow
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(
                            colors.accent.copy(alpha = 0.15f),
                            Color.Transparent,
                        ),
                        center = Offset(w * 0.8f, h * 0.35f),
                        radius = w * 0.6f,
                    ),
                    center = Offset(w * 0.8f, h * 0.35f),
                    radius = w * 0.6f,
                )

                // Wave Layer 1
                val p1 = Path().apply {
                    moveTo(0f, h * 0.5f)
                    for (x in 0..w.toInt() step 15) {
                        val y = h * 0.55f + sin((x / w * 4f) + phase) * 16.dp.toPx()
                        lineTo(x.toFloat(), y)
                    }
                    lineTo(w, h)
                    lineTo(0f, h)
                    close()
                }
                drawPath(
                    path = p1,
                    brush = Brush.horizontalGradient(
                        listOf(
                            colors.accent.copy(alpha = 0.10f),
                            colors.accent.copy(alpha = 0.22f),
                            colors.panel.copy(alpha = 0.1f),
                        )
                    ),
                )

                // Wave Layer 2
                val p2 = Path().apply {
                    moveTo(0f, h * 0.68f)
                    for (x in 0..w.toInt() step 15) {
                        val y = h * 0.70f + sin((x / w * 5f) - phase * 0.8f) * 12.dp.toPx()
                        lineTo(x.toFloat(), y)
                    }
                    lineTo(w, h)
                    lineTo(0f, h)
                    close()
                }
                drawPath(
                    path = p2,
                    brush = Brush.horizontalGradient(
                        listOf(
                            colors.panel.copy(alpha = 0.2f),
                            colors.accent.copy(alpha = 0.18f),
                            colors.accent.copy(alpha = 0.06f),
                        )
                    ),
                )
            }

            // Banner Title & Subtitle
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = if (compact) 18.dp else 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_reverie_logo),
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(if (compact) 36.dp else 44.dp),
                )
                Column(
                    verticalArrangement = Arrangement.Center,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "ReveriePaint",
                            color = colors.text,
                            fontSize = if (compact) 22.sp else 28.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp,
                        )
                        RevoBadge(text = "v${BuildConfig.VERSION_NAME}", dense = true)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.settings_about_sub),
                        color = colors.subText,
                        fontSize = if (compact) 11.sp else 13.sp,
                        fontWeight = FontWeight.Normal,
                    )
                }
            }
        }

        SettingCategoryTitle(stringResource(R.string.settings_group_project_community))
        val website = stringResource(R.string.settings_website)
        val contributors = stringResource(R.string.settings_contributors)
        val sponsors = stringResource(R.string.settings_sponsors)
        RevoSettingGroup {
            searchItem(website) { title ->
                RevoSettingNavigation(
                    title = title,
                    summary = stringResource(R.string.settings_website_sub),
                    icon = { Icon(Icons.Rounded.Language, null) },
                    onClick = { uriHandler.openUri("https://github.com/LanRhyme/ReveriePaint") },
                )
            }
            searchItem(contributors) { title ->
                RevoSettingNavigation(
                    title = title,
                    summary = stringResource(R.string.settings_contributors_sub),
                    icon = { Icon(Icons.Rounded.People, null) },
                    onClick = { showContributorsDialog = true },
                )
            }
            searchItem(sponsors) { title ->
                RevoSettingNavigation(
                    title = title,
                    summary = stringResource(R.string.settings_sponsors_sub),
                    icon = { Icon(Icons.Rounded.Favorite, null) },
                    onClick = { showSponsorsDialog = true },
                )
            }
        }

        SettingCategoryTitle(stringResource(R.string.settings_group_app_system))
        val version = stringResource(R.string.settings_version_title)
        val changelog = stringResource(R.string.settings_changelog_title)
        val updates = stringResource(R.string.settings_auto_check_update)
        val licenses = stringResource(R.string.settings_licenses)
        val disclaimer = stringResource(R.string.settings_disclaimer)
        val export = stringResource(R.string.settings_export_log)
        RevoSettingGroup {
            searchItem(version) { title ->
                RevoSettingNavigation(
                    title = title,
                    summary = stringResource(R.string.settings_version_summary, BuildConfig.VERSION_NAME),
                    icon = { Icon(Icons.Rounded.Info, null) },
                    badge = stringResource(
                        if (UpdateManager.isChecking) R.string.settings_checking_update
                        else R.string.settings_check_update,
                    ),
                    enabled = !UpdateManager.isChecking,
                    onClick = { UpdateManager.checkForUpdates(context, isManual = true) },
                )
            }
            searchItem(changelog) { title ->
                RevoSettingNavigation(
                    title = title,
                    summary = stringResource(R.string.settings_changelog_sub),
                    icon = { Icon(Icons.Rounded.NewReleases, null) },
                    onClick = { showChangelogDialog = true },
                )
            }
            searchItem(updates) { title ->
                RevoSettingSwitch(
                    title = title,
                    summary = stringResource(R.string.settings_auto_check_update_sub),
                    icon = { Icon(Icons.Rounded.Sync, null) },
                    checked = autoCheckUpdates,
                    onCheckedChange = { checked ->
                        autoCheckUpdates = checked
                        UpdateManager.setAutoCheckEnabled(context, checked)
                    },
                )
            }
            searchItem(licenses) { title ->
                RevoSettingNavigation(
                    title = title,
                    summary = stringResource(R.string.settings_licenses_sub),
                    icon = { Icon(Icons.Rounded.Description, null) },
                    onClick = { showLicensesDialog = true },
                )
            }
            searchItem(disclaimer) { title ->
                RevoSettingNavigation(
                    title = title,
                    summary = stringResource(R.string.settings_disclaimer_sub),
                    icon = { Icon(Icons.Rounded.Gavel, null) },
                    onClick = { showDisclaimerDialog = true },
                )
            }
            searchItem(export) { title ->
                RevoSettingNavigation(
                    title = title,
                    summary = stringResource(R.string.settings_export_log_sub),
                    icon = { Icon(Icons.AutoMirrored.Rounded.Article, null) },
                    onClick = { showDiagnosticsDialog = true },
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        RevoSettingInfoCard(
            title = stringResource(R.string.settings_intro_title),
            text = stringResource(R.string.about_app_description),
        )
    }

    // 贡献者对话框 (MicYou 浮动气泡动画)
    if (showContributorsDialog) {
        ContributorsDialog(onDismiss = { showContributorsDialog = false })
    }

    // 赞助者对话框 (爱发电支持)
    if (showSponsorsDialog) {
        SponsorsDialog(onDismiss = { showSponsorsDialog = false })
    }

    // 第三方开源许可对话框 (MicYou OpenSourceLibraries 规范)
    if (showLicensesDialog) {
        LicensesDialog(onDismiss = { showLicensesDialog = false })
    }

    // 免责声明对话框
    if (showDisclaimerDialog) {
        DisclaimerDialog(onDismiss = { showDisclaimerDialog = false })
    }

    // 应用内版本更新日志对话框 (随当前应用语言切换中英文)
    if (showChangelogDialog) {
        ChangelogDialog(onDismiss = { showChangelogDialog = false })
    }

    // 全景系统运行诊断与混合日志对话框
    if (showDiagnosticsDialog) {
        com.reverie.paint.ui.dialog.DiagnosticsDialog(onDismiss = { showDiagnosticsDialog = false })
    }
}

private data class OssLibrary(
    val name: String,
    val author: String,
    val license: String,
    @StringRes val descriptionRes: Int,
    val url: String,
)

// 随包分发的第三方组件清单, 许可以各项目自身声明为准, 条目点击后打开项目主页
private fun ossLibraryGroups(): List<Pair<Int, List<OssLibrary>>> = listOf(
    R.string.about_oss_group_engine to listOf(
        OssLibrary("Krita", "KDE & Krita Foundation", "GPL-3.0-or-later", R.string.about_oss_desc_krita, "https://krita.org"),
        OssLibrary("Qt 6", "The Qt Company", "LGPL-3.0", R.string.about_oss_desc_qt, "https://www.qt.io"),
        OssLibrary("KDE Frameworks 6", "KDE e.V.", "LGPL-2.1-or-later", R.string.about_oss_desc_kf6, "https://api.kde.org"),
        OssLibrary("libmypaint", "MyPaint contributors", "ISC", R.string.about_oss_desc_mypaint, "https://github.com/mypaint/libmypaint"),
        OssLibrary("libwebp", "Google", "BSD-3-Clause", R.string.about_oss_desc_webp, "https://developers.google.com/speed/webp"),
        OssLibrary("EasyTier", "EasyTier contributors", "LGPL-3.0", R.string.about_oss_desc_easytier, "https://github.com/EasyTier/EasyTier"),
        OssLibrary("zlib", "Jean-loup Gailly & Mark Adler", "Zlib", R.string.about_oss_desc_zlib, "https://zlib.net"),
        OssLibrary("libpng", "PNG Development Group", "libpng License", R.string.about_oss_desc_libpng, "http://www.libpng.org"),
        OssLibrary("bzip2", "Julian Seward", "bzip2 License", R.string.about_oss_desc_bzip2, "https://sourceware.org/bzip2/"),
        OssLibrary("GNU gettext", "GNU Project", "LGPL-2.1-or-later", R.string.about_oss_desc_gettext, "https://www.gnu.org/software/gettext/"),
        OssLibrary("json-c", "json-c contributors", "MIT", R.string.about_oss_desc_jsonc, "https://github.com/json-c/json-c"),
        OssLibrary("QuaZip", "Sergey Kosarevsky & contributors", "LGPL-2.1-or-later", R.string.about_oss_desc_quazip, "https://github.com/stachenov/quazip"),
        OssLibrary("Expat", "Expat maintainers", "MIT", R.string.about_oss_desc_expat, "https://libexpat.github.io"),
        OssLibrary("FreeType", "The FreeType Project", "FTL", R.string.about_oss_desc_freetype, "https://freetype.org"),
        OssLibrary("Eigen", "Eigen contributors", "MPL-2.0", R.string.about_oss_desc_eigen, "https://eigen.tuxfamily.org"),
        OssLibrary("libunibreak", "Wu Yongwei & contributors", "Zlib", R.string.about_oss_desc_libunibreak, "https://github.com/aliakseis/libunibreak"),
        OssLibrary("LLVM libc++", "LLVM Project", "Apache-2.0 WITH LLVM-exception", R.string.about_oss_desc_libcxx, "https://libcxx.llvm.org"),
    ),
    R.string.about_oss_group_app to listOf(
        OssLibrary(
            "RevoUI", "ReverieNook", "GPL-3.0-or-later", R.string.about_oss_desc_revoui,
            "https://github.com/ReverieNook/RevoUI",
        ),
        OssLibrary("Jetpack Compose", "Google LLC", "Apache-2.0", R.string.about_oss_desc_compose, "https://developer.android.com/jetpack/compose"),
        OssLibrary("AndroidX", "Google LLC", "Apache-2.0", R.string.about_oss_desc_androidx, "https://developer.android.com/jetpack"),
        OssLibrary("Haze", "Chris Banes", "Apache-2.0", R.string.about_oss_desc_haze, "https://github.com/chrisbanes/haze"),
        OssLibrary("OkHttp", "Square", "Apache-2.0", R.string.about_oss_desc_okhttp, "https://square.github.io/okhttp/"),
        OssLibrary("ONNX Runtime", "Microsoft", "MIT", R.string.about_oss_desc_onnx, "https://onnxruntime.ai"),
        OssLibrary("Kotlin", "JetBrains s.r.o.", "Apache-2.0", R.string.about_oss_desc_kotlin, "https://kotlinlang.org"),
    ),
    R.string.about_oss_group_assets to listOf(
        OssLibrary("LXGW WenKai Lite", "LXGW", "SIL OFL 1.1", R.string.about_oss_desc_lxgw, "https://github.com/lxgw/LxgwWenKai"),
        OssLibrary("Krita Default Resources", "David Revoy, Ramon Miranda, Blender Foundation & others", "CC-BY 3.0", R.string.about_oss_desc_kritares, "https://krita.org"),
        OssLibrary("Blender Studio Human Base Meshes", "Blender Studio", "CC0-1.0", R.string.about_oss_desc_models, "https://download.blender.org/demo/asset-bundles/human-base-meshes/"),
        OssLibrary("Meshy AI", "Meshy AI & ReveriePaint", "CC0-1.0", R.string.about_oss_desc_catmodel, "https://www.meshy.ai"),
        OssLibrary("brush_sfx", "davi133", "GPL-3.0", R.string.about_oss_desc_sfx, "https://github.com/davi133/brush_sfx"),
    ),
)

@Composable
private fun LicensesDialog(onDismiss: () -> Unit) {
    val colors = RevoTheme.colors
    val uriHandler = LocalUriHandler.current
    val groups = remember { ossLibraryGroups() }

    RevoDialogSurface(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(RevoTheme.corners.dialog),
        containerColor = colors.panel,
        modifier = Modifier.height(520.dp),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Text(
                text = stringResource(R.string.about_oss_title),
                color = colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.about_oss_subtitle),
                color = colors.subText,
                fontSize = 12.sp,
            )

            Spacer(Modifier.height(12.dp))

            val ossListState = rememberLazyListState()
            Box(modifier = Modifier.weight(1f)) {
                LazyColumn(
                    state = ossListState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    groups.forEach { (groupTitleRes, libraries) ->
                        item(key = "oss_group_$groupTitleRes") {
                            Text(
                                text = stringResource(groupTitleRes),
                                color = colors.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.8.sp,
                                modifier = Modifier.padding(start = 2.dp, top = 4.dp),
                            )
                        }
                        items(libraries, key = { it.name }) { lib ->
                            OssLibraryRow(
                                library = lib,
                                colors = colors,
                                onOpen = { uriHandler.openUri(lib.url) },
                            )
                        }
                    }
                }
                RevoTopRightScrollIndicator(listState = ossListState, topPadding = 4.dp, endPadding = 2.dp)
            }

            Spacer(Modifier.height(10.dp))

            Text(
                text = stringResource(R.string.about_oss_hint),
                color = colors.subText.copy(alpha = 0.8f),
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.about_oss_self),
                color = colors.subText.copy(alpha = 0.8f),
                fontSize = 11.sp,
            )

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                RevoTextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.common_confirm), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun OssLibraryRow(
    library: OssLibrary,
    colors: RevoColors,
    onOpen: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(RevoTheme.corners.md))
            .background(colors.panelHi)
            .clickable(onClick = onOpen)
            .padding(12.dp),
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = library.name,
                    color = colors.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(RevoTheme.corners.xs))
                        .background(colors.panel)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = library.license,
                        color = colors.accent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                    contentDescription = null,
                    tint = colors.subText,
                    modifier = Modifier.size(14.dp),
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = library.author,
                color = colors.subText,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = stringResource(library.descriptionRes),
                color = colors.subText.copy(alpha = 0.8f),
                fontSize = 11.sp,
                lineHeight = 16.sp,
            )
        }
    }
}

@Composable
private fun DisclaimerDialog(onDismiss: () -> Unit) {
    val colors = RevoTheme.colors
    val sections = listOf(
        R.string.about_disclaimer_warranty_title to R.string.about_disclaimer_warranty_body,
        R.string.about_disclaimer_network_title to R.string.about_disclaimer_network_body,
        R.string.about_disclaimer_download_title to R.string.about_disclaimer_download_body,
    )

    RevoDialogSurface(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(RevoTheme.corners.dialog),
        containerColor = colors.panel,
        modifier = Modifier.height(520.dp),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Text(
                text = stringResource(R.string.about_disclaimer_title),
                color = colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.about_disclaimer_subtitle),
                color = colors.subText,
                fontSize = 12.sp,
            )

            Spacer(Modifier.height(12.dp))

            val disclaimerListState = rememberLazyListState()
            Box(modifier = Modifier.weight(1f)) {
                LazyColumn(
                    state = disclaimerListState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(sections, key = { it.first }) { (titleRes, bodyRes) ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(RevoTheme.corners.md))
                                .background(colors.panelHi)
                                .padding(14.dp),
                        ) {
                            Column {
                                Text(
                                    text = stringResource(titleRes),
                                    color = colors.text,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = stringResource(bodyRes),
                                    color = colors.subText.copy(alpha = 0.85f),
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp,
                                )
                            }
                        }
                    }
                }
                RevoTopRightScrollIndicator(listState = disclaimerListState, topPadding = 4.dp, endPadding = 2.dp)
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                RevoTextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.common_confirm), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
