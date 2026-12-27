package app.truecut.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max

/** Listens to files with the phone's own reader and decoder, the ones that galleries use too. */
object Hearing {
    /** Below this, of 32768, nobody hears anything. */
    const val SILENT = 40
    private const val PLACES = 8
    private const val LISTEN = 400_000L

    /** How many sound tracks the phone sees in a file. */
    fun tracks(context: Context, uri: String): Int = try {
        opened(context, uri).let { e -> try { sounds(e).size } finally { e.release() } }
    } catch (_: Exception) { 0 }

    /**
     * Blocking. The loudest moment of a sound track between two times, looked for in a few places, or null when the phone
     * can't play it. Stops at the first place where something can be heard, unless [thorough].
     */
    fun peak(context: Context, uri: String, track: Int = 0, from: Long = 0, to: Long = Long.MAX_VALUE, thorough: Boolean = false): Int? {
        var codec: MediaCodec? = null
        var extractor: MediaExtractor? = null
        try {
            val e = opened(context, uri).also { extractor = it }
            val index = sounds(e).getOrNull(track) ?: return null
            e.selectTrack(index)
            val format = e.getTrackFormat(index)
            val length = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0
            val end = if (length > 0) minOf(to, length) else to.takeIf { it != Long.MAX_VALUE } ?: LISTEN
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            c.configure(format, null, null, 0)
            c.start()
            var loudest = 0
            val step = max(1, (end - from) / PLACES)
            var at = from
            while (at < end) {
                loudest = max(loudest, listen(e, c, at, minOf(at + LISTEN, end)))
                if (!thorough && loudest >= SILENT) break
                at += max(step, LISTEN)
            }
            return loudest
        } catch (_: Exception) {
            return null
        } finally { codec?.release(); extractor?.release() }
    }

    private fun opened(context: Context, uri: String) = MediaExtractor().apply { setDataSource(context, Uri.parse(uri), null) }

    private fun sounds(e: MediaExtractor) = (0 until e.trackCount).filter { e.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }

    private fun listen(e: MediaExtractor, codec: MediaCodec, from: Long, to: Long): Int {
        codec.flush()
        e.seekTo(from, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        val info = MediaCodec.BufferInfo()
        var loudest = 0
        var fed = false
        var idle = 0
        while (idle < 200) {
            if (!fed) {
                val i = codec.dequeueInputBuffer(0)
                if (i >= 0) {
                    val n = e.readSampleData(codec.getInputBuffer(i)!!, 0)
                    fed = n < 0 || e.sampleTime > to
                    codec.queueInputBuffer(i, 0, if (fed) 0 else n, max(0, e.sampleTime), if (fed) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    if (!fed) e.advance()
                }
            }
            val o = codec.dequeueOutputBuffer(info, 10_000)
            if (o < 0) { idle++; continue }
            idle = 0
            val data = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
            while (data.hasRemaining()) loudest = max(loudest, abs(data.get().toInt()))
            codec.releaseOutputBuffer(o, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
        return loudest
    }
}
