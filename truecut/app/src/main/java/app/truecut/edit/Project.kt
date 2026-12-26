package app.truecut.edit

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** Part of a picture, in fractions of its width and height. */
data class Area(val left: Float = 0f, val top: Float = 0f, val right: Float = 1f, val bottom: Float = 1f) {
    val width get() = right - left
    val height get() = bottom - top
    val isAll get() = this == ALL

    /** The same part after the picture was turned clockwise by 90 degrees. */
    fun turned() = Area(1 - bottom, left, 1 - top, right)
    fun mirrored() = Area(1 - right, top, 1 - left, bottom)

    companion object { val ALL = Area() }
}

/** Colour changes, each from -1 to 1 with 0 for no change. */
data class Tone(val brightness: Float = 0f, val contrast: Float = 0f, val saturation: Float = 0f, val warmth: Float = 0f) {
    val isNeutral get() = this == Tone()
}

/** A piece of a video, or a picture for as long as it is shown. All times are microseconds. The picture is mirrored first, then turned, then cropped. */
data class Clip(
    val id: Long,
    override val uri: String,
    val start: Long,
    val end: Long,
    val speed: Float = 1f,
    val volume: Float = 1f,
    override val turns: Int = 0,
    override val mirror: Boolean = false,
    override val crop: Area = Area.ALL,
    val tone: Tone = Tone(),
    val filter: Filter = Filter.NONE,
    /** How much of the filter is used, from 0 to 1. */
    val strength: Float = 1f,
    /** Darker corners, from 0 to 1. */
    val vignette: Float = 0f,
    val motion: Motion = Motion.NONE,
    /** How this clip follows the one before it. */
    val enter: Transition = Transition.NONE,
    val enterTime: Long = 600_000,
    /** How long the sound takes to come and go. */
    val fadeIn: Long = 0,
    val fadeOut: Long = 0,
) : Shot {
    /** Length in the finished video. */
    val length get() = toTimeline(end - start)
    fun toTimeline(sourceTime: Long) = if (speed == 1f) sourceTime else (sourceTime / speed.toDouble()).roundToLong()
    fun toSource(timelineTime: Long) = if (speed == 1f) timelineTime else (timelineTime * speed.toDouble()).roundToLong()
}

/** The fonts for texts. They come with the app, so they look the same on every phone. [file] is empty for the phone's own font. */
enum class Lettering(val label: String, val file: String, val look: Look, val hasBold: Boolean = false) {
    STANDARD("Standard", "", Look.CLEAN, true), POPPINS("Poppins", "Poppins", Look.CLEAN, true), MONTSERRAT("Montserrat", "Montserrat", Look.CLEAN, true),
    SPARTAN("League Spartan", "LeagueSpartan", Look.CLEAN, true), RUBIK("Rubik", "Rubik", Look.CLEAN, true), OSWALD("Oswald", "Oswald", Look.CLEAN, true),
    TEKO("Teko", "Teko", Look.CLEAN, true), MONO("Roboto Mono", "RobotoMono", Look.CLEAN, true),

    HEAVY("Montserrat Black", "MontserratBlack", Look.STRONG), ANTON("Anton", "Anton", Look.STRONG), ARCHIVO("Archivo Black", "ArchivoBlack", Look.STRONG),
    BEBAS("Bebas Neue", "BebasNeue", Look.STRONG), BUNGEE("Bungee", "Bungee", Look.STRONG), RUSSO("Russo One", "RussoOne", Look.STRONG),
    OPS("Black Ops One", "BlackOpsOne", Look.STRONG),

    LUCKIEST("Luckiest Guy", "LuckiestGuy", Look.FUN), BANGERS("Bangers", "Bangers", Look.FUN), TITAN("Titan One", "TitanOne", Look.FUN),
    FREDOKA("Fredoka", "Fredoka", Look.FUN, true), RIGHTEOUS("Righteous", "Righteous", Look.FUN), COMIC("Comic Neue", "ComicNeue", Look.FUN, true),

    ABRIL("Abril Fatface", "AbrilFatface", Look.ELEGANT), PLAYFAIR("Playfair", "PlayfairDisplay", Look.ELEGANT, true),
    DM_SERIF("DM Serif Display", "DMSerifDisplay", Look.ELEGANT), CINZEL("Cinzel", "Cinzel", Look.ELEGANT, true), VIBES("Great Vibes", "GreatVibes", Look.ELEGANT),

    PACIFICO("Pacifico", "Pacifico", Look.HANDWRITTEN), LOBSTER("Lobster", "Lobster", Look.HANDWRITTEN), MARKER("Permanent Marker", "PermanentMarker", Look.HANDWRITTEN),
    DANCING("Dancing Script", "DancingScript", Look.HANDWRITTEN, true), SATISFY("Satisfy", "Satisfy", Look.HANDWRITTEN), CAVEAT("Caveat", "Caveat", Look.HANDWRITTEN, true),

    PIXEL("Press Start 2P", "PressStart", Look.EFFECT), ORBITRON("Orbitron", "Orbitron", Look.EFFECT, true), GLITCH("Rubik Glitch", "RubikGlitch", Look.EFFECT),
    NEON("Monoton", "Monoton", Look.EFFECT), HORROR("Creepster", "Creepster", Look.EFFECT), TYPEWRITER("Special Elite", "SpecialElite", Look.EFFECT),
}

/** The groups in the font picker. */
enum class Look(val label: String) { STRONG("Strong"), CLEAN("Clean"), FUN("Fun"), ELEGANT("Elegant"), HANDWRITTEN("Handwritten"), EFFECT("Effects") }

/** The smallest and largest letters, see [Caption.size]. */
val LETTERS = .02f..0.6f

data class Caption(
    val id: Long,
    val text: String,
    val start: Long,
    val end: Long,
    /** Middle of the text, in fractions of the picture. */
    val x: Float = .5f,
    val y: Float = .8f,
    /** Letter height as a fraction of the picture's short side. */
    val size: Float = .08f,
    val color: Int = -1,
    val box: Boolean = true,
    val font: Lettering = Lettering.STANDARD,
    val bold: Boolean = true,
    val italic: Boolean = false,
    /** Degrees, clockwise. */
    val angle: Float = 0f,
    val opacity: Float = 1f,
    val outline: Boolean = false,
    val enter: Anim = Anim.NONE,
    val leave: Anim = Anim.NONE,
)

/** Music, a recorded voice or the sound of another video, next to the clips' own sound. */
data class Music(
    val uri: String, val name: String,
    /** Length of the file. */
    val length: Long,
    val volume: Float = .5f,
    /** Where it starts in its own file. */
    val from: Long = 0,
    val loop: Boolean = true,
    val id: Long = 0,
    /** When it is heard in the finished video. */
    val start: Long = 0,
    val end: Long = Long.MAX_VALUE,
    val fadeIn: Long = 0,
    val fadeOut: Long = 0,
) {
    /** When it stops, in a video of this length. */
    fun stops(total: Long): Long = min(min(end, total), if (loop) total else start + length - from)
    fun loudness(time: Long, total: Long) = volume * fade(time - start, stops(total) - start, fadeIn, fadeOut)
}

const val SHORTEST = 100_000L

/** The shape of the finished picture. The clips are either shown whole, with black bars, or fill it and lose what sticks out. */
data class Frame(val wide: Int, val high: Int, val fill: Boolean = false) {
    val ratio get() = wide / high.toFloat()
    val label get() = "$wide:$high"
}

data class Project(
    val id: Long,
    val name: String,
    val changed: Long = 0,
    val clips: List<Clip> = emptyList(),
    val captions: List<Caption> = emptyList(),
    val sounds: List<Music> = emptyList(),
    /** Without one the picture has the shape of the largest clip. */
    val frame: Frame? = null,
    /** The last one is on top. */
    val overlays: List<Overlay> = emptyList(),
    val bars: Bars = Bars.BLACK,
) {
    val length get() = clips.sumOf { it.length }

    fun startOf(index: Int): Long { var t = 0L; for (i in 0 until index) t += clips[i].length; return t }

    /** Which clip is seen at a time, and where in its own video that is. */
    fun at(time: Long): Pair<Int, Long>? {
        if (clips.isEmpty()) return null
        var from = 0L
        clips.forEachIndexed { i, c ->
            if (time < from + c.length || i == clips.lastIndex) return i to (c.start + c.toSource(time - from)).coerceIn(c.start, c.end)
            from += c.length
        }
        return null
    }

    private val ids get() = clips.map { it.id } + captions.map { it.id } + overlays.map { it.id } + sounds.map { it.id }
    fun newId() = 1 + (ids.maxOrNull() ?: 0)
    fun has(id: Long) = id in ids

    /** All files this project is made of. */
    val files get() = (clips.map { it.uri } + overlays.map { it.uri } + sounds.map { it.uri }).distinct()

    fun edit(id: Long, change: (Clip) -> Clip) = copy(clips = clips.map { if (it.id == id) change(it) else it })
    fun editCaption(id: Long, change: (Caption) -> Caption) = copy(captions = captions.map { if (it.id == id) change(it) else it })
    fun editOverlay(id: Long, change: (Overlay) -> Overlay) = copy(overlays = overlays.map { if (it.id == id) change(it) else it })
    fun editSound(id: Long, change: (Music) -> Music) = copy(sounds = sounds.map { if (it.id == id) change(it) else it })
    fun remove(id: Long) = copy(
        clips = clips.filter { it.id != id }, captions = captions.filter { it.id != id }, overlays = overlays.filter { it.id != id }, sounds = sounds.filter { it.id != id },
    )

    /** Cuts a clip in two at a time of its own video, or gives null if a piece would be too short. */
    fun split(id: Long, at: Long): Project? {
        val i = clips.indexOfFirst { it.id == id }
        val c = clips.getOrNull(i) ?: return null
        if (at - c.start < SHORTEST || c.end - at < SHORTEST) return null
        return copy(clips = clips.take(i) + c.copy(end = at, fadeOut = 0) + c.copy(id = newId(), start = at, enter = Transition.NONE, fadeIn = 0) + clips.drop(i + 1))
    }

    /** The copy gets [newId]. */
    fun duplicate(id: Long): Project {
        val i = clips.indexOfFirst { it.id == id }
        // A little to the side, so that it is seen.
        fun aside(v: Float) = if (v < .9f) v + .06f else v - .06f
        return if (i >= 0) copy(clips = clips.take(i + 1) + clips[i].copy(id = newId()) + clips.drop(i + 1))
        else copy(
            captions = captions + captions.filter { it.id == id }.map { it.copy(id = newId(), y = aside(it.y)) },
            overlays = overlays + overlays.filter { it.id == id }.map { it.copy(id = newId(), x = aside(it.x), y = aside(it.y)) },
        )
    }

    /** Puts a picture where the clip [id] is at [at] in its own video, and cuts the clip there. The picture looks like the clip. */
    fun freeze(id: Long, at: Long, picture: String, length: Long): Pair<Project, Long>? {
        val i = clips.indexOfFirst { it.id == id }
        val c = clips.getOrNull(i) ?: return null
        val cut = split(id, at)
        val p = cut ?: this
        // Right at the edge of a clip there is nothing to cut.
        val to = if (cut != null || at - c.start >= c.end - at) i + 1 else i
        val still = c.copy(id = p.newId(), uri = picture, start = 0, end = length, speed = 1f, motion = Motion.NONE, enter = Transition.NONE, fadeIn = 0, fadeOut = 0)
        return p.copy(clips = p.clips.take(to) + still + p.clips.drop(to)) to still.id
    }

    /** Changes which overlay is on top. */
    fun raise(id: Long, top: Boolean): Project {
        val o = overlays.firstOrNull { it.id == id } ?: return this
        return copy(overlays = if (top) overlays - o + o else listOf(o) + (overlays - o))
    }

    fun move(id: Long, by: Int): Project {
        val i = clips.indexOfFirst { it.id == id }
        val to = i + by
        if (i < 0 || to !in clips.indices) return this
        return copy(clips = clips.toMutableList().apply { add(to, removeAt(i)) })
    }
}

/** The time closest to [time] at which a cut keeps the original data, or null when there is none inside the limits. */
fun nearestKeyframe(keyframes: LongArray, time: Long, from: Long, to: Long): Long? {
    val i = keyframes.binarySearch(time)
    if (i >= 0) return time.takeIf { it in from..to }
    val after = -i - 1
    // The closest one can lie outside the limits while the one on the other side is fine.
    return listOfNotNull(keyframes.getOrNull(after - 1), keyframes.getOrNull(after)).filter { it in from..to }.minByOrNull { kotlin.math.abs(it - time) }
}

/** Times that lie inside a video of this length. */
private fun inside(start: Long, end: Long, length: Long): Pair<Long, Long> {
    val from = start.coerceIn(0, max(0, length - SHORTEST))
    return from to end.coerceIn(min(from + SHORTEST, max(length, from)), max(length, from))
}

fun clampCaption(c: Caption, length: Long): Caption = inside(c.start, c.end, length).let { (from, to) -> c.copy(start = from, end = to) }
fun clampOverlay(o: Overlay, length: Long): Overlay = inside(o.start, o.end, length).let { (from, to) -> o.copy(start = from, end = to) }

// Saving

fun Project.toJson(): String = JSONObject().apply {
    put("id", id); put("name", name); put("changed", changed)
    put("clips", JSONArray(clips.map { c ->
        JSONObject().apply {
            put("id", c.id); put("uri", c.uri); put("start", c.start); put("end", c.end)
            put("speed", c.speed.toDouble()); put("volume", c.volume.toDouble()); put("turns", c.turns); put("mirror", c.mirror)
            put("crop", JSONArray(listOf(c.crop.left, c.crop.top, c.crop.right, c.crop.bottom).map { it.toDouble() }))
            put("tone", JSONArray(listOf(c.tone.brightness, c.tone.contrast, c.tone.saturation, c.tone.warmth).map { it.toDouble() }))
            put("filter", c.filter.name); put("strength", c.strength.toDouble()); put("vignette", c.vignette.toDouble()); put("motion", c.motion.name)
            put("enter", c.enter.name); put("enterTime", c.enterTime); put("fadeIn", c.fadeIn); put("fadeOut", c.fadeOut)
        }
    }))
    put("captions", JSONArray(captions.map { c ->
        JSONObject().apply {
            put("id", c.id); put("text", c.text); put("start", c.start); put("end", c.end); put("x", c.x.toDouble()); put("y", c.y.toDouble())
            put("size", c.size.toDouble()); put("color", c.color); put("box", c.box)
            put("font", c.font.name); put("bold", c.bold); put("italic", c.italic)
            put("angle", c.angle.toDouble()); put("opacity", c.opacity.toDouble()); put("outline", c.outline); put("enter", c.enter.name); put("leave", c.leave.name)
        }
    }))
    frame?.let { f -> put("frame", JSONObject().apply { put("wide", f.wide); put("high", f.high); put("fill", f.fill) }) }
    put("sounds", JSONArray(sounds.map { m ->
        JSONObject().apply {
            put("uri", m.uri); put("name", m.name); put("length", m.length); put("volume", m.volume.toDouble()); put("from", m.from); put("loop", m.loop)
            put("id", m.id); put("start", m.start); put("end", m.end); put("fadeIn", m.fadeIn); put("fadeOut", m.fadeOut)
        }
    }))
    put("overlays", JSONArray(overlays.map { o ->
        JSONObject().apply {
            put("id", o.id); put("uri", o.uri); put("start", o.start); put("end", o.end); put("from", o.from); put("x", o.x.toDouble()); put("y", o.y.toDouble())
            put("size", o.size.toDouble()); put("angle", o.angle.toDouble()); put("opacity", o.opacity.toDouble()); put("turns", o.turns); put("mirror", o.mirror)
            put("crop", JSONArray(listOf(o.crop.left, o.crop.top, o.crop.right, o.crop.bottom).map { it.toDouble() }))
            put("mask", o.mask.name); put("volume", o.volume.toDouble()); put("enter", o.enter.name); put("leave", o.leave.name)
        }
    }))
    put("bars", bars.name)
}.toString()

fun projectFromJson(json: String): Project {
    fun JSONArray.objects() = List(length()) { getJSONObject(it) }
    fun JSONArray.floats() = List(length()) { getDouble(it).toFloat() }
    fun JSONObject.float(key: String) = getDouble(key).toFloat()
    fun JSONObject.area(key: String) = getJSONArray(key).floats().let { Area(it[0], it[1], it[2], it[3]) }
    // Whatever older versions didn't save yet gets its usual value.
    fun JSONObject.float(key: String, usual: Float) = optDouble(key, usual.toDouble()).toFloat()
    val o = JSONObject(json)
    val project = Project(
        o.getLong("id"), o.getString("name"), o.getLong("changed"),
        o.getJSONArray("clips").objects().map { c ->
            val tone = c.getJSONArray("tone").floats()
            Clip(
                c.getLong("id"), c.getString("uri"), c.getLong("start"), c.getLong("end"), c.float("speed"), c.float("volume"), c.getInt("turns"),
                c.getBoolean("mirror"), c.area("crop"), Tone(tone[0], tone[1], tone[2], tone.getOrElse(3) { 0f }),
                c.named("filter", Filter.NONE), c.float("strength", 1f), c.float("vignette", 0f), c.named("motion", Motion.NONE),
                c.named("enter", Transition.NONE), c.optLong("enterTime", 600_000), c.optLong("fadeIn"), c.optLong("fadeOut"),
            )
        },
        o.getJSONArray("captions").objects().map { c ->
            Caption(
                c.getLong("id"), c.getString("text"), c.getLong("start"), c.getLong("end"), c.float("x"), c.float("y"), c.float("size"), c.getInt("color"),
                c.getBoolean("box"),
                c.named("font", Lettering.STANDARD), c.optBoolean("bold", true), c.optBoolean("italic", false),
                c.float("angle", 0f), c.float("opacity", 1f), c.optBoolean("outline"), c.named("enter", Anim.NONE), c.named("leave", Anim.NONE),
            )
        },
        o.optJSONArray("sounds")?.objects().orEmpty().map { it.sound() },
        o.optJSONObject("frame")?.let { f -> Frame(f.getInt("wide"), f.getInt("high"), f.getBoolean("fill")) },
        o.optJSONArray("overlays")?.objects().orEmpty().map { v ->
            Overlay(
                v.getLong("id"), v.getString("uri"), v.getLong("start"), v.getLong("end"), v.getLong("from"), v.float("x"), v.float("y"), v.float("size"), v.float("angle"),
                v.float("opacity"), v.getInt("turns"), v.getBoolean("mirror"), v.area("crop"), v.named("mask", Mask.NONE), v.float("volume"),
                v.named("enter", Anim.NONE), v.named("leave", Anim.NONE),
            )
        },
        o.named("bars", Bars.BLACK),
    )
    // Until version 1.2 there was one piece of music, from start to end.
    return o.optJSONObject("music")?.let { m -> project.copy(sounds = listOf(m.sound().copy(id = project.newId()))) } ?: project
}

private inline fun <reified T : Enum<T>> JSONObject.named(key: String, usual: T): T = enumValues<T>().firstOrNull { it.name == optString(key) } ?: usual

private fun JSONObject.sound() = Music(
    getString("uri"), getString("name"), getLong("length"), getDouble("volume").toFloat(), getLong("from"), getBoolean("loop"),
    optLong("id"), optLong("start"), optLong("end", Long.MAX_VALUE), optLong("fadeIn"), optLong("fadeOut"),
)
