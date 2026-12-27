package app.orbrec.rec

import app.orbrec.Codec
import app.orbrec.Direction
import app.orbrec.Quality
import app.orbrec.Settings
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class VideoSpec(
    val codec: Codec, val width: Int, val height: Int, val fps: Int, val bitrate: Int,
    /**
     * Take every picture the screen shows, whenever it comes, with [fps] only as the most there can be.
     * A game that runs at 118 on a 144 Hz screen then gives 118, without repeated or left out pictures.
     */
    val everyFrame: Boolean = false,
) {
    val shortSide get() = min(width, height)
}

/** Picture size with the shape of the screen. Encoders want sides that divide by 8. */
fun videoSize(screenWidth: Int, screenHeight: Int, resolution: Int, direction: Direction): Pair<Int, Int> {
    val short = min(screenWidth, screenHeight)
    val long = max(screenWidth, screenHeight)
    val targetShort = if (resolution == 0) short else resolution
    fun even(v: Double) = (v / 8).roundToInt() * 8
    val a = even(targetShort.toDouble())
    val b = even(long.toDouble() * targetShort / short)
    val portrait = when (direction) {
        Direction.AUTO -> screenHeight >= screenWidth
        Direction.PORTRAIT -> true
        Direction.LANDSCAPE -> false
    }
    return if (portrait) a to b else b to a
}

/** The settings to record with: fills in what "max" and "like the screen" mean on this phone. */
fun Settings.resolved(screenRate: Int): Settings {
    val s = if (max) copy(resolution = 0, fps = 0, quality = Quality.MAX, bitrate = 0, stereo = true, soundBitrate = 320) else this
    return if (s.fps == 0) s.copy(fps = screenRate, everyFrame = true) else s
}

fun bitrate(s: Settings, codec: Codec, width: Int, height: Int, fps: Int): Int {
    if (s.bitrate > 0) return s.bitrate * 1_000_000
    // H.265 needs roughly a third less for the same picture.
    // Beyond 60 frames the pictures differ less from one to the next, so the extra ones need fewer bits.
    val paidFrames = if (fps > 60) 60 + (fps - 60) / 2 else fps
    val bits = s.quality.bitsPerPixel * width * height * paidFrames * (if (codec == Codec.H265) .65 else 1.0)
    return bits.toInt().coerceIn(1_000_000, 100_000_000)
}

/**
 * What to try, best first. Starts with exactly what was asked for, then the other codec,
 * then a smaller picture, and only then fewer frames. Above 60 frames the picture never drops below 1080p,
 * because 1080p at 60 looks better than 480p at 120.
 */
fun videoSpecs(s: Settings, screenWidth: Int, screenHeight: Int): List<VideoSpec> {
    val wanted = if (s.resolution == 0) min(screenWidth, screenHeight) else s.resolution
    val sizes = listOf(s.resolution) + listOf(1440, 1080, 720, 480).filter { it < wanted }
    val rates = listOf(s.fps) + listOf(120, 90, 60, 30).filter { it < s.fps }
    val codecs = listOf(s.codec) + Codec.entries.filter { it != s.codec }
    return rates.flatMap { fps ->
        sizes.filter { fps <= 60 || it == s.resolution || it >= 1080 }.flatMap { size ->
            val (w, h) = videoSize(screenWidth, screenHeight, size, s.direction)
            // With fewer frames than the screen shows, some have to be left out again.
            codecs.map { VideoSpec(it, w, h, fps, bitrate(s, it, w, h, fps), s.everyFrame && fps == s.fps) }
        }
    }
}

/** Turns clock time into time inside the video: starts at 0 and leaves out the pauses. All times in microseconds. */
class RecordingClock(private val start: Long) {
    private class Pause(val from: Long, var to: Long)

    private val pauses = ArrayList<Pause>()

    @Synchronized
    fun pause(now: Long) {
        if (pauses.lastOrNull()?.to != Long.MAX_VALUE) pauses += Pause(now, Long.MAX_VALUE)
    }

    @Synchronized
    fun resume(now: Long) {
        pauses.lastOrNull()?.takeIf { it.to == Long.MAX_VALUE }?.to = now
    }

    /** Null when nothing is recorded at that moment. */
    @Synchronized
    fun map(time: Long): Long? {
        if (time < start) return null
        var skipped = 0L
        for (p in pauses) {
            if (time < p.from) break
            if (time < p.to) return null
            skipped += p.to - p.from
        }
        return time - start - skipped
    }

    /**
     * What to add to picture times. Normally nothing, but a first picture stamped well before the start
     * or in the future comes from another clock.
     */
    fun shiftFor(firstStamp: Long, now: Long) = if (firstStamp in start - 1_000_000..now + 1_000_000) 0 else now - firstStamp

    /** Length of the video at that moment; stands still during a pause. */
    @Synchronized
    fun length(time: Long): Long {
        val open = pauses.lastOrNull()?.takeIf { time >= it.from && time < it.to }
        return map(open?.from?.minus(1) ?: time) ?: 0
    }
}

/**
 * Keeps the sound in step with the picture. The phone sends no sound samples for some stretches,
 * so silence has to fill them or everything after would play too early.
 */
class SoundPacer(private val sampleRate: Int) {
    var frames = 0L
        private set

    private fun due(videoTime: Long) = videoTime * sampleRate / 1_000_000

    /** Sound frames of silence to add before the next captured sound. */
    fun missing(videoTime: Long, captured: Int): Int {
        val gap = due(videoTime) - frames - captured
        return if (gap > sampleRate * TOLERANCE_MS / 1000) gap.toInt() else 0
    }

    /** True when the sound has run ahead of the picture and this piece has to be left out. */
    fun tooFar(videoTime: Long) = frames - due(videoTime) > sampleRate * TOLERANCE_MS / 1000

    fun timeOfNext() = frames * 1_000_000 / sampleRate

    fun wrote(count: Int) { frames += count }

    private companion object { const val TOLERANCE_MS = 200 }
}

/** Frames per second over the whole recording, or null if it is too short to say. */
fun averageFps(pictures: Int, first: Long, last: Long): Int? =
    if (pictures < 2 || last - first < 500_000) null else ((pictures - 1) * 1_000_000.0 / (last - first)).roundToInt()

/**
 * The refresh rate to ask the screen for while recording, or null to leave it alone. [now] is what it runs at,
 * [rates] is what it can do. A fixed number of frames only looks smooth if the screen shows a multiple of it:
 * 60 out of 144 means leaving out two pictures here and one there.
 * When following the screen, it keeps the rate the game had. A rate of 60 may only mean that nothing moved
 * at that moment, so then the fastest one is better than missing half of the pictures.
 */
fun rateToHold(spec: VideoSpec, now: Int, rates: List<Int>): Int? {
    val fastest = maxOf(now, rates.maxOrNull() ?: now)
    val rate = when {
        spec.everyFrame -> if (now > 60) now else fastest
        else -> rates.filter { it >= spec.fps && it % spec.fps == 0 }.minByOrNull { abs(it - now) } ?: fastest
    }
    return rate.takeIf { it > 60 || it != now }
}

/**
 * Puts pictures back on the even beat of the screen. Android stamps each one with the moment it was handed over,
 * which wobbles by some milliseconds when the phone is busy, and players turn that into stutter.
 * All times in microseconds.
 */
class FrameSmoother {
    private var last = -1L
    private var lastIn = -1L
    private var phase = 0.0
    private var wobble = 0.0

    /** [beat] is the time between two pictures of the screen, 0 if unknown. */
    fun smooth(time: Long, beat: Double): Long {
        val gap = time - lastIn
        lastIn = time
        // Start afresh after a break, and at the start.
        if (last < 0 || beat <= 0 || gap > 250_000) {
            phase = time.toDouble()
            wobble = 0.0
        } else {
            val steps = maxOf(1.0, Math.rint((time - phase) / beat))
            phase += steps * beat
            val off = time - phase
            wobble += (abs(off) - wobble) * .05
            // Follow slowly, because the real beat is never exactly the promised one.
            phase += off * .1
            if (abs(off) > 1.5 * beat) phase = time.toDouble()
        }
        // Pictures that don't fit the beat at all mean that the screen runs at another one. Then their own times are better.
        val out = if (wobble > beat * .22) time else phase.toLong()
        last = maxOf(out, last + 1)
        return last
    }
}

/** Says what was captured, next to what the screen showed at most. */
fun resultText(fps: Int?, slowest: Int, fastest: Int): String? {
    if (fps == null) return null
    val screen = if (slowest == fastest) "$fastest Hz" else "$slowest to $fastest Hz"
    return "$fps fps on average, screen at $screen"
}

/** Changes the loudness of 16 bit samples without wrapping around when it gets too loud. */
fun amplify(samples: ShortArray, count: Int, percent: Int) {
    if (percent == 100) return
    for (i in 0 until count) samples[i] = (samples[i] * percent / 100).coerceIn(-32768, 32767).toShort()
}

/** Three hard jolts within a second and a half count as a shake. */
class ShakeDetector(force: Int) {
    private val threshold = when (force) { 1 -> 1.8f; 2 -> 2.4f; else -> 3.2f }
    private val jolts = ArrayDeque<Long>()

    fun add(gForce: Float, timeMs: Long): Boolean {
        if (gForce < threshold || jolts.lastOrNull()?.let { timeMs - it < 120 } == true) return false
        jolts += timeMs
        while (timeMs - jolts.first() > 1500) jolts.removeFirst()
        if (jolts.size < 3) return false
        jolts.clear()
        return true
    }
}
