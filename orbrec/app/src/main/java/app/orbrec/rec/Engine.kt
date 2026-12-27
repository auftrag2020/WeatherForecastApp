package app.orbrec.rec

import android.annotation.SuppressLint
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Bundle
import android.os.Handler
import android.util.Log
import android.view.Surface
import app.orbrec.Settings
import java.io.FileDescriptor
import java.nio.ByteOrder
import kotlin.concurrent.thread

/**
 * Records the screen and the sound that other apps play into an MP4 file.
 * The sound comes from Android's playback capture; the microphone is never opened.
 */
class Engine(
    private val projection: MediaProjection,
    private val settings: Settings,
    private val file: FileDescriptor,
    private val main: Handler,
    /** Called on the main thread when recording can't go on. What was recorded so far is kept by [stop]. */
    private val onBroken: () -> Unit,
) {
    private lateinit var codec: MediaCodec
    private lateinit var surface: Surface
    private lateinit var display: VirtualDisplay
    private lateinit var mp4: Mp4File
    private lateinit var clock: RecordingClock
    private var videoThread: Thread? = null
    private var soundThread: Thread? = null
    @Volatile private var running = false

    /** What the screen runs at, for even picture times. 0 while unknown. */
    @Volatile var screenRate = 0

    lateinit var spec: VideoSpec
        private set

    /** False when sound was wanted but Android refused it. */
    @Volatile var soundWorks = true
        private set

    val bytes get() = if (::mp4.isInitialized) mp4.bytes else 0
    val averageFps get() = if (::mp4.isInitialized) mp4.averageFps else null
    val lengthMs get() = if (::clock.isInitialized) clock.length(now()) / 1000 else 0

    private fun now() = System.nanoTime() / 1000

    fun start(screenWidth: Int, screenHeight: Int, dpi: Int, screenRates: List<Int>) {
        val (c, s) = Encoders.open(settings, screenWidth, screenHeight, screenRates)
        codec = c
        spec = s
        try {
            surface = codec.createInputSurface()
            codec.start()
            val sound = if (settings.sound) openSound() else null
            soundWorks = sound != null || !settings.sound
            mp4 = Mp4File(file, sound != null)
            clock = RecordingClock(now())
            running = true
            display = projection.createVirtualDisplay(
                "OrbRec", spec.width, spec.height, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null,
            ) ?: throw IllegalStateException("Android gave no access to the screen")
            // A heavy game would otherwise keep this thread waiting, and the encoder loses pictures meanwhile.
            videoThread = thread(name = "video", priority = Thread.MAX_PRIORITY) { guard { drainVideo() } }
            if (sound != null) soundThread = thread(name = "sound", priority = Thread.MAX_PRIORITY) { recordSound(sound) }
        } catch (e: Exception) {
            running = false
            codec.release()
            throw e
        }
    }

    fun pause() {
        clock.pause(now())
        display.surface = null
    }

    fun resume() {
        display.surface = surface
        clock.resume(now())
        requestKeyFrame()
    }

    /** Finishes the file; takes a moment, so not on the main thread. True if there is a video in it. */
    fun stop(): Boolean {
        running = false
        soundThread?.join(3000)
        try { codec.signalEndOfInputStream() } catch (_: IllegalStateException) { }
        videoThread?.join(5000)
        display.release()
        val ok = mp4.close()
        try { codec.stop() } catch (_: IllegalStateException) { }
        codec.release()
        surface.release()
        return ok
    }

    private fun guard(work: () -> Unit) = try {
        work()
    } catch (e: Exception) {
        Log.e(TAG, "Recording broke off", e)
        if (running) main.post(onBroken)
        Unit
    }

    private fun requestKeyFrame() = try {
        codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
    } catch (_: IllegalStateException) { }

    private fun drainVideo() {
        val info = MediaCodec.BufferInfo()
        val smoother = FrameSmoother()
        // Some phones stamp pictures with another clock. Then the first one tells the difference.
        var shift: Long? = null
        // After left out pictures the next ones can only be read from a complete one on.
        var needsKey = false
        var stopBy = Long.MAX_VALUE
        while (true) {
            if (!running && stopBy == Long.MAX_VALUE) stopBy = now() + 3_000_000
            if (now() > stopBy) return
            val i = codec.dequeueOutputBuffer(info, 20_000)
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) mp4.setFormat(false, codec.outputFormat)
            if (i < 0) continue
            val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
            if (info.size > 0 && !config) {
                val by = shift ?: clock.shiftFor(info.presentationTimeUs, now()).also { shift = it }
                // The very first picture can be stamped slightly before the start.
                val rate = screenRate
                val time = smoother.smooth(info.presentationTimeUs + by, if (rate > 0) 1_000_000.0 / rate else 0.0)
                val at = clock.map(time) ?: if (mp4.bytes == 0L && clock.length(now()) < 1_000_000 && clock.map(now()) != null) 0L else null
                val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                if (at == null) needsKey = true
                else if (key || !needsKey) {
                    needsKey = false
                    mp4.write(false, codec.getOutputBuffer(i)!!, info, at)
                }
            }
            codec.releaseOutputBuffer(i, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
        }
    }

    private val channels = if (settings.stereo) 2 else 1

    @SuppressLint("MissingPermission") // Without the permission build() throws, which is handled.
    private fun openSound(): AudioRecord? = try {
        val mask = if (channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val twoSeconds = SAMPLE_RATE * channels * 2 * 2 // 2 bytes per sample; enough to survive a stutter
        val record = AudioRecord.Builder()
            .setAudioPlaybackCaptureConfig(
                AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build(),
            )
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(SAMPLE_RATE).setChannelMask(mask).build())
            .setBufferSizeInBytes(maxOf(twoSeconds, AudioRecord.getMinBufferSize(SAMPLE_RATE, mask, AudioFormat.ENCODING_PCM_16BIT)))
            .build()
        record.startRecording()
        if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record else { record.release(); null }
    } catch (e: Exception) {
        Log.w(TAG, "No phone sound", e)
        null
    }

    private fun recordSound(record: AudioRecord) {
        var aac: MediaCodec? = null
        try {
            aac = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            aac.configure(
                MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, channels).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, settings.soundBitrate * 1000)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK * channels * 2)
                },
                null, null, MediaCodec.CONFIGURE_FLAG_ENCODE,
            )
            aac.start()
            encodeSound(record, aac)
        } catch (e: Exception) {
            Log.e(TAG, "Sound broke off", e)
            soundWorks = false
            mp4.giveUpSound()
        } finally {
            try { record.stop() } catch (_: IllegalStateException) { }
            record.release()
            aac?.release()
        }
    }

    private fun encodeSound(record: AudioRecord, aac: MediaCodec) {
        val pacer = SoundPacer(SAMPLE_RATE)
        val samples = ShortArray(CHUNK * channels)
        val silence = ShortArray(CHUNK * channels)
        val info = MediaCodec.BufferInfo()

        fun drain(untilEnd: Boolean) {
            val giveUp = now() + 1_000_000
            while (now() < giveUp) {
                val i = aac.dequeueOutputBuffer(info, if (untilEnd) 10_000 else 0)
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { mp4.setFormat(true, aac.outputFormat); continue }
                if (i < 0) { if (untilEnd) continue else return }
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    mp4.write(true, aac.getOutputBuffer(i)!!, info, info.presentationTimeUs)
                }
                aac.releaseOutputBuffer(i, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            }
        }

        fun feed(data: ShortArray, frames: Int, flags: Int = 0) {
            while (true) {
                val i = aac.dequeueInputBuffer(10_000)
                drain(false)
                if (i < 0) continue
                aac.getInputBuffer(i)!!.order(ByteOrder.nativeOrder()).asShortBuffer().put(data, 0, frames * channels)
                aac.queueInputBuffer(i, 0, frames * channels * 2, pacer.timeOfNext(), flags)
                pacer.wrote(frames)
                return
            }
        }

        while (running) {
            val read = record.read(samples, 0, samples.size, AudioRecord.READ_NON_BLOCKING)
            if (read < 0) throw IllegalStateException("Reading sound failed: $read")
            val frames = read / channels
            val time = clock.map(now())
            if (time != null) {
                // A full read means more real sound is still waiting; only an emptied buffer shows a true gap.
                var missing = if (frames < CHUNK) pacer.missing(time, frames) else 0
                while (missing > 0 && running) {
                    val part = minOf(missing, CHUNK)
                    feed(silence, part)
                    missing -= part
                }
                if (frames > 0 && !pacer.tooFar(time)) {
                    amplify(samples, read, settings.volume)
                    feed(samples, frames)
                }
            }
            drain(false)
            if (frames < CHUNK / 2) Thread.sleep(8)
        }
        feed(silence, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        drain(true)
    }

    private companion object {
        const val TAG = "OrbRec"
        const val SAMPLE_RATE = 48_000
        const val CHUNK = 1024
    }
}
