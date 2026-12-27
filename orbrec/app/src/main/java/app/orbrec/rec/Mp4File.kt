package app.orbrec.rec

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.FileDescriptor
import java.nio.ByteBuffer

/** Writes picture and sound into one MP4. Holds pieces back until all tracks are known. */
class Mp4File(file: FileDescriptor, private var hasSound: Boolean) {
    private class Piece(val sound: Boolean, val data: ByteArray, val time: Long, val flags: Int)

    private val muxer = MediaMuxer(file, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private var video = -1
    private var sound = -1
    private var started = false
    private var closed = false
    private var waiting = ArrayList<Piece>()
    private var pictures = 0
    private var firstVideo = -1L
    private var lastVideo = -1L
    private var lastSound = -1L

    @Volatile var bytes = 0L
        private set

    @Synchronized
    fun setFormat(isSound: Boolean, format: MediaFormat) {
        if (started || closed) return
        if (isSound) sound = muxer.addTrack(format) else video = muxer.addTrack(format)
        startIfReady()
    }

    /** The sound could not be recorded; go on with the picture alone. */
    @Synchronized
    fun giveUpSound() {
        if (started || closed) return
        hasSound = false
        startIfReady()
    }

    private fun startIfReady() {
        if (video < 0 || (hasSound && sound < 0)) return
        muxer.start()
        started = true
        waiting.forEach { p ->
            put(p.sound, ByteBuffer.wrap(p.data), MediaCodec.BufferInfo().apply { set(0, p.data.size, p.time, p.flags) })
        }
        waiting = ArrayList()
    }

    @Synchronized
    fun write(isSound: Boolean, data: ByteBuffer, info: MediaCodec.BufferInfo, time: Long) {
        if (closed) return
        if (!started) {
            val copy = ByteArray(info.size)
            data.position(info.offset)
            data.get(copy)
            waiting += Piece(isSound, copy, time, info.flags)
        } else put(isSound, data, MediaCodec.BufferInfo().apply { set(info.offset, info.size, time, info.flags) })
    }

    private fun put(isSound: Boolean, data: ByteBuffer, info: MediaCodec.BufferInfo) {
        val track = if (isSound) sound else video
        if (track < 0) return
        // MP4 needs times that only go up.
        val last = if (isSound) lastSound else lastVideo
        info.presentationTimeUs = maxOf(info.presentationTimeUs, last + 1)
        if (isSound) lastSound = info.presentationTimeUs else {
            lastVideo = info.presentationTimeUs
            if (pictures++ == 0) firstVideo = lastVideo
        }
        muxer.writeSampleData(track, data, info)
        bytes += info.size
    }

    @get:Synchronized
    val averageFps get() = averageFps(pictures, firstVideo, lastVideo)

    /** True if there is a playable video in the file. */
    @Synchronized
    fun close(): Boolean {
        if (closed) return false
        closed = true
        return try {
            if (started) muxer.stop()
            started && pictures > 0
        } catch (_: IllegalStateException) {
            false
        } finally {
            muxer.release()
        }
    }
}
