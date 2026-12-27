// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.intl.Locale
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.allStringResources
import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Compose cannot select a CLDR category for our custom language. Its sole category is "other". */
@Composable
internal fun paintingPlural(resource: PluralStringResource, quantity: Int, vararg args: Any): String {
    if (Locale.current.language != "cat") return pluralStringResource(resource, quantity, *args)
    return stringResource(Res.allStringResources.getValue("cat_plural_" + resource.key), *args)
}
