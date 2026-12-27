package app.orbrec

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class Codec(val label: String, val mime: String) { H264("H.264", "video/avc"), H265("H.265", "video/hevc") }
enum class Quality(val label: String, val bitsPerPixel: Double) { LOW("Low", .04), STANDARD("Standard", .07), HIGH("High", .11), MAX("Maximum", .16) }
enum class Direction(val label: String) { AUTO("As held"), PORTRAIT("Portrait"), LANDSCAPE("Landscape") }

/** What the ball does while the recording runs. */
enum class BallWhileRecording(val label: String, val hint: String) {
    GONE("Invisible", "Not on your screen and not in the video. Stop from the notification, the quick settings tile or by shaking."),
    TOUCHABLE("Invisible, but reacts to touch", "Not in the video. Tap twice where the ball was to stop. That spot can't be used by other apps."),
    FAINT("Faint", "See-through, on your screen and in the video. Tap to stop."),
    VISIBLE("Visible", "On your screen and in the video. Tap to stop."),
}

enum class BallAction(val label: String) { RECORD("Start recording"), OPEN("Open OrbRec"), HIDE("Remove the ball"), NOTHING("Nothing") }
enum class Look(val label: String) { SYSTEM("Like the phone"), LIGHT("Light"), DARK("Dark") }

data class Settings(
    /** Pixels on the short side of the screen, 0 for the same as the screen. */
    val resolution: Int = 1080,
    /** Frames per second, 0 for as many as the screen shows. */
    val fps: Int = 60,
    val codec: Codec = Codec.H264,
    val quality: Quality = Quality.HIGH,
    /** Mbit/s, 0 to work it out from the quality. */
    val bitrate: Int = 0,
    val direction: Direction = Direction.AUTO,

    val sound: Boolean = true,
    val stereo: Boolean = true,
    val soundBitrate: Int = 192,
    val volume: Int = 100,

    val ball: Boolean = false,
    val ballWhileRecording: BallWhileRecording = BallWhileRecording.GONE,
    val ballSize: Int = 56,
    val ballOpacity: Int = 90,
    val ballColor: Int = 0xffff4d5e.toInt(),
    val ballSnaps: Boolean = true,
    val ballTap: BallAction = BallAction.RECORD,
    val ballHold: BallAction = BallAction.OPEN,
    val ballAfterRestart: Boolean = false,

    val countdown: Int = 3,
    val vibrate: Boolean = true,
    val keepScreenOn: Boolean = true,
    val shakeToStop: Boolean = false,
    val shakeForce: Int = 2,
    val stopWithScreen: Boolean = true,
    /** Minutes, 0 for no limit. */
    val maxMinutes: Int = 0,
    /** Megabytes, 0 for no limit. */
    val maxMegabytes: Int = 0,

    val filePrefix: String = "OrbRec",
    val openAfter: Boolean = false,
    val look: Look = Look.SYSTEM,

    /** Overrules resolution, frames, quality and sound quality with the most this phone can give. */
    val max: Boolean = false,

    /** Not a choice of its own and not saved: worked out from "like the screen" right before recording. */
    val everyFrame: Boolean = false,
)

class SettingsStore(private val prefs: SharedPreferences) {
    private val flow = MutableStateFlow(load())
    val state: StateFlow<Settings> = flow
    val value get() = flow.value

    @Synchronized
    fun update(change: (Settings) -> Settings) {
        val s = change(flow.value)
        prefs.edit().apply {
            putInt("resolution", s.resolution); putInt("fps", s.fps); putString("codec", s.codec.name); putString("quality", s.quality.name)
            putInt("bitrate", s.bitrate); putString("direction", s.direction.name)
            putBoolean("sound", s.sound); putBoolean("stereo", s.stereo); putInt("soundBitrate", s.soundBitrate); putInt("volume", s.volume)
            putBoolean("ball", s.ball); putString("ballWhileRecording", s.ballWhileRecording.name); putInt("ballSize", s.ballSize)
            putInt("ballOpacity", s.ballOpacity); putInt("ballColor", s.ballColor); putBoolean("ballSnaps", s.ballSnaps)
            putString("ballTap", s.ballTap.name); putString("ballHold", s.ballHold.name); putBoolean("ballAfterRestart", s.ballAfterRestart)
            putInt("countdown", s.countdown); putBoolean("vibrate", s.vibrate); putBoolean("keepScreenOn", s.keepScreenOn)
            putBoolean("shakeToStop", s.shakeToStop); putInt("shakeForce", s.shakeForce); putBoolean("stopWithScreen", s.stopWithScreen)
            putInt("maxMinutes", s.maxMinutes); putInt("maxMegabytes", s.maxMegabytes)
            putString("filePrefix", s.filePrefix); putBoolean("openAfter", s.openAfter); putString("look", s.look.name); putBoolean("max", s.max)
        }.apply()
        flow.value = s
    }

    private inline fun <reified T : Enum<T>> SharedPreferences.enum(key: String, default: T): T =
        getString(key, null)?.let { name -> enumValues<T>().firstOrNull { it.name == name } } ?: default

    private fun load(): Settings = with(prefs) {
        val d = Settings()
        Settings(
            getInt("resolution", d.resolution), getInt("fps", d.fps), enum("codec", d.codec), enum("quality", d.quality),
            getInt("bitrate", d.bitrate), enum("direction", d.direction),
            getBoolean("sound", d.sound), getBoolean("stereo", d.stereo), getInt("soundBitrate", d.soundBitrate), getInt("volume", d.volume),
            getBoolean("ball", d.ball), enum("ballWhileRecording", d.ballWhileRecording), getInt("ballSize", d.ballSize),
            getInt("ballOpacity", d.ballOpacity), getInt("ballColor", d.ballColor), getBoolean("ballSnaps", d.ballSnaps),
            enum("ballTap", d.ballTap), enum("ballHold", d.ballHold), getBoolean("ballAfterRestart", d.ballAfterRestart),
            getInt("countdown", d.countdown), getBoolean("vibrate", d.vibrate), getBoolean("keepScreenOn", d.keepScreenOn),
            getBoolean("shakeToStop", d.shakeToStop), getInt("shakeForce", d.shakeForce), getBoolean("stopWithScreen", d.stopWithScreen),
            getInt("maxMinutes", d.maxMinutes), getInt("maxMegabytes", d.maxMegabytes),
            getString("filePrefix", null) ?: d.filePrefix, getBoolean("openAfter", d.openAfter), enum("look", d.look), getBoolean("max", d.max),
        )
    }

    companion object {
        @Volatile private var instance: SettingsStore? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: SettingsStore(context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)).also { instance = it }
        }
    }
}
