// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource

/** File decoders report structured errors. Only the host chooses a user-facing translation. */
internal data class SessionError(
    val title: StringResource,
    val detail: String? = null,
    val description: StringResource? = null,
) {
    constructor(title: StringResource, cause: Throwable) : this(
        title, cause.localizedMessage.takeUnless { cause is FileFailure },
        (cause as? FileFailure)?.issue?.let(::fileMessage),
    )
}

internal fun fileMessage(issue: FileError) = when (issue) {
    FileError.EXTENSION -> Res.string.file_issue_extension
    FileError.DAMAGED -> Res.string.file_issue_damaged
    FileError.LIMIT -> Res.string.file_issue_limit
    FileError.REVP_LIMIT -> Res.string.tree_revp_limit
    FileError.REVP_MASK -> Res.string.tree_revp_mask
    FileError.ANIMATION_REVP -> Res.string.timeline_revp_only
    FileError.ANIMATION_MASK -> Res.string.timeline_mask_incompatible
    FileError.ANIMATION_PATTERN -> Res.string.timeline_pattern_limit
    FileError.FEATURES -> Res.string.file_issue_features
    FileError.BRUSH_LIBRARY -> Res.string.brush_library_unavailable
    FileError.KRA_FEATURES -> Res.string.file_issue_kra_features
    FileError.PSD_FEATURES -> Res.string.file_issue_psd_features
    FileError.SAVE_COPY -> Res.string.file_issue_save_copy
    FileError.TRANSFER -> Res.string.file_issue_transfer
    FileError.WRITE -> Res.string.file_issue_write
    FileError.CHANGED -> Res.string.file_issue_changed
    FileError.RECOVERY -> Res.string.file_issue_recovery
}
