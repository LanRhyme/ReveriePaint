// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/** Small, generated records. The test module does not depend on document-core's private test helpers. */
internal object DesktopAbrFixture {
    data class Tip(val id: String, val width: Int, val pixels: ByteArray)

    fun guiProof(): ByteArray {
        val fork = Tip("fork", 24, ByteArray(24 * 16) {
            val x = it % 24
            val y = it / 24
            when {
                x < 8 && y in 3..12 -> -1
                x >= 8 && y in 1..5 -> -1
                x >= 8 && y in 10..14 -> -88 // 168/255
                else -> 0
            }
        })
        return modern(
            computed(), sampled("Twin Nib", fork.id), sampled("Twin Stamp", fork.id, 36, 150, 90),
            tips = listOf(fork),
        )
    }

    /** A compact v6 descriptor. All controls are explicit so the sampler can be verified independently. */
    fun variation() = obj(
        "brushPreset", "Nm  " to text("Breeze"),
        "Brsh" to obj(
            "computedBrush", "Dmtr" to number(72), "Rndn" to number(50), "Hrdn" to number(90),
            "Angl" to number(15), "Spcn" to number(46),
        ),
        "useTipDynamics" to on, "flipX" to on, "flipY" to on,
        "szVr" to dynamic(2, 20, 25), "angleDynamics" to dynamic(7, 0, 14),
        "roundnessDynamics" to dynamic(2, 45, 24),
        "useTransfer" to on, "opVr" to dynamic(2, 34, 31), "prVr" to dynamic(2, 50, 8),
        "useScatter" to on, "Cnt " to number(4), "scatterDynamics" to dynamic(2, 0, 64),
    )

    private fun dynamic(control: Int, floor: Int, jitter: Int) = obj(
        "brVr", "bVTy" to number(control), "Mnm " to number(floor), "jitter" to number(jitter),
    )

    fun inclined() = obj(
        "brushPreset", "Nm  " to text("Tilt"),
        "Brsh" to obj(
            "computedBrush", "Dmtr" to number(56), "Rndn" to number(60), "Hrdn" to number(80),
            "Angl" to number(15), "Spcn" to number(15),
        ),
        "useTipDynamics" to on,
        "szVr" to dynamic(3, 20, 10), "angleDynamics" to dynamic(3, 0, 0),
        "roundnessDynamics" to dynamic(3, 45, 0),
        "useTransfer" to on, "opVr" to dynamic(3, 34, 0), "prVr" to dynamic(3, 50, 0),
    )

    /** Deterministic pressure test. Only the height of this nib varies with the pen. */
    fun ribbon() = obj(
        "brushPreset", "Nm  " to text("Ribbon"),
        "Brsh" to obj(
            "computedBrush", "Dmtr" to number(32), "Rndn" to number(100), "Hrdn" to number(100),
            "Angl" to number(0), "Spcn" to number(15),
        ),
        "useTipDynamics" to on, "roundnessDynamics" to dynamic(2, 10, 0),
    )

    fun computed() = obj(
        "brushPreset", "Nm  " to text("Slanted Ink"),
        "Brsh" to obj(
            "computedBrush", "Dmtr" to number(64), "Rndn" to number(50), "Hrdn" to number(80),
            "Angl" to number(-35), "Spcn" to number(10),
        ),
        "toolOptions" to obj("PbTl", "brushPreset" to on, "Opct" to number(85), "flow" to number(70)),
        "useTipDynamics" to on, "szVr" to pressure(20),
        "useTransfer" to on, "opVr" to pressure(30), "prVr" to pressure(40),
    )

    fun sampled(name: String, id: String, diameter: Int = 48, spacing: Int = 12, angle: Int = 0) = obj(
        "brushPreset", "Nm  " to text(name), "Brsh" to obj(
            "sampledBrush", "sampledData" to text(id), "Dmtr" to number(diameter),
            "Spcn" to number(spacing), "Angl" to number(angle),
        ),
    )

    fun unsupported() = obj("brushPreset", "Brsh" to obj("computedBrush"), "toolOptions" to obj("MixB"))

    fun colorful(control: Int, enabled: Boolean = true) = obj(
        "brushPreset", "Nm  " to text("Chromatic $control"),
        "Brsh" to obj("computedBrush", "Dmtr" to number(12), "Hrdn" to number(100)),
        "useColorDynamics" to if (enabled) on else bytes { writeBytes("bool"); writeByte(0) },
        "H   " to number(40), "Strt" to number(25), "Brgh" to number(15),
        "clVr" to dynamic(control, 0, 75),
    )

    fun material(
        secondary: String? = "weft", texture: String = "paper", controls: Boolean = false,
        name: String = "Woven", diameter: Int = 32,
    ): ByteArray {
        val tip = mutableListOf("Dmtr" to number(diameter / 2), "Spcn" to number(3))
        if (secondary != null) tip += "sampledData" to text(secondary)
        if (controls) tip += listOf("flipX" to on, "Angl" to number(-45))
        val shape = if (secondary == null) "computedBrush" else "sampledBrush"
        val dual = mutableListOf("useDualBrush" to on, "Brsh" to obj(shape, *tip.toTypedArray()))
        val grain = mutableListOf(
            "useTexture" to on, "Txtr" to obj("Ptrn", "Nm  " to text("Paper"), "Idnt" to text(texture)),
            "textureDepth" to number(100),
        )
        if (controls) {
            dual += listOf(
                "BlnM" to text("CBrn"), "useScatter" to on, "scatterDynamics" to dynamic(0, 0, 38),
            )
            grain += listOf(
                "InvT" to on, "textureBlendMode" to text("Sbtr"), "textureScale" to number(125),
                "textureBrightness" to number(51), "textureContrast" to number(-50),
                "textureDepthDynamics" to dynamic(2, 0, 0), "minimumDepth" to number(45),
            )
        }
        return obj(
            "brushPreset", "Nm  " to text(name),
            "Brsh" to obj("computedBrush", "Dmtr" to number(diameter), "Hrdn" to number(100)),
            "dualBrush" to obj("dual", *dual.toTypedArray()), "texture" to obj("texture", *grain.toTypedArray()),
        )
    }

    val split = Tip("weft", 16, ByteArray(256) { if (it % 16 < 8) -1 else 0 })
    val paper = Tip("paper", 8, ByteArray(64) { byteArrayOf(0, 127, -1, -1)[it / 8 % 4] })

    fun woven() = modern(
        material(), material(secondary = null, name = "Round fabric"), material(controls = true, name = "Grain"),
        tips = listOf(split), patterns = listOf(paper),
    )

    fun modern(
        vararg brushes: ByteArray, tips: List<Tip> = emptyList(), patterns: List<Tip> = emptyList(),
    ) = bytes {
        writeShort(10)
        writeShort(2)
        val entries = bytes {
            writeBytes("VlLs")
            writeInt(brushes.size)
            brushes.forEach { write(it) }
        }
        section("desc", bytes {
            writeInt(16)
            write(descriptor("root", "Brsh" to entries))
        })
        if (tips.isNotEmpty()) section("samp", bytes {
            for (tip in tips) {
                val record = bytes {
                    writeByte(tip.id.length)
                    writeBytes(tip.id)
                    write(ByteArray(300 - tip.id.length))
                    mask(tip)
                }
                writeInt(record.size)
                write(record)
                repeat((4 - record.size % 4) % 4) { writeByte(0) }
            }
        })
        if (patterns.isNotEmpty()) section("patt", bytes {
            for (pattern in patterns) {
                val record = bytes {
                    val height = pattern.pixels.size / pattern.width
                    writeInt(1)
                    writeInt(1)
                    writeShort(height)
                    writeShort(pattern.width)
                    unicode("Paper")
                    writeByte(pattern.id.length)
                    writeBytes(pattern.id)
                    val channel = bytes { writeInt(8); mask(pattern) }
                    writeInt(3)
                    writeInt(28 + channel.size)
                    writeInt(0)
                    writeInt(0)
                    writeInt(height)
                    writeInt(pattern.width)
                    writeInt(1)
                    writeInt(1)
                    writeInt(channel.size)
                    write(channel)
                }
                writeInt(record.size)
                write(record)
                repeat((4 - record.size % 4) % 4) { writeByte(0) }
            }
        })
    }

    fun legacy(version: Int) = bytes {
        val entry = bytes {
            writeInt(0)
            writeShort(42)
            if (version == 2) unicode("石墨🎨")
            write(ByteArray(9))
            mask(Tip("", 3, byteArrayOf(0, 127, -1)))
        }
        writeShort(version)
        writeShort(1)
        writeShort(2)
        writeInt(entry.size)
        write(entry)
    }

    private fun DataOutputStream.mask(tip: Tip) {
        writeInt(0)
        writeInt(0)
        writeInt(tip.pixels.size / tip.width)
        writeInt(tip.width)
        writeShort(8)
        writeByte(0)
        write(tip.pixels)
    }

    private fun DataOutputStream.section(key: String, value: ByteArray) {
        writeBytes("8BIM" + key)
        writeInt(value.size)
        write(value)
        if (value.size % 2 != 0) writeByte(0)
    }

    private fun bytes(body: DataOutputStream.() -> Unit): ByteArray {
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use(body)
        return output.toByteArray()
    }

    private fun DataOutputStream.unicode(value: String) {
        writeInt(value.length + 1)
        writeChars(value)
        writeShort(0)
    }

    private fun DataOutputStream.key(value: String) {
        writeInt(if (value.length == 4) 0 else value.length)
        writeBytes(value)
    }

    private fun descriptor(type: String, vararg fields: Pair<String, ByteArray>) = bytes {
        unicode("")
        key(type)
        writeInt(fields.size)
        for ((name, value) in fields) {
            key(name)
            write(value)
        }
    }

    private fun obj(type: String, vararg fields: Pair<String, ByteArray>) =
        "Objc".encodeToByteArray() + descriptor(type, *fields)

    private fun text(value: String) = bytes { writeBytes("TEXT"); unicode(value) }
    private fun number(n: Int) = bytes { writeBytes("long"); writeInt(n) }
    private val on = bytes { writeBytes("bool"); writeBoolean(true) }
    private fun pressure(min: Int) = obj("brVr", "bVTy" to number(2), "Mnm " to number(min))
}
