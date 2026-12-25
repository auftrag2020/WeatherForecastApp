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
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import app.truecut.edit.Clip
import app.truecut.edit.Music
import app.truecut.edit.Project
import app.truecut.media.Probe
import java.util.concurrent.CopyOnWriteArraySet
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
    /** The clip that is loaded in full at the moment, because an edge is dragged and may go past where it was. */
    private var whole: Int? = null

    /** Decoders of the phone that broke down on the clip that is playing. */
    private val broken = CopyOnWriteArraySet<String>()
    private fun decoders(mime: String, secure: Boolean, tunneling: Boolean): List<MediaCodecInfo> {
        val all = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
        return all.filter { it.name !in broken }.ifEmpty { all }
    }

    private val sound = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()
    private val video = ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true).setMediaCodecSelector(::decoders)).setAudioAttributes(sound, true).setHandleAudioBecomingNoisy(true).build()
    private val music = ExoPlayer.Builder(context).build()

    init {
        video.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { broken.clear(); dress(); syncMusic(false) }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
                // The music waits when the picture has to load.
                if (isPlaying) syncMusic(true)
                music.playWhenReady = isPlaying
            }
            override fun onPlayerError(e: PlaybackException) = recover(e)
            override fun onRenderedFirstFrame() { error = null }
        })
    }

    /** One clip that the phone can't play must not stop the others: first another decoder gets a try, then the preview goes on with the next clip. */
    private fun recover(e: PlaybackException) {
        val decoder = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<MediaCodecDecoderException>().firstOrNull()?.codecInfo?.name
        val i = video.currentMediaItemIndex
        if (decoder != null && broken.add(decoder)) { video.prepare(); return }
        error = "This phone can't show clip ${i + 1} in the preview (${e.errorCodeName})"
        if (video.playWhenReady && i < project.clips.lastIndex) { video.seekTo(i + 1, 0); video.prepare() } else video.pause()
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
        if (new != pieces || whole != null) {
            whole = null
            pieces = new
            error = null
            video.setMediaItems(new.map(::item), false)
            seek(at)
            video.prepare()
        }
        if (project.music?.copy(volume = 0f) != song?.copy(volume = 0f)) {
            val m = project.music
            if (m == null) music.clearMediaItems() else {
                music.setMediaItem(
                    MediaItem.Builder().setUri(Probe.source(m.uri)).setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionUs(m.from).setEndPositionUs(m.length).build()).build(),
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

    private fun item(piece: Triple<String, Long, Long>) = MediaItem.Builder().setUri(Probe.source(piece.first))
        .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionUs(piece.second).setEndPositionUs(piece.third).build()).build()

    override fun now(): Long {
        val i = video.currentMediaItemIndex
        val c = project.clips.getOrNull(i) ?: return 0
        val skipped = if (whole == i) c.start else 0
        return project.startOf(i) + c.toTimeline(video.currentPosition * 1000 - skipped).coerceIn(0, c.length)
    }

    override fun seek(time: Long) {
        val (i, source) = project.at(time) ?: return
        val c = project.clips[i]
        trimmed()
        go(i, source - c.start, c.end - c.start)
        syncMusic(true)
    }

    private fun go(clip: Int, position: Long, length: Long) {
        // After an error the player has to be started again.
        if (video.playbackState == Player.STATE_IDLE && pieces.isNotEmpty()) { error = null; video.prepare() }
        // Just before the end, because at the end there is no picture left.
        video.seekTo(clip, position.coerceIn(0, maxOf(0, length - 20_000)) / 1000)
        dress()
    }

    /** Ends what [peek] started. */
    private fun trimmed() {
        val i = whole ?: return
        whole = null
        pieces.getOrNull(i)?.let { video.replaceMediaItem(i, item(it)) }
    }

    override fun peek(clip: Int, sourceTime: Long) {
        val c = project.clips.getOrNull(clip) ?: return
        video.pause()
        if (whole != clip) {
            trimmed()
            whole = clip
            video.replaceMediaItem(clip, MediaItem.fromUri(Probe.source(c.uri)))
        }
        go(clip, sourceTime, Probe.facts(c.uri)?.length ?: c.end)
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
        if (whole != null) seek(project.startOf(whole!!))
        if (video.playbackState == Player.STATE_ENDED || now() >= project.length - 60_000) seek(0)
        if (video.playbackState == Player.STATE_IDLE) { error = null; video.prepare() }
        video.play()
    }

    override fun pause() = video.pause()
    override fun scrubbing(on: Boolean) { if (video.isScrubbingModeEnabled != on) video.isScrubbingModeEnabled = on }
    override fun release() { video.release(); music.release() }
}
