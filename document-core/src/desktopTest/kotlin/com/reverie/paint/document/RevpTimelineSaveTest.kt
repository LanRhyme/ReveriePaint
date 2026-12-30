// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.AnimationAudioClips
import com.reverie.paint.model.AnimationCameraModel
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.AnimationMotionModel
import com.reverie.paint.model.AudioClip
import com.reverie.paint.model.CameraKey
import com.reverie.paint.model.LayerPose
import com.reverie.paint.model.MotionBezier
import com.reverie.paint.model.MotionEase
import com.reverie.paint.model.SrtCue
import com.reverie.paint.model.SrtStoryboard
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipOutputStream
import kotlin.test.*
import org.json.JSONObject

/** Archive binding tests. Desktop integration exercises the actual PNG encoder and frame devices. */
class RevpTimelineSaveTest {
    private val codec = ProjectArchiveCodec(RasterLimits(8192, 16_777_216, 8, 67_108_864, 128), JdkProjectXml)
    private val file = Files.createTempFile("timeline-save", ".revp").toFile()
    private val metadata = RasterMetadata(300, 1715000000000L, 23, 52L, pigmentMixing = true)
    private val ink = RasterLayer("Ink", true, 255)
    private val paper = RasterLayer("Paper", true, 255, locked = true, alphaLocked = true, isBackground = true)
    private val single = RasterDocument(2, 1, listOf(ink), 0)
    private val sound = RasterAudioClip(
        AudioClip("audio_1.wav", 6, 4, 16, 12, muted = true, volume = .35f), RasterAudioSource(silentAudio()),
    )
    private val soundTable = "assets/reverie.anim.audio_clips"
    private val scriptPath = "assets/reverie.anim.storyboard.srt"
    private val script = RasterStoryboard(
        listOf(SrtCue(10, 90, "A\n图"), SrtCue(100, 700, "Hidden"), SrtCue(700, 900, "")),
        listOf(7, -1, 13), 30, 0, true,
    )
    private val clip = RasterTimeline(12, 7, 15, 4, listOf(
        RasterTrack(0, listOf(RasterKeyframe(7, tag = 1), RasterKeyframe(13)), lastHold = 3),
    ))

    @AfterTest fun cleanup() {
        file.delete()
    }

    private fun write(
        doc: RasterDocument = single, timeline: RasterTimeline = clip, existing: Boolean = false,
        comment: String? = null, writer: ProjectArchiveCodec = codec,
    ) {
        val rows = doc.revpLayerIndices(existing)
        val masks = doc.layers.indices.filterTo(mutableSetOf()) { doc.layers[it].node.hasMask }
        ZipOutputStream(file.outputStream()).use { zip ->
            if (comment != null) zip.setComment(comment)
            writer.writeRevpTimelineManifest(zip, doc, metadata, timeline, existing, masks)
            fun plane(row: Int) = zip.metadata(RasterFormat.REVP.layerPath(row), byteArrayOf(row.toByte()))
            if (!existing) plane(0)
            doc.layers.forEachIndexed { index, layer ->
                if (RasterFormat.REVP.hasLayerPixels(layer.node)) plane(rows[index])
                if (layer.node.hasMask) plane(rows[index] + 1)
            }
            doc.selections.indices.forEach { zip.metadata(selectionPath(it), byteArrayOf(1)) }
            for (track in timeline.tracks) for (key in track.frames) {
                val path = doc.revpFramePath(existing, track.layer, key.time)
                zip.metadata(path, byteArrayOf(rows[track.layer].toByte(), key.time.toByte()))
            }
        }
    }

    private fun read() = codec.openRevp(file).use { codec.readRevpProject(it) }

    @Test fun largeEditorsCanSaveAndReadAllAcceptedFramePlanesWithoutRaisingTheDefault() {
        // Only write metadata and tiny stand-ins for the planes. Five 8K keys require 320 Mi pixels.
        val doc = single.copy(width = 8192, height = 8192)
        val keys = listOf(7, 8, 10, 11, 13).map { RasterKeyframe(it) }
        val timeline = clip.copy(tracks = listOf(clip.tracks.single().copy(frames = keys)))
        fun editor(total: Int) = ProjectArchiveCodec(
            codec.limits.copy(maxPixels = 64 shl 20, maxTotalPixels = total), JdkProjectXml,
        )
        val large = editor(320 shl 20)
        write(doc, timeline, writer = large)
        large.openRevp(file).use { zip ->
            val restored = assertNotNull(large.readRevpProject(zip).timeline)
            assertEquals(keys.map { it.time }, restored.tracks.single().frames.map { it.time })
        }
        for (smaller in listOf(editor((320 shl 20) - 1), editor(128 shl 20))) {
            smaller.openRevp(file).use { zip ->
                assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> {
                    smaller.readRevpProject(zip)
                }.issue)
            }
        }
        assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> {
            write(doc, timeline, writer = editor((320 shl 20) - 1))
        }.issue)
        assertEquals(256L shl 20, codec.limits.revpFramePixels)
    }

    @Test fun writeAndReopenBothPaperLayoutsWithNestedMasksAndLocalSelections() {
        val child = ink.copy(
            node = LayerNode(
                depth = 1, maskEnabled = false, maskSelected = true, maskDefaultBlack = true,
                maskName = "Child", maskOpacity = 121, maskUuid = "f0ef7364-df11-4fdd-a120-d987354cb5d5",
            ),
            uuid = "5c68c1b8-6a60-47c2-9bc8-61427147580e", isReference = true, colorLabel = 2,
        )
        val folder = RasterLayer(
            "Folder", true, 167, node = LayerNode(
                LayerKind.Group, maskEnabled = true, maskLocked = true, maskName = "Group", passThrough = true,
            ),
        )
        val filter = RasterLayer("Invert", true, 255, node = LayerNode(
            LayerKind.Adjustment, argument = LayerAdjustment.Invert.encode(),
        ))
        for (existing in listOf(false, true)) {
            val layers = listOfNotNull(paper.takeIf { existing }, child, folder, ink.copy(visible = false), filter)
            val active = layers.indexOf(child)
            val doc = RasterDocument(2, 1, layers, active, listOf(
                RasterSelection("local", "Ink", active), RasterSelection("global", "Shared"),
                RasterSelection("folder", "Folder", active + 1),
            ))
            val timeline = RasterTimeline(24, 0, 100, 127, listOf(
                RasterTrack(
                    active, listOf(RasterKeyframe(0, "frame_001_00000.png", 1), RasterKeyframe(7, tag = 3)), 2, true,
                ),
                RasterTrack(active + 2, listOf(RasterKeyframe(2, tag = 2), RasterKeyframe(8)), 5),
            ), customRange = true, cycles = listOf(AnimationCycle(2, 6, 2)), camera = listOf(CameraKey(30, tx = 20f)),
                backgroundLayer = active + 1, foregroundLayer = active + 3,
                storyboard = script.copy(layer = active, frames = listOf(0, -1, 7)), audio = listOf(sound),
            )
            write(doc, timeline, existing)
            codec.openRevp(file).use { zip ->
                val manifest = assertNotNull(RevpManifest.read(zip))
                assertTrue(manifest.isAnimation)
                assertEquals(7, manifest.layerCount)
                assertEquals(4, manifest.selectedLayerIndex())
                val meta = manifest.json
                val assets = meta.getJSONArray("assets")
                assertEquals(
                    listOf(
                        "audio_1.wav", "reverie.anim.audio_clips",
                        "reverie.anim.bg", "reverie.anim.camera", "reverie.anim.cycles", "reverie.anim.fg",
                        "reverie.anim.storyboard.srt", "reverie.anim.storyboard.srt.fps",
                        "reverie.anim.storyboard.srt.frames", "reverie.anim.storyboard.srt.layout",
                        "reverie.anim.storyboard.srt.track",
                    ),
                    List(assets.length()) { assets.getString(it) },
                )
                assertEquals("1", zip.readEntry("assets/reverie.anim.bg").decodeToString())
                assertEquals("6", zip.readEntry("assets/reverie.anim.fg").decodeToString())
                assertContentEquals(SrtStoryboard.encode(script.cues), zip.readEntry(scriptPath))
                assertEquals("3", zip.readEntry("$scriptPath.track").decodeToString())
                assertEquals("0,-1,7", zip.readEntry("$scriptPath.frames").decodeToString())
                assertEquals("single-frame", zip.readEntry("$scriptPath.layout").decodeToString())
                assertEquals("30", zip.readEntry("$scriptPath.fps").decodeToString())
                assertContentEquals(sound.source.copyBytes(), zip.readEntry("assets/audio_1.wav"))
                assertContentEquals(AnimationAudioClips.encode(listOf(sound.clip)), zip.readEntry(soundTable))
                assertEquals(3, meta.getJSONArray("storedSelections").getJSONObject(0).getInt("desktopHost"))
                assertEquals(1, meta.getJSONArray("storedSelections").getJSONObject(2).getInt("desktopHost"))
                val animation = meta.getJSONObject("animation")
                assertEquals(5, animation.getJSONObject("lastFrameHolds").getInt("5"))
                assertEquals(3, animation.getJSONArray("keyframeTags").getJSONObject(0).getInt("layer"))
                assertContentEquals(byteArrayOf(3, 0), zip.readEntry("frame_003_00000.png"))
                assertContentEquals(byteArrayOf(5, 8), zip.readEntry("frame_005_00008.png"))
                assertNull(zip.getEntry("frame_001_00000.png"))
                assertNull(zip.getEntry("layer_006.png"))
                val (project, restored) = codec.readRevpProject(zip)
                assertTrue(project.editable)
                assertEquals(!existing, project.syntheticPaper)
                assertEquals(metadata, project.metadata)
                assertEquals(doc, project.document)
                assertEquals("layer_004.png", project.sources[active].maskPath)
                assertEquals("layer_002.png", project.sources[active + 1].maskPath)
                assertEquals(true, project.sources[active].revpMaskDefaultBlack)
                assertEquals(false, project.sources[active + 1].revpMaskDefaultBlack)
                val expected = timeline.copy(tracks = timeline.tracks.map { track ->
                    track.copy(frames = track.frames.map { key ->
                        key.copy(path = doc.revpFramePath(existing, track.layer, key.time))
                    })
                })
                assertEquals(expected, restored)
                assertFailsWith<ProjectFormatException> { codec.readManifest(zip, RasterFormat.REVP) }
            }
        }
    }

    private val pose = LayerPose(
        3, -100f, 15f, 2f, -720f, 9f, 5f, MotionEase.CUSTOM, MotionBezier(0f, 1f, 0.75f, 1f),
    )

    @Test fun newReferenceGetsOneIdentityForTheTreeMotionAndReferenceMetadataAcrossSaves() {
        val doc = single.copy(layers = listOf(ink.copy(isReference = true)))
        val poses = mutableListOf(pose, pose.copy(frame = 18, scale = 1f))
        val tracks = mutableMapOf(0 to poses)
        val snapshot = clip.copy(motion = tracks, audio = listOf(sound)).forRevpSave(doc, false)
        poses.clear()
        tracks.clear()
        assertEquals(3..18, snapshot.first..snapshot.last)
        assertEquals(2, snapshot.motion.getValue(0).size)
        write(doc, snapshot)
        val (project, timeline) = read()
        assertTrue(project.editable)
        val layer = project.document.layers.single()
        val id = assertNotNull(layer.uuid)
        assertTrue(layer.isReference)
        val name = AnimationMotionModel.PREFIX + id
        val loaded = assertNotNull(timeline)
        assertEquals(snapshot.motion, loaded.motion)
        assertEquals(snapshot.audio, loaded.audio)
        codec.openRevp(file).use { zip ->
            val meta = assertNotNull(RevpManifest.read(zip)).json
            assertEquals(id, meta.getString(REFERENCE_LAYER))
            assertContentEquals(AnimationMotionModel.encode(snapshot.motion.getValue(0)), zip.readEntry("assets/$name"))
            val names = meta.getJSONArray("assets")
            val expected = listOf(name, sound.clip.name, AnimationAudioClips.ASSET).sorted()
            assertEquals(expected, List(names.length()) { names.getString(it) })
        }
        write(project.document, loaded.copy(customRange = true, first = 6, last = 9))
        val reopened = read()
        assertEquals(project.document, reopened.project.document)
        assertEquals(loaded.copy(customRange = true, first = 6, last = 9), reopened.timeline)
        write(project.document, loaded.copy(motion = emptyMap()))
        codec.openRevp(file).use { zip ->
            assertNull(zip.getEntry("assets/$name"))
            val saved = assertNotNull(codec.readRevpProject(zip).timeline)
            assertEquals(7..15, saved.first..saved.last)
            assertTrue(saved.motion.isEmpty())
            assertEquals(snapshot.audio, saved.audio)
        }
    }

    @Test fun motionOnlyWithGroupAndChildRetainsExactUuidsAndPhysicalMaskOrder() {
        val groupId = "{1D25785B-3128-40F9-9089-749BC5223896}"
        val childId = "72719b92-cabf-42a3-9afa-86ef2c24bc65"
        val child = ink.copy(node = LayerNode(depth = 1), uuid = childId, locked = true)
        val group = ink.copy(name = "Folder", uuid = groupId, node = LayerNode(LayerKind.Group, maskEnabled = true))
        val childKeys = listOf(pose.copy(ease = MotionEase.LINEAR, curve = MotionBezier.Default))
        val groupKeys = listOf(pose, pose.copy(frame = 22, angle = -180f))
        for (existing in listOf(false, true)) {
            val layers = listOfNotNull(paper.takeIf { existing }, child, group)
            val host = layers.indexOf(child)
            val doc = single.copy(layers = layers, active = host)
            val timeline = RasterTimeline(
                24, 0, 22, 4, emptyList(), motion = mapOf(host to childKeys, host + 1 to groupKeys),
            )
            write(doc, timeline, existing)
            codec.openRevp(file).use { zip ->
                val (project, saved) = codec.readRevpProject(zip)
                assertTrue(project.editable)
                assertEquals(groupId, project.document.layers[host + 1].uuid)
                assertEquals(childId, project.document.layers[host].uuid)
                assertEquals("layer_002.png", project.sources[host + 1].maskPath)
                assertEquals(timeline, saved)
                assertEquals(1, zip.readEntry("assets/reverie.anim.motion.$childId").first().toInt())
                assertEquals(2, zip.readEntry("assets/reverie.anim.motion.$groupId").first().toInt())
                assertTrue(zip.entries().asSequence().none { it.name.startsWith("frame_") })
            }
        }
    }

    @Test fun rejectMotionBeforeWritingAnyBytesIncludingHiddenKeysAndAggregateBudgets() {
        for (keys in listOf(
            emptyList(), listOf(pose, pose), listOf(pose.copy(frame = 9), pose), listOf(pose.copy(scale = 0f)),
            listOf(pose.copy(tx = Float.NaN)), listOf(pose.copy(curve = MotionBezier(y2 = 1.1f))),
        )) rejectWrite(clip.copy(motion = mapOf(0 to keys), customRange = true))
        rejectWrite(clip.copy(motion = mapOf(1 to listOf(pose))))
        val doc = single.copy(layers = listOf(paper, ink), active = 1)
        rejectWrite(clip.copy(tracks = emptyList(), motion = mapOf(0 to listOf(pose))), doc, existing = true)
        val keys = List(AnimationMotionModel.LIMIT) { pose.copy(frame = it) }
        assertEquals(ProjectIssue.LIMIT, rejectWrite(clip.copy(motion = mapOf(0 to (keys + pose)))))
        val many = AnimationMotionModel.MAX_TOTAL_KEYS / keys.size + 1
        val tracks = (0 until many).associateWith { keys }
        val oversized = single.copy(layers = List(many) { ink })
        assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> {
            clip.copy(motion = tracks).forRevpSave(oversized, false)
        }.issue)
        assertEquals(ProjectIssue.LIMIT, rejectWrite(clip.copy(motion = mapOf(0 to listOf(pose.copy(frame = 50_000))))))
    }

    @Test fun audioRoundTripPreservesExactBytesAndClipOrderAcrossEditsAndRemoval() {
        val bytes = silentAudio(40_000)
        val speech = RasterAudioClip(AudioClip("对白.wav", 60, 8, 8, volume = .75f), RasterAudioSource(bytes))
        val tracks = mutableListOf(speech, sound)
        val snapshot = clip.copy(audio = tracks).forRevpSave(single, false)
        tracks.clear()
        assertSame(speech.source, snapshot.audio.first().source)
        write(timeline = snapshot)
        val restored = codec.openRevp(file).use { zip ->
            assertContentEquals(bytes, zip.readEntry("assets/对白.wav"))
            val table = "对白.wav\t60\t8\t8\t0\t0\t0.75\naudio_1.wav\t6\t4\t16\t12\t1\t0.35"
            assertEquals(table, zip.readEntry(soundTable).decodeToString())
            val (project, timeline) = codec.readRevpProject(zip)
            assertTrue(project.editable)
            assertNotNull(timeline)
        }
        assertEquals(snapshot.audio, restored.audio)
        assertEquals(restored, read().timeline)
        val updated = restored.audio.first().copy(clip = speech.clip.copy(startFrame = 4, durationFrames = 3))
        write(timeline = restored.copy(audio = listOf(updated)))
        codec.openRevp(file).use { zip ->
            assertNull(zip.getEntry("assets/audio_1.wav"))
            assertContentEquals(bytes, zip.readEntry("assets/对白.wav"))
            assertEquals(listOf(updated), codec.readRevpProject(zip).timeline?.audio)
        }
        write(timeline = restored.copy(audio = emptyList()))
        codec.openRevp(file).use { zip ->
            assertFalse(assertNotNull(RevpManifest.read(zip)).json.has("assets"))
            assertTrue(zip.entries().asSequence().none { it.name.startsWith("assets/") })
            assertEquals(restored.copy(audio = emptyList()), codec.readRevpProject(zip).timeline)
        }
    }

    @Test fun rejectInvalidAudioBeforeWritingTheFirstEntryIncludingRepeatedSourceBudget() {
        for (bad in listOf(
            sound.copy(clip = sound.clip.copy(name = "reverie.anim.camera")),
            sound.copy(clip = sound.clip.copy(volume = Float.NaN)),
            sound.copy(clip = sound.clip.copy(trimOffsetFrames = 13)),
            sound.copy(source = RasterAudioSource("not a sound".encodeToByteArray())),
        )) rejectWrite(clip.copy(audio = listOf(bad)))
        rejectWrite(clip.copy(audio = listOf(sound, sound)))
        val source = RasterAudioSource(silentAudio(MAX_AUDIO_BYTES / MAX_AUDIO_CLIPS / 2))
        val many = List(MAX_AUDIO_CLIPS) { RasterAudioClip(AudioClip("$it.wav", 0, 1), source) }
        assertEquals(ProjectIssue.LIMIT, rejectWrite(clip.copy(audio = many)))
    }

    @Test fun aDesktopOverwriteTargetMustHaveIntactSourcesAndCurrentTrimMetadata() {
        for ((path, data) in listOf(
            soundTable to "audio_1.wav\t0\t4".encodeToByteArray(),
            soundTable to "audio_1.wav\t6\t4\t16\t13\t1\t0.35".encodeToByteArray(),
            "assets/audio_1.wav" to byteArrayOf(1, 2),
        )) {
            write(timeline = clip.copy(audio = listOf(sound)))
            rewrite { name, bytes -> if (name == path) data else bytes }
            assertFailsWith<ProjectFormatException> { read() }
        }
    }

    @Test fun scriptBindingFollowsPaperChangesAndRemovingTheReferenceKeepsAllDrawings() {
        val doc = single.copy(layers = listOf(paper, ink), active = 1)
        val board = script.copy(layer = 1)
        var timeline = clip.copy(tracks = listOf(clip.tracks.single().copy(layer = 1)), storyboard = board)
        for (existing in listOf(true, false, true)) {
            write(doc, timeline, existing)
            timeline = codec.openRevp(file).use { zip ->
                val row = if (existing) "1" else "2"
                assertEquals(row, zip.readEntry("$scriptPath.track").decodeToString())
                assertNotNull(codec.readRevpProject(zip).timeline)
            }
            assertEquals(board, timeline.storyboard)
            assertEquals(listOf(7, 13), board.shots(timeline).map { it.start })
        }
        write(doc, timeline.copy(storyboard = null), existing = true)
        codec.openRevp(file).use { zip ->
            assertFalse(assertNotNull(RevpManifest.read(zip)).json.has("assets"))
            assertTrue(zip.entries().asSequence().none { it.name.startsWith(scriptPath) })
            assertEquals(timeline.copy(storyboard = null), codec.readRevpProject(zip).timeline)
        }
    }

    @Test fun allDeletedDraftsAndUnboundReferencesSurviveEvenBesideADefaultNamedTrack() {
        val doc = single.copy(layers = listOf(ink.copy(name = "SRT storyboard")))
        for (board in listOf(
            script.copy(frames = listOf(-1, -1, -1)),
            script.copy(layer = null),
            script.copy(frames = emptyList(), layer = null),
            script.copy(frames = emptyList(), layer = null, singleFrame = false),
        )) {
            write(doc, clip.copy(storyboard = board))
            codec.openRevp(file).use { zip ->
                val row = if (board.layer == null) "-1" else "1"
                assertEquals(row, zip.readEntry("$scriptPath.track").decodeToString())
                assertEquals(board.singleFrame, zip.getEntry("$scriptPath.layout") != null)
                assertEquals(board.frames.isNotEmpty(), zip.getEntry("$scriptPath.frames") != null)
                assertEquals(board, codec.readRevpProject(zip).timeline?.storyboard)
            }
        }
    }

    @Test fun snapshotCopiesScriptTablesAndReconcilesResizedKeysWithoutRevivingDeletedShots() {
        val cues = script.cues.toMutableList()
        val frames = mutableListOf(0, -1, 1)
        val snapshot = clip.copy(storyboard = script.copy(cues = cues, frames = frames)).forRevpSave(single, false)
        cues.clear()
        frames.clear()
        assertEquals(script, snapshot.storyboard)
        write(timeline = snapshot)
        assertEquals(script, read().timeline?.storyboard)
    }

    @Test fun malformedDesktopScriptCannotBeRepairedOnOverwrite() {
        for ((suffix, replacement) in listOf(
            ".track" to "0".encodeToByteArray(), ".track" to "9".encodeToByteArray(),
            ".frames" to "0,-1,1".encodeToByteArray(), ".frames" to "7,13".encodeToByteArray(),
            "" to byteArrayOf(-1, 34), "" to (SrtStoryboard.encode(script.cues) + byteArrayOf(32)),
        )) {
            write(timeline = clip.copy(storyboard = script))
            rewrite { name, bytes -> if (name == scriptPath + suffix) replacement else bytes }
            assertFailsWith<ProjectFormatException> { read() }
        }
    }

    @Test fun invalidScriptsFailBeforeTheFirstArchiveEntry() {
        val doc = single.copy(layers = listOf(ink, ink))
        for (bad in listOf(
            script.copy(layer = 1), script.copy(layer = 99), script.copy(layer = -1), script.copy(fps = 241),
            script.copy(frames = listOf(7, 13)), script.copy(frames = listOf(7, -1, 7)),
            script.copy(cues = script.cues.reversed()),
        )) rejectWrite(clip.copy(storyboard = bad), doc)
        val tooLong = script.copy(cues = script.cues.map { it.copy(text = "字".repeat(120_000)) })
        assertEquals(ProjectIssue.LIMIT, rejectWrite(clip.copy(storyboard = tooLong)))
    }

    @Test fun markerRowsAreRecomputedAfterChangingPaperLayoutAndRemovedWhenCleared() {
        val doc = single.copy(layers = listOf(paper, ink, ink.copy(locked = true)), active = 1)
        var timeline = clip.copy(
            tracks = listOf(clip.tracks.single().copy(layer = 1), RasterTrack(2, listOf(RasterKeyframe(7)))),
            backgroundLayer = 0, foregroundLayer = 2,
        )
        for (existing in listOf(true, false, true)) {
            write(doc, timeline, existing)
            timeline = codec.openRevp(file).use { zip ->
                val offset = if (existing) 0 else 1
                assertEquals(offset.toString(), zip.readEntry("assets/reverie.anim.bg").decodeToString())
                assertEquals((offset + 2).toString(), zip.readEntry("assets/reverie.anim.fg").decodeToString())
                val restored = codec.readRevpProject(zip)
                assertEquals(doc, restored.project.document)
                assertNotNull(restored.timeline)
            }
            assertEquals(0, timeline.backgroundLayer)
            assertEquals(2, timeline.foregroundLayer)
        }
        for (next in listOf(
            timeline.copy(backgroundLayer = null),
            timeline.copy(foregroundLayer = null),
            timeline.copy(backgroundLayer = null, foregroundLayer = null),
        )) {
            write(doc, next, existing = true)
            codec.openRevp(file).use { zip ->
                val assets = assertNotNull(RevpManifest.read(zip)).json.optJSONArray("assets")
                assertEquals(next.backgroundLayer != null, zip.getEntry("assets/reverie.anim.bg") != null)
                assertEquals(next.foregroundLayer != null, zip.getEntry("assets/reverie.anim.fg") != null)
                if (next.backgroundLayer == null && next.foregroundLayer == null) assertNull(assets)
                else assertEquals(1, assets?.length())
                assertEquals(next, codec.readRevpProject(zip).timeline)
            }
        }
    }

    @Test fun syntheticPaperNeverBecomesTheFirstLogicalLayerThroughAMarker() {
        val track = RasterTrack(0, listOf(RasterKeyframe(7)))
        write(timeline = clip.copy(tracks = listOf(track), backgroundLayer = 0))
        assertEquals(0, read().timeline?.backgroundLayer)
        rewrite { name, bytes -> if (name == "assets/reverie.anim.bg") "0".encodeToByteArray() else bytes }
        assertFailsWith<ProjectFormatException> { read() }
    }

    @Test fun invalidMarkersFailBeforeAnyArchiveEntryIsWritten() {
        val doc = single.copy(layers = listOf(ink, ink))
        rejectWrite(clip.copy(backgroundLayer = -1), doc)
        rejectWrite(clip.copy(foregroundLayer = Int.MAX_VALUE), doc)
        rejectWrite(clip.copy(backgroundLayer = 1, foregroundLayer = 1), doc)
        rejectWrite(clip.copy(backgroundLayer = 0), doc)
        rejectWrite(clip.copy(first = 7, last = 7, customRange = true, foregroundLayer = 0), doc)
    }

    @Test fun changingKeysRecomputesAutomaticRangeButExplicitIntervalsSurvive() {
        val stale = clip.copy(first = 0, last = 100)
        write(timeline = stale)
        val auto = assertNotNull(read().timeline)
        assertEquals(7..15, auto.first..auto.last)
        assertFalse(auto.customRange)
        assertEquals(4, auto.current)
        for (range in listOf(0..100, 9..9, 9..13)) {
            write(timeline = stale.copy(first = range.first, last = range.last, customRange = true))
            val explicit = assertNotNull(read().timeline)
            assertTrue(explicit.customRange)
            assertEquals(range, explicit.first..explicit.last)
        }
    }

    @Test fun cyclesRoundTripInAndroidResourceFormatAndClearingRemovesBothBindings() {
        val cycles = listOf(AnimationCycle(7, 8, 2), AnimationCycle(15, 1_000_000, 3))
        write(timeline = clip.copy(first = 0, last = 100, cycles = cycles))
        val restored = codec.openRevp(file).use { zip ->
            val assets = assertNotNull(RevpManifest.read(zip)).json.getJSONArray("assets")
            assertEquals(1, assets.length())
            assertEquals("reverie.anim.cycles", assets.getString(0))
            assertEquals("7,8,2;15,1000000,3", zip.readEntry("assets/reverie.anim.cycles").decodeToString())
            val (project, timeline) = codec.readRevpProject(zip)
            assertTrue(project.editable)
            assertFailsWith<ProjectFormatException> { codec.readManifest(zip, RasterFormat.REVP) }
            assertNotNull(timeline)
        }
        assertEquals(cycles, restored.cycles)
        assertEquals(7..15, restored.first..restored.last)
        assertContentEquals(intArrayOf(7, 8, 7, 8, 9, 10, 11, 12, 13, 14, 15, 15, 15), restored.playbackTimes())
        write(timeline = restored.copy(cycles = emptyList()))
        codec.openRevp(file).use { zip ->
            assertFalse(assertNotNull(RevpManifest.read(zip)).json.has("assets"))
            assertNull(zip.getEntry("assets/reverie.anim.cycles"))
            assertEquals(restored.copy(cycles = emptyList()), codec.readRevpProject(zip).timeline)
        }
    }

    @Test fun cameraAndCyclesRoundTripAndCanBeClearedIndependently() {
        val camera = listOf(CameraKey(0), CameraKey(12, 40f, -20f, 1.5f, 15f))
        val cycles = listOf(AnimationCycle(7, 8, 2))
        write(timeline = clip.copy(camera = camera, cycles = cycles))
        val cameraPath = "assets/reverie.anim.camera"
        val cyclesPath = "assets/reverie.anim.cycles"
        val restored = codec.openRevp(file).use { zip ->
            val assets = assertNotNull(RevpManifest.read(zip)).json.getJSONArray("assets")
            assertEquals(2, assets.length())
            assertEquals("reverie.anim.camera", assets.getString(0))
            assertEquals("reverie.anim.cycles", assets.getString(1))
            val text = zip.readEntry(cameraPath).decodeToString()
            assertEquals("0,0.0,0.0,1.0,0.0;12,40.0,-20.0,1.5,15.0", text)
            assertEquals(camera, AnimationCameraModel.decode(text))
            assertEquals("7,8,2", zip.readEntry(cyclesPath).decodeToString())
            val (project, timeline) = codec.readRevpProject(zip)
            assertTrue(project.editable)
            assertNotNull(timeline)
        }
        assertEquals(camera, restored.camera)
        assertEquals(cycles, restored.cycles)
        assertEquals(7..15, restored.first..restored.last)
        for (next in listOf(
            restored.copy(cycles = emptyList()),
            restored.copy(camera = emptyList()),
            restored.copy(camera = emptyList(), cycles = emptyList()),
        )) {
            write(timeline = next)
            codec.openRevp(file).use { zip ->
                val list = assertNotNull(RevpManifest.read(zip)).json.optJSONArray("assets")
                assertEquals(next.camera.isNotEmpty(), zip.getEntry(cameraPath) != null)
                assertEquals(next.cycles.isNotEmpty(), zip.getEntry(cyclesPath) != null)
                if (next.camera.isEmpty() && next.cycles.isEmpty()) {
                    assertNull(list)
                } else {
                    assertEquals(1, list?.length())
                }
                assertEquals(next, codec.readRevpProject(zip).timeline)
            }
        }
    }

    @Test fun fullCameraAtTheTimeAndNumericLimitsKeepsUnexposedKeys() {
        val keys = List(256) { CameraKey(999_745 + it, -1e6f, 1e6f, 20f, -1e6f) }
        val tiny = CameraKey(999_745, -0.0f, Float.MIN_VALUE, 0.0501f, -1.0e-8f)
        val complete = listOf(tiny) + keys.drop(1)
        val mutable = complete.toMutableList()
        val snapshot = clip.copy(camera = mutable).forRevpSave(single, false)
        mutable.clear()
        assertEquals(complete, snapshot.camera)
        write(timeline = snapshot)
        val result = assertNotNull(read().timeline)
        assertEquals(complete, result.camera)
        assertEquals(7..15, result.first..result.last)
        assertEquals(tiny.copy(time = 8), result.cameraAt(8))
    }

    @Test fun invalidCameraKeysAreRejectedBeforeTheFirstArchiveEntry() {
        val key = CameraKey(6)
        for (bad in listOf(
            listOf(key, key), listOf(key, CameraKey(5)), listOf(CameraKey(-1)),
            listOf(key.copy(tx = Float.NaN)), listOf(key.copy(ty = Float.POSITIVE_INFINITY)),
            listOf(key.copy(scale = -0.5f)), listOf(key.copy(scale = 0.05f)), listOf(key.copy(scale = 20.1f)),
            listOf(key.copy(rotDeg = Float.NEGATIVE_INFINITY)), listOf(key.copy(tx = 1_000_001f)),
        )) rejectWrite(clip.copy(camera = bad))
        assertEquals(ProjectIssue.LIMIT, rejectWrite(clip.copy(camera = List(257) { CameraKey(it) })))
        assertEquals(ProjectIssue.LIMIT, rejectWrite(clip.copy(camera = listOf(CameraKey(1_000_001)))))
    }

    @Test fun checkAllCyclesAndExpandedPlaybackBudgetBeforeWritingAnyEntry() {
        val first = AnimationCycle(0, 1, 2)
        val second = AnimationCycle(2, 3, 2)
        for (bad in listOf(
            listOf(second, first), listOf(first, first), listOf(first, second.copy(startFrame = 1)),
            listOf(first.copy(startFrame = -1)), listOf(second.copy(endFrame = 1)),
            listOf(first.copy(plays = 1)), listOf(second.copy(plays = 100)), listOf(second.copy(endFrame = 1_000_001)),
            List(65) { AnimationCycle(it, it, 2) },
        )) {
            rejectWrite(clip.copy(cycles = bad))
        }
        val many = List(64) { AnimationCycle(999_937 + it, 999_937 + it, 99) }
        write(timeline = clip.copy(cycles = many))
        assertEquals(many, read().timeline?.cycles)
        val limit = clip.copy(first = 0, last = 9997, customRange = true, cycles = listOf(first))
        write(timeline = limit)
        assertEquals(10_000, assertNotNull(read().timeline).playbackCount)
        assertEquals(ProjectIssue.LIMIT, rejectWrite(limit.copy(last = 9998)))
        // A stale narrow interval must not bypass the recalculated automatic range.
        val longTrack = RasterTrack(0, listOf(RasterKeyframe(0)), lastHold = 9999)
        assertEquals(ProjectIssue.LIMIT, rejectWrite(clip.copy(tracks = listOf(longTrack), cycles = listOf(first))))
    }

    @Test fun lastPhysicalRowCanEqualLogicalLimitAndSixDigitTimesAreNotTruncated() {
        val doc = RasterDocument(2, 1, listOf(paper.copy(visible = false)) + List(7) { ink }, 7)
        val track = RasterTrack(7, listOf(RasterKeyframe(100000, tag = 2)))
        write(doc, clip.copy(tracks = listOf(track), foregroundLayer = 7))
        val (project, timeline) = read()
        assertEquals(7, timeline?.foregroundLayer)
        assertTrue(project.syntheticPaper)
        assertEquals(doc, project.document)
        val saved = assertNotNull(timeline).tracks.single()
        assertEquals(track.copy(frames = listOf(RasterKeyframe(100000, "frame_008_100000.png", 2))), saved)
    }

    @Test fun commentBearingArchivesCannotBeReplacedEvenWithACompleteTimeline() {
        write(comment = "Keep attribution")
        val (project, timeline) = read()
        assertFalse(project.editable)
        assertNotNull(timeline)
    }

    private fun rejectWrite(
        timeline: RasterTimeline, doc: RasterDocument = single, existing: Boolean = false,
    ): ProjectIssue {
        val bytes = ByteArrayOutputStream()
        return ZipOutputStream(bytes).use { zip ->
            val issue = assertFailsWith<ProjectFormatException> {
                codec.writeRevpTimelineManifest(zip, doc, metadata, timeline, existing)
            }.issue
            assertEquals(0, bytes.size())
            issue
        }
    }

    @Test fun noPartialManifestForUnsupportedHostsOrUnresolvedAnnotations() {
        rejectWrite(clip.copy(ignoredAnnotations = true))
        rejectWrite(clip, single.copy(layers = listOf(paper)))
        rejectWrite(
            clip, single.copy(layers = listOf(paper.copy(isBackground = false), ink), active = 1), existing = true,
        )
        rejectWrite(clip, single.copy(layers = listOf(ink.copy(node = LayerNode(LayerKind.Group)))))
        rejectWrite(clip.copy(tracks = listOf(clip.tracks.single().copy(layer = 1))))
        rejectWrite(clip.copy(tracks = listOf(RasterTrack(0, listOf(RasterKeyframe(7, tag = 4))))))
    }

    @Test fun budgetValidationCoversAllKeysIncludingThoseOutsideThePlaybackInterval() {
        fun keys(count: Int) = clip.copy(
            tracks = listOf(RasterTrack(0, List(count) { RasterKeyframe(it) })), customRange = true,
        )
        assertEquals(ProjectIssue.LIMIT, rejectWrite(keys(4097)))
        assertEquals(ProjectIssue.LIMIT, rejectWrite(keys(65), single.copy(width = 2048, height = 2048)))
        assertEquals(ProjectIssue.LIMIT, rejectWrite(clip.copy(current = Int.MAX_VALUE)))
        assertEquals(ProjectIssue.LIMIT, rejectWrite(clip.copy(first = 0, last = 10000, customRange = true)))
        val held = RasterTrack(0, listOf(RasterKeyframe(1_000_000)), lastHold = 2)
        assertEquals(ProjectIssue.LIMIT, rejectWrite(clip.copy(tracks = listOf(held))))
        assertEquals(ProjectIssue.LIMIT, rejectWrite(clip.copy(tracks = listOf(held.copy(lastHold = Int.MAX_VALUE)))))
    }

    private fun rewrite(transform: (String, ByteArray) -> ByteArray) {
        val entries = codec.openRevp(file).use { zip ->
            zip.entries().asSequence().associate { it.name to zip.readEntry(it.name) }
        }
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, original) in entries) zip.metadata(name, transform(name, original))
        }
    }

    private fun rejectChange(change: JSONObject.() -> Unit) {
        write()
        rewrite { name, original ->
            if (name == "meta.json") {
                JSONObject(original.decodeToString()).apply(change).toString().encodeToByteArray()
            } else original
        }
        assertFailsWith<ProjectFormatException> { read() }
    }

    @Test fun rejectUnknownFieldsOrMissingDesktopBindingsInsteadOfDroppingThemOnOverwrite() {
        rejectChange { put("future", true) }
        rejectChange { getJSONObject("animation").put("future", true) }
        rejectChange { getJSONObject("animation").remove("desktopCustomRange") }
        rejectChange { getJSONObject("animation").put("desktopCustomRange", "true") }
        rejectChange { getJSONObject("animation").put("playbackEnd", 50) }
        rejectChange { getJSONObject("animation").getJSONObject("lastFrameHolds").remove("1") }
        rejectChange { getJSONObject("animation").getJSONObject("lastFrameHolds").put("0", 1) }
        rejectChange { getJSONObject("animation").getJSONArray("keyframeTags").getJSONObject(0).put("extension", 1) }
        rejectChange { getJSONObject("animation").getJSONArray("keyframeTags").getJSONObject(0).put("time", 12) }
        rejectChange { getJSONArray("layers").getJSONObject(1).remove("onionskin") }
        rejectChange { getJSONArray("layers").getJSONObject(1).put("animated", false) }
        rejectChange { getJSONArray("layers").getJSONObject(0).put("onionskin", true) }
        rejectChange { remove("animation") }
    }
}
