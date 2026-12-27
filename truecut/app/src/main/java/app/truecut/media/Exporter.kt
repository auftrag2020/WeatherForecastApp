package app.truecut.media

import android.content.Context
import android.net.Uri
import android.os.StatFs
import app.truecut.Library
import app.truecut.Settings
import app.truecut.edit.ExportPlan
import app.truecut.edit.MediaFacts
import app.truecut.edit.Project
import app.truecut.edit.Way
import app.truecut.edit.plan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/** What came out, read back from the finished file. */
class Exported(val uri: Uri, val plan: ExportPlan, val facts: MediaFacts, val hearing: Heard = Heard.YES)

/** What the phone itself hears in the finished video. */
enum class Heard { YES, NOTHING_THERE, SOURCE_SILENT, LOST }

class Exporter(private val context: Context) {
    private val folder = File(context.cacheDir, "export")

    /** Puts the finished video into the gallery. Cancelling the coroutine stops it and leaves nothing behind. */
    suspend fun export(project: Project, settings: Settings, progress: (Float) -> Unit): Exported = withContext(Dispatchers.IO) {
        folder.deleteRecursively()
        folder.mkdirs()
        project.files.forEach { Probe.read(context, it) }
        var plan = plan(project, settings.codec, settings.fidelity, Probe::facts)
        // Rendered tracks are written once on their own and once into the finished file.
        val needed = plan.estimatedBytes * (if (plan.picture == Way.ENCODE) 2 else 1) + 50_000_000
        if (StatFs(folder.path).availableBytes < needed) throw IOException("The phone needs about ${needed / 1_000_000} MB of free space for this video")

        val (uri, output) = Library.create(context, settings.filePrefix.ifBlank { project.name })
        try {
            var hearing = Heard.YES
            output.use { file ->
                FileOutputStream(file.fileDescriptor).use {
                    write(project, plan, it, progress) { ensureActive() }
                    hearing = hear(project, plan, uri)
                    // The phone can't play the original sound data in the new file. Encoded by the phone itself it can.
                    if (hearing == Heard.LOST && plan.sound == Way.COPY) {
                        it.channel.truncate(0)
                        it.channel.position(0)
                        plan = plan.copy(sound = Way.ENCODE, soundReasons = listOf("The phone could not play the copied sound"))
                        write(project, plan, it, progress) { ensureActive() }
                        hearing = hear(project, plan, uri)
                    }
                }
            }
            val facts = Probe.read(context, uri.toString()).facts
            Library.publish(context, uri)
            Exported(uri, plan, facts, hearing)
        } catch (e: Throwable) {
            Library.delete(context, uri)
            throw e
        } finally { folder.deleteRecursively() }
    }

    /** Listens to the finished video, and to its files when nothing can be heard. */
    private fun hear(project: Project, plan: ExportPlan, uri: Uri): Heard {
        if (plan.sound == Way.NONE) return Heard.NOTHING_THERE
        if ((Hearing.peak(context, uri.toString()) ?: 0) >= Hearing.SILENT) return Heard.YES
        fun loud(file: String, from: Long, to: Long) = Probe.known(file)?.sound != null && (Hearing.peak(context, Probe.source(file), 0, from, to) ?: 0) >= Hearing.SILENT
        val before = project.clips.any { it.volume > 0f && loud(it.uri, it.start, it.end) } ||
            project.overlays.any { it.volume > 0f && it.opacity > 0f && it.start < project.length && loud(it.uri, it.from, it.from + it.end - it.start) } ||
            project.sounds.any { it.volume > 0f && it.start < project.length && loud(it.uri, it.from, it.length) }
        return if (before) Heard.LOST else Heard.SOURCE_SILENT
    }

    /** Copies what can be copied, renders the rest, and puts both together. */
    suspend fun write(project: Project, plan: ExportPlan, output: FileOutputStream, progress: (Float) -> Unit, check: () -> Unit = {}) {
        folder.mkdirs()
        val renderer = Renderer(context, project, plan)
        // Rendering the picture takes nearly all of the time, when it is needed.
        val soundShare = if (plan.sound != Way.ENCODE) 0f else if (plan.picture == Way.ENCODE) .08f else .5f
        val pictureShare = if (plan.picture == Way.ENCODE) .88f - soundShare else 0f

        val sound = when (plan.sound) {
            Way.NONE -> null
            Way.COPY -> CopyTrack(project.clips.firstNotNullOf { Probe.known(it.uri)!!.sound }, pieces(project, sound = true))
            Way.ENCODE -> rendered(project, { progress(it * soundShare) }, renderer::sound).let { (file, media) ->
                CopyTrack(media.sound ?: throw IOException("The sound could not be encoded"), listOf(Piece(file, 0, project.length, 0, delay = media.soundDelay)))
            }
        }
        var rotation = plan.rotation
        val picture = if (plan.picture == Way.COPY) CopyTrack(Probe.known(project.clips[0].uri)!!.video!!, pieces(project, sound = false))
        else rendered(project, { progress(soundShare + it * pictureShare) }, renderer::picture).let { (file, media) ->
            rotation = media.facts.video!!.rotation
            CopyTrack(media.video!!, listOf(Piece(file, 0, Long.MAX_VALUE, 0)))
        }
        val done = soundShare + pictureShare
        withContext(Dispatchers.IO) {
            Copier.write(context, output, picture, sound, rotation, project.length) { check(); progress(done + it * (1 - done)) }
        }
    }

    private suspend fun rendered(project: Project, progress: (Float) -> Unit, render: suspend (File, (Float) -> Unit) -> Unit): Pair<String, Media> {
        val file = File(folder, "${project.id}-${UUID.randomUUID()}.mp4")
        render(file, progress)
        val uri = Uri.fromFile(file).toString()
        return uri to withContext(Dispatchers.IO) { Probe.read(context, uri) }
    }

    private fun pieces(project: Project, sound: Boolean) = project.clips.mapIndexed { i, c ->
        // Without an end the last pictures of the file are kept too, even if its header is a little short.
        val media = Probe.known(c.uri)!!
        val end = if (c.end >= media.facts.length && i == project.clips.lastIndex) Long.MAX_VALUE else c.end
        Piece(c.uri, c.start, end, project.startOf(i), c.speed, if (sound) media.soundDelay else 0)
    }
}
