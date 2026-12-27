package app.truecut.edit

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

const val H264 = "video/avc"
const val H265 = "video/hevc"

/** What is known about a video file. Width and height are as stored; [rotation] is what a player turns them by. */
class VideoFacts(
    val width: Int, val height: Int, val rotation: Int, val fps: Float, val bitrate: Int, val mime: String, val hdr: Boolean,
    /** Equal for two videos whose data can stand in one track. */
    val key: String,
    /** Whether the data can be put into an MP4 as it is. */
    val copies: Boolean,
    /** Times at which a cut needs no re-encoding, in order. */
    val keyframes: LongArray,
    /** The kind of HDR, because two different kinds can't be mixed. */
    val transfer: Int = 0,
    /** A picture that doesn't move. */
    val still: Boolean = false,
) {
    val shownWidth get() = if (rotation % 180 == 0) width else height
    val shownHeight get() = if (rotation % 180 == 0) height else width
}

class SoundFacts(val mime: String, val rate: Int, val channels: Int, val bitrate: Int, val key: String, val copies: Boolean)

class MediaFacts(val length: Long, val bytes: Long, val video: VideoFacts?, val sound: SoundFacts?)

enum class CodecChoice(val label: String) { SAME("Same as the original"), H264("H.264"), H265("H.265") }
enum class Fidelity(val label: String, val hint: String, val factor: Double) {
    SAME("Same bitrate", "About as large as the original", 1.0),
    HIGH("High", "1.5 times the original bitrate, no visible loss in most videos", 1.5),
    MAX("Maximum", "2.5 times the original bitrate, large files", 2.5),
}

enum class Way { COPY, ENCODE, NONE }

data class ExportPlan(
    val picture: Way,
    /** Why the picture has to be encoded again. Empty when it is copied. */
    val pictureReasons: List<String>,
    val sound: Way,
    val soundReasons: List<String>,
    /** Size as shown by a player. */
    val width: Int, val height: Int,
    val fps: Float,
    /** Codecs to try, best first. */
    val mimes: List<String>,
    val bitrate: Int,
    val hdr: Boolean,
    /** HDR clips have to become normal ones, because not all clips are HDR of the same kind. */
    val flatten: Boolean,
    /** For a copied picture: what a player turns it by. */
    val rotation: Int,
    val soundBitrate: Int,
    val estimatedBytes: Long,
) {
    val exact get() = picture == Way.COPY
}

/** Size of a clip's picture after turning and cropping, in whole pixel pairs because encoders need even sizes. */
fun shownSize(c: Shot, v: VideoFacts): Pair<Int, Int> {
    val (w, h) = if (c.turns % 2 == 0) v.shownWidth to v.shownHeight else v.shownHeight to v.shownWidth
    return max(16, (w * c.crop.width / 2f).roundToInt() * 2) to max(16, (h * c.crop.height / 2f).roundToInt() * 2)
}

/** Whether a clip covers the whole picture, whatever its own shape is. */
fun Project.fills(c: Shot) = frame?.fill == true || c.blank

/** The finished picture is as large as the largest video, so no video loses pixels unless the shapes differ. Photos only decide when there is no video. */
fun canvas(p: Project, facts: (String) -> MediaFacts?): Pair<Int, Int> {
    val shots = p.clips.mapNotNull { c -> facts(c.uri)?.video?.let { c to it } }
    val moving = shots.filter { !it.second.still }
    if (shots.isNotEmpty() && shots.all { it.first.blank }) {
        // Nothing has a size yet, so it becomes full HD in the chosen shape.
        val r = p.frame?.ratio ?: (16 / 9f)
        return if (r >= 1) even(1080.0 * r) to 1080 else 1080 to even(1080.0 / r)
    }
    val sizes = moving.ifEmpty { shots.filter { !it.first.blank } }.map { (c, v) ->
        val (w, h) = shownSize(c, v)
        // Photos have far more pixels than videos, and more than phones can encode.
        val scale = if (v.still) min(1f, min(3840f / max(w, h), 2160f / min(w, h))) else 1f
        framed(if (scale < 1f) even(w * scale.toDouble()) to even(h * scale.toDouble()) else w to h, p.frame)
    }
    return sizes.maxByOrNull { it.first.toLong() * it.second } ?: (1920 to 1080)
}

/** How large the finished picture has to be so that a clip isn't scaled in it. */
private fun framed(size: Pair<Int, Int>, frame: Frame?): Pair<Int, Int> {
    val (w, h) = size
    val r = frame?.ratio ?: return size
    // A clip that already has this shape, give or take a rounded pixel, stays exactly as large as it is.
    if (abs(w - h * r) <= 2 || abs(h - w / r) <= 2) return size
    // Filling cuts something off the clip, bars are added around it.
    val wider = r > w / h.toFloat()
    val wide = if (wider == frame.fill) w.toDouble() else h * r.toDouble()
    val high = wide / r
    // Bars around a 4K video can make a picture that no phone can encode. Only then everything gets smaller.
    val scale = min(1.0, min(max(4096, max(w, h)) / max(wide, high), sqrt(max(3840.0 * 2304, w.toDouble() * h) / (wide * high))))
    return even(wide * scale) to even(high * scale)
}

private fun even(size: Double) = max(16, (size / 2).roundToInt() * 2)

fun onKeyframe(c: Clip, v: VideoFacts) = v.keyframes.binarySearch(c.start) >= 0

/**
 * Decides how to export without losing anything that can be kept: picture and sound are copied bit for bit
 * unless an edit makes that impossible, each on its own.
 */
fun plan(p: Project, codec: CodecChoice, fidelity: Fidelity, facts: (String) -> MediaFacts?): ExportPlan {
    val media = p.clips.map { facts(it.uri) ?: error("A video of this project can't be found") }
    val videos = media.map { it.video ?: error("A file of this project has no picture") }
    val moving = videos.filter { !it.still }
    val first = moving.firstOrNull() ?: videos.first()
    val stills = moving.size < videos.size
    val pictured = p.overlays.filter { it.start < p.length && it.opacity > 0f }
    val filmed = pictured.mapNotNull { o -> facts(o.uri)?.video?.takeIf { !it.still } }

    val why = LinkedHashSet<String>()
    p.clips.forEachIndexed { i, c ->
        val v = videos[i]
        val which = if (p.clips.size == 1) "" else " of clip ${i + 1}"
        if (v.still) { why += if (c.blank) "Black clips" else "Pictures"; return@forEachIndexed }
        if (!v.copies) why += "The format$which can't be copied into an MP4"
        if (!c.crop.isAll) why += "Crop$which"
        if (c.mirror) why += "Mirroring$which"
        if (lookMatrix(c) != null) why += "Colours$which"
        if (c.vignette > 0f) why += "Dark corners$which"
        if (c.motion != Motion.NONE) why += "Movement$which"
        if (c.speed > 1f) why += "Faster speed$which"
        if (!onKeyframe(c, v)) why += "The start$which is between two copy points"
    }
    if (p.clips.indices.any { p.transition(it) != null }) why += "Transitions"
    if (moving.any { it.key != first.key }) why += "The clips have different formats"
    if (!stills && p.clips.indices.any { (videos[it].rotation + p.clips[it].turns * 90) % 360 != (first.rotation + p.clips[0].turns * 90) % 360 }) why += "The clips are turned differently"
    if (p.captions.isNotEmpty()) why += "Text"
    if (pictured.isNotEmpty()) why += "Overlays"

    val (w, h) = canvas(p, facts)
    if (p.frame != null && p.clips.indices.any { !p.clips[it].blank && shownSize(p.clips[it], videos[it]) != w to h }) why += "Aspect ratio"

    val whySound = LinkedHashSet<String>()
    val heard = p.clips.indices.map { media[it].sound != null && p.clips[it].volume > 0f }
    val music = p.sounds.any { it.volume > 0f && it.start < p.length }
    val overlaid = pictured.any { it.volume > 0f && facts(it.uri)?.sound != null }
    val anySound = heard.any { it } || music || overlaid
    if (anySound) {
        val sounds = media.map { it.sound }
        if (music) whySound += "Music"
        if (overlaid) whySound += "Overlays"
        if (p.clips.indices.any { heard[it] && p.clips[it].fadeIn + p.clips[it].fadeOut > 0 }) whySound += "Fading"
        if (p.clips.any { it.volume != 1f && it.volume > 0f }) whySound += "Volume"
        if (p.clips.any { it.speed != 1f }) whySound += "Speed"
        if (heard.any { it } && !heard.all { it }) whySound += "Some clips are silent"
        if (sounds.filterNotNull().any { !it.copies }) whySound += "The sound format can't be copied into an MP4"
        if (sounds.filterNotNull().distinctBy { it.key }.size > 1) whySound += "The clips have different sound formats"
    }

    val fps = moving.ifEmpty { filmed.ifEmpty { videos } }.maxOf { it.fps }
    // Pictures from the phone's gallery and most effects have no HDR version.
    val plain = stills || filmed.isNotEmpty() || p.clips.indices.any { p.transition(it)?.first?.frozen == true } ||
        p.bars.color.let { it != null && it != Bars.BLACK.color } && p.clips.indices.any { !p.fills(p.clips[it]) && shownSize(p.clips[it], videos[it]) != w to h }
    val hdr = !plain && videos.all { it.hdr && it.transfer == first.transfer }
    val flatten = !hdr && videos.any { it.hdr }
    if (flatten && plain) why += "HDR becomes normal colours, because of pictures, overlays, transitions or coloured bars"
    // The most demanding clip sets the bitrate. H.264 needs about 1.5 times as much as the newer codecs for the same picture.
    val needed = if (moving.isEmpty()) w * h * fps * .15 else moving.maxOf { v -> v.bitrate * (if (v.mime == H264) 1.0 else 1.5) }
    val same = if ((first.mime == H264 || first.still) && !hdr) H264 else H265
    val mimes = when {
        hdr -> listOf(H265)
        codec == CodecChoice.H264 -> listOf(H264, H265)
        codec == CodecChoice.H265 -> listOf(H265, H264)
        else -> listOf(same, if (same == H264) H265 else H264)
    }
    val bitrate = (needed / (if (same == H264 || mimes[0] == H264) 1.0 else 1.5) * fidelity.factor).coerceIn(1_000_000.0, 400_000_000.0).toInt()
    val picture = if (why.isEmpty()) Way.COPY else Way.ENCODE
    val sound = if (!anySound) Way.NONE else if (whySound.isEmpty()) Way.COPY else Way.ENCODE
    val soundBitrate = max(256_000, media.maxOf { it.sound?.bitrate ?: 0 }).coerceAtMost(320_000)
    val seconds = p.length / 1e6
    val pictureBytes = if (picture == Way.ENCODE) bitrate / 8.0 * seconds else p.clips.indices.sumOf { videos[it].bitrate / 8.0 * (p.clips[it].end - p.clips[it].start) / 1e6 }
    val soundBytes = when (sound) { Way.NONE -> 0.0; Way.ENCODE -> soundBitrate / 8.0 * seconds; Way.COPY -> media.maxOf { it.sound?.bitrate ?: 0 } / 8.0 * seconds }
    return ExportPlan(
        picture, why.toList(), sound, whySound.toList(), w, h, fps, mimes, bitrate, hdr, flatten,
        (first.rotation + p.clips[0].turns * 90) % 360, soundBitrate, (pictureBytes + soundBytes).toLong(),
    )
}

/** Frames per second to thin a faster clip out to, or null when every frame can stay. */
fun thinTo(c: Clip, v: VideoFacts, fps: Float): Float? = fps.takeIf { c.speed > 1f && v.fps * c.speed > fps * 1.05f }

/**
 * Colour matrix in rows of red, green, blue and offset, for values from 0 to 1.
 * HDR pictures are brighter than white and stored linearly, so there contrast has no fixed middle and is left as brightness.
 */
fun colorMatrix(t: Tone, linearHdr: Boolean = false): Array<FloatArray> {
    val s = 1 + t.saturation
    val gain = if (linearHdr) Math.pow(2.0, (t.brightness * 2 + t.contrast * .5f).toDouble()).toFloat() else if (t.contrast < 0) 1 + t.contrast * .8f else 1 + t.contrast * 1.5f
    val offset = if (linearHdr) 0f else .5f - .5f * gain + t.brightness * .5f
    val weights = if (linearHdr) floatArrayOf(.2627f, .678f, .0593f) else floatArrayOf(.2126f, .7152f, .0722f)
    val warm = floatArrayOf(1 + .22f * t.warmth, 1 + .03f * t.warmth, 1 - .22f * t.warmth)
    return Array(3) { row -> FloatArray(4) { col -> warm[row] * if (col == 3) offset else gain * (weights[col] * (1 - s) + if (row == col) s else 0f) } }
}

/** Where the whole, turned but uncropped picture has to go so that its cropped part fills the box as far as its shape allows, or all of it. */
class Fit(val scale: Float, val centerX: Float, val centerY: Float, val width: Float, val height: Float)

fun fit(fullWidth: Float, fullHeight: Float, crop: Area, boxWidth: Float, boxHeight: Float, fill: Boolean = false): Fit {
    val w = fullWidth * crop.width
    val h = fullHeight * crop.height
    val scale = if (fill) max(boxWidth / w, boxHeight / h) else min(boxWidth / w, boxHeight / h)
    return Fit(
        scale,
        boxWidth / 2 + (.5f - (crop.left + crop.right) / 2) * fullWidth * scale,
        boxHeight / 2 + (.5f - (crop.top + crop.bottom) / 2) * fullHeight * scale,
        w * scale, h * scale,
    )
}

/** Frame rates as people know them: 59.94 stays, 119.97 of a screen recording becomes 120. */
fun fpsLabel(fps: Float): String {
    val near = fps.roundToInt()
    if (abs(fps - near) < .05f || near > 61 && abs(fps - near) < 1f) return "$near"
    return String.format(java.util.Locale.ROOT, "%.2f", fps).trimEnd('0').trimEnd('.')
}

fun codecLabel(mime: String) = when (mime) {
    H264 -> "H.264"; H265 -> "H.265"; "video/av01" -> "AV1"; "video/x-vnd.on2.vp9" -> "VP9"; "video/dolby-vision" -> "Dolby Vision"
    "audio/mp4a-latm" -> "AAC"; "audio/opus" -> "Opus"
    else -> mime.substringAfter('/').uppercase()
}

/** The largest centred part with this shape. [ratio] is width by height in fractions of the picture, not in pixels. */
fun cropTo(ratio: Float): Area {
    val w = min(1f, ratio)
    val h = min(1f, 1 / ratio)
    return Area((1 - w) / 2, (1 - h) / 2, (1 + w) / 2, (1 + h) / 2)
}

/** Moves an edge or corner of the crop frame (-1 is left or top, 1 is right or bottom), or with 0 and 0 the whole frame. */
fun dragCrop(a: Area, x: Int, y: Int, dx: Float, dy: Float, ratio: Float?): Area {
    val least = .08f
    if (x == 0 && y == 0) {
        val mx = dx.coerceIn(-a.left, 1 - a.right)
        val my = dy.coerceIn(-a.top, 1 - a.bottom)
        return Area(a.left + mx, a.top + my, a.right + mx, a.bottom + my)
    }
    if (ratio == null) return Area(
        if (x < 0) (a.left + dx).coerceIn(0f, a.right - least) else a.left, if (y < 0) (a.top + dy).coerceIn(0f, a.bottom - least) else a.top,
        if (x > 0) (a.right + dx).coerceIn(a.left + least, 1f) else a.right, if (y > 0) (a.bottom + dy).coerceIn(a.top + least, 1f) else a.bottom,
    )
    // With a fixed shape the opposite corner stays where it is and the frame grows from there.
    val wanted = if (x != 0) a.width + dx * x else (a.height + dy * y) * ratio
    val roomX = if (x < 0) a.right else 1 - a.left
    val roomY = if (y < 0) a.bottom else 1 - a.top
    val w = wanted.coerceIn(min(least * max(1f, ratio), min(roomX, roomY * ratio)), min(roomX, roomY * ratio))
    val h = w / ratio
    val left = if (x < 0) a.right - w else a.left
    val top = if (y < 0) a.bottom - h else a.top
    return Area(left, top, min(1f, left + w), min(1f, top + h))
}

/** What is worse in the finished file than it was planned, in sentences. */
fun differences(plan: ExportPlan, made: VideoFacts): List<String> = buildList {
    if (made.shownWidth != plan.width || made.shownHeight != plan.height)
        add("Your phone's encoder can't make ${plan.width} × ${plan.height}, so the video has ${made.shownWidth} × ${made.shownHeight}.")
    if (plan.hdr && !made.hdr) add("Your phone can't encode HDR, so the video has normal colours.")
}
