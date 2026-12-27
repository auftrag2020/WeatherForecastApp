package app.orbrec.rec

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

/**
 * Writes picture and sound into one MP4. A thread of its own does the writing, so that a slow moment of the
 * storage doesn't hold up the encoder, which would lose pictures.
 */
class Mp4File(file: FileDescriptor, private var hasSound: Boolean) {
    private class Piece(val sound: Boolean, val data: ByteArray, val time: Long, val flags: Int)

    private val muxer = MediaMuxer(file, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private val waiting = ArrayDeque<Piece>()
    private var waitingBytes = 0L
    private var video = -1
    private var sound = -1
    private var started = false
    private var closing = false
    private var failure: Exception? = null

    // Only the writer uses these, until it has ended.
    private var pictures = 0
    private var firstVideo = -1L
    private var lastVideo = -1L
    private var lastSound = -1L

    /** What was handed over so far, even if it is not in the file yet. */
    @Volatile var bytes = 0L
        private set

    private val writer = thread(name = "file") {
        try {
            while (true) put(next() ?: break)
        } catch (e: Exception) {
            lock.withLock { failure = e; waiting.clear(); changed.signalAll() }
        }
    }

    /** Waits for the next piece. Null when all is written. */
    private fun next(): Piece? {
        return lock.withLock {
            while (!started || waiting.isEmpty()) {
                if (closing) return null
                changed.await()
            }
            waiting.removeFirst().also { waitingBytes -= it.data.size; changed.signalAll() }
        }
    }

    fun setFormat(isSound: Boolean, format: MediaFormat) {
        lock.withLock {
            if (started || closing) return
            if (isSound) sound = muxer.addTrack(format) else video = muxer.addTrack(format)
            startIfReady()
        }
    }

    /** The sound could not be recorded; go on with the picture alone. */
    fun giveUpSound() {
        lock.withLock {
            if (started || closing) return
            hasSound = false
            startIfReady()
        }
    }

    private fun startIfReady() {
        if (video < 0 || (hasSound && sound < 0)) return
        muxer.start()
        started = true
        changed.signalAll()
    }

    fun write(isSound: Boolean, data: ByteBuffer, info: MediaCodec.BufferInfo, time: Long) {
        val copy = ByteArray(info.size)
        data.position(info.offset)
        data.get(copy)
        lock.withLock {
            // Storage that is too slow for good must not fill up the memory.
            while (started && waitingBytes > MOST_WAITING && failure == null && !closing) changed.await()
            failure?.let { throw IllegalStateException("Writing the video failed", it) }
            if (closing) return
            waiting += Piece(isSound, copy, time, info.flags)
            waitingBytes += copy.size
            bytes += copy.size
            changed.signalAll()
        }
    }

    private fun put(p: Piece) {
        val track = if (p.sound) sound else video
        if (track < 0) return
        // MP4 needs times that only go up.
        val time = maxOf(p.time, (if (p.sound) lastSound else lastVideo) + 1)
        if (p.sound) lastSound = time else {
            lastVideo = time
            if (pictures++ == 0) firstVideo = time
        }
        muxer.writeSampleData(track, ByteBuffer.wrap(p.data), MediaCodec.BufferInfo().apply { set(0, p.data.size, time, p.flags) })
    }

    /** For after [close]. */
    val averageFps get() = averageFps(pictures, firstVideo, lastVideo)

    /** True if there is a playable video in the file. */
    fun close(): Boolean {
        lock.withLock {
            if (closing) return false
            closing = true
            changed.signalAll()
        }
        writer.join()
        return try {
            if (started) muxer.stop()
            started && pictures > 0
        } catch (_: IllegalStateException) {
            false
        } finally {
            muxer.release()
        }
    }

    private companion object { const val MOST_WAITING = 64_000_000L }
}
