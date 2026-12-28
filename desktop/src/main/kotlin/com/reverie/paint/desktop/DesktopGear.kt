// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.studio.Command
import com.reverie.paint.studio.GearInfo
import com.reverie.paint.studio.StudioGearHost
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** JVM heap and its own ceiling. Native Krita tiles reside outside this counter. */
internal fun jvmHeapUsage(): String {
    val heap = Runtime.getRuntime()
    val used = (heap.totalMemory() - heap.freeMemory()) shr 20
    return "$used / ${heap.maxMemory() shr 20} MiB"
}

internal fun DesktopController.gearHost() = StudioGearHost(
    info = { done ->
        session.properties { metadata ->
            val created = metadata.createdTime?.let {
                SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(it))
            }
            done(GearInfo(metadata, created.orEmpty(), jvmHeapUsage()))
        }
    },
    openMemory = ::openMemory,
    flipCanvas = ::flipCanvas,
    edit = session::layer,
    export = ::exportFromGear,
    settings = { page ->
        execute(Command.Settings)
        if (settingsOverCanvas) settingsStart = page
    },
)

/** The panel chooses a format. Keep the system picker flexible about its filename aliases only. */
internal fun exportExtensions(available: List<String>, format: String?): List<String> = when (format) {
    null -> available
    "jpg", "jpeg" -> available.filter { it == "jpg" || it == "jpeg" }
    "tif", "tiff" -> available.filter { it == "tiff" || it == "tif" }
    else -> available.filter { it == format }
}
