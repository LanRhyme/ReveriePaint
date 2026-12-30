// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Locale

/** The same BOM handling and strict decoder on Android and the desktop JVM. */
internal actual fun decodeSrtText(bytes: ByteArray): String {
    val utf16 = bytes.size >= 2 &&
        ((bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte()) ||
            (bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte()))
    return try {
        val charset = if (utf16) Charsets.UTF_16 else Charsets.UTF_8
        charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        throw SrtImportException(SrtImportException.Reason.INVALID)
    }
}

internal actual fun srtTimestamp(ms: Long): String = String.format(
    Locale.ROOT, "%02d:%02d:%02d,%03d",
    ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000,
)
