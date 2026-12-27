package app.truecut.media

import androidx.media3.transformer.Codec
import androidx.media3.container.OpusUtil
import androidx.media3.common.Format
import android.media.metrics.LogSessionId
import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.GainProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.SpeedParameters
import androidx.media3.common.util.Clock
import androidx.media3.effect.Crop
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import app.truecut.edit.Bars
import app.truecut.edit.Caption
import app.truecut.edit.Clip
import app.truecut.edit.ExportPlan
import app.truecut.edit.H264
import app.truecut.edit.Motion
import app.truecut.edit.Overlay
import app.truecut.edit.Pose
import app.truecut.edit.Project
import app.truecut.edit.SHORTEST
import app.truecut.edit.clampCaption
import app.truecut.edit.clampOverlay
import app.truecut.edit.fills
import app.truecut.edit.fade
import app.truecut.edit.lookMatrix
import app.truecut.edit.pose
import app.truecut.edit.shownSize
import app.truecut.edit.thinTo
import app.truecut.edit.transition
import app.truecut.edit.view
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.min
import kotlin.math.roundToInt

/** Decodes, changes and encodes one track of the project into a temporary file. */
class Renderer(private val context: Context, private val project: Project, private val plan: ExportPlan) {

    suspend fun picture(file: File, progress: (Float) -> Unit) {
        val sequence = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_VIDEO))
        project.clips.forEach { c -> sequence.addItem(item(c).setRemoveAudio(true).setEffects(Effects(emptyList(), looks(c))).build()) }
        fun composition(hdrMode: Int) = Composition.Builder(sequence.build()).setEffects(Effects(emptyList(), layers())).setHdrMode(hdrMode).build()
        if (!plan.flatten) return encode(composition(Composition.HDR_MODE_KEEP_HDR), file, progress)
        try {
            encode(composition(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL), file, progress)
        } catch (e: ExportException) {
            // Some graphics chips can't read HDR pictures. Then the decoder may be able to convert them.
            if (e.errorCode != ExportException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED || Build.VERSION.SDK_INT < 31) throw e
            encode(composition(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_MEDIACODEC), file, progress)
        }
    }

    private inner class ClipDrawing(private val painter: Painter) : Drawing {
        override fun at(time: Long) = painter.overClips(project, time)
        override fun draw(canvas: Canvas, time: Long, width: Float, height: Float) = painter.drawOverClips(canvas, project, time, width, height) { painter.loadLast(project, it, plan.width, plan.height) }
    }

    private class PictureDrawing(private val painter: Painter, private val o: Overlay) : Drawing {
        override fun at(time: Long) = if (time in o.start until o.end) pose(o.enter, o.leave, o.start, o.end, time) else null
        override fun draw(canvas: Canvas, time: Long, width: Float, height: Float) { painter.load(o, width); painter.draw(canvas, o, at(time) ?: return, width, height) }
    }

    private class TextDrawing(private val texts: Texts, private val c: Caption) : Drawing {
        override fun at(time: Long) = if (time in c.start until c.end) pose(c.enter, c.leave, c.start, c.end, time) else null
        override fun draw(canvas: Canvas, time: Long, width: Float, height: Float) = texts.draw(canvas, c, at(time) ?: Pose.REST, width, height)
    }

    /** Everything that lies over the clips, from the bottom to the top. What stands next to each other in one bitmap is drawn at once. */
    private fun layers(): List<Effect> = buildList {
        val painter = Painter(context, 160_000_000)
        val drawings = ArrayList<Drawing>()
        fun flush() { if (drawings.isNotEmpty()) add(OverlayEffect(listOf(DrawingLayer(drawings.toList(), plan.width, plan.height)))); drawings.clear() }
        if (project.clips.any { it.motion != Motion.NONE }) add(MatrixTransformation { time ->
            val (i, _) = project.at(time)!!
            val c = project.clips[i]
            val v = view(c.motion, (time - project.startOf(i)) / c.length.toFloat())
            Matrix().apply { setScale(v.scale, v.scale); postTranslate(v.dx * 2, -v.dy * 2) }
        })
        if (project.clips.any { it.vignette > 0f } || project.clips.indices.any { project.transition(it) != null }) drawings += ClipDrawing(painter)
        project.overlays.filter { it.start < project.length && it.opacity > 0f }.map { clampOverlay(it, project.length) }.forEach { o ->
            if (Probe.facts(o.uri)?.video?.still == true) drawings += PictureDrawing(painter, o) else { flush(); add(VideoLayer(context, o)) }
        }
        val texts = Texts(Fonts.get(context))
        project.captions.filter { it.text.isNotBlank() && it.start < project.length }.forEach { drawings += TextDrawing(texts, clampCaption(it, project.length)) }
        flush()
    }

    private suspend fun encode(composition: Composition, file: File, progress: (Float) -> Unit) {
        // First exactly the size and codec that were asked for, then the other codec. Only when the phone can do neither, Media3 may choose the closest it can.
        val tries = plan.mimes.map { it to false } + (plan.mimes[0] to true)
        tries.forEachIndexed { i, (mime, anything) ->
            // H.264 needs more data than H.265 for the same picture.
            val wanted = if (mime == H264 && plan.mimes[0] != H264) plan.bitrate * 1.5 else plan.bitrate.toDouble()
            val encoder = DefaultEncoderFactory.Builder(context).setEnableFormatFallback(anything)
                .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(min(wanted, highestBitrate(mime).toDouble()).toInt()).build())
            try {
                return run(composition, file, progress) { setVideoMimeType(mime).setEncoderFactory(encoder.build()) }
            } catch (e: ExportException) {
                val encoding = e.errorCode in listOf(
                    ExportException.ERROR_CODE_ENCODER_INIT_FAILED, ExportException.ERROR_CODE_ENCODING_FAILED, ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED,
                    // Some encoders don't fail but simply stop answering.
                    ExportException.ERROR_CODE_MUXING_TIMEOUT,
                )
                if (!encoding || i == tries.lastIndex) throw e
            }
        }
    }

    suspend fun sound(file: File, progress: (Float) -> Unit) {
        val clips = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
        project.clips.forEach { c ->
            if (Probe.known(c.uri)?.sound == null || c.volume == 0f) clips.addGap(c.length)
            else clips.addItem(item(c).setRemoveVideo(true).setEffects(Effects(even(Volume(c.volume, 0, c.length, c.fadeIn, c.fadeOut)), emptyList())).build())
        }
        val sequences = arrayListOf(clips.build())
        val total = project.length
        project.sounds.filter { it.volume > 0f && it.start < total }.forEach { m ->
            val length = m.stops(total) - m.start
            val piece = m.length - m.from
            if (length < SHORTEST || piece < SHORTEST) return@forEach
            val sequence = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
            if (m.start > 0) sequence.addGap(m.start)
            var at = 0L
            // A last bit that is too short to be heard would only make trouble.
            while (length - at > 20_000) {
                val part = min(piece, length - at)
                sequence.addItem(sound(m.uri, m.from, part, Volume(m.volume, at, length, m.fadeIn, m.fadeOut)))
                at += part
            }
            sequences += sequence.build()
        }
        project.overlays.filter { it.volume > 0f && it.opacity > 0f && it.start < total && Probe.known(it.uri)?.sound != null }.map { clampOverlay(it, total) }.forEach { o ->
            val sequence = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
            if (o.start > 0) sequence.addGap(o.start)
            sequences += sequence.addItem(sound(o.uri, o.from, o.end - o.start, Volume(o.volume))).build()
        }
        val encoder = DefaultEncoderFactory.Builder(context).setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(plan.soundBitrate).build()).build()
        run(Composition.Builder(sequences).build(), file, progress) { setAudioMimeType(MimeTypes.AUDIO_AAC).setEncoderFactory(encoder) }
    }

    private fun sound(uri: String, from: Long, length: Long, volume: Volume) = EditedMediaItem.Builder(clipped(uri, from, from + length)).setDurationUs(Probe.known(uri)!!.facts.length)
        .setRemoveVideo(true).setEffects(Effects(even(volume), emptyList())).build()

    /** The best sample rate of all sounds, as far as AAC encoders on phones take it. */
    private val rate = project.files.maxOf { Probe.known(it)?.facts?.sound?.rate ?: 0 }.coerceIn(44_100, 48_000)

    /**
     * Brings a sound to stereo and the common sample rate. Otherwise the first clip would decide for all of them: after a
     * mono one everything would be mono, and next to one with surround sound the export would fail.
     */
    private fun even(volume: Volume): List<AudioProcessor> = buildList {
        if (!volume.isFull) add(GainProcessor(volume))
        add(ChannelMixingAudioProcessor().apply {
            for (n in 1..6) putChannelMixingMatrix(if (n <= 2) ChannelMixingMatrix.createForConstantGain(n, 2) else ChannelMixingMatrix.createForConstantPower(n, 2))
            // Seven and eight channels start like six, with more speakers at the sides.
            for (n in 7..8) putChannelMixingMatrix(ChannelMixingMatrix(n, 2, FloatArray(n * 2) { i ->
                val left = i % 2 == 0
                when (i / 2) { 0 -> if (left) 1f else 0f; 1 -> if (left) 0f else 1f; 2 -> .7f; 3 -> 0f; else -> if ((i / 2) % 2 == 0 == left) .5f else 0f }
            }))
        })
        add(SonicAudioProcessor().apply { setOutputSampleRateHz(rate) })
    }

    private fun clipped(uri: String, start: Long, end: Long) = MediaItem.Builder().setUri(Probe.source(uri))
        .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionUs(start).setEndPositionUs(end).build()).build()

    private fun item(c: Clip): EditedMediaItem.Builder {
        if (Probe.facts(c.uri)?.video?.still == true) return EditedMediaItem.Builder(MediaItem.Builder().setUri(c.uri).setImageDurationMs(c.length / 1000).build())
            .setDurationUs(c.length).setFrameRate(plan.fps.roundToInt().coerceAtLeast(1))
        val b = EditedMediaItem.Builder(clipped(c.uri, c.start, c.end)).setDurationUs(Probe.known(c.uri)!!.facts.length)
        if (c.speed != 1f) b.setSpeed(SpeedParameters(object : SpeedProvider {
            override fun getSpeed(timeUs: Long) = c.speed
            override fun getNextSpeedChangeTimeUs(timeUs: Long) = C.TIME_UNSET
        }, /* shouldMaintainPitch = */ true))
        return b
    }

    private fun looks(c: Clip): List<Effect> = buildList {
        val v = Probe.known(c.uri)!!.facts.video!!
        if (!v.still) thinTo(c, v, plan.fps)?.let { add(FrameDropEffect.createDefaultFrameDropEffect(it)) }
        if (c.mirror) add(ScaleAndRotateTransformation.Builder().setScale(-1f, 1f).build())
        if (c.turns != 0) add(ScaleAndRotateTransformation.Builder().setRotationDegrees(360f - c.turns * 90).build())
        if (!c.crop.isAll) add(Crop(c.crop.left * 2 - 1, c.crop.right * 2 - 1, 1 - c.crop.bottom * 2, 1 - c.crop.top * 2))
        if (lookMatrix(c) != null) add(Colors(c))
        val (w, h) = shownSize(c, v)
        val fill = project.fills(c)
        // Up to a rounded pixel there is nothing next to the clip.
        val beside = !fill && min(plan.width / w.toFloat(), plan.height / h.toFloat()).let { s -> plan.width - w * s > 2 || plan.height - h * s > 2 }
        // Pictures that already have the right size are left alone, so their pixels are not resampled.
        if (beside && project.bars != Bars.BLACK) add(BarsEffect(plan.width, plan.height, project.bars))
        else if (!c.crop.isAll || w to h != plan.width to plan.height) add(Presentation.createForWidthAndHeight(plan.width, plan.height, if (fill) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP else Presentation.LAYOUT_SCALE_TO_FIT))
    }

    private suspend fun run(composition: Composition, file: File, progress: (Float) -> Unit, settings: Transformer.Builder.() -> Unit) = withContext(Dispatchers.Main) {
        coroutineScope {
            val transformer = Transformer.Builder(context)
                // Slow phones can need longer than the usual 25 seconds before the first large picture is done.
                .setMaxDelayBetweenMuxerSamplesMs(120_000)
                // Clips can come from anywhere. When the phone's first decoder refuses one, another may still take it.
                .setAssetLoaderFactory(DefaultAssetLoaderFactory(context, Decoders(DefaultDecoderFactory.Builder(context).setEnableDecoderFallback(true).build()), Clock.DEFAULT, null))
                .apply(settings).build()
            val watch = launch {
                val holder = ProgressHolder()
                while (true) {
                    delay(250)
                    if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) progress(holder.progress / 100f)
                }
            }
            try {
                suspendCancellableCoroutine<Unit> { wait ->
                    transformer.addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) = wait.resume(Unit)
                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) = wait.resumeWithException(exportException)
                    })
                    transformer.start(composition, file.path)
                }
            } catch (e: CancellationException) {
                transformer.cancel()
                throw e
            } finally { watch.cancel() }
        }
    }

    companion object {
        /** The most the phone's encoders accept. More than that makes some of them fail. */
        fun highestBitrate(mime: String): Int = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder && mime in it.supportedTypes.map(String::lowercase) }
            .maxByOrNull { it.isHardwareAccelerated }?.let { info: MediaCodecInfo -> info.getCapabilitiesForType(mime).videoCapabilities?.bitrateRange?.upper } ?: Int.MAX_VALUE
    }
}

/**
 * MP4 files store how much of an Opus sound's start to skip with its two bytes the other way round than Media3 (1.11.2) reads
 * them. Then the sound of every clip would start and end about a third of a second too early or late.
 */
private class Decoders(private val made: Codec.DecoderFactory) : Codec.DecoderFactory by made {
    override fun createForAudioDecoding(format: Format, logSessionId: LogSessionId?): Codec {
        val header = format.initializationData.firstOrNull()
        // Version 0 is what MP4 files have there. In other files it is 1, and the order is right.
        if (format.sampleMimeType != MimeTypes.AUDIO_OPUS || header == null || header.size < 19 || header[8] != 0.toByte()) return made.createForAudioDecoding(format, logSessionId)
        val right = header.copyOf().also { it[8] = 1; it[10] = header[11]; it[11] = header[10] }
        // The rate and the gain are stored the same way.
        for (i in 0..3) right[12 + i] = header[15 - i]
        right[16] = header[17]
        right[17] = header[16]
        return made.createForAudioDecoding(format.buildUpon().setInitializationData(OpusUtil.buildInitializationData(right)).build(), logSessionId)
    }
}

/**
 * The volume of a piece of sound, which can rise at the start and fall at the end. The piece starts [skipped] into the whole.
 * Media3's own class for this looks it up in a tree for every single sample, which is very slow.
 */
private class Volume(private val factor: Float, private val skipped: Long = 0, private val length: Long = 0, private val fadeIn: Long = 0, private val fadeOut: Long = 0) : GainProcessor.GainProvider {
    private val steady = fadeIn <= 0 && fadeOut <= 0
    val isFull get() = steady && factor == 1f
    override fun getGainFactorAtSamplePosition(samplePosition: Long, sampleRate: Int) = if (steady) factor else factor * fade(skipped + samplePosition * 1_000_000 / sampleRate, length, fadeIn, fadeOut)
    /** Media3 insists on an answer wherever the sound is at its full loudness, which is the part between the fades. */
    override fun isUnityUntil(samplePosition: Long, sampleRate: Int) =
        if (getGainFactorAtSamplePosition(samplePosition, sampleRate) != 1f) C.TIME_UNSET
        else maxOf(samplePosition + 1, if (steady) 0 else (length - fadeOut - skipped) * sampleRate / 1_000_000)
}

private class Colors(private val clip: Clip) : RgbMatrix {
    private var made: Pair<Boolean, FloatArray>? = null

    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        made?.let { if (it.first == useHdr) return it.second }
        val rows = lookMatrix(clip, useHdr)!!
        // OpenGL wants columns, with the offsets in the last one.
        val m = FloatArray(16)
        for (row in 0..2) for (col in 0..3) m[col * 4 + row] = rows[row][col]
        m[15] = 1f
        made = useHdr to m
        return m
    }
}
