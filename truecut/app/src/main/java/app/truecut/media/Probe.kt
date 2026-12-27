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
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.muxer.Mp4Muxer
import app.truecut.edit.MediaFacts
import app.truecut.edit.SoundFacts
import app.truecut.edit.VideoFacts
import app.truecut.edit.codecLabel
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class Media(
    val facts: MediaFacts, val video: Format?, val sound: Format?,
    /** Where the data is read from, when that is not the file itself. */
    val source: String? = null,
    /** All sounds in the file. */
    val sounds: List<Format> = listOfNotNull(sound),
) {
    /** Sound data at the start of some files only warms up the decoder and is not part of the video's time. */
    val soundDelay: Long get() = sound?.let { if (it.encoderDelay > 0 && it.sampleRate > 0) it.encoderDelay * 1_000_000L / it.sampleRate else 0 } ?: 0
}

/** Reads what a video contains from its headers, without decoding or reading the whole file. */
object Probe {
    private val known = ConcurrentHashMap<String, Media>()
    private val STORABLE = listOf(MimeTypes.AUDIO_AAC, MimeTypes.AUDIO_OPUS, MimeTypes.AUDIO_AMR_NB, MimeTypes.AUDIO_AMR_WB)

    fun known(uri: String): Media? = known[uri]
    fun facts(uri: String): MediaFacts? = known[uri]?.facts

    /** The file to open for a video. */
    fun source(uri: String): String = known[uri]?.source ?: uri

    /** Blocking. Throws an [IOException] with a message for people when the file can't be used. */
    fun read(context: Context, uri: String): Media = known[uri] ?: open(context, uri).also { known[uri] = it }

    private fun open(context: Context, uri: String): Media {
        if (Pictures.isPicture(Uri.parse(uri))) return Pictures.probe(Uri.parse(uri))
        val copy = repaired(context, uri)
        if (!copy.exists()) {
            val (media, direct) = probe(context, Uri.parse(uri))
            val track = if (media.sounds.size > 1) loudest(context, uri, media.sounds.size) else 0
            if (direct && track == 0) return media
            // Everything that reads the file takes its first sound, so a file with another one in front gets a copy without that.
            val new = Media(media.facts, media.video, media.sounds.getOrNull(track), sounds = media.sounds)
            if (direct && (media.video != null && !media.facts.video!!.copies || new.sound?.sampleMimeType !in STORABLE)) return media
            repair(context, uri, new, copy, track)
        }
        val source = Uri.fromFile(copy).toString()
        val media = probe(context, Uri.fromFile(copy)).first
        return Media(media.facts, media.video, media.sound, source)
    }

    /** Some recorders store several sounds, like the microphone and the phone, and one of them can be silent. */
    private fun loudest(context: Context, uri: String, count: Int): Int {
        if (Hearing.tracks(context, uri) != count) return 0
        // The first one stays unless nothing can be heard in it.
        return (0 until count).firstOrNull { (Hearing.peak(context, uri, it) ?: 0) >= Hearing.SILENT } ?: 0
    }

    /**
     * Live recordings, streams and downloads often say neither how long they are nor where their complete pictures are, so
     * they can't be cut. Their data is put into a proper MP4 as it is, without encoding, and the app works with that file.
     */
    private fun repair(context: Context, uri: String, media: Media, copy: File, soundTrack: Int = 0) {
        val video = media.video
        if (video != null && !media.facts.video!!.copies || media.sound != null && media.sound.sampleMimeType !in STORABLE)
            throw IOException("This file has no index, and its format (${listOfNotNull(video, media.sound).joinToString { codecLabel(it.sampleMimeType ?: "") }}) can't be repaired")
        copy.parentFile!!.mkdirs()
        val new = File(copy.path + ".new")
        try {
            fun track(f: Format, delay: Long) = CopyTrack(f, listOf(Piece(uri, 0, Long.MAX_VALUE, 0, delay = delay)))
            FileOutputStream(new).use { Copier.write(context, it, video?.let { v -> track(v, 0) }, media.sound?.let { a -> track(a, 0) }, media.facts.video?.rotation ?: 0, 0, soundTrack) {} }
            if (!new.renameTo(copy)) throw IOException("The repaired video could not be saved")
        } finally { new.delete() }
    }

    private fun folder(context: Context) = File(context.filesDir, "repaired")
    private fun repaired(context: Context, uri: String) = File(folder(context), UUID.nameUUIDFromBytes(uri.toByteArray()).toString() + ".mp4")

    /** Deletes repaired files that no project uses any more. */
    fun tidy(context: Context, used: Collection<String>) {
        val keep = used.map { repaired(context, it) }.toSet()
        folder(context).listFiles()?.filter { it !in keep }?.forEach { it.delete() }
        Pictures.tidy(context, used)
        known.entries.removeIf { it.value.source != null && it.key !in used }
    }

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

    /** What the headers say, and whether they say enough to work with the file directly. */
    private fun probe(context: Context, uri: Uri): Pair<Media, Boolean> {
        val source = DefaultDataSource(context, false)
        val out = Output()
        var indexed = false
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
            // Other formats have no index, and media players only guess in them.
            indexed = extractor.underlyingImplementation.let { it is Mp4Extractor || it is FragmentedMp4Extractor || it is MatroskaExtractor }
        } finally { source.close() }
        // Broken headers leave the format open; such a file could not be exported.
        val tracks = out.tracks.values.filter { it.format != null }
        val video = tracks.firstOrNull { it.type == C.TRACK_TYPE_VIDEO }?.format
        val sounds = tracks.filter { it.type == C.TRACK_TYPE_AUDIO }.map { it.format!! }
        val sound = sounds.firstOrNull()
        val map = out.seekMap
        val length = map?.durationUs ?: C.TIME_UNSET
        if (video == null && sound == null) throw IOException("This file has no video or sound this app can read")
        if (video != null && (video.width <= 0 || video.height <= 0)) throw IOException("This video says nothing about its size, so it can't be edited")
        // Music only has to be played from a start, so there guessing is good enough.
        val direct = length != C.TIME_UNSET && length > 0 && (video == null || indexed && map!!.isSeekable)
        return Media(facts(video, sound, if (direct) length else 1, size, map ?: SeekMap.Unseekable(C.TIME_UNSET)), video, sound, sounds = sounds) to direct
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
                    if (map.isSeekable) keyframes(map, length) else longArrayOf(0), v.colorInfo?.colorTransfer ?: 0,
                )
            },
            sound?.let { a ->
                SoundFacts(
                    a.sampleMimeType ?: "", a.sampleRate, a.channelCount, soundRate, key(a) + "${a.sampleRate} ${a.channelCount}",
                    // Opus and AMR fit into an MP4 too, but many galleries and messengers play such a video without sound.
                    a.sampleMimeType == MimeTypes.AUDIO_AAC,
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
