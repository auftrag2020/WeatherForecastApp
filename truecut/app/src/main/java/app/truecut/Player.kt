package app.truecut

import android.content.Context
import android.view.TextureView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import app.truecut.edit.Clip
import app.truecut.edit.Music
import app.truecut.edit.Project
import kotlin.math.abs

/** What the editor screen needs from the preview. */
interface Preview {
    val playing: Boolean
    val error: String?
    fun attach(view: TextureView)
    fun show(project: Project)
    /** Where the preview is in the finished video. */
    fun now(): Long
    fun seek(time: Long)
    /** Shows a moment of a clip's own video, for trimming. */
    fun peek(clip: Int, sourceTime: Long)
    fun play()
    fun pause()
    fun scrubbing(on: Boolean)
    fun release()
}

/** Plays the clips straight from the original files, one after the other, with the music next to them. */
class ClipPlayer(context: Context) : Preview {
    override var playing by mutableStateOf(false)
        private set
    override var error by mutableStateOf<String?>(null)
        private set

    private var project = Project(0, "")
    private var pieces: List<Triple<String, Long, Long>> = emptyList()
    private var song: Music? = null

    private val sound = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()
    private val video = ExoPlayer.Builder(context).setAudioAttributes(sound, true).setHandleAudioBecomingNoisy(true).build()
    private val music = ExoPlayer.Builder(context).build()

    init {
        video.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { dress(); syncMusic(false) }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
                // The music waits when the picture has to load.
                if (isPlaying) syncMusic(true)
                music.playWhenReady = isPlaying
            }
            override fun onPlayerError(e: PlaybackException) { error = "The preview can't play this video (${e.errorCodeName})" }
        })
    }

    override fun attach(view: TextureView) = video.setVideoTextureView(view)

    private fun current(): Clip? = project.clips.getOrNull(video.currentMediaItemIndex)

    /** Speed and volume belong to the clip that is playing. */
    private fun dress() {
        val c = current() ?: return
        video.volume = c.volume
        if (video.playbackParameters.speed != c.speed) video.setPlaybackSpeed(c.speed)
    }

    override fun show(project: Project) {
        val at = now()
        this.project = project
        val new = project.clips.map { Triple(it.uri, it.start, it.end) }
        if (new != pieces) {
            pieces = new
            error = null
            video.setMediaItems(new.map { (uri, start, end) ->
                MediaItem.Builder().setUri(uri).setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionUs(start).setEndPositionUs(end).build()).build()
            }, false)
            seek(at)
            video.prepare()
        }
        if (project.music?.copy(volume = 0f) != song?.copy(volume = 0f)) {
            val m = project.music
            if (m == null) music.clearMediaItems() else {
                music.setMediaItem(
                    MediaItem.Builder().setUri(m.uri).setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionUs(m.from).setEndPositionUs(m.length).build()).build(),
                )
                music.repeatMode = if (m.loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                music.prepare()
            }
            song = m
            syncMusic(true)
        }
        song = project.music
        music.volume = project.music?.volume ?: 0f
        dress()
    }

    override fun now(): Long {
        val i = video.currentMediaItemIndex
        val c = project.clips.getOrNull(i) ?: return 0
        return project.startOf(i) + c.toTimeline(video.currentPosition * 1000).coerceIn(0, c.length)
    }

    override fun seek(time: Long) {
        val (i, source) = project.at(time) ?: return
        peek(i, source)
        syncMusic(true)
    }

    override fun peek(clip: Int, sourceTime: Long) {
        val c = project.clips.getOrNull(clip) ?: return
        // Just before the end, because at the end there is no picture left.
        video.seekTo(clip, (sourceTime - c.start).coerceIn(0, maxOf(0, c.end - c.start - 20_000)) / 1000)
        dress()
    }

    private fun syncMusic(force: Boolean) {
        val m = project.music ?: return
        val piece = m.length - m.from
        if (piece <= 0) return
        val t = now()
        val wanted = (if (m.loop) t % piece else t) / 1000
        if (!force && abs(music.currentPosition - wanted) < 150) return
        music.seekTo(wanted)
    }

    override fun play() {
        if (video.playbackState == Player.STATE_ENDED || now() >= project.length - 60_000) seek(0)
        if (video.playbackState == Player.STATE_IDLE) { error = null; video.prepare() }
        video.play()
    }

    override fun pause() = video.pause()
    override fun scrubbing(on: Boolean) { if (video.isScrubbingModeEnabled != on) video.isScrubbingModeEnabled = on }
    override fun release() { video.release(); music.release() }
}
