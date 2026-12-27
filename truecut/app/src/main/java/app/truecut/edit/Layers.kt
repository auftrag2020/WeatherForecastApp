package app.truecut.edit

import kotlin.math.max
import kotlin.math.min

/** A picture or video that is shown turned, mirrored and cropped. */
interface Shot {
    val uri: String
    /** Clockwise quarter turns, 0 to 3. */
    val turns: Int
    val mirror: Boolean
    val crop: Area
    /** Nothing but black, made by the app itself. It takes any shape. */
    val blank: Boolean get() = uri.substringAfterLast('/').startsWith(BLANK)
}

/** How the names of the black pictures start. */
const val BLANK = "black-"

enum class Mask(val label: String) { NONE("Rectangle"), ROUND("Rounded"), CIRCLE("Oval") }

/** How a text or an overlay comes and goes. */
enum class Anim(val label: String, val forTexts: Boolean = false) {
    NONE("None"), FADE("Fade"), ZOOM("Zoom"), POP("Pop"), UP("Up"), DOWN("Down"), LEFT("Left"), RIGHT("Right"), SPIN("Spin"), TYPE("Typewriter", true),
}

/** A picture or video on top of the clips. Times are microseconds of the finished video. */
data class Overlay(
    val id: Long,
    override val uri: String,
    val start: Long,
    val end: Long,
    /** Where a video starts in its own file. */
    val from: Long = 0,
    /** Middle, in fractions of the picture. */
    val x: Float = .5f,
    val y: Float = .5f,
    /** Width as a fraction of the picture's width. */
    val size: Float = .5f,
    /** Degrees, clockwise. */
    val angle: Float = 0f,
    val opacity: Float = 1f,
    override val turns: Int = 0,
    override val mirror: Boolean = false,
    override val crop: Area = Area.ALL,
    val mask: Mask = Mask.NONE,
    val volume: Float = 1f,
    val enter: Anim = Anim.NONE,
    val leave: Anim = Anim.NONE,
) : Shot

val OVERLAYS = .05f..3f

/** How something animated is shown at one moment. Distances are fractions of the picture. */
data class Pose(val dx: Float = 0f, val dy: Float = 0f, val scale: Float = 1f, val angle: Float = 0f, val alpha: Float = 1f, val letters: Float = 1f) {
    companion object { val REST = Pose() }
}

/** How long coming and going take. */
private const val ANIMATION = 500_000L

fun pose(enter: Anim, leave: Anim, start: Long, end: Long, time: Long): Pose {
    val each = min(ANIMATION, (end - start) / 2).coerceAtLeast(1)
    // Typing takes as long as there are letters to read, but leaves time to read them.
    val into = (time - start) / (if (enter == Anim.TYPE) max(each, (end - start) / 2) else each).toFloat()
    val left = (end - time) / each.toFloat()
    return when {
        into < 1 && enter != Anim.NONE -> pose(enter, into.coerceIn(0f, 1f), 1)
        left < 1 && leave != Anim.NONE -> pose(leave, left.coerceIn(0f, 1f), -1)
        else -> Pose.REST
    }
}

/** [p] is 0 for gone and 1 for there. Things leave in the direction they were moving in. */
private fun pose(a: Anim, p: Float, way: Int): Pose {
    val soft = 1 - (1 - p) * (1 - p) * (1 - p)
    val away = (1 - soft) * way
    return when (a) {
        Anim.NONE -> Pose.REST
        Anim.FADE -> Pose(alpha = p)
        Anim.ZOOM -> Pose(scale = .3f + .7f * soft, alpha = p)
        // A little too large before it settles.
        Anim.POP -> { val q = p - 1; Pose(scale = max(0f, 1 + 2.7f * q * q * q + 1.7f * q * q), alpha = min(1f, p * 3)) }
        Anim.UP -> Pose(dy = away * .4f, alpha = p)
        Anim.DOWN -> Pose(dy = -away * .4f, alpha = p)
        Anim.LEFT -> Pose(dx = away * .5f, alpha = p)
        Anim.RIGHT -> Pose(dx = -away * .5f, alpha = p)
        Anim.SPIN -> Pose(scale = .2f + .8f * soft, angle = -180 * away, alpha = p)
        Anim.TYPE -> Pose(letters = p)
    }
}

/** How a clip follows the one before it. [frozen] ones show the last picture of that clip for as long as they take. */
enum class Transition(val label: String, val frozen: Boolean = true) {
    NONE("None", false), DISSOLVE("Dissolve"), BLACK("Black", false), WHITE("Flash", false), SLIDE_LEFT("Slide left"), SLIDE_UP("Slide up"),
    WIPE("Wipe"), CIRCLE("Circle"), ZOOM("Zoom"), SPIN("Spin"),
}

/** The transition at the start of a clip, or null. */
fun Project.transition(index: Int): Pair<Transition, Long>? {
    val c = clips.getOrNull(index) ?: return null
    if (index == 0 || c.enter == Transition.NONE) return null
    return c.enter to min(c.enterTime, min(c.length, clips[index - 1].length))
}

/** A slow movement over the whole length of a clip, for pictures most of all. */
enum class Motion(val label: String) { NONE("None"), IN("Zoom in"), OUT("Zoom out"), LEFT("Move left"), RIGHT("Move right"), UP("Move up"), DOWN("Move down") }

/** How much larger the picture is shown, and how far its middle is moved, in fractions of the finished picture. */
class View(val scale: Float, val dx: Float, val dy: Float)

fun view(m: Motion, progress: Float): View {
    val p = progress.coerceIn(0f, 1f)
    val across = .1f - .2f * p
    return when (m) {
        Motion.NONE -> View(1f, 0f, 0f)
        Motion.IN -> View(1 + .25f * p, 0f, 0f)
        Motion.OUT -> View(1.25f - .25f * p, 0f, 0f)
        Motion.LEFT -> View(1.2f, across, 0f)
        Motion.RIGHT -> View(1.2f, -across, 0f)
        Motion.UP -> View(1.2f, 0f, across)
        Motion.DOWN -> View(1.2f, 0f, -across)
    }
}

/** What fills the space next to a clip of another shape. */
enum class Bars(val label: String, val color: Int?) {
    BLACK("Black", 0xff000000.toInt()), BLUR("Blurred", null), WHITE("White", -1), GREY("Grey", 0xff3a3f47.toInt()), BLUE("Blue", 0xff16325c.toInt()),
    PINK("Pink", 0xffffc2d9.toInt()), YELLOW("Yellow", 0xffffe08a.toInt()),
}

/** Ready-made looks. Each is a colour matrix, like the ones from [colorMatrix]. */
enum class Filter(val label: String, private val tone: Tone = Tone(), private val mix: FloatArray? = null) {
    NONE("Original"),
    VIVID("Vivid", Tone(0f, .12f, .4f)),
    WARM("Warm", Tone(.02f, .05f, .1f, .55f)),
    COOL("Cool", Tone(0f, .06f, 0f, -.55f)),
    CINEMA("Cinema", Tone(-.03f, .18f, -.1f), floatArrayOf(1.06f, .02f, -.04f, 0f, 0f, .99f, .03f, 0f, -.05f, .1f, .97f, .02f)),
    SUNSET("Sunset", Tone(0f, .05f, .15f), floatArrayOf(1.12f, .06f, 0f, .02f, 0f, .92f, .02f, 0f, .06f, 0f, .92f, .03f)),
    FOREST("Forest", Tone(-.02f, .08f, 0f), floatArrayOf(.92f, .05f, 0f, 0f, .02f, 1.06f, 0f, .01f, 0f, .08f, .86f, 0f)),
    FADED("Faded", Tone(.06f, -.3f, -.25f)),
    VINTAGE("Vintage", Tone(.04f, -.12f, -.35f, .4f), floatArrayOf(1f, 0f, 0f, .03f, 0f, .97f, 0f, .02f, 0f, 0f, .85f, .06f)),
    SEPIA("Sepia", mix = floatArrayOf(.393f, .769f, .189f, 0f, .349f, .686f, .168f, 0f, .272f, .534f, .131f, 0f)),
    MONO("Black & white", Tone(0f, .05f, -1f)),
    NOIR("Noir", Tone(-.02f, .3f, -1f));

    fun matrix(linearHdr: Boolean): Array<FloatArray> {
        val t = colorMatrix(tone, linearHdr)
        val m = mix ?: return t
        // Light above white has no fixed end in HDR, so nothing is added there.
        return after(Array(3) { r -> FloatArray(4) { c -> if (c == 3 && linearHdr) 0f else m[r * 4 + c] } }, t)
    }
}

/** The colour matrix that does [first] and then [then]. */
private fun after(then: Array<FloatArray>, first: Array<FloatArray>) = Array(3) { r ->
    FloatArray(4) { c -> (0..2).sumOf { k -> (then[r][k] * first[k][c]).toDouble() }.toFloat() + if (c == 3) then[r][3] else 0f }
}

/** Filter and colour changes of a clip together, or null when it keeps its colours. */
fun lookMatrix(c: Clip, linearHdr: Boolean = false): Array<FloatArray>? {
    val filtered = c.filter != Filter.NONE && c.strength > 0f
    if (!filtered && c.tone.isNeutral) return null
    val tone = colorMatrix(c.tone, linearHdr)
    if (!filtered) return tone
    val full = c.filter.matrix(linearHdr)
    return after(tone, Array(3) { r -> FloatArray(4) { col -> full[r][col] * c.strength + if (r == col) 1 - c.strength else 0f } })
}

/** Loudness from 0 to 1 that rises at the start and falls at the end. All in microseconds. */
fun fade(at: Long, length: Long, fadeIn: Long, fadeOut: Long): Float {
    val up = if (fadeIn > 0) at / fadeIn.toFloat() else 1f
    val down = if (fadeOut > 0) (length - at) / fadeOut.toFloat() else 1f
    return min(up, down).coerceIn(0f, 1f)
}

/** Puts things that are there at the same time into different rows, as few as possible. */
fun rows(items: List<Triple<Long, Long, Long>>): Map<Long, Int> {
    val ends = ArrayList<Long>()
    return items.sortedBy { it.second }.associate { (id, start, end) ->
        val row = ends.indexOfFirst { it <= start }.let { if (it >= 0) it else { ends += 0L; ends.lastIndex } }
        ends[row] = end
        id to row
    }
}
