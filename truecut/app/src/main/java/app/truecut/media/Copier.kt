package app.truecut.media

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.container.Mp4OrientationData
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.inspector.MediaExtractorCompat
import androidx.media3.muxer.BufferInfo
import androidx.media3.muxer.Mp4Muxer
import androidx.media3.muxer.SeekableMuxerOutput
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.roundToLong

/** A stretch of one track of a file, and when it plays in the finished video. Times are microseconds. */
class Piece(val uri: String, val start: Long, val end: Long, val at: Long, val speed: Float = 1f, val delay: Long = 0)

class CopyTrack(val format: Format, val pieces: List<Piece>)

/** Writes an MP4 from data that is already compressed. Nothing is decoded, so picture and sound stay exactly as they are. */
object Copier {
    private const val SMALLEST_BUFFER = 1 shl 20

    /** Shorter than one block of sound, which nobody can notice. */
    private const val LATE = 22_000L

    private class Sample(val data: ByteBuffer, val time: Long, val flags: Int)

    /** Opens files and remembers when reading one of them failed. */
    private class Source(private val context: Context) : DataSource.Factory {
        var failure: IOException? = null

        override fun createDataSource(): DataSource {
            val real = DefaultDataSource(context, false)
            return object : DataSource by real {
                override fun open(dataSpec: DataSpec) = noting { real.open(dataSpec) }
                override fun read(buffer: ByteArray, offset: Int, length: Int) = noting { real.read(buffer, offset, length) }
            }
        }

        private inline fun <T> noting(work: () -> T): T = try { work() } catch (e: IOException) { failure = e; throw e }
    }

    /** Reads one track's pieces one after the other. */
    private class Reader(private val context: Context, private val type: String, private val pieces: List<Piece>, private val track: Int = 0) {
        private var index = -1
        private var extractor: MediaExtractorCompat? = null
        private val source = Source(context)
        private var buffer = ByteBuffer.allocateDirect(SMALLEST_BUFFER)
        private var last = -1L
        private val sound = type == "audio/"

        var sample: Sample? = null
            private set

        fun advance() {
            while (true) {
                val e = extractor
                if (e == null) { if (!open()) { sample = null; return }; continue }
                val piece = pieces[index]
                val size = e.sampleSize
                // The reader takes every error for the end of the file. Then a part of the video would be missing without a word.
                source.failure?.let { throw IOException("The original video could not be read to its end", it) }
                val time = if (size < 0) -1 else e.sampleTime - piece.delay
                // Pictures are stored in decoding order. Everything after the first one past the end may need pictures that are cut off.
                if (size < 0 || time >= piece.end) { close(); continue }
                if (time < piece.start) { e.advance(); continue }
                var out = piece.at + if (piece.speed == 1f) time - piece.start else ((time - piece.start) / piece.speed.toDouble()).roundToLong()
                // A sound that starts a few milliseconds in needs a special entry in the file, which some players stumble over.
                if (sound && last < 0 && out < LATE) out = 0
                // Where two pieces of sound meet, their last and first bits can fall on the same moment.
                if (sound && out <= last) { e.advance(); continue }
                if (size > buffer.capacity()) buffer = ByteBuffer.allocateDirect((size * 3 / 2).toInt())
                buffer.clear()
                val read = e.readSampleData(buffer, 0)
                buffer.position(0).limit(read)
                last = maxOf(last, out)
                sample = Sample(buffer, out, if (e.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) C.BUFFER_FLAG_KEY_FRAME else 0)
                e.advance()
                return
            }
        }

        private fun open(): Boolean {
            val piece = pieces.getOrNull(++index) ?: return false
            // Given an address from the gallery directly, it closes the file and fails as soon as it has to jump in it.
            extractor = MediaExtractorCompat(DefaultExtractorsFactory(), source).also { e ->
                e.setDataSource(Uri.parse(Probe.source(piece.uri)), 0)
                val track = (0 until e.trackCount).filter { e.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(type) == true }[track]
                e.selectTrack(track)
                if (piece.start > 0) e.seekTo(piece.start, MediaExtractorCompat.SEEK_TO_PREVIOUS_SYNC)
            }
            return true
        }

        fun close() { extractor?.release(); extractor = null }
    }

    /** Blocking. [rotation] is what a player turns the picture by. [progress] gets values from 0 to 1 and may throw to stop. */
    fun write(context: Context, output: FileOutputStream, video: CopyTrack?, sound: CopyTrack?, rotation: Int, length: Long, soundTrack: Int = 0, progress: (Float) -> Unit) {
        val tracks = listOfNotNull(video, sound)
        val readers = tracks.map { Reader(context, if (it === video) "video/" else "audio/", it.pieces, if (it === sound) soundTrack else 0) }
        try {
            val muxer = Mp4Muxer.Builder(SeekableMuxerOutput.of(output)).setSampleBatchingEnabled(true).setSampleCopyingEnabled(true).build()
            muxer.use {
                muxer.addMetadataEntry(Mp4OrientationData(rotation))
                val ids = tracks.map { muxer.addTrack(it.format) }
                readers.forEach { it.advance() }
                val last = LongArray(tracks.size) { -1 }
                var written = 0
                while (true) {
                    val i = readers.indices.filter { readers[it].sample != null }.minByOrNull { readers[it].sample!!.time } ?: break
                    val s = readers[i].sample!!
                    muxer.writeSampleData(ids[i], s.data, BufferInfo(s.time, s.data.remaining(), s.flags))
                    last[i] = maxOf(last[i], s.time)
                    if (written++ % 50 == 0) progress((if (length > 0) s.time.toFloat() / length else 0f).coerceIn(0f, 1f))
                    readers[i].advance()
                }
                check(last[0] >= 0) { if (video == null) "There is no sound in this file" else "There is no picture in the chosen part" }
                // Says how long the last picture stays.
                if (video != null && length > last[0]) muxer.writeSampleData(ids[0], ByteBuffer.allocateDirect(0), BufferInfo(length, 0, C.BUFFER_FLAG_END_OF_STREAM))
            }
        } finally { readers.forEach { it.close() } }
    }
}

