// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

/**
 * Archive identification only. A platform decoder must check the stream before playback.
 * Android uses the MIME subtype as the extension, or "bin" for longer/missing subtypes.
 */
internal enum class AudioContainer(private vararg val extensions: String) {
    Wave("wav", "wave", "x-wav", "bwf", "rf64"),
    Aiff("aif", "aiff", "aifc"),
    Sun("au", "snd", "basic"),
    Mpeg("mp3", "mp2", "mp1", "mpga", "mpeg", "x-mp3"),
    Aac("aac", "adts", "adif", "aacp", "mp4a"),
    Mp4("m4a", "m4b", "mp4", "aac", "mp4a", "x-m4a", "3gp", "3gpp", "3g2", "3gpp2"),
    Ogg("ogg", "oga", "opus", "vorbis", "spx", "x-ogg"),
    Flac("flac"),
    Amr("amr", "awb"),
    Webm("webm", "mka"),
    Midi("mid", "midi", "smf");

    fun matches(name: String): Boolean {
        val suffix = name.substringAfterLast('.', "").lowercase()
        return suffix.isEmpty() || suffix == "bin" || suffix in extensions
    }
}

private fun ByteArray.byte(index: Int) = this[index].toInt() and 255

private fun ByteArray.hasAt(offset: Int, signature: String): Boolean {
    if (offset < 0 || offset > size - signature.length) return false
    return signature.indices.all { byte(offset + it) == signature[it].code }
}

/** ID3v2 prefixes may precede MPEG, AAC or FLAC. A tag alone is not an audio stream. */
private fun ByteArray.skipId3(): Int {
    if (!hasAt(0, "ID3")) return 0
    if (size < 10 || byte(3) !in 2..4) return -1
    var length = 0
    for (index in 6..9) {
        val part = byte(index)
        if (part > 127) return -1
        length = length * 128 + part
    }
    val footer = byte(3) == 4 && (byte(5) and 16) != 0
    return length + if (footer) 20 else 10
}

internal fun ByteArray.audioContainer(): AudioContainer? {
    val offset = skipId3()
    if (offset < 0 || size - offset < 7) return null
    if (hasAt(offset, "fLaC") && size - offset >= 42) return AudioContainer.Flac
    if (hasAt(offset, "ADIF")) return AudioContainer.Aac
    if (byte(offset) == 255) {
        val flags = byte(offset + 1)
        val rates = byte(offset + 2)
        if ((flags and 0xf6) == 0xf0 && ((rates ushr 2) and 15) <= 12) return AudioContainer.Aac
        if ((flags and 0xe0) == 0xe0 && (flags and 0x18) != 8 && (flags and 6) != 0 &&
            (rates ushr 4) != 15 && (rates and 12) != 12
        ) return AudioContainer.Mpeg
    }
    if (offset != 0) return null
    if (hasAt(0, "#!AMR\n") || hasAt(0, "#!AMR-WB\n")) return AudioContainer.Amr
    if (hasAt(0, "MThd") && hasAt(14, "MTrk")) return AudioContainer.Midi
    if (hasAt(0, ".snd") && size >= 24) return AudioContainer.Sun
    if (hasAt(0, "FORM") && (hasAt(8, "AIFF") || hasAt(8, "AIFC"))) return AudioContainer.Aiff
    if (size >= 36 && hasAt(8, "WAVE") && (hasAt(0, "RIFF") || hasAt(0, "RF64") || hasAt(0, "RIFX"))) {
        return AudioContainer.Wave
    }
    if (hasAt(0, "OggS") && size >= 28 && byte(4) == 0) {
        val packet = 27 + byte(26)
        if (hasAt(packet, "OpusHead") || hasAt(packet, "\u0001vorbis") ||
            hasAt(packet, "Speex   ") || hasAt(packet, "\u007fFLAC")
        ) return AudioContainer.Ogg
    }
    if (hasAt(4, "ftyp") && size >= 16) {
        if (hasAt(8, "M4A ") || hasAt(8, "M4B ") || hasAt(8, "mp4") || hasAt(8, "iso") ||
            hasAt(8, "3gp") || hasAt(8, "3g2") || hasAt(8, "qt  ")
        ) return AudioContainer.Mp4
    }
    if (hasAt(0, "\u001AE\u00DF\u00A3")) {
        if ((4..64).any { hasAt(it, "webm") || hasAt(it, "matroska") }) return AudioContainer.Webm
    }
    return null
}
