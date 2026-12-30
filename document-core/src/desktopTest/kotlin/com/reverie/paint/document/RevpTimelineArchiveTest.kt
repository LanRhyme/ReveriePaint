// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.AnimationAudioClips
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.AnimationMotionModel
import com.reverie.paint.model.AudioClip
import com.reverie.paint.model.CameraKey
import com.reverie.paint.model.LayerPose
import com.reverie.paint.model.MotionEase
import com.reverie.paint.model.SrtCue
import com.reverie.paint.model.SrtStoryboard
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.*
import org.json.JSONArray
import org.json.JSONObject

class RevpTimelineArchiveTest {
    private val codec = ProjectArchiveCodec(RasterLimits(8192, 16_777_216, 8, 67_108_864, 128), JdkProjectXml)
    private val file = Files.createTempFile("timeline", ".revp").toFile()

    @AfterTest fun cleanup() {
        file.delete()
    }

    // Physical rows include paper, group and mask, while desktop places the group above its child.
    private fun metadata() = JSONObject(
        """
        {
          "version":1,"appName":"ReveriePaint","width":2,"height":1,"colorDepth":8,"colorMode":"RGB",
          "selectedLayerIndex":3,"activeLayerIndex":3,"layerCount":5,
          "layers":[
            {"index":0,"name":"Paper","nodeType":0,"depth":0,"background":true},
            {"index":1,"name":"Folder","nodeType":1,"depth":0,"isGroup":true},
            {"index":2,"name":"Coverage","nodeType":10,"depth":1},
            {"index":3,"name":"Ink","nodeType":0,"depth":1,"animated":true,"keyframes":[0,4],"onionskin":true},
            {"index":4,"name":"Ink","nodeType":0,"depth":0,"visible":false,"animated":true,"keyframes":[2,6]}
          ],
          "animation":{
            "framerate":12,"playbackStart":0,"playbackEnd":100,"currentTime":3,
            "keyframeTags":[{"layer":3,"time":4,"tag":2}],"lastFrameHolds":{"4":3}
          }
        }
        """,
    )

    private val tree = """
        <layers>
          <paintlayer name="Paper" filename="layer_000.png" background="1" locked="1" alpha_locked="1"/>
          <group name="Folder">
            <transparencymask name="Coverage" filename="layer_002.png"/>
            <paintlayer name="Ink" filename="layer_003.png"/>
          </group>
          <paintlayer name="Ink" filename="layer_004.png" visible="0"/>
        </layers>
    """
    private val snapshots = listOf("layer_000.png", "layer_002.png", "layer_003.png", "layer_004.png")
    private val frames = listOf("frame_003_00000.png", "frame_003_00004.png", "frame_004_00002.png", "frame_004_00006.png")
    private fun JSONObject.row(index: Int) = getJSONArray("layers").getJSONObject(index)
    private val JSONObject.animation get() = getJSONObject("animation")
    private val JSONObject.tags get() = animation.getJSONArray("keyframeTags")

    private fun load(
        meta: JSONObject = metadata(), paths: List<String> = frames, xml: String = tree, emptyFrame: String? = null,
        cycleBytes: ByteArray? = null, cameraBytes: ByteArray? = null, markers: Map<String, String> = emptyMap(),
        binary: Map<String, ByteArray> = emptyMap(),
    ): RevpContents {
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.writeMimeType(RasterFormat.REVP.mime)
            zip.metadata("meta.json", meta.toString().encodeToByteArray())
            zip.metadata("layers.xml", xml.encodeToByteArray())
            if (cycleBytes != null) zip.metadata("assets/reverie.anim.cycles", cycleBytes)
            if (cameraBytes != null) zip.metadata("assets/reverie.anim.camera", cameraBytes)
            for ((key, text) in markers) zip.metadata("assets/reverie.anim.$key", text.encodeToByteArray())
            for ((name, bytes) in binary) zip.metadata("assets/$name", bytes)
            // This suite checks manifests and path binding. The platform reader checks the PNG bytes.
            for (path in snapshots + paths) zip.metadata(path, if (path == emptyFrame) byteArrayOf() else byteArrayOf(1))
        }
        return codec.openRevp(file).use { codec.readRevpProject(it) }
    }

    @Test fun androidTracksBindByPhysicalRowIncludingHiddenNamesakesAndGroupMasks() {
        val (project, timeline) = load()
        assertFalse(project.editable)
        assertEquals(listOf("Paper", "Ink", "Folder", "Ink"), project.document.layers.map { it.name })
        assertEquals(1, project.document.active)
        assertEquals("layer_002.png", project.sources[2].maskPath)
        assertFalse(project.document.layers[3].visible)
        val clip = assertNotNull(timeline)
        assertEquals(12, clip.fps)
        assertEquals(0..8, clip.first..clip.last)
        assertEquals(3, clip.current)
        assertEquals(listOf(0, 2, 4, 6), clip.changeTimes())
        val (ink, hidden) = clip.tracks
        assertEquals(RasterTrack(1, listOf(RasterKeyframe(0, frames[0]), RasterKeyframe(4, frames[1], 2)), 1, true), ink)
        assertEquals(RasterTrack(3, listOf(RasterKeyframe(2, frames[2]), RasterKeyframe(6, frames[3])), 3), hidden)
        codec.open(file).use { zip ->
            val error = assertFailsWith<ProjectFormatException> { codec.readManifest(zip, RasterFormat.REVP) }
            assertEquals(ProjectIssue.FEATURES, error.issue)
        }
    }

    @Test fun customRangeDoesNotDiscardHoldSourcesOrTheStoredPlayhead() {
        val meta = metadata()
        meta.animation.put("playbackStart", 3).put("playbackEnd", 5).put("currentTime", 8)
        val timeline = assertNotNull(load(meta).timeline)
        assertEquals(3..5, timeline.first..timeline.last)
        assertEquals(8, timeline.current)
        assertEquals(listOf(3, 4), timeline.changeTimes())
        assertEquals(frames.first(), timeline.tracks.first().frameAt(3)?.path)
        assertFailsWith<ProjectFormatException> { load(meta, frames.dropLast(1)) }
        assertFailsWith<ProjectFormatException> { load(meta, emptyFrame = frames.last()) }
        meta.animation.remove("playbackStart")
        meta.animation.remove("playbackEnd")
        assertEquals(8, load(meta).timeline?.last)
    }

    private fun withAssets(vararg names: String) = metadata().put("assets", JSONArray().apply {
        for (name in names) put("reverie.anim.$name")
    })

    @Test fun androidMarkersBindToGroupsAndSingleKeyHostsWithoutChangingTheirExposure() {
        val meta = withAssets("fg", "cycles", "bg", "camera")
        meta.row(4).put("keyframes", JSONArray("[2]"))
        val paths = frames.dropLast(1)
        val markers = mapOf("bg" to "1", "fg" to "4")
        val result = load(
            meta, paths, cycleBytes = "1,2,2".encodeToByteArray(), cameraBytes = "0,0,0,1,0".encodeToByteArray(),
            markers = markers,
        )
        val layers = result.project.document.layers
        assertTrue(layers[2].node.group && layers[2].node.hasMask)
        assertFalse(layers[3].visible)
        meta.remove("assets")
        val plain = assertNotNull(load(meta, paths).timeline)
        val expected = plain.copy(
            backgroundLayer = 2, foregroundLayer = 3, cycles = listOf(AnimationCycle(1, 2, 2)),
            camera = listOf(CameraKey(0)),
        )
        assertEquals(expected, result.timeline)
    }

    @Test fun realPaperCanBeMarkedButAMaskOrLocalSelectionCannotAliasItsHost() {
        val meta = withAssets("bg", "fg")
        val markers = mapOf("bg" to "0", "fg" to "1")
        for (type in listOf(10, 13)) {
            val xml = if (type == 10) tree else tree.replace("transparencymask", "selectionmask")
            meta.row(2).put("nodeType", type)
            val result = load(meta, xml = xml, markers = markers)
            assertTrue(result.project.document.layers.first().isBackground)
            val timeline = assertNotNull(result.timeline)
            assertEquals(0, timeline.backgroundLayer)
            assertEquals(2, timeline.foregroundLayer)
            assertFailsWith<ProjectFormatException> { load(meta, xml = xml, markers = markers + ("fg" to "2")) }
        }
    }

    @Test fun rejectInvalidMarkerRowsConflictsAndMultiKeyHosts() {
        for (text in listOf(
            "", " ", " 1", "1\n", "-1", "-0", "+1", "01", "1.0", "１", "3", "4", "5", "2147483647", "2147483648",
        )) {
            assertFailsWith<ProjectFormatException>(text) { load(withAssets("bg"), markers = mapOf("bg" to text)) }
        }
        val error = assertFailsWith<ProjectFormatException> {
            load(withAssets("fg"), markers = mapOf("fg" to "0".repeat(11)))
        }
        assertEquals(ProjectIssue.LIMIT, error.issue)
        assertFailsWith<ProjectFormatException> {
            load(withAssets("bg", "fg"), markers = mapOf("bg" to "1", "fg" to "1"))
        }
    }

    @Test fun rejectMissingDuplicateAndOrphanMarkerAssets() {
        val marker = mapOf("bg" to "1")
        assertFailsWith<ProjectFormatException> { load(withAssets("bg")) }
        assertFailsWith<ProjectFormatException> { load(markers = marker) }
        assertFailsWith<ProjectFormatException> { load(withAssets("bg", "bg"), markers = marker) }
        assertFailsWith<ProjectFormatException> { load(withAssets("fg"), markers = marker) }
        val meta = withAssets("bg")
        for (row in 3..4) meta.row(row).put("animated", false).put("keyframes", JSONArray())
        meta.animation.put("keyframeTags", JSONArray()).put("lastFrameHolds", JSONObject())
        assertFailsWith<ProjectFormatException> { load(meta, emptyList(), markers = marker) }
        meta.remove("animation")
        assertFailsWith<ProjectFormatException> { load(meta, emptyList(), markers = marker) }
    }

    private val script = "storyboard.srt"
    private val captions = listOf(SrtCue(1000, 1500, "Before\ncut"), SrtCue(3000, 3250, "After"))
    private val scriptFiles = mapOf(
        "$script.track" to "3", "$script.frames" to "0,4", "$script.layout" to "single-frame",
        "$script.fps" to "24", script to SrtStoryboard.encode(captions).decodeToString(),
    )

    private fun readScript(files: Map<String, String>, namedTracks: Int = 0): RasterTimeline {
        val meta = withAssets(*files.keys.toTypedArray())
        var xml = tree
        repeat(namedTracks) { index ->
            val name = if (index == 0) "SRT storyboard 1" else "SRT 分镜"
            meta.row(index + 3).put("name", name)
            xml = xml.replaceFirst("name=\"Ink\"", "name=\"$name\"")
        }
        return assertNotNull(load(meta, xml = xml, markers = files).timeline)
    }

    @Test fun scriptUsesPhysicalTrackEvenWithNestedMasksAndHiddenNamesakes() {
        val original = assertNotNull(load().timeline)
        val timeline = readScript(scriptFiles)
        val board = RasterStoryboard(captions, listOf(0, 4), 24, 1, true)
        assertEquals(original.copy(storyboard = board), timeline)
        assertEquals(listOf(4, 5), board.shots(timeline).map { it.endExclusive })
        val hidden = readScript(scriptFiles + ("$script.track" to "4"))
        val moved = assertNotNull(hidden.storyboard)
        assertEquals(board.copy(layer = 3, frames = listOf(2, 6)), moved)
        assertEquals(listOf(6, 9), moved.shots(hidden).map { it.endExclusive })
        codec.open(file).use { zip ->
            assertFailsWith<ProjectFormatException> { codec.readManifest(zip, RasterFormat.REVP) }
        }
    }

    @Test fun legacyScriptCanOmitBindingsButNeverGuessesBetweenMatchingTracks() {
        val files = scriptFiles - "$script.track" - "$script.frames" - "$script.fps"
        for (count in 0..2) {
            val timeline = readScript(files, count)
            val board = assertNotNull(timeline.storyboard)
            assertEquals(12, board.fps)
            assertEquals(captions, board.cues)
            if (count == 1) {
                assertEquals(1, board.layer)
                assertEquals(listOf(0, 4), board.frames)
            } else {
                assertNull(board.layer)
                assertTrue(board.frames.isEmpty() && board.shots(timeline).isEmpty())
            }
        }
        val old = readScript(files - "$script.layout")
        val timed = assertNotNull(old.storyboard)
        assertFalse(timed.singleFrame)
        assertNull(timed.layer)
        assertEquals(listOf(12, 36), timed.shots(old).map { it.start })
    }

    @Test fun staleTrackDoesNotBindAnotherLayerOrLoseHiddenCaptionText() {
        for (row in listOf("-1", "0", "1", "2", "99")) {
            val files = scriptFiles + mapOf("$script.track" to row, "$script.frames" to "0,-1")
            val timeline = readScript(files, namedTracks = 1)
            val board = assertNotNull(timeline.storyboard)
            assertNull(board.layer)
            assertEquals(captions, board.cues)
            assertEquals(listOf(0, -1), board.frames)
            assertEquals(listOf(0), board.visibleIndices)
            assertTrue(board.shots(timeline).isEmpty())
        }
    }

    @Test fun rejectOrphanDuplicatedMissingAndUndeclaredScriptResources() {
        for (suffix in listOf("fps", "frames", "layout", "track")) {
            val key = "$script.$suffix"
            assertFailsWith<ProjectFormatException> { readScript(mapOf(key to scriptFiles.getValue(key))) }
            assertFailsWith<ProjectFormatException> {
                load(withAssets(*scriptFiles.keys.toTypedArray()), markers = scriptFiles - key)
            }
            assertFailsWith<ProjectFormatException> {
                load(withAssets(script), markers = scriptFiles.filterKeys { it == script || it == key })
            }
        }
        assertFailsWith<ProjectFormatException> { load(withAssets(script, script), markers = scriptFiles) }
        assertFailsWith<ProjectFormatException> { readScript(scriptFiles + ("$script.future" to "data")) }
        assertFailsWith<ProjectFormatException> { readScript(scriptFiles - "$script.layout") }
    }

    @Test fun rejectMalformedScriptRowsBeforeAnyCaptionCanBeReassigned() {
        for (value in listOf("0,,4", "0,4,", "0", "4,0", "0,0", "0,-2", "0,04", "0,+4", "0,1000001")) {
            assertFailsWith<ProjectFormatException>(value) { readScript(scriptFiles + ("$script.frames" to value)) }
        }
        for ((key, value) in listOf(
            script to "plain text", script to SrtStoryboard.encode(captions.reversed()).decodeToString(),
            "$script.layout" to "other", "$script.track" to "-2", "$script.track" to "03",
            "$script.fps" to "0", "$script.fps" to "241", "$script.fps" to "12\n",
        )) {
            assertFailsWith<ProjectFormatException>(value) { readScript(scriptFiles + (key to value)) }
        }
        val count = SrtStoryboard.MAX_CUES + 1
        for ((key, value) in listOf(
            script to "x".repeat(SrtStoryboard.MAX_BYTES + 1),
            "$script.frames" to List(count) { "-1" }.joinToString(","),
        )) {
            val error = assertFailsWith<ProjectFormatException> { readScript(scriptFiles + (key to value)) }
            assertEquals(ProjectIssue.LIMIT, error.issue)
        }
    }

    private val folderId = "{6A5AABFF-9E06-4F58-BBF2-CC9381B115C6}"
    private val childId = "080e016d-fdf8-46a3-ac2a-c635656afdcd"
    private val motionTree = tree.replace("<group ", "<group uuid=\"$folderId\" ")
        .replace("filename=\"layer_003.png\"", "filename=\"layer_003.png\" uuid=\"$childId\"")
    private val folderTrack = "reverie.anim.motion.$folderId"
    private val childTrack = "reverie.anim.motion.$childId"
    private val anchor = LayerPose(1, px = 15f, py = 16f, angle = 720f, ease = MotionEase.CUSTOM)
    private val folderKeys = listOf(anchor, anchor.copy(frame = 9, tx = 7f))
    private val childKeys = listOf(anchor.copy(frame = 3, ease = MotionEase.IN))

    @Test fun androidMotionUsesExactTreeIdsAcrossGroupsMasksHiddenNamesakesAndLegacyAudio() {
        val data = mapOf(
            folderTrack to AnimationMotionModel.encode(folderKeys),
            childTrack to AnimationMotionModel.encode(childKeys),
            "audio.wav" to silentAudio(),
            "reverie.anim.camera" to "0,0,0,1,0".encodeToByteArray(),
        )
        val meta = metadata().put("assets", JSONArray(data.keys.toList()))
        val (project, loaded) = load(meta, xml = motionTree, binary = data)
        val timeline = assertNotNull(loaded)
        assertEquals(childId, project.document.layers[1].uuid)
        assertEquals(folderId, project.document.layers[2].uuid)
        assertEquals(mapOf(1 to childKeys, 2 to folderKeys), timeline.motion)
        assertEquals(AudioClip("audio.wav", 0, 48), timeline.audio.single().clip)
        assertEquals(listOf(CameraKey(0)), timeline.camera)
        assertEquals(0..9, timeline.first..timeline.last)
        assertEquals(7f, timeline.motionAt(2, 9)?.tx)
        assertNull(timeline.motionAt(3, 3))
        assertFailsWith<ProjectFormatException> {
            codec.open(file).use { codec.readManifest(it, RasterFormat.REVP) }
        }
    }

    @Test fun remainingMotionOnAStaticGroupSurvivesLossOfTheLastRasterChannel() {
        val meta = withAssets("motion.$folderId")
        for (index in listOf(3, 4)) {
            for (field in listOf("animated", "keyframes", "onionskin")) meta.row(index).remove(field)
        }
        meta.animation.remove("keyframeTags")
        meta.animation.remove("lastFrameHolds")
        val data = mapOf(folderTrack to AnimationMotionModel.encode(folderKeys))
        val timeline = assertNotNull(load(meta, paths = emptyList(), xml = motionTree, binary = data).timeline)
        assertTrue(timeline.tracks.isEmpty())
        assertEquals(folderKeys, timeline.motion[2])
        assertEquals(0..9, timeline.first..timeline.last)
        meta.animation.put("playbackStart", 4).put("playbackEnd", 7)
        val limited = assertNotNull(load(meta, paths = emptyList(), xml = motionTree, binary = data).timeline)
        assertEquals(4..7, limited.first..limited.last)
        assertEquals(folderKeys, limited.motion[2])
    }

    @Test fun danglingAmbiguousAndReservedMotionIdsNeverFallBackToARowOrName() {
        val bytes = AnimationMotionModel.encode(folderKeys)
        fun reject(
            xml: String = motionTree, id: String = folderId, names: List<String> = listOf("reverie.anim.motion.$id"),
        ) {
            val meta = metadata().put("assets", JSONArray(names))
            val data = names.associateWith { bytes }
            assertFailsWith<ProjectFormatException> { load(meta, xml = xml, binary = data) }
        }
        reject(xml = tree)
        reject(id = folderId.lowercase())
        reject(id = folderId.removeSurrounding("{", "}"))
        reject(id = PAPER_UUID)
        reject(id = "../bad")
        reject(id = "missing.wav")
        reject(xml = motionTree.replace(childId, folderId.lowercase()))
        reject(xml = tree.replace("name=\"Paper\"", "name=\"Paper\" uuid=\"$folderId\""))
        reject(xml = tree.replace("name=\"Coverage\"", "name=\"Coverage\" uuid=\"$folderId\""))
        reject(names = listOf(folderTrack, folderTrack))
        reject(names = listOf(folderTrack, folderTrack.lowercase()))
        val conflict = withAssets("motion.$folderId")
        conflict.row(1).put("uuid", childId)
        assertFailsWith<ProjectFormatException> {
            load(conflict, xml = motionTree, binary = mapOf(folderTrack to bytes))
        }
    }

    @Test fun motionRecordsMustBeDeclaredCompleteBoundedAndOrdered() {
        val bytes = AnimationMotionModel.encode(folderKeys)
        val meta = withAssets("motion.$folderId")
        assertFailsWith<ProjectFormatException> { load(meta, xml = motionTree) }
        assertFailsWith<ProjectFormatException> { load(xml = motionTree, binary = mapOf(folderTrack to bytes)) }
        for (invalid in listOf(
            byteArrayOf(), bytes.copyOf(bytes.size - 1), bytes.copyOf().apply { this[0] = 3 },
            AnimationMotionModel.encode(folderKeys.reversed()), AnimationMotionModel.encode(listOf(anchor, anchor)),
            AnimationMotionModel.encode(listOf(anchor.copy(tx = Float.POSITIVE_INFINITY))),
            ByteArray(AnimationMotionModel.MAX_BYTES + 1),
        )) {
            assertFailsWith<ProjectFormatException> {
                load(meta, xml = motionTree, binary = mapOf(folderTrack to invalid))
            }
        }
    }

    private val soundName = "audio_1729876543210.x-wav"
    private val rawAudio = mapOf(soundName to silentAudio())

    private fun audioTimeline(
        media: Map<String, ByteArray> = rawAudio, table: ByteArray? = null, names: List<String>? = null,
    ): RasterTimeline {
        val assets = if (table == null) media else media + (AnimationAudioClips.ASSET to table)
        val meta = metadata().put("assets", JSONArray(names ?: assets.keys.toList()))
        return assertNotNull(load(meta, binary = assets).timeline)
    }

    @Test fun androidAudioKeepsTimingMetadataAndBytesIndependentOfLayerRowsAndPlaybackLength() {
        val original = assertNotNull(load().timeline)
        val clips = listOf(AudioClip("歌声.BIN", 8, 12, 16, 4, true, .25f), AudioClip(soundName, 0, 10))
        val timeline = audioTimeline(rawAudio + ("歌声.BIN" to silentAudio()), AnimationAudioClips.encode(clips))
        assertEquals(original, timeline.copy(audio = emptyList()))
        assertEquals(clips, timeline.audio.map { it.clip })
        assertContentEquals(silentAudio(), timeline.audio.first().source.copyBytes())
        assertSame(timeline.audio.first().source, timeline.audio.last().source)
        codec.open(file).use { zip ->
            assertFailsWith<ProjectFormatException> { codec.readManifest(zip, RasterFormat.REVP) }
        }
    }

    @Test fun byteOnlyLegacyMediaGetsFourSecondsAndThreeColumnsGiveExactFrameLengths() {
        val legacy = audioTimeline().audio.single()
        assertEquals(AudioClip(soundName, 0, 48), legacy.clip)
        val explicit = audioTimeline(table = "$soundName\t7\t91".encodeToByteArray()).audio.single()
        assertEquals(AudioClip(soundName, 7, 91), explicit.clip)
        assertEquals(legacy.source, explicit.source)
        assertTrue(audioTimeline(emptyMap(), "\n".encodeToByteArray()).audio.isEmpty())
    }

    @Test fun badAudioMetadataCannotBeClampedOrSilentlySkipped() {
        for (raw in listOf(
            "", "\n", "other.wav\t0\t1", "$soundName\t0", "$soundName\t-1\t2", "$soundName\t0\t0",
            "$soundName\t0\t1\t4", "$soundName\t1\t2\t3\t2\t0\t1", "$soundName\t1\t2\t3\t0\t2\t1",
            "$soundName\t1\t2\t3\t0\t0\tNaN", "$soundName\t1\t2\t3\t0\t0\tInfinity",
            "$soundName\t1\t2\t3\t0\t0\t-0.1", "$soundName\t1\t2\t3\t0\t0\t1.1",
            "$soundName\t0\t1\t2\t0\t0\t1e-999", "$soundName\t2147483647\t99",
            "$soundName\t0\t1\t2\t0\t0\t1\tignored", "$soundName\t0\t1\n$soundName\t2\t3",
        )) {
            assertFailsWith<ProjectFormatException>(raw) { audioTimeline(table = raw.encodeToByteArray()) }
        }
        assertFailsWith<ProjectFormatException> { audioTimeline(table = byteArrayOf(-61, 40)) }
        val tooLarge = ByteArray(8192) { 32 }
        assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> {
            audioTimeline(table = tooLarge)
        }.issue)
    }

    @Test fun rejectMissingDuplicateUndeclaredAndNamespaceCollidingAudioAssets() {
        val table = "$soundName\t0\t8".encodeToByteArray()
        assertFailsWith<ProjectFormatException> { audioTimeline(emptyMap(), table) }
        assertFailsWith<ProjectFormatException> { audioTimeline(names = emptyList()) }
        assertFailsWith<ProjectFormatException> { audioTimeline(names = listOf(soundName, soundName)) }
        assertFailsWith<ProjectFormatException> { audioTimeline(names = listOf(soundName, "missing.wav")) }
        assertFailsWith<ProjectFormatException> { audioTimeline(rawAudio + ("second.wav" to silentAudio()), table) }
        assertFailsWith<ProjectFormatException> { audioTimeline(rawAudio + (soundName.uppercase() to silentAudio())) }
        for (name in listOf(
            "reverie.anim.plugin.voice.wav", "REVERIE.ANIM.camera", "patterns/wash.wav", "../voice.wav",
            "a\\b.wav", "image.png", "a\tb.wav", "voice.mp3",
        )) assertFailsWith<ProjectFormatException>(name) { audioTimeline(mapOf(name to silentAudio())) }
        assertFailsWith<ProjectFormatException> { audioTimeline(mapOf("voice.wav" to byteArrayOf(1, 2, 3))) }
        val tooMany = (0..MAX_AUDIO_CLIPS).associate { "$it.wav" to silentAudio() }
        assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> { audioTimeline(tooMany) }.issue)
    }

    @Test fun audioBudgetsApplyBeforeInflationAndCrcIsCheckedEvenForMutedSources() {
        val clips = List(3) { AudioClip("test$it.wav", 0, 1, muted = true) }
        audioTimeline(clips.associate { it.name to silentAudio() }, AnimationAudioClips.encode(clips))
        // Override only the declared audio sizes so testing a 64 MiB ceiling needs no large buffers.
        fun reject(change: ZipEntry.() -> Unit): ProjectIssue {
            val archive = object : ZipFile(file) {
                override fun getEntry(name: String): ZipEntry? =
                    super.getEntry(name)?.also { if (name.endsWith(".wav")) it.change() }
            }
            return archive.use {
                assertFailsWith<ProjectFormatException> { codec.readRevpProject(it) }.issue
            }
        }
        assertEquals(ProjectIssue.LIMIT, reject { size = MAX_AUDIO_SOURCE_BYTES + 1L })
        assertEquals(ProjectIssue.LIMIT, reject { size = MAX_AUDIO_SOURCE_BYTES.toLong() })
        assertEquals(ProjectIssue.LIMIT, reject { compressedSize = Long.MAX_VALUE })
        assertEquals(ProjectIssue.DAMAGED, reject { crc = crc xor 1L })
    }

    private fun withCamera() = withAssets("camera")

    @Test fun androidCameraUsesDocumentTimesWithoutChangingRasterBindingsOrExposureLength() {
        val camera = "0,0,0,1,0;8,1.6e1,-8.0,2,720;1000000,0.0002,-1.0E-5,0.5,-180".encodeToByteArray()
        val plain = assertNotNull(load().timeline)
        val result = load(withCamera(), cameraBytes = camera)
        assertFalse(result.project.editable)
        val keys = listOf(
            CameraKey(0), CameraKey(8, 16f, -8f, 2f, 720f), CameraKey(1_000_000, .0002f, -1e-5f, .5f, -180f),
        )
        val timeline = assertNotNull(result.timeline)
        assertEquals(plain.copy(camera = keys), timeline)
        assertEquals(CameraKey(4, 8f, -4f, 1.5f, 360f), timeline.cameraAt(4))
        codec.open(file).use { zip ->
            assertFailsWith<ProjectFormatException> { codec.readManifest(zip, RasterFormat.REVP) }
        }
        for (names in listOf(
            JSONArray().put("reverie.anim.camera").put("reverie.anim.cycles"),
            JSONArray().put("reverie.anim.cycles").put("reverie.anim.camera"),
        )) {
            val meta = metadata().put("assets", names)
            val both = load(meta, cycleBytes = "1,2,2".encodeToByteArray(), cameraBytes = camera)
            assertEquals(timeline.copy(cycles = listOf(AnimationCycle(1, 2, 2))), both.timeline)
        }
    }

    @Test fun eachCameraAssetNeedsOneDeclarationAndARealPaintChannel() {
        val bytes = "0,0,0,1,0".encodeToByteArray()
        assertFailsWith<ProjectFormatException> { load(withCamera()) }
        assertFailsWith<ProjectFormatException> { load(cameraBytes = bytes) }
        assertFailsWith<ProjectFormatException> { load(withCamera(), frames + "assets/unknown", cameraBytes = bytes) }
        for (name in listOf("reverie.anim.camera", "reverie.anim.plugin.x", "audio.wav", "../camera", "")) {
            val meta = withCamera()
            meta.getJSONArray("assets").put(name)
            assertFailsWith<ProjectFormatException>(name) { load(meta, cameraBytes = bytes) }
        }
        val noTrack = withCamera()
        for (row in 3..4) noTrack.row(row).put("animated", false).put("keyframes", JSONArray())
        noTrack.animation.put("keyframeTags", JSONArray()).put("lastFrameHolds", JSONObject())
        assertFailsWith<ProjectFormatException> { load(noTrack, emptyList(), cameraBytes = bytes) }
        val noHeader = withCamera().apply { remove("animation") }
        assertFailsWith<ProjectFormatException> { load(noHeader, cameraBytes = bytes) }
    }

    @Test fun damagedCameraRowsCannotBeRepairedIntoADifferentShot() {
        for (text in listOf(
            "", ";", "1,1,1,1", "0,0,0,1,0;", "0,0,0,1,0,1", "-1,0,0,1,0", "1.0,0,0,1,0", " 0,0,0,1,0",
            "0,0,0,1,0;bad", "0,0,0,1,0;0,1,1,1,1", "1,0,0,1,0;0,0,0,1,0",
            "0,1e-999,1,1,0", "0,NaN,0,1,0", "0,0,-Infinity,1,0", "0,0,0,NaN,0", "0,0,0,1,Infinity",
            "0,1f,0,1,0", "0,0,0x1p1,1,0", "0,0,0,0.05,0", "0,0,0,20.01,0", "0,0,0,-1,0",
            "0,1000001,0,1,0", "0,0,-1000001,1,0", "0,0,0,1,1000001", "0,0,0,1,0\n",
        )) {
            assertFailsWith<ProjectFormatException>(text) {
                load(withCamera(), cameraBytes = text.encodeToByteArray())
            }
        }
        assertFailsWith<ProjectFormatException> { load(withCamera(), cameraBytes = byteArrayOf(-1)) }
    }

    @Test fun projectReaderRejectsExcessKeysAndExpansionBeforePreview() {
        for (text in listOf(
            "1000001,0,0,1,0", "0,0,0,1,0".repeat(4000), (0..256).joinToString(";") { "$it,0,0,1,0" },
        )) {
            val error = assertFailsWith<ProjectFormatException> {
                load(withCamera(), cameraBytes = text.encodeToByteArray())
            }
            assertEquals(ProjectIssue.LIMIT, error.issue)
        }
    }

    private fun withCycles() = withAssets("cycles")

    @Test fun androidCyclesRepeatOnlyClippedExposuresButKeepTheirOriginalEndpoints() {
        val meta = withCycles()
        meta.animation.put("playbackStart", 3).put("playbackEnd", 5)
        val (project, timeline) = load(meta, cycleBytes = "0,3,2;5,6,3;100,102,2".encodeToByteArray())
        assertFalse(project.editable)
        val clip = assertNotNull(timeline)
        assertEquals(listOf(AnimationCycle(0, 3, 2), AnimationCycle(5, 6, 3), AnimationCycle(100, 102, 2)), clip.cycles)
        assertEquals(6, clip.playbackCount)
        assertContentEquals(intArrayOf(3, 3, 4, 5, 5, 5), clip.playbackTimes())
        assertEquals(listOf(3, 4), clip.changeTimes())
        codec.open(file).use { zip ->
            assertFailsWith<ProjectFormatException> { codec.readManifest(zip, RasterFormat.REVP) }
        }
    }

    @Test fun acceptOnlyDeclaredCycleAssetBoundToARealTimeline() {
        val bytes = "1,2,3".encodeToByteArray()
        val empty = metadata().put("assets", JSONArray())
        assertEquals(emptyList(), assertNotNull(load(empty).timeline).cycles)
        assertFailsWith<ProjectFormatException> { load(withCycles()) }
        assertFailsWith<ProjectFormatException> { load(cycleBytes = bytes) }
        assertFailsWith<ProjectFormatException> { load(withCycles(), frames + "assets/audio.wav", cycleBytes = bytes) }
        for (extra in listOf("reverie.anim.cycles", "audio.wav")) {
            val meta = withCycles()
            meta.getJSONArray("assets").put(extra)
            assertFailsWith<ProjectFormatException> { load(meta, cycleBytes = bytes) }
        }
        val meta = withCycles()
        for (row in 3..4) meta.row(row).put("animated", false).put("keyframes", JSONArray())
        meta.animation.put("keyframeTags", JSONArray()).put("lastFrameHolds", JSONObject())
        assertFailsWith<ProjectFormatException> { load(meta, emptyList(), cycleBytes = bytes) }
        meta.remove("animation")
        assertFailsWith<ProjectFormatException> { load(meta, emptyList(), cycleBytes = bytes) }
    }

    @Test fun rejectRepairsTruncationAndOversizeCycleExpansions() {
        for (text in listOf(
            "", "-1,1,3", "1,0,2", "1,1,1", "1,2,100", "1,1,3;bad", "1,2,3;2,3,4", "2,3,4;0,1,2",
            "1,2,3;", "1,2,3\n", "1,2, 3", "0,1000001,2", "0,2147483647,3", "0,0,2".repeat(300),
            (0..64).joinToString(";") { "$it,$it,2" },
        )) {
            assertFailsWith<ProjectFormatException>(text) { load(withCycles(), cycleBytes = text.encodeToByteArray()) }
        }
        assertFailsWith<ProjectFormatException> { load(withCycles(), cycleBytes = byteArrayOf(-1)) }
        val meta = withCycles()
        meta.animation.put("playbackEnd", 9999)
        val error = assertFailsWith<ProjectFormatException> { load(meta, cycleBytes = "0,0,2".encodeToByteArray()) }
        assertEquals(ProjectIssue.LIMIT, error.issue)
    }

    @Test fun staticReaderAndAnimationReaderAgreeOnStaticProjects() {
        val meta = metadata()
        for (row in 3..4) meta.row(row).put("animated", false).put("keyframes", JSONArray())
        meta.animation.put("keyframeTags", JSONArray()).put("lastFrameHolds", JSONObject())
        val contents = load(meta, emptyList())
        assertNull(contents.timeline)
        codec.open(file).use { assertEquals(contents.project, codec.readManifest(it, RasterFormat.REVP)) }
        assertFailsWith<ProjectFormatException> { load(meta) }

        val document = RasterDocument(2, 1, listOf(RasterLayer("Ink", true, 255)), 0)
        ZipOutputStream(file.outputStream()).use { zip ->
            codec.writeManifest(zip, RasterFormat.REVP, document, createdTime = 1L)
            zip.metadata("layer_000.png", byteArrayOf(1))
            zip.metadata("layer_001.png", byteArrayOf(1))
        }
        val desktop = codec.openRevp(file).use { codec.readRevpProject(it) }
        assertNull(desktop.timeline)
        assertTrue(desktop.project.editable)
        assertEquals(document, desktop.project.document)
    }

    private fun reject(change: JSONObject.() -> Unit): ProjectIssue =
        assertFailsWith<ProjectFormatException> { load(metadata().apply(change)) }.issue

    @Test fun rejectBadChannelTargetsAndUnsupportedProjectsBeforeReadingSnapshots() {
        for (i in 0..2) {
            val issue = reject { row(i).put("animated", true).put("keyframes", JSONArray("[0]")) }
            assertEquals(ProjectIssue.FEATURES, issue)
        }
        reject { put("assets", JSONArray("[{}]")) }
        reject { put("infiniteCanvas", true) }
        reject { put("isCollab", true) }
        reject { row(3).put("isStrokeLayer", true) }
        reject { put("appName", "Other") }
        reject { remove("animation") }
        reject { row(3).put("animated", false) }
        reject { row(3).remove("keyframes") }
        reject { row(3).put("keyframes", JSONArray()) }
        reject { row(3).put("onionskin", 1) }
        assertFailsWith<ProjectFormatException> {
            load(xml = tree.replace("filename=\"layer_003.png\"", "filename=\"layer_003.png\" vector_ink=\"1\""))
        }
    }

    @Test fun rejectUnsortedTimesCoercedTypesOrBrokenTagAndHoldReferences() {
        for (times in listOf("[4,0]", "[0,4,4]", "[-1,4]", "[0.5,4]", """["0",4]""", "[true,4]", "[null,4]")) {
            reject { row(3).put("keyframes", JSONArray(times)) }
        }
        for (fps in listOf(0, 241, "24", 23.5)) reject { animation.put("framerate", fps) }
        reject { animation.put("playbackStart", 101) }
        reject { animation.put("currentTime", -1) }
        reject { tags.put(tags.getJSONObject(0)) }
        reject { tags.getJSONObject(0).put("layer", -1) }
        reject { tags.getJSONObject(0).put("layer", 8) }
        reject { tags.getJSONObject(0).put("tag", 4) }
        reject { animation.put("keyframeTags", JSONObject()) }
        reject { animation.put("lastFrameHolds", JSONArray()) }
        for (key in listOf("-1", "04", "+4", "8")) reject { animation.put("lastFrameHolds", JSONObject().put(key, 2)) }
        for (hold in listOf(0, -3, 1.5, "3")) reject { animation.put("lastFrameHolds", JSONObject().put("4", hold)) }
    }

    @Test fun onlyReadOnlyPreviewCanIgnoreOrphanAnnotationsFromDeletedKeys() {
        val meta = metadata()
        meta.tags.getJSONObject(0).put("time", 3)
        meta.animation.getJSONObject("lastFrameHolds").put("5", 4)
        val timeline = assertNotNull(load(meta).timeline)
        assertTrue(timeline.ignoredAnnotations)
        assertEquals(8, timeline.last)
        assertTrue(timeline.tracks.flatMap { it.frames }.all { it.tag == 0 })
        codec.open(file).use { zip ->
            assertFailsWith<ProjectFormatException> { codec.readManifest(zip, RasterFormat.REVP) }
        }
    }

    @Test fun rejectMissingWrongOrUndeclaredFrames() {
        assertFailsWith<ProjectFormatException> { load(paths = frames.drop(1)) }
        assertFailsWith<ProjectFormatException> { load(paths = frames.drop(1) + "frame_001_00000.png") }
        for (extra in listOf("frame_003_00001.png", "../frame_003_00000.png", "frame_004_00006.tiles")) {
            assertFailsWith<ProjectFormatException> { load(paths = frames + extra) }
        }
    }

    @Test fun expandedEntryBudgetIsRestrictedToRealKeysAndHonorsPixelAndTimeLimits() {
        fun times(count: Int) = JSONArray().apply { repeat(count) { put(it) } }
        val meta = metadata()
        meta.row(3).put("keyframes", times(120))
        val many = List(120) { "frame_003_" + it.toString().padStart(5, '0') + ".png" }
        assertEquals(119, load(meta, many + frames.takeLast(2)).timeline?.last)
        assertFailsWith<ProjectFormatException> { codec.open(file).close() }
        assertEquals(ProjectIssue.LIMIT, reject { row(3).put("keyframes", times(4095)) })
        assertEquals(ProjectIssue.LIMIT, reject {
            put("width", 2048).put("height", 2048)
            row(3).put("keyframes", times(100))
        })
        assertEquals(ProjectIssue.LIMIT, reject { row(3).put("keyframes", JSONArray("[0,4,2147483647]")) })
        assertEquals(ProjectIssue.LIMIT, reject { animation.put("playbackEnd", 10000) })
        assertEquals(ProjectIssue.LIMIT, reject { animation.getJSONObject("lastFrameHolds").put("4", 9999) })
    }
}
