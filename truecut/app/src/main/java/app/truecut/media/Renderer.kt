package app.truecut.media

import android.content.Context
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
import app.truecut.edit.Clip
import app.truecut.edit.ExportPlan
import app.truecut.edit.H264
import app.truecut.edit.Project
import app.truecut.edit.Tone
import app.truecut.edit.clampCaption
import app.truecut.edit.colorMatrix
import app.truecut.edit.shownSize
import app.truecut.edit.thinTo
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

/** Decodes, changes and encodes one track of the project into a temporary file. */
class Renderer(private val context: Context, private val project: Project, private val plan: ExportPlan) {

    suspend fun picture(file: File, progress: (Float) -> Unit) {
        val sequence = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_VIDEO))
        project.clips.forEach { c -> sequence.addItem(item(c).setRemoveAudio(true).setEffects(Effects(emptyList(), looks(c))).build()) }
        val captions = project.captions.filter { it.text.isNotBlank() && it.start < project.length }.map { clampCaption(it, project.length) }
        val over: List<Effect> = if (captions.isEmpty()) emptyList() else listOf(OverlayEffect(listOf(TextLayer(Texts(Fonts.get(context)), captions, plan.width, plan.height))))
        fun composition(hdrMode: Int) = Composition.Builder(sequence.build()).setEffects(Effects(emptyList(), over)).setHdrMode(hdrMode).build()
        if (!plan.flatten) return encode(composition(Composition.HDR_MODE_KEEP_HDR), file, progress)
        try {
            encode(composition(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL), file, progress)
        } catch (e: ExportException) {
            // Some graphics chips can't read HDR pictures. Then the decoder may be able to convert them.
            if (e.errorCode != ExportException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED || Build.VERSION.SDK_INT < 31) throw e
            encode(composition(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_MEDIACODEC), file, progress)
        }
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
                )
                if (!encoding || i == tries.lastIndex) throw e
            }
        }
    }

    suspend fun sound(file: File, progress: (Float) -> Unit) {
        val clips = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
        project.clips.forEach { c ->
            if (Probe.known(c.uri)?.sound == null || c.volume == 0f) clips.addGap(c.length)
            else clips.addItem(item(c).setRemoveVideo(true).setEffects(Effects(even(c.volume), emptyList())).build())
        }
        val sequences = arrayListOf(clips.build())
        project.music?.takeIf { it.volume > 0f }?.let { m ->
            val total = project.length
            val piece = EditedMediaItem.Builder(clipped(m.uri, m.from, if (m.loop) m.length else min(m.length, m.from + total)))
                .setRemoveVideo(true).setEffects(Effects(even(m.volume), emptyList())).build()
            // A looping sequence ends together with the longest other one.
            sequences += EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO)).addItem(piece).setIsLooping(m.loop).build()
        }
        val encoder = DefaultEncoderFactory.Builder(context).setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(plan.soundBitrate).build()).build()
        run(Composition.Builder(sequences).build(), file, progress) { setAudioMimeType(MimeTypes.AUDIO_AAC).setEncoderFactory(encoder) }
    }

    /** The best sample rate of all sounds, as far as AAC encoders on phones take it. */
    private val rate = (project.clips.map { it.uri } + listOfNotNull(project.music?.uri)).maxOf { Probe.known(it)?.facts?.sound?.rate ?: 0 }.coerceIn(44_100, 48_000)

    /**
     * Brings a sound to stereo and the common sample rate. Otherwise the first clip would decide for all of them: after a
     * mono one everything would be mono, and next to one with surround sound the export would fail.
     */
    private fun even(volume: Float): List<AudioProcessor> = buildList {
        if (volume != 1f) add(GainProcessor(Volume(volume)))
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
        val b = EditedMediaItem.Builder(clipped(c.uri, c.start, c.end)).setDurationUs(Probe.known(c.uri)!!.facts.length)
        if (c.speed != 1f) b.setSpeed(SpeedParameters(object : SpeedProvider {
            override fun getSpeed(timeUs: Long) = c.speed
            override fun getNextSpeedChangeTimeUs(timeUs: Long) = C.TIME_UNSET
        }, /* shouldMaintainPitch = */ true))
        return b
    }

    private fun looks(c: Clip): List<Effect> = buildList {
        val v = Probe.known(c.uri)!!.facts.video!!
        thinTo(c, v, plan.fps)?.let { add(FrameDropEffect.createDefaultFrameDropEffect(it)) }
        if (c.mirror) add(ScaleAndRotateTransformation.Builder().setScale(-1f, 1f).build())
        if (c.turns != 0) add(ScaleAndRotateTransformation.Builder().setRotationDegrees(360f - c.turns * 90).build())
        if (!c.crop.isAll) add(Crop(c.crop.left * 2 - 1, c.crop.right * 2 - 1, 1 - c.crop.bottom * 2, 1 - c.crop.top * 2))
        // Pictures that already have the right size are left alone, so their pixels are not resampled.
        if (!c.crop.isAll || shownSize(c, v) != plan.width to plan.height) add(Presentation.createForWidthAndHeight(plan.width, plan.height, if (project.frame?.fill == true) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP else Presentation.LAYOUT_SCALE_TO_FIT))
        if (!c.tone.isNeutral) add(Colors(c.tone))
    }

    private suspend fun run(composition: Composition, file: File, progress: (Float) -> Unit, settings: Transformer.Builder.() -> Unit) = withContext(Dispatchers.Main) {
        coroutineScope {
            val transformer = Transformer.Builder(context)
                // Slow phones can need longer than the usual 25 seconds before the first large picture is done.
                .setMaxDelayBetweenMuxerSamplesMs(120_000)
                // Clips can come from anywhere. When the phone's first decoder refuses one, another may still take it.
                .setAssetLoaderFactory(DefaultAssetLoaderFactory(context, DefaultDecoderFactory.Builder(context).setEnableDecoderFallback(true).build(), Clock.DEFAULT, null))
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

/** The same volume all the time. Media3's own class for this looks it up in a tree for every single sample, which is very slow. */
private class Volume(private val factor: Float) : GainProcessor.GainProvider {
    override fun getGainFactorAtSamplePosition(samplePosition: Long, sampleRate: Int) = factor
    override fun isUnityUntil(samplePosition: Long, sampleRate: Int) = C.TIME_UNSET
}

private class Colors(private val tone: Tone) : RgbMatrix {
    private var made: Pair<Boolean, FloatArray>? = null

    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        made?.let { if (it.first == useHdr) return it.second }
        val rows = colorMatrix(tone, useHdr)
        // OpenGL wants columns, with the offsets in the last one.
        val m = FloatArray(16)
        for (row in 0..2) for (col in 0..3) m[col * 4 + row] = rows[row][col]
        m[15] = 1f
        made = useHdr to m
        return m
    }
}
