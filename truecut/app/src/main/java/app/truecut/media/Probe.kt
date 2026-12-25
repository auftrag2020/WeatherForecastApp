package app.truecut.media

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.DiscardingTrackOutput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.muxer.Mp4Muxer
import app.truecut.edit.MediaFacts
import app.truecut.edit.SoundFacts
import app.truecut.edit.VideoFacts
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

class Media(val facts: MediaFacts, val video: Format?, val sound: Format?) {
    /** Sound data at the start of some files only warms up the decoder and is not part of the video's time. */
    val soundDelay: Long get() = sound?.let { if (it.encoderDelay > 0 && it.sampleRate > 0) it.encoderDelay * 1_000_000L / it.sampleRate else 0 } ?: 0
}

/** Reads what a video contains from its headers, without decoding or reading the whole file. */
object Probe {
    private val known = ConcurrentHashMap<String, Media>()

    fun known(uri: String): Media? = known[uri]
    fun facts(uri: String): MediaFacts? = known[uri]?.facts

    /** Blocking. Throws an [IOException] with a message for people when the file can't be used. */
    fun read(context: Context, uri: String): Media = known[uri] ?: probe(context, Uri.parse(uri)).also { known[uri] = it }

    private class Track(val type: Int) : TrackOutput {
        private val rest = DiscardingTrackOutput()
        var format: Format? = null
        override fun format(format: Format) { this.format = format }
        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, part: Int) = rest.sampleData(input, length, allowEndOfInput, part)
        override fun sampleData(data: ParsableByteArray, length: Int, part: Int) = rest.sampleData(data, length, part)
        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {}
    }

    private class Output : ExtractorOutput {
        val tracks = LinkedHashMap<Int, Track>()
        var ended = false
        var seekMap: SeekMap? = null
        override fun track(id: Int, type: Int): TrackOutput = tracks.getOrPut(id) { Track(type) }
        override fun endTracks() { ended = true }
        override fun seekMap(seekMap: SeekMap) { this.seekMap = seekMap }
        val ready get() = ended && seekMap != null && tracks.values.all { it.format != null }
    }

    private fun probe(context: Context, uri: Uri): Media {
        val source = DefaultDataSource(context, false)
        val out = Output()
        var size = C.LENGTH_UNSET.toLong()
        try {
            fun open(position: Long): DefaultExtractorInput {
                source.close()
                val left = source.open(DataSpec.Builder().setUri(uri).setPosition(position).build())
                if (position == 0L) size = left
                return DefaultExtractorInput(source, position, if (left == C.LENGTH_UNSET.toLong()) left else position + left)
            }
            var input = open(0)
            val extractor = DefaultExtractorsFactory().createExtractors(uri, emptyMap()).firstOrNull {
                try { it.sniff(input) } catch (_: java.io.EOFException) { false } finally { input.resetPeekPosition() }
            } ?: throw IOException("This file is not a video this app can read")
            extractor.init(out)
            val seek = PositionHolder()
            while (!out.ready) when (extractor.read(input, seek)) {
                Extractor.RESULT_SEEK -> input = open(seek.position)
                Extractor.RESULT_END_OF_INPUT -> break
            }
            extractor.release()
        } finally { source.close() }
        // Broken headers leave the format open; such a file could not be exported.
        val tracks = out.tracks.values.filter { it.format != null }
        val video = tracks.firstOrNull { it.type == C.TRACK_TYPE_VIDEO }?.format
        val sound = tracks.firstOrNull { it.type == C.TRACK_TYPE_AUDIO }?.format
        val map = out.seekMap
        val length = map?.durationUs ?: C.TIME_UNSET
        if (video == null && sound == null || length == C.TIME_UNSET || length <= 0) throw IOException("This file has no video or sound this app can read")
        if (video != null && (video.width <= 0 || video.height <= 0)) throw IOException("This video says nothing about its size, so it can't be edited")
        return Media(facts(video, sound, length, size, map!!), video, sound)
    }

    private fun facts(video: Format?, sound: Format?, length: Long, size: Long, map: SeekMap): MediaFacts {
        val soundRate = sound?.let { rate(it) ?: 128_000 } ?: 0
        val whole = if (size > 0) (size * 8e6 / length).toInt() else 0
        val videoRate = video?.let { v -> listOfNotNull(rate(v), (whole - soundRate).takeIf { it > 0 }).minOrNull() ?: 12_000_000 } ?: 0
        return MediaFacts(
            length, size,
            video?.let { v ->
                VideoFacts(
                    v.width, v.height, ((v.rotationDegrees % 360) + 360) % 360, if (v.frameRate > 0) v.frameRate else 30f, videoRate, v.sampleMimeType ?: "",
                    ColorInfo.isTransferHdr(v.colorInfo), key(v) + "${v.width}x${v.height} ${v.colorInfo}", v.sampleMimeType in Mp4Muxer.SUPPORTED_VIDEO_SAMPLE_MIME_TYPES,
                    keyframes(map, length),
                )
            },
            sound?.let { a ->
                SoundFacts(
                    a.sampleMimeType ?: "", a.sampleRate, a.channelCount, soundRate, key(a) + "${a.sampleRate} ${a.channelCount}",
                    a.sampleMimeType in listOf(MimeTypes.AUDIO_AAC, MimeTypes.AUDIO_OPUS, MimeTypes.AUDIO_AMR_NB, MimeTypes.AUDIO_AMR_WB),
                )
            },
        )
    }

    private fun rate(f: Format) = listOf(f.averageBitrate, f.bitrate).firstOrNull { it > 0 }

    private fun key(f: Format) = "${f.sampleMimeType} ${f.initializationData.joinToString { it.contentHashCode().toString() }} "

    private fun keyframes(map: SeekMap, length: Long): LongArray {
        if (!map.isSeekable) return longArrayOf(0)
        val times = ArrayList<Long>()
        var next = 0L
        while (next <= length && times.size < 500_000) {
            val points = map.getSeekPoints(next)
            val point = if (points.first.timeUs >= next) points.first else points.second
            if (point.timeUs < next) break
            times += point.timeUs
            next = point.timeUs + 1
        }
        // A video whose first picture comes a little late can still be copied from the very start.
        if (times.isEmpty() || times[0] > 0) times.add(0, 0L)
        return times.toLongArray()
    }

    fun name(context: Context, uri: Uri): String = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (_: Exception) { null } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Video"
}
