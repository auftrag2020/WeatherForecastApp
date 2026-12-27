package app.orbrec.rec

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import app.orbrec.Settings

object Encoders {
    private val all by lazy {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder && !it.isAlias }.sortedByDescending { it.isHardwareAccelerated }
    }

    private fun forSpec(spec: VideoSpec) = all.filter { info -> info.supportedTypes.any { it.equals(spec.codec.mime, true) } }

    private fun MediaCodecInfo.can(spec: VideoSpec): Boolean {
        val video = getCapabilitiesForType(spec.codec.mime).videoCapabilities ?: return false
        return try { video.areSizeAndRateSupported(spec.width, spec.height, spec.fps.toDouble()) } catch (_: IllegalArgumentException) { false }
    }

    /** What a recording with these settings will really use, or null if the phone promises none of it. */
    fun best(s: Settings, screenWidth: Int, screenHeight: Int): VideoSpec? =
        videoSpecs(s, screenWidth, screenHeight).firstOrNull { spec -> forSpec(spec).any { it.can(spec) } }

    /** The first encoder that starts. Ones the phone doesn't promise to manage are the last resort. */
    fun open(s: Settings, screenWidth: Int, screenHeight: Int, screenRates: List<Int>): Pair<MediaCodec, VideoSpec> {
        val specs = videoSpecs(s, screenWidth, screenHeight).flatMap { spec -> forSpec(spec).map { it to spec } }
        val (promised, rest) = specs.partition { (info, spec) -> info.can(spec) }
        var last: Exception? = null
        for ((info, spec) in promised + rest) {
            var codec: MediaCodec? = null
            try {
                codec = MediaCodec.createByCodecName(info.name)
                codec.configure(format(info, spec, spec.fps in screenRates && spec.fps > 60), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                return codec to spec
            } catch (e: Exception) {
                last = e
                codec?.release()
            }
        }
        throw IllegalStateException("No video encoder on this phone could be started", last)
    }

    private fun format(info: MediaCodecInfo, spec: VideoSpec, screenHasRate: Boolean): MediaFormat {
        val caps = info.getCapabilitiesForType(spec.codec.mime)
        return MediaFormat.createVideoFormat(spec.codec.mime, spec.width, spec.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, caps.videoCapabilities?.bitrateRange?.clamp(spec.bitrate) ?: spec.bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, spec.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            // Screens run at 90 or 120 Hz; this keeps the video at the chosen rate by leaving out pictures.
            // Where the screen is asked for exactly that rate, it would only drop good ones that come a bit early.
            if (!spec.everyFrame && !screenHasRate) setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, spec.fps.toFloat())
            // Tells the encoder chip to run fast enough; many assume 30 or 60.
            if (spec.fps > 60) setInteger(MediaFormat.KEY_OPERATING_RATE, spec.fps)
            // A still screen sends no pictures, so the last one is repeated.
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            if (caps.encoderCapabilities?.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR) == true) {
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            }
        }
    }
}
