// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core.export

import java.io.File
import java.io.IOException
import java.io.OutputStream

/** Some providers return null or fail on close. Report success only after a complete, nonempty copy. */
internal fun writeStaticExport(file: File, output: OutputStream?) {
    if (output == null) throw IOException()
    output.use { out ->
        val size = file.length()
        if (size <= 0L || file.inputStream().use { it.copyTo(out) } != size) throw IOException()
    }
}
