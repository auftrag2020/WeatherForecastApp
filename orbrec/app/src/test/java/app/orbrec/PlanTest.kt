package app.orbrec

import app.orbrec.rec.RecordingClock
import app.orbrec.rec.ShakeDetector
import app.orbrec.rec.SoundPacer
import app.orbrec.rec.VideoSpec
import app.orbrec.rec.amplify
import app.orbrec.rec.averageFps
import app.orbrec.rec.FrameSmoother
import app.orbrec.rec.videoSize
import app.orbrec.rec.videoSpecs
import app.orbrec.rec.rateToHold
import app.orbrec.rec.resolved
import app.orbrec.rec.resultText
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import kotlin.math.abs

class PlanTest {
    @Test fun sizesKeepTheShapeOfTheScreen() {
        assertEquals(1440 to 3200, videoSize(1080, 2400, 1440, Direction.AUTO))
        assertEquals(3200 to 1440, videoSize(2400, 1080, 1440, Direction.AUTO))
        assertEquals(1440 to 2560, videoSize(1080, 1920, 1440, Direction.PORTRAIT))
        assertEquals(2560 to 1440, videoSize(1080, 1920, 1440, Direction.LANDSCAPE))
        assertEquals(1080 to 2400, videoSize(1080, 2400, 0, Direction.AUTO))
        assertEquals("a sharper screen than 2K is kept", 2160 to 3840, videoSize(2160, 3840, 0, Direction.AUTO))
        val (w, h) = videoSize(1080, 2340, 720, Direction.AUTO)
        assertTrue(w % 8 == 0 && h % 8 == 0)
    }

    @Test fun triesTheWishFirstAndFramesLast() {
        val specs = videoSpecs(Settings(resolution = 1440, fps = 60), 1440, 3200)
        assertEquals(VideoSpec(Codec.H264, 1440, 3200, 60, 30_412_800), specs[0])
        assertEquals(Codec.H265, specs[1].codec)
        assertEquals(listOf(1440, 1440, 1080, 1080, 720, 720, 480, 480), specs.filter { it.fps == 60 }.map { it.shortSide })
        assertEquals(30, specs.last().fps)
        assertEquals("never larger than asked", 480, videoSpecs(Settings(resolution = 480), 1080, 2400).maxOf { it.shortSide })
        assertEquals("a small screen is not enlarged", 720, videoSpecs(Settings(resolution = 0), 720, 1600).maxOf { it.shortSide })
        assertEquals(8_000_000, videoSpecs(Settings(bitrate = 8), 1080, 2400)[0].bitrate)
    }

    @Test fun fastRecordings() {
        assertEquals(144, Settings(fps = 0).resolved(144).fps)
        assertEquals(60, Settings(fps = 60).resolved(120).fps)
        val specs = videoSpecs(Settings(resolution = 1440, fps = 120), 1440, 3200)
        assertEquals(listOf(120 to 1440, 120 to 1080, 90 to 1440, 90 to 1080, 60 to 1440), specs.map { it.fps to it.shortSide }.distinct().take(5))
        assertEquals("a small picture that was asked for stays fast", 120, videoSpecs(Settings(resolution = 720, fps = 120), 1080, 2400)[0].fps)
        assertEquals("half the price for the extra frames", 1.5, specs[0].bitrate / specs.first { it.fps == 60 }.bitrate.toDouble(), .01)
    }

    @Test fun followingTheScreenKeepsEveryFrame() {
        val s = Settings(fps = 0).resolved(144)
        val specs = videoSpecs(s, 1080, 2400)
        assertTrue(specs.filter { it.fps == 144 }.all { it.everyFrame })
        assertFalse("fewer than the screen shows means leaving some out", specs.first { it.fps == 120 }.everyFrame)
        assertFalse(videoSpecs(Settings(fps = 144), 1080, 2400)[0].everyFrame)
        assertTrue("up to 144 fps" in describe(s, specs[0], specs[0], 1080, 144))
        assertEquals("120 pictures a second stay 120", 120, averageFps(1201, 50_000, 10_050_000))
        assertEquals(null, averageFps(1, 0, 0))
    }

    @Test fun screenKeepsItsRate() {
        val follow = videoSpecs(Settings(fps = 0).resolved(144), 1080, 2400)[0]
        val all = listOf(60, 90, 120, 144)
        fun fixed(fps: Int) = videoSpecs(Settings(fps = fps), 1080, 2400)[0]
        assertEquals("stays where the game had it", 120, rateToHold(follow, 120, all))
        assertEquals("60 may only mean that nothing moved", 144, rateToHold(follow, 60, all))
        assertEquals(null, rateToHold(follow, 60, listOf(60)))
        assertEquals(120, rateToHold(fixed(120), 60, all))
        assertEquals("60 doesn't fit into 144", 120, rateToHold(fixed(60), 144, all))
        assertEquals(null, rateToHold(fixed(60), 60, all))
        assertEquals(90, rateToHold(fixed(90), 144, all))
        assertEquals(144, rateToHold(fixed(120), 60, listOf(60, 144)))
        assertEquals("118 fps on average, screen at 120 Hz", resultText(118, 120, 120))
        assertEquals("70 fps on average, screen at 60 to 144 Hz", resultText(70, 60, 144))
        assertEquals(null, resultText(null, 60, 60))
    }

    /** Plays pictures of a screen through the smoother and gives the times between them, in milliseconds. */
    private fun gaps(realRate: Double, toldRate: Int, wobbleUs: Int, shown: (Int) -> Boolean = { true }): List<Double> {
        val random = java.util.Random(1)
        val smoother = FrameSmoother()
        return (0 until 1200).filter(shown).map { i ->
            smoother.smooth((1_000_000 + i * 1_000_000 / realRate + random.nextInt(2 * wobbleUs + 1) - wobbleUs).toLong(), 1_000_000.0 / toldRate)
        }.drop(100).zipWithNext { a, b -> (b - a) / 1000.0 }
    }

    @Test fun wobblyPicturesBecomeEven() {
        val even = gaps(119.9, 120, 2500)
        assertTrue("${even.min()} to ${even.max()}", even.min() > 7.6 && even.max() < 9.1)
    }

    @Test fun missingPicturesKeepTheirGap() {
        // A game with 120 on a 144 Hz screen: every sixth picture is left out.
        val g = gaps(144.0, 144, 1000) { it % 6 != 5 }
        assertTrue(g.all { abs(it - 6.94) < .5 || abs(it - 13.89) < .5 })
    }

    @Test fun wrongScreenRateDoesNoHarm() {
        val g = gaps(90.0, 120, 300)
        assertTrue("${g.min()} to ${g.max()}", g.drop(100).all { abs(it - 11.1) < 1 })
    }

    @Test fun timeNeverRunsAway() {
        val s = FrameSmoother()
        var t = 0L
        repeat(20_000) { t += 8_350; val out = s.smooth(t, 1_000_000.0 / 120); assertTrue(abs(out - t) < 5_000) }
        t += 3_000_000
        assertEquals("a break starts afresh", t, s.smooth(t, 1_000_000.0 / 120))
    }

    @Test fun maxOverrulesTheOtherChoices() {
        val mine = Settings(resolution = 480, fps = 30, quality = Quality.LOW, bitrate = 4, stereo = false, soundBitrate = 96, sound = false, max = true)
        val s = mine.resolved(120)
        assertEquals(Settings(resolution = 0, fps = 120, quality = Quality.MAX, bitrate = 0, stereo = true, soundBitrate = 320, sound = false, max = true, everyFrame = true), s)
        val best = videoSpecs(s, 1440, 3120)[0]
        assertEquals(listOf(1440, 3120, 120), listOf(best.width, best.height, best.fps))
        assertEquals("switching it off brings the old choices back", 480, mine.copy(max = false).resolved(120).resolution)
    }

    @Test fun clockLeavesOutPauses() {
        val c = RecordingClock(1000)
        assertNull(c.map(999))
        assertEquals(0L, c.map(1000))
        c.pause(2000); c.pause(2100)
        assertEquals(999L, c.map(1999))
        assertNull(c.map(2500))
        assertEquals(999L, c.length(2500))
        c.resume(3000); c.resume(3500)
        assertNull(c.map(2999))
        assertEquals(1000L, c.map(3000))
        assertEquals("late pictures from before the pause", 500L, c.map(1500))
        c.pause(4000); c.resume(5000)
        assertEquals(2000L, c.map(5000))
    }

    @Test fun onlyAnotherClockIsCorrected() {
        val c = RecordingClock(100_000_000)
        assertEquals(0L, c.shiftFor(99_990_000, 100_050_000))
        assertEquals("a slow encoder is not another clock", 0L, c.shiftFor(100_010_000, 119_000_000))
        assertEquals(95_000_000L, c.shiftFor(5_000_000, 100_000_000))
        assertEquals(-800_000_000L, c.shiftFor(900_000_000, 100_000_000))
    }

    @Test fun soundStaysInStep() {
        val p = SoundPacer(48_000)
        assertEquals(0, p.missing(100_000, 0))
        assertEquals("a gap of half a second", 24_000 - 1000, p.missing(500_000, 1000))
        p.wrote(48_000)
        assertEquals(1_000_000L, p.timeOfNext())
        assertFalse(p.tooFar(900_000))
        assertTrue(p.tooFar(700_000))
    }

    @Test fun louderDoesNotWrapAround() {
        val s = shortArrayOf(100, 30_000, -30_000, 7)
        amplify(s, 3, 200)
        assertArrayEquals(shortArrayOf(200, 32_767, -32_768, 7), s)
    }

    @Test fun shakingNeedsThreeJolts() {
        val d = ShakeDetector(2)
        assertFalse(d.add(3f, 0)); assertFalse(d.add(3f, 50)); assertFalse(d.add(3f, 200)); assertFalse(d.add(1f, 300))
        assertTrue(d.add(3f, 400))
        assertFalse(d.add(3f, 1000)); assertFalse(d.add(3f, 3000)); assertFalse(d.add(3f, 5000))
    }

    @Test fun fileNames() {
        val t = LocalDateTime.of(2026, 12, 24, 9, 5, 7)
        assertEquals("OrbRec_2026-12-24_09-05-07.mp4", Library.fileName("OrbRec", t))
        assertEquals("ab_2026-12-24_09-05-07.mp4", Library.fileName("../a/b", t))
        assertEquals("2026-12-24_09-05-07.mp4", Library.fileName(" ", t))
    }

    @Test fun saysWhenThePhoneManagesLess() {
        val wish = videoSpecs(Settings(resolution = 1440), 1080, 2400)
        assertTrue("no extra detail" in describe(Settings(resolution = 1440), wish[0], wish[0], 1080, 60))
        assertTrue("doesn't promise" in describe(Settings(resolution = 1440), wish[2], wish[0], 1080, 60))
        assertFalse(". " in describe(Settings(), wish[2], wish[2], 1080, 60))
        val fast = Settings(fps = 120)
        val spec = videoSpecs(fast, 1080, 2400)[0]
        assertTrue("only shows 60 fps" in describe(fast, spec, spec, 1080, 60))
        assertFalse(". " in describe(fast, spec, spec, 1080, 120))
    }
}
