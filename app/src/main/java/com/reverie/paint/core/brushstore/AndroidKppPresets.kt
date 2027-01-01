// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core.brushstore

import com.reverie.paint.document.kpp.KppPresetCodec

/** Android resolves local tip dimensions and reports legacy texture mode conversions. */
object PresetPropertyMap : KppPresetCodec(
    tipDimensions = { file -> PresetPropertyMap.tipBytesResolver?.invoke(file)?.let(TipHeaderReader::readDimensions) },
    textureCode = TextureModes::toInt,
) {
    const val TOL = KppPresetCodec.TOL
    const val TEXTURE_STRENGTH_OPTION = KppPresetCodec.TEXTURE_STRENGTH_OPTION

    @Volatile
    var tipBytesResolver: ((String) -> ByteArray?)? = null

    fun patternRefKeys(ref: ResourceStore.Ref) = patternRefKeys(ref.file, ref.md5)

    fun writeTexturePattern(xml: String, ref: ResourceStore.Ref) = writeTexturePattern(xml, ref.file, ref.md5)
}
