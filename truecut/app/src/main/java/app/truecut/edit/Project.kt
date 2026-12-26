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
data class Tone(val brightness: Float = 0f, val contrast: Float = 0f, val saturation: Float = 0f) {
    val isNeutral get() = this == Tone()
}

/** A piece of a video. All times are microseconds. The picture is mirrored first, then turned, then cropped. */
data class Clip(
    val id: Long,
    val uri: String,
    val start: Long,
    val end: Long,
    val speed: Float = 1f,
    val volume: Float = 1f,
    /** Clockwise quarter turns, 0 to 3. */
    val turns: Int = 0,
    val mirror: Boolean = false,
    val crop: Area = Area.ALL,
    val tone: Tone = Tone(),
) {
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
)

data class Music(val uri: String, val name: String, val length: Long, val volume: Float = .5f, val from: Long = 0, val loop: Boolean = true)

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
    val music: Music? = null,
    /** Without one the picture has the shape of the largest clip. */
    val frame: Frame? = null,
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

    fun newId() = 1 + max(clips.maxOfOrNull { it.id } ?: 0, captions.maxOfOrNull { it.id } ?: 0)

    fun edit(id: Long, change: (Clip) -> Clip) = copy(clips = clips.map { if (it.id == id) change(it) else it })
    fun editCaption(id: Long, change: (Caption) -> Caption) = copy(captions = captions.map { if (it.id == id) change(it) else it })
    fun remove(id: Long) = copy(clips = clips.filter { it.id != id }, captions = captions.filter { it.id != id })

    /** Cuts a clip in two at a time of its own video, or gives null if a piece would be too short. */
    fun split(id: Long, at: Long): Project? {
        val i = clips.indexOfFirst { it.id == id }
        val c = clips.getOrNull(i) ?: return null
        if (at - c.start < SHORTEST || c.end - at < SHORTEST) return null
        return copy(clips = clips.take(i) + c.copy(end = at) + c.copy(id = newId(), start = at) + clips.drop(i + 1))
    }

    fun duplicate(id: Long): Project {
        val i = clips.indexOfFirst { it.id == id }
        if (i < 0) return this
        return copy(clips = clips.take(i + 1) + clips[i].copy(id = newId()) + clips.drop(i + 1))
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

fun clampCaption(c: Caption, length: Long): Caption {
    val start = c.start.coerceIn(0, max(0, length - SHORTEST))
    return c.copy(start = start, end = c.end.coerceIn(min(start + SHORTEST, max(length, start)), max(length, start)))
}

// Saving

fun Project.toJson(): String = JSONObject().apply {
    put("id", id); put("name", name); put("changed", changed)
    put("clips", JSONArray(clips.map { c ->
        JSONObject().apply {
            put("id", c.id); put("uri", c.uri); put("start", c.start); put("end", c.end)
            put("speed", c.speed.toDouble()); put("volume", c.volume.toDouble()); put("turns", c.turns); put("mirror", c.mirror)
            put("crop", JSONArray(listOf(c.crop.left, c.crop.top, c.crop.right, c.crop.bottom).map { it.toDouble() }))
            put("tone", JSONArray(listOf(c.tone.brightness, c.tone.contrast, c.tone.saturation).map { it.toDouble() }))
        }
    }))
    put("captions", JSONArray(captions.map { c ->
        JSONObject().apply {
            put("id", c.id); put("text", c.text); put("start", c.start); put("end", c.end); put("x", c.x.toDouble()); put("y", c.y.toDouble())
            put("size", c.size.toDouble()); put("color", c.color); put("box", c.box)
            put("font", c.font.name); put("bold", c.bold); put("italic", c.italic)
        }
    }))
    frame?.let { f -> put("frame", JSONObject().apply { put("wide", f.wide); put("high", f.high); put("fill", f.fill) }) }
    music?.let { m ->
        put("music", JSONObject().apply {
            put("uri", m.uri); put("name", m.name); put("length", m.length); put("volume", m.volume.toDouble()); put("from", m.from); put("loop", m.loop)
        })
    }
}.toString()

fun projectFromJson(json: String): Project {
    fun JSONArray.objects() = List(length()) { getJSONObject(it) }
    fun JSONArray.floats() = List(length()) { getDouble(it).toFloat() }
    fun JSONObject.float(key: String) = getDouble(key).toFloat()
    val o = JSONObject(json)
    return Project(
        o.getLong("id"), o.getString("name"), o.getLong("changed"),
        o.getJSONArray("clips").objects().map { c ->
            val crop = c.getJSONArray("crop").floats()
            val tone = c.getJSONArray("tone").floats()
            Clip(
                c.getLong("id"), c.getString("uri"), c.getLong("start"), c.getLong("end"), c.float("speed"), c.float("volume"), c.getInt("turns"),
                c.getBoolean("mirror"), Area(crop[0], crop[1], crop[2], crop[3]), Tone(tone[0], tone[1], tone[2]),
            )
        },
        o.getJSONArray("captions").objects().map { c ->
            Caption(
                c.getLong("id"), c.getString("text"), c.getLong("start"), c.getLong("end"), c.float("x"), c.float("y"), c.float("size"), c.getInt("color"),
                c.getBoolean("box"),
                // Projects from the first version don't have these.
                Lettering.entries.firstOrNull { it.name == c.optString("font") } ?: Lettering.STANDARD, c.optBoolean("bold", true), c.optBoolean("italic", false),
            )
        },
        o.optJSONObject("music")?.let { m -> Music(m.getString("uri"), m.getString("name"), m.getLong("length"), m.float("volume"), m.getLong("from"), m.getBoolean("loop")) },
        o.optJSONObject("frame")?.let { f -> Frame(f.getInt("wide"), f.getInt("high"), f.getBoolean("fill")) },
    )
}
