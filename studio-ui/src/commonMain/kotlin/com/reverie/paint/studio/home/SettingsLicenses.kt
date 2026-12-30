// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

enum class SettingsPlatform { Android, Desktop, KritaDesktop }

@Composable
fun AppSystemPreferences(
    platform: SettingsPlatform,
    diagnostics: (() -> Unit)?,
    about: AboutData? = null,
    versionRow: RevoSettingGroupScope.() -> Unit = {},
    updates: RevoSettingGroupScope.() -> Unit = {},
) {
    var showChangelog by remember { mutableStateOf(false) }
    val changelog = stringResource(Res.string.settings_changelog_title)
    var licensesOpen by remember { mutableStateOf(false) }
    var disclaimerOpen by remember { mutableStateOf(false) }
    val highlight = LocalSettingsSelection.current?.highlightTitle
    val licenses = stringResource(Res.string.settings_licenses)
    val disclaimer = stringResource(Res.string.settings_disclaimer)
    val export = stringResource(Res.string.settings_export_log)
    val checker = about?.checkDesktopRelease?.takeUnless { platform == SettingsPlatform.Android }
    val version = stringResource(Res.string.settings_version_title)
    SettingsSection(stringResource(Res.string.settings_group_app_system))
    RevoSettingGroup {
        versionRow()
        if (checker != null) settingsRow(version, highlight == version) { title ->
            DesktopVersionRow(title, about.version, checker)
        }
        if (about != null) settingsRow(changelog, highlight == changelog) { title ->
            RevoSettingNavigation(
                title = title,
                summary = stringResource(Res.string.settings_changelog_sub),
                icon = { Icon(Icons.Rounded.NewReleases, null) },
                onClick = { showChangelog = true },
            )
        }
        updates()
        settingsRow(licenses, highlight == licenses) { title ->
            RevoSettingNavigation(
                title = title,
                summary = stringResource(Res.string.settings_licenses_sub),
                icon = { Icon(Icons.Rounded.Description, null) },
                onClick = { licensesOpen = true },
            )
        }
        settingsRow(disclaimer, highlight == disclaimer) { title ->
            RevoSettingNavigation(
                title = title,
                summary = stringResource(Res.string.settings_disclaimer_sub),
                icon = { Icon(Icons.Rounded.Gavel, null) },
                onClick = { disclaimerOpen = true },
            )
        }
        if (diagnostics != null) settingsRow(export, highlight == export) { title ->
            val summary = if (platform == SettingsPlatform.Android) Res.string.settings_export_log_sub
            else Res.string.privacy_diagnostics_summary
            RevoSettingNavigation(
                title = title, summary = stringResource(summary),
                icon = { Icon(Icons.AutoMirrored.Rounded.Article, null) },
                onClick = diagnostics,
            )
        }
    }
    Spacer(Modifier.height(16.dp))
    RevoSettingInfoCard(
        title = stringResource(Res.string.settings_intro_title),
        text = stringResource(
            if (platform == SettingsPlatform.Android) Res.string.about_app_description
            else Res.string.about_desktop_description,
        ),
        modifier = Modifier.settingsAnchor(stringResource(Res.string.settings_intro_title)),
    )
    if (showChangelog && about != null) ReleaseNotesDialog(about) { showChangelog = false }
    if (licensesOpen) LicensesDialog(platform) { licensesOpen = false }
    if (disclaimerOpen) DisclaimerDialog(platform) { disclaimerOpen = false }
}

private data class OssLibrary(
    val name: String,
    val author: String,
    val license: String,
    val descriptionRes: StringResource,
    val url: String,
)

// 随包分发的第三方组件清单, 许可以各项目自身声明为准, 条目点击后打开项目主页
private fun ossLibraryGroups(): List<Pair<StringResource, List<OssLibrary>>> = listOf(
    Res.string.about_oss_group_engine to listOf(
        OssLibrary(
            "Krita", "KDE & Krita Foundation", "GPL-3.0-or-later",
            Res.string.about_oss_desc_krita, "https://krita.org",
        ),
        OssLibrary("Qt 6", "The Qt Company", "LGPL-3.0", Res.string.about_oss_desc_qt, "https://www.qt.io"),
        OssLibrary(
            "KDE Frameworks 6", "KDE e.V.", "LGPL-2.1-or-later",
            Res.string.about_oss_desc_kf6, "https://api.kde.org",
        ),
        OssLibrary(
            "libmypaint", "MyPaint contributors", "ISC",
            Res.string.about_oss_desc_mypaint, "https://github.com/mypaint/libmypaint",
        ),
        OssLibrary(
            "libwebp", "Google", "BSD-3-Clause",
            Res.string.about_oss_desc_webp, "https://developers.google.com/speed/webp",
        ),
        OssLibrary(
            "EasyTier", "EasyTier contributors", "LGPL-3.0",
            Res.string.about_oss_desc_easytier, "https://github.com/EasyTier/EasyTier",
        ),
        OssLibrary("zlib", "Jean-loup Gailly & Mark Adler", "Zlib", Res.string.about_oss_desc_zlib, "https://zlib.net"),
        OssLibrary(
            "libpng", "PNG Development Group", "libpng License",
            Res.string.about_oss_desc_libpng, "http://www.libpng.org",
        ),
        OssLibrary(
            "bzip2", "Julian Seward", "bzip2 License",
            Res.string.about_oss_desc_bzip2, "https://sourceware.org/bzip2/",
        ),
        OssLibrary(
            "GNU gettext", "GNU Project", "LGPL-2.1-or-later",
            Res.string.about_oss_desc_gettext, "https://www.gnu.org/software/gettext/",
        ),
        OssLibrary(
            "json-c", "json-c contributors", "MIT",
            Res.string.about_oss_desc_jsonc, "https://github.com/json-c/json-c",
        ),
        OssLibrary(
            "QuaZip", "Sergey Kosarevsky & contributors", "LGPL-2.1-or-later",
            Res.string.about_oss_desc_quazip, "https://github.com/stachenov/quazip",
        ),
        OssLibrary("Expat", "Expat maintainers", "MIT", Res.string.about_oss_desc_expat, "https://libexpat.github.io"),
        OssLibrary(
            "FreeType", "The FreeType Project", "FTL",
            Res.string.about_oss_desc_freetype, "https://freetype.org",
        ),
        OssLibrary(
            "Eigen", "Eigen contributors", "MPL-2.0",
            Res.string.about_oss_desc_eigen, "https://eigen.tuxfamily.org",
        ),
        OssLibrary(
            "libunibreak", "Wu Yongwei & contributors", "Zlib",
            Res.string.about_oss_desc_libunibreak, "https://github.com/aliakseis/libunibreak",
        ),
        OssLibrary(
            "LLVM libc++", "LLVM Project", "Apache-2.0 WITH LLVM-exception",
            Res.string.about_oss_desc_libcxx, "https://libcxx.llvm.org",
        ),
    ),
    Res.string.about_oss_group_app to listOf(
        OssLibrary(
            "RevoUI", "ReverieNook", "GPL-3.0-or-later", Res.string.about_oss_desc_revoui,
            "https://github.com/ReverieNook/RevoUI",
        ),
        OssLibrary(
            "Jetpack Compose", "Google LLC", "Apache-2.0",
            Res.string.about_oss_desc_compose, "https://developer.android.com/jetpack/compose",
        ),
        OssLibrary(
            "AndroidX", "Google LLC", "Apache-2.0",
            Res.string.about_oss_desc_androidx, "https://developer.android.com/jetpack",
        ),
        OssLibrary(
            "Haze", "Chris Banes", "Apache-2.0",
            Res.string.about_oss_desc_haze, "https://github.com/chrisbanes/haze",
        ),
        OssLibrary(
            "OkHttp", "Square", "Apache-2.0",
            Res.string.about_oss_desc_okhttp, "https://square.github.io/okhttp/",
        ),
        OssLibrary("ONNX Runtime", "Microsoft", "MIT", Res.string.about_oss_desc_onnx, "https://onnxruntime.ai"),
        OssLibrary(
            "Kotlin", "JetBrains s.r.o.", "Apache-2.0",
            Res.string.about_oss_desc_kotlin, "https://kotlinlang.org",
        ),
    ),
    Res.string.about_oss_group_assets to listOf(
        OssLibrary(
            "LXGW WenKai Lite", "LXGW", "SIL OFL 1.1",
            Res.string.about_oss_desc_lxgw, "https://github.com/lxgw/LxgwWenKai",
        ),
        OssLibrary(
            "Krita Default Resources", "David Revoy, Ramon Miranda, Blender Foundation & others", "CC-BY 3.0",
            Res.string.about_oss_desc_kritares, "https://krita.org",
        ),
        OssLibrary(
            "Blender Studio Human Base Meshes", "Blender Studio", "CC0-1.0",
            Res.string.about_oss_desc_models, "https://download.blender.org/demo/asset-bundles/human-base-meshes/",
        ),
        OssLibrary(
            "Meshy AI", "Meshy AI & ReveriePaint", "CC0-1.0",
            Res.string.about_oss_desc_catmodel, "https://www.meshy.ai",
        ),
        OssLibrary(
            "brush_sfx", "davi133", "GPL-3.0",
            Res.string.about_oss_desc_sfx, "https://github.com/davi133/brush_sfx",
        ),
    ),
)

@Composable
private fun LicensesDialog(platform: SettingsPlatform, onDismiss: () -> Unit) {
    val colors = RevoTheme.colors
    val uriHandler = LocalUriHandler.current
    var failedLink by remember { mutableStateOf<String?>(null) }
    val groups = remember(platform) {
        if (platform == SettingsPlatform.Android) ossLibraryGroups() else {
            val included = mutableSetOf("RevoUI", "Kotlin", "Jetpack Compose")
            if (platform == SettingsPlatform.KritaDesktop) {
                included.addAll(listOf("Krita", "Qt 6", "KDE Frameworks 6", "Krita Default Resources"))
            }
            ossLibraryGroups().mapNotNull { (group, projects) ->
                val filtered = projects.filter { it.name in included }.map { project ->
                    if (project.name != "Jetpack Compose") project else project.copy(
                        name = "Compose Multiplatform", author = "JetBrains & contributors",
                        descriptionRes = Res.string.about_oss_compose_multiplatform,
                        url = "https://github.com/JetBrains/compose-multiplatform",
                    )
                }
                if (filtered.isEmpty()) null else group to filtered
            }
        }
    }

    RevoDialogSurface(
        onDismissRequest = onDismiss,
        containerColor = colors.panel,
        modifier = Modifier.height(520.dp),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Text(
                text = stringResource(Res.string.about_oss_title),
                color = colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(Res.string.about_oss_subtitle),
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
                                onOpen = {
                                    runCatching { uriHandler.openUri(lib.url) }.onFailure { failedLink = lib.url }
                                },
                            )
                        }
                    }
                }
                RevoTopRightScrollIndicator(listState = ossListState, topPadding = 4.dp, endPadding = 2.dp)
            }

            Spacer(Modifier.height(10.dp))

            Text(
                text = failedLink ?: stringResource(Res.string.about_oss_hint),
                color = colors.subText.copy(alpha = 0.8f),
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(Res.string.about_oss_self),
                color = colors.subText.copy(alpha = 0.8f),
                fontSize = 11.sp,
            )

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                RevoTextButton(onClick = onDismiss) {
                    Text(stringResource(Res.string.common_confirm), fontWeight = FontWeight.Bold)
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
            .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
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
                        .clip(RevoSmoothCornerShape(RevoTheme.corners.xs))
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
private fun DisclaimerDialog(platform: SettingsPlatform, onDismiss: () -> Unit) {
    val colors = RevoTheme.colors
    val sections = if (platform == SettingsPlatform.Android) listOf(
        Res.string.about_disclaimer_warranty_title to Res.string.about_disclaimer_warranty_body,
        Res.string.about_disclaimer_network_title to Res.string.about_disclaimer_network_body,
        Res.string.about_disclaimer_download_title to Res.string.about_disclaimer_download_body,
    ) else listOf(
        Res.string.about_disclaimer_warranty_title to Res.string.about_desktop_warranty,
        Res.string.about_desktop_links_title to Res.string.about_desktop_links,
    )

    RevoDialogSurface(
        onDismissRequest = onDismiss,
        containerColor = colors.panel,
        modifier = Modifier.height(520.dp),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Text(
                text = stringResource(Res.string.about_disclaimer_title),
                color = colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(Res.string.about_disclaimer_subtitle),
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
                    items(sections, key = { it.first.toString() }) { (titleRes, bodyRes) ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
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
                    Text(stringResource(Res.string.common_confirm), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
