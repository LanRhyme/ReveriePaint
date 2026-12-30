// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.files.TimelineAudioWorker.TooLarge
import com.reverie.paint.desktop.files.TimelineAudioWorker.Unsupported
import net.sourceforge.jaad.aac.Decoder
import net.sourceforge.jaad.aac.SampleBuffer
import org.jcodec.common.Codec
import org.jcodec.common.io.ByteBufferSeekableByteChannel
import org.jcodec.containers.mp4.MP4Packet
import org.jcodec.containers.mp4.demuxer.AbstractMP4DemuxerTrack
import org.jcodec.containers.mp4.demuxer.MP4Demuxer
import java.io.DataOutputStream
import java.nio.ByteBuffer

private const val AAC_SAMPLES = 1024
private val aacRates = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000)

/** Only ordinary AAC-LC with one or two declared channels and 1024-sample access units. */
private class Aac(private val config: Int) {
    val rate = aacRates.getOrNull(config ushr 7 and 15) ?: throw Unsupported()
    val channels = config ushr 3 and 15
    private val decoder: Decoder

    init {
        if (config ushr 11 != 2 || channels !in 1..2 || config and 7 != 0) throw Unsupported()
        decoder = Decoder(byteArrayOf((config ushr 8).toByte(), config.toByte()))
    }

    fun decode(packet: ByteBuffer, sink: AudioPacketSink) {
        require(packet.remaining() in 2..8191)
        require(packet.u8(packet.position()) ushr 5 != 7) // END before any audio element
        // JAAD can report a truncated access unit by returning without filling the sample buffer.
        // Allocate a fresh holder every time to avoid silently repeating the preceding packet.
        val pcm = SampleBuffer()
        decoder.decodeFrame(ByteArray(packet.remaining()).also { packet.get(it) }, pcm)
        require(pcm.data != null && pcm.data.isNotEmpty())
        if (pcm.channels != channels || pcm.sampleRate != rate || pcm.bitsPerSample != 16 ||
            pcm.data.size != AAC_SAMPLES * channels * 2
        ) throw Unsupported()
        if (pcm.isBigEndian) pcm.setBigEndian(false)
        sink.append(pcm.data)
    }
}

/** Raw ADTS has no edit list. Keep all coded samples and never guess the encoder delay. */
internal fun decodeAdts(bytes: ByteBuffer, limit: Int, out: DataOutputStream) {
    val packets = ArrayList<ByteBuffer>()
    var offset = 0
    var config = 0
    while (offset < bytes.limit()) {
        require(bytes.limit() - offset >= 7)
        val header = bytes.getInt(offset)
        require(header ushr 20 == 0xfff && header ushr 17 and 3 == 0)
        if (header and 0x10000 == 0 || bytes.u8(offset + 6) and 3 != 0) throw Unsupported()
        val profile = (header ushr 14 and 3) + 1
        val frequency = header ushr 10 and 15
        val channels = header ushr 6 and 7
        val next = (profile shl 11) or (frequency shl 7) or (channels shl 3)
        if (profile != 2 || channels !in 1..2 || frequency !in aacRates.indices) throw Unsupported()
        if (offset == 0) config = next else if (config != next) throw Unsupported()
        val length = bytes.getInt(offset + 3) ushr 13 and 8191
        require(length in 9..bytes.limit() - offset)
        packets.add(bytes.slice(offset + 7, length - 7))
        if (packets.size * AAC_SAMPLES > maxSourceFrames(limit, aacRates[frequency])) throw TooLarge()
        offset += length
    }
    val aac = Aac(config)
    val sink = AudioPacketSink(out, limit, aac.rate, aac.channels, packets.size * AAC_SAMPLES, 0)
    for (packet in packets) aac.decode(packet, sink)
    sink.finish()
}

/** Single, self-contained, contiguous AAC track. Do not open URLs, fragmented tracks or encrypted samples. */
internal fun decodeM4a(bytes: ByteBuffer, limit: Int, out: DataOutputStream) {
    val media = mediaRange(bytes)
    val channel = ByteBufferSeekableByteChannel.readFromByteBuffer(bytes)
    MP4Demuxer.createRawMP4Demuxer(channel).use { file ->
        val track = file.audioTracks.singleOrNull() as? AbstractMP4DemuxerTrack ?: throw Unsupported()
        val entry = track.sampleEntries.singleOrNull() ?: throw Unsupported()
        if (file.movie.tracks.size != 1 || entry.drefInd.toInt() != 1 || track.fourcc != "mp4a" ||
            track.box.hasDataRef() || entry.boxes.any { it.fourcc == "sinf" }
        ) throw Unsupported()
        val meta = track.meta
        if (meta.codec != Codec.AAC) throw Unsupported()
        val aac = readConfig(meta.codecPrivate ?: throw Unsupported())
        if (track.timescale != aac.rate.toLong()) throw Unsupported()
        val count = track.frameCount
        require(count > 0)
        if (count > (maxSourceFrames(limit, aac.rate) + 8192) / AAC_SAMPLES) throw TooLarge()
        val sizes = track.box.stsz
        require(sizes.count.toLong() == count)
        if (sizes.defaultSize == 0) {
            require(sizes.sizes.size == sizes.count && sizes.sizes.all { it in 2..8191 })
        } else require(sizes.defaultSize in 2..8191)
        val duration = track.box.mediaDuration
        require(duration in (count - 1) * AAC_SAMPLES + 1..count * AAC_SAMPLES)
        val (skip, length) = playbackRange(track, duration, file.movie.timescale)
        val sink = AudioPacketSink(out, limit, aac.rate, aac.channels, length, skip)
        var end = media.first.toLong()
        repeat(count.toInt()) { index ->
            val packet = track.nextFrame() as? MP4Packet ?: throw IllegalArgumentException()
            val pts = index.toLong() * AAC_SAMPLES
            require(packet.mediaPts == pts && packet.duration == minOf(AAC_SAMPLES.toLong(), duration - pts))
            require(packet.entryNo == 0 && packet.size == packet.data.remaining())
            require(packet.fileOff >= end && packet.fileOff <= media.last + 1L - packet.size)
            end = packet.fileOff + packet.size
            aac.decode(packet.data, sink)
        }
        require(track.nextFrame() == null)
        sink.finish()
    }
}

private fun readConfig(info: ByteBuffer): Aac {
    require(info.remaining() >= 2)
    val code = info.short.toInt() and 65535
    // Allow the common three-byte sync extension declaring SBR absent. Reject explicit HE-AAC and PS.
    if (info.remaining() == 3 && info.getShort(info.position()).toInt() == 0x56e5) info.short
    if (info.remaining() > 8) throw Unsupported()
    while (info.hasRemaining()) if (info.get().toInt() != 0) throw Unsupported()
    return Aac(code)
}

/** A media time is in samples. An edit duration is in movie ticks and can round up by part of a tick. */
private fun playbackRange(track: AbstractMP4DemuxerTrack, duration: Long, scale: Int): Pair<Int, Int> {
    val edits = track.edits.orEmpty()
    if (edits.isEmpty()) return 0 to duration.toInt()
    val edit = edits.singleOrNull() ?: throw Unsupported()
    if (edit.rate != 1f || edit.mediaTime < 0) throw Unsupported()
    require(scale > 0 && edit.mediaTime < duration && edit.duration in 1..Long.MAX_VALUE / track.timescale)
    val available = duration - edit.mediaTime
    val ticks = edit.duration * track.timescale
    require(ticks <= available * scale + track.timescale)
    val samples = (ticks + scale / 2) / scale
    return edit.mediaTime.toInt() to minOf(available, samples).toInt()
}

private fun mediaRange(bytes: ByteBuffer): IntRange {
    var offset = 0
    var boxes = 0
    var movie = false
    var media: IntRange? = null
    while (offset < bytes.limit()) {
        if (++boxes > 4096) throw TooLarge()
        val remaining = bytes.limit() - offset
        require(remaining >= 8)
        val size = bytes.getInt(offset)
        val type = bytes.getInt(offset + 4)
        val header = if (size == 1) 16 else 8
        require(remaining >= header)
        val length = when (size) {
            0 -> remaining.toLong()
            1 -> bytes.getLong(offset + 8)
            else -> size.toLong()
        }
        require(length in header.toLong()..remaining.toLong())
        val end = offset + length.toInt()
        when (type) {
            0x66747970 -> require(offset == 0 && length >= header + 8) // ftyp
            0x6d6f6f66 -> throw Unsupported() // moof
            0x6d6f6f76 -> { // moov
                require(!movie)
                if (length > 4 * 1024 * 1024) throw TooLarge()
                movie = true
            }
            0x6d646174 -> { // mdat
                if (media != null) throw Unsupported()
                media = offset + header until end
            }
        }
        offset = end
    }
    require(movie)
    return requireNotNull(media)
}
