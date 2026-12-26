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
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SilenceMediaSource
import app.truecut.edit.Clip
import app.truecut.edit.Project
import app.truecut.edit.SHORTEST
import app.truecut.edit.fade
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
    /** Where the video of an overlay is shown, or null when it isn't any more. */
    fun overlay(id: Long, view: TextureView?)
    /** Called for each picture while playing. Keeps everything in step. */
    fun tick(time: Long)
    /** Without any sound, while a voice is recorded. */
    var silent: Boolean
    fun release()
}

/** Plays the clips straight from the original files, one after the other, with the overlays and other sounds next to them. */
class ClipPlayer(private val context: Context) : Preview {
    override var playing by mutableStateOf(false)
        private set
    override var error by mutableStateOf<String?>(null)
        private set

    private var project = Project(0, "")
    private var pieces: List<Triple<String, Long, Long>> = emptyList()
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
    private val sources = DefaultMediaSourceFactory(context)

    /** A player next to the main one. It follows that one's clock. */
    private inner class Side(val uri: String, private val decoders: Boolean) {
        val player = (if (decoders) ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true)) else ExoPlayer.Builder(context)).build().apply {
            setMediaItem(MediaItem.fromUri(Probe.source(uri)))
            prepare()
        }

        /** [at] is the wanted place in the file, or null when nothing is to be heard and seen. */
        fun follow(at: Long?, volume: Float, force: Boolean) {
            player.volume = if (silent) 0f else volume.coerceIn(0f, 1f)
            val run = at != null && playing
            if (at != null) {
                val behind = at / 1000 - player.currentPosition
                val loading = player.playbackState == Player.STATE_BUFFERING
                // A video that loads slowly would never be seen if it had to jump each time it is a little late. It runs faster until it has caught up.
                val far = if (!run) 20 else if (decoders) 1_500 else 150
                if (force || abs(behind) > far && !(run && loading)) player.seekTo(at / 1000)
                val speed = when { !decoders || !run || abs(behind) < 40 -> 1f; abs(behind) < 120 -> player.playbackParameters.speed; behind > 0 -> 1.3f; else -> .7f }
                if (player.playbackParameters.speed != speed) player.setPlaybackSpeed(speed)
            }
            if (player.playWhenReady != run) player.playWhenReady = run
        }
    }
    private val sounds = HashMap<Long, Side>()
    private val overlays = HashMap<Long, Side>()
    /** Where the overlays' videos are to be shown. They can be there before the project that they belong to. */
    private val views = HashMap<Long, TextureView>()
    override var silent = false
        set(value) { field = value; follow(now(), false) }

    init {
        video.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { broken.clear(); dress() }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
                // Everything else waits when the picture has to load.
                follow(now(), isPlaying)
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
        loudness(now())
        if (video.playbackParameters.speed != c.speed) video.setPlaybackSpeed(c.speed)
    }

    private fun loudness(time: Long) {
        val i = video.currentMediaItemIndex
        val c = project.clips.getOrNull(i) ?: return
        video.volume = if (silent) 0f else (c.volume * fade(time - project.startOf(i), c.length, c.fadeIn, c.fadeOut)).coerceIn(0f, 1f)
    }

    override fun tick(time: Long) { loudness(time); follow(time, false) }

    private fun follow(time: Long, force: Boolean) {
        val total = project.length
        project.sounds.forEach { m ->
            val stops = m.stops(total)
            // Only the ones that are heard soon, because phones can't play any number at once.
            if (time < m.start - 1_500_000 || time >= stops || m.length - m.from < SHORTEST) { sounds.remove(m.id)?.player?.release(); return@forEach }
            val side = sounds[m.id]?.takeIf { it.uri == m.uri } ?: Side(m.uri, false).also { sounds.put(m.id, it)?.player?.release() }
            val at = if (time < m.start) null else m.from + (time - m.start).let { if (m.loop) it % (m.length - m.from) else it }
            side.follow(at, m.loudness(time, total), force)
        }
        project.overlays.forEach { o ->
            val side = overlays[o.id] ?: return@forEach
            side.follow(if (time in o.start until o.end) o.from + time - o.start else null, o.volume, force)
            // Before it starts and after it ends its first picture waits, so that it can be edited.
            if (time < o.start && !playing) side.player.seekTo(o.from / 1000)
        }
    }

    override fun overlay(id: Long, view: TextureView?) {
        if (view == null) { views.remove(id); overlays.remove(id)?.player?.release(); return }
        views[id] = view
        connect()
        follow(now(), true)
    }

    private fun connect() = views.forEach { (id, view) ->
        val o = project.overlays.firstOrNull { it.id == id } ?: return@forEach
        if (overlays[id]?.uri == o.uri) return@forEach
        overlays.put(id, Side(o.uri, true).also { it.player.setVideoTextureView(view) })?.player?.release()
    }

    override fun show(project: Project) {
        val at = now()
        this.project = project
        val new = project.clips.map { Triple(it.uri, it.start, it.end) }
        if (new != pieces || whole != null) {
            whole = null
            pieces = new
            error = null
            video.setMediaSources(new.map(::source), false)
            seek(at)
            video.prepare()
        }
        (sounds.keys - project.sounds.map { it.id }.toSet()).forEach { sounds.remove(it)?.player?.release() }
        connect()
        dress()
        follow(at.coerceIn(0, maxOf(0, project.length)), !playing)
    }

    /** Pictures are only time that passes here. The screen draws them. */
    private fun source(piece: Triple<String, Long, Long>): MediaSource =
        if (still(piece.first)) SilenceMediaSource.Factory().setDurationUs(piece.third - piece.second).createMediaSource() else sources.createMediaSource(item(piece))

    private fun still(uri: String) = Probe.facts(uri)?.video?.still == true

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
        follow(time, true)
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
        if (still(c.uri)) return
        if (whole != clip) {
            trimmed()
            whole = clip
            video.replaceMediaItem(clip, MediaItem.fromUri(Probe.source(c.uri)))
        }
        go(clip, sourceTime, Probe.facts(c.uri)?.length ?: c.end)
    }

    override fun play() {
        if (whole != null) seek(project.startOf(whole!!))
        if (video.playbackState == Player.STATE_ENDED || now() >= project.length - 60_000) seek(0)
        if (video.playbackState == Player.STATE_IDLE) { error = null; video.prepare() }
        video.play()
    }

    override fun pause() = video.pause()
    override fun scrubbing(on: Boolean) { if (video.isScrubbingModeEnabled != on) video.isScrubbingModeEnabled = on }
    override fun release() { video.release(); (sounds.values + overlays.values).forEach { it.player.release() }; sounds.clear(); overlays.clear() }
}
