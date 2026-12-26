package app.truecut

import app.truecut.edit.Area
import app.truecut.edit.Caption
import app.truecut.edit.Clip
import app.truecut.edit.CodecChoice
import app.truecut.edit.Fidelity
import app.truecut.edit.Frame
import app.truecut.edit.H264
import app.truecut.edit.H265
import app.truecut.edit.MediaFacts
import app.truecut.edit.Music
import app.truecut.edit.Project
import app.truecut.edit.SoundFacts
import app.truecut.edit.Tone
import app.truecut.edit.VideoFacts
import app.truecut.edit.Way
import app.truecut.edit.clampCaption
import app.truecut.edit.colorMatrix
import app.truecut.edit.cropTo
import app.truecut.edit.differences
import app.truecut.edit.dragCrop
import app.truecut.edit.fit
import app.truecut.edit.fpsLabel
import app.truecut.edit.nearestKeyframe
import app.truecut.edit.plan
import app.truecut.edit.thinTo
import app.truecut.edit.Anim
import app.truecut.edit.Filter
import app.truecut.edit.Motion
import app.truecut.edit.Overlay
import app.truecut.edit.Pose
import app.truecut.edit.Transition
import app.truecut.edit.fade
import app.truecut.edit.lookMatrix
import app.truecut.edit.pose
import app.truecut.edit.rows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val S = 1_000_000L

class PlanTest {
    private fun video(w: Int = 1440, h: Int = 3200, rotation: Int = 0, fps: Float = 120f, rate: Int = 40_000_000, mime: String = H264, hdr: Boolean = false, key: String = "a") =
        VideoFacts(w, h, rotation, fps, rate, mime, hdr, key, true, LongArray(11) { it * S })
    private val aac = SoundFacts("audio/mp4a-latm", 48000, 2, 192_000, "s", true)
    private val files = mutableMapOf(
        "a" to MediaFacts(10 * S, 50_000_000, video(), aac),
        "b" to MediaFacts(10 * S, 50_000_000, video(), aac),
        "cam" to MediaFacts(10 * S, 50_000_000, video(3840, 2160, 90, 30f, 50_000_000, H265, key = "cam"), aac),
        "hdr" to MediaFacts(10 * S, 50_000_000, video(3840, 2160, 90, 60f, 60_000_000, H265, true, "hdr"), aac),
        "mute" to MediaFacts(10 * S, 50_000_000, video(), null),
    )
    private fun project(vararg clips: Clip) = Project(1, "x", clips = clips.toList())
    private fun clip(uri: String = "a", start: Long = 0, end: Long = 10 * S, id: Long = 1) = Clip(id, uri, start, end)
    private fun planOf(p: Project, codec: CodecChoice = CodecChoice.SAME, f: Fidelity = Fidelity.HIGH) = plan(p, codec, f, files::get)

    @Test fun cutsAndJoinsAreCopied() {
        val r = planOf(project(clip(start = 2 * S, end = 5_300_000), clip("b", 0, 3 * S, 2)))
        assertEquals(Way.COPY, r.picture)
        assertEquals(Way.COPY, r.sound)
        assertEquals(1440 to 3200, r.width to r.height)
        assertEquals(120f, r.fps)
    }

    @Test fun aStartBetweenCopyPointsNeedsEncoding() {
        val r = planOf(project(clip(start = 2_400_000)))
        assertEquals(Way.ENCODE, r.picture)
        assertEquals(listOf("The start is between two copy points"), r.pictureReasons)
        assertEquals(Way.COPY, r.sound)
        assertEquals(H264, r.mimes[0])
        assertEquals(60_000_000, r.bitrate)
    }

    @Test fun eachEditThatChangesThePictureSaysSo() {
        fun why(change: (Clip) -> Clip) = planOf(project(change(clip()))).pictureReasons
        assertEquals(listOf("Crop"), why { it.copy(crop = Area(0f, 0f, .5f, 1f)) })
        assertEquals(listOf("Mirroring"), why { it.copy(mirror = true) })
        assertEquals(listOf("Colours"), why { it.copy(tone = Tone(.1f)) })
        assertEquals(listOf("Faster speed"), why { it.copy(speed = 2f) })
        assertTrue(why { it.copy(turns = 1, volume = .5f, speed = .5f) }.isEmpty())
        assertEquals(listOf("Text"), planOf(project(clip()).copy(captions = listOf(Caption(5, "Hi", 0, S)))).pictureReasons)
        assertEquals(listOf("The clips have different formats", "The clips are turned differently"), planOf(project(clip(), clip("cam", id = 2))).pictureReasons)
    }

    @Test fun turningIsOnlyANoteInTheFile() {
        val r = planOf(project(clip("cam").copy(turns = 1)))
        assertEquals(Way.COPY, r.picture)
        assertEquals(180, r.rotation)
        assertEquals(3840 to 2160, r.width to r.height)
    }

    @Test fun soundIsDecidedOnItsOwn() {
        val music = project(clip()).copy(sounds = listOf(Music("m", "m", 5 * S)))
        assertEquals(Way.COPY to Way.ENCODE, planOf(music).let { it.picture to it.sound })
        assertEquals(Way.NONE, planOf(project(clip().copy(volume = 0f))).sound)
        assertEquals(Way.ENCODE, planOf(project(clip(), clip("mute", id = 2))).sound)
        assertEquals(Way.NONE, planOf(project(clip("mute"))).sound)
    }

    @Test fun theLargestClipAndTheHighestRateWin() {
        val r = planOf(project(clip(), clip("cam", id = 2)))
        assertEquals(2160 to 3840, r.width to r.height)
        assertEquals(120f, r.fps)
        // The H.265 clip needs 50 Mbit/s, in H.264 that is 75, and with the reserve for high quality 112.
        assertEquals(112_500_000, r.bitrate)
        assertEquals(75_000_000, planOf(project(clip("cam", 500_000))).bitrate)
    }

    @Test fun hdrIsNeverPutIntoH264() = assertEquals(listOf(H265), planOf(project(clip("hdr").copy(mirror = true)), CodecChoice.H264).mimes)

    @Test fun mixedHdrBecomesNormalColours() {
        val r = planOf(project(clip("hdr"), clip(id = 2)))
        assertEquals(false to true, r.hdr to r.flatten)
        assertEquals(true to false, planOf(project(clip("hdr"), clip("hdr", id = 2))).let { it.hdr to it.flatten })
    }

    @Test fun theFrameKeepsEveryPixelItCan() {
        fun size(uri: String, f: Frame) = planOf(project(clip(uri)).copy(frame = f)).let { Triple(it.width, it.height, it.exact) }
        // Bars go around the picture, filling cuts from it, and neither scales it.
        assertEquals(Triple(1800, 3200, false), size("a", Frame(9, 16)))
        assertEquals(Triple(1440, 2560, false), size("a", Frame(9, 16, true)))
        // The camera already has this shape.
        assertEquals(Triple(2160, 3840, true), size("cam", Frame(9, 16)))
        // The clip that already fits decides, not the larger one that is cut.
        val mixed = planOf(project(clip("cam").copy(turns = 1), clip(id = 2)).copy(frame = Frame(9, 20, true)))
        assertEquals(1440 to 3200, mixed.width to mixed.height)
        // The bars would need 6826 pixels, more than phones can encode.
        val (w, h) = size("cam", Frame(16, 9))
        assertTrue("$w $h", w <= 4096 && w * h <= 9_000_000)
        assertEquals(16f / 9, w / h.toFloat(), .01f)
    }

    @Test fun fasterClipsAreThinnedToTheOriginalRate() {
        assertEquals(120f, thinTo(clip().copy(speed = 2f), files["a"]!!.video!!, 120f))
        assertNull(thinTo(clip("cam").copy(speed = 2f), files["cam"]!!.video!!, 120f))
        assertNull(thinTo(clip(), files["a"]!!.video!!, 120f))
    }

    @Test fun splittingMovingAndTime() {
        val p = project(clip().copy(speed = 2f))
        assertEquals(5 * S, p.length)
        val s = p.split(1, 4 * S)!!
        assertEquals(listOf(0L to 4 * S, 4 * S to 10 * S), s.clips.map { it.start to it.end })
        assertEquals(5 * S, s.length)
        assertEquals(1 to 6 * S, s.at(3 * S))
        assertEquals(1 to 4 * S, s.at(2 * S))
        assertEquals(1 to 10 * S, s.at(99 * S))
        assertNull(p.split(1, 50_000))
        assertEquals(listOf(2L, 1L), s.move(1, 1).clips.map { it.id })
        assertEquals(s, s.move(1, -1))
        assertEquals(listOf(1L, 3L, 2L), s.duplicate(1).clips.map { it.id })
    }

    @Test fun keyframesAreFoundInsideTheLimits() {
        val k = longArrayOf(0, S, 2 * S)
        assertEquals(S, nearestKeyframe(k, 1_400_000, 0, 9 * S))
        assertEquals(2 * S, nearestKeyframe(k, 1_400_000, 1_100_000, 9 * S))
        assertEquals(2 * S, nearestKeyframe(k, 8 * S, 0, 9 * S))
        assertNull(nearestKeyframe(k, 1_400_000, 1_100_000, 1_900_000))
    }

    @Test fun captionsStayInsideTheVideo() {
        assertEquals(9_900_000L to 10 * S, clampCaption(Caption(1, "", 20 * S, 30 * S), 10 * S).let { it.start to it.end })
        assertEquals(0L to S, clampCaption(Caption(1, "", -S, S), 10 * S).let { it.start to it.end })
        assertEquals(0L to 50_000L, clampCaption(Caption(1, "", 0, S), 50_000).let { it.start to it.end })
    }

    @Test fun coloursInTheMiddleChangeNothing() {
        for (hdr in listOf(false, true)) colorMatrix(Tone(), hdr).forEachIndexed { r, row -> row.forEachIndexed { c, v -> assertEquals(if (r == c) 1f else 0f, v, 1e-6f) } }
        val gray = colorMatrix(Tone(saturation = -1f))
        for (r in 1..2) assertEquals(gray[0].toList(), gray[r].toList())
    }

    @Test fun cropFrame() {
        assertEquals(Area(.25f, 0f, .75f, 1f), cropTo(.5f))
        assertEquals(Area(.2f, 0f, 1f, 1f), dragCrop(Area.ALL, -1, 0, .2f, 0f, null))
        assertEquals(Area(.5f, .5f, 1f, 1f), dragCrop(Area(0f, 0f, .5f, .5f), 0, 0, 3f, 3f, null))
        val a = dragCrop(cropTo(.5f), 1, 1, -.1f, 0f, .5f)
        assertEquals(.5f, a.width / a.height, 1e-4f)
        assertEquals(.25f, a.left, 1e-6f)
        val c = Area(.1f, .2f, .5f, .9f)
        var t = c; repeat(4) { t = t.turned() }
        assertEquals(c.left, t.left, 1e-6f); assertEquals(c.bottom, t.bottom, 1e-6f)
        val f = fit(100f, 100f, Area(0f, 0f, .5f, .5f), 200f, 200f)
        assertEquals(4f, f.scale); assertEquals(200f, f.centerX); assertEquals(200f, f.centerY)
    }

    @Test fun labelsAndWarnings() {
        assertEquals("120", fpsLabel(119.6f)); assertEquals("59.94", fpsLabel(59.94f)); assertEquals("30", fpsLabel(30.01f))
        val p = planOf(project(clip("hdr").copy(mirror = true)))
        assertTrue(differences(p, files["hdr"]!!.video!!).isEmpty())
        assertEquals(2, differences(p, video()).size)
    }

    // Pictures, overlays and effects

    private val still = MediaFacts(1000 * S, 1, VideoFacts(6000, 4000, 0, 30f, 0, "image/png", false, "picture", false, longArrayOf(0), still = true), null)

    @Test fun picturesDontChangeTheSizeOfTheVideo() {
        files["photo"] = still
        val r = planOf(project(clip(), clip("photo", 0, 3 * S, 2)))
        assertEquals(1440 to 3200, r.width to r.height)
        assertEquals(listOf("Pictures"), r.pictureReasons)
        assertEquals(120f, r.fps)
        assertEquals(60_000_000, r.bitrate)
        // Without a video the photo decides, as far as phones can encode it.
        val alone = planOf(project(clip("photo", 0, 3 * S)))
        assertEquals(3240 to 2160, alone.width to alone.height)
        assertEquals(H264, alone.mimes[0])
        assertTrue(alone.bitrate in 20_000_000..80_000_000)
    }

    @Test fun effectsSayWhyTheyNeedEncoding() {
        fun why(p: Project) = planOf(p).pictureReasons
        assertEquals(listOf("Colours"), why(project(clip().copy(filter = Filter.NOIR))))
        assertEquals(emptyList<String>(), why(project(clip().copy(filter = Filter.NOIR, strength = 0f))))
        assertEquals(listOf("Dark corners"), why(project(clip().copy(vignette = .5f))))
        assertEquals(listOf("Movement"), why(project(clip().copy(motion = Motion.IN))))
        assertEquals(listOf("Transitions"), why(project(clip(), clip("b", id = 2).copy(enter = Transition.BLACK))))
        // The first clip has nothing before it.
        assertEquals(emptyList<String>(), why(project(clip().copy(enter = Transition.WIPE))))
        val over = planOf(project(clip()).copy(overlays = listOf(Overlay(5, "b", S, 3 * S))))
        assertEquals(listOf("Overlays"), over.pictureReasons)
        assertEquals(listOf("Overlays"), over.soundReasons)
        assertEquals(Way.COPY, planOf(project(clip()).copy(overlays = listOf(Overlay(5, "mute", S, 3 * S)))).sound)
        assertEquals(listOf("Fading"), planOf(project(clip().copy(fadeOut = S))).soundReasons)
    }

    @Test fun hdrOnlyStaysWhereItCan() {
        files["photo"] = still
        val hdr = project(clip("hdr"), clip("hdr", id = 2))
        assertTrue(planOf(hdr).hdr)
        assertTrue(planOf(hdr.copy(overlays = listOf(Overlay(5, "photo", 0, S)))).hdr)
        for (p in listOf(hdr.copy(overlays = listOf(Overlay(5, "a", 0, S))), hdr.copy(clips = hdr.clips + clip("photo", id = 3)), hdr.edit(2) { it.copy(enter = Transition.DISSOLVE) })) {
            assertTrue(planOf(p).flatten)
            assertTrue(planOf(p).pictureReasons.any { it.startsWith("HDR becomes") })
        }
    }

    @Test fun freezingCutsTheClip() {
        val c = clip().copy(turns = 1, tone = Tone(.1f), speed = 2f, enter = Transition.WIPE, fadeIn = S, fadeOut = S)
        val (p, id) = project(clip("b", id = 9), c).freeze(1, 4 * S, "photo", 7 * S)!!
        assertEquals(listOf("b", "a", "photo", "a"), p.clips.map { it.uri })
        assertEquals(id, p.clips[2].id)
        assertEquals(4, p.clips.map { it.id }.toSet().size)
        assertEquals(10 * S + 2 * S + 7 * S + 3 * S, p.length)
        assertEquals(Triple(1, Tone(.1f), Transition.NONE), p.clips[2].let { Triple(it.turns, it.tone, it.enter) })
        // The sound still rises once at the start and falls once at the end.
        assertEquals(listOf(S to 0L, 0L to S), listOf(p.clips[1], p.clips[3]).map { it.fadeIn to it.fadeOut })
        assertEquals(listOf("a", "photo"), project(clip()).freeze(1, 10 * S, "photo", S)!!.first.clips.map { it.uri })
        assertEquals(listOf("photo", "a"), project(clip()).freeze(1, 0, "photo", S)!!.first.clips.map { it.uri })
    }

    @Test fun animationsStartAndEndWhereTheyShould() {
        for (a in Anim.entries) {
            assertEquals(a.name, Pose.REST, pose(a, a, 0, 4 * S, 2 * S + 100_000))
            assertEquals(a.name, 1f, pose(a, Anim.NONE, 0, 4 * S, 2 * S - 1).scale, .01f)
            if (a != Anim.NONE) assertTrue(a.name, pose(a, Anim.NONE, 0, 4 * S, 0).let { it.alpha == 0f || it.letters == 0f })
        }
        assertEquals(.5f, fade(S, 10 * S, 2 * S, 0), .001f)
        assertEquals(.25f, fade(9 * S + S / 2, 10 * S, 2 * S, 2 * S), .001f)
        assertEquals(1f, fade(5 * S, 10 * S, 2 * S, 2 * S), 0f)
    }

    @Test fun soundsEndWhereTheyShould() {
        val m = Music("m", "m", 4 * S, from = S, loop = false, start = 2 * S)
        assertEquals(5 * S, m.stops(10 * S))
        assertEquals(3 * S, m.stops(3 * S))
        assertEquals(10 * S, m.copy(loop = true).stops(10 * S))
        assertEquals(4 * S, m.copy(end = 4 * S).stops(10 * S))
    }

    @Test fun whatOverlapsGetsItsOwnRow() {
        val r = rows(listOf(Triple(1L, 0L, 5 * S), Triple(2L, 4 * S, 6 * S), Triple(3L, 5 * S, 9 * S), Triple(4L, 5 * S, 6 * S)))
        assertEquals(mapOf(1L to 0, 2L to 1, 3L to 0, 4L to 2), r)
    }

    @Test fun filtersKeepBlackWhiteAndGreyInRange() {
        for (f in Filter.entries.filter { it != Filter.NONE }) for (grey in listOf(0f, .5f, 1f)) lookMatrix(clip().copy(filter = f))!!.forEach { row ->
            val v = (row[0] + row[1] + row[2]) * grey + row[3]
            assertTrue("$f $grey $v", v in -.35f..1.45f && (grey != .5f || v in .2f..0.8f))
        }
    }
}
