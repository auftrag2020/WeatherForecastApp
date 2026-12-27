package app.truecut.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.core.net.toFile
import app.truecut.edit.BLANK
import app.truecut.edit.MediaFacts
import app.truecut.edit.VideoFacts
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

/**
 * Pictures in projects. The app keeps its own copy of each one, upright and in a format that everything can read,
 * so it doesn't matter what happens to the original. Voice recordings are kept in the same way.
 */
object Pictures {
    /** As large as graphics chips can surely handle. */
    private const val LARGEST = 4096
    /** Pictures don't end on their own. */
    const val ENDLESS = 24 * 3600 * 1_000_000L

    private fun folder(context: Context) = File(context.filesDir, "own")
    fun file(context: Context, ending: String) = File(folder(context).apply { mkdirs() }, "${UUID.randomUUID()}.$ending")

    private val ENDINGS = listOf("png", "jpg")
    fun isPicture(uri: Uri) = uri.scheme == "file" && uri.path?.substringAfterLast('.') in ENDINGS

    /** Blocking. Gives the address of the copy. */
    fun add(context: Context, uri: Uri): String {
        val bitmap = try { decode(ImageDecoder.createSource(context.contentResolver, uri), LARGEST) } catch (e: IOException) { throw IOException("This picture can't be opened", e) }
        return save(context, bitmap, bitmap.hasAlpha())
    }

    /** Blocking. A picture that is black all over. It is small, because it can be drawn at any size without a difference. */
    fun black(context: Context): String {
        val to = File(folder(context).apply { mkdirs() }, "$BLANK${UUID.randomUUID()}.png")
        val b = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLACK) }
        to.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Uri.fromFile(to).toString()
    }

    /** [exact] pictures lose nothing at all. The others are stored with the best JPEG quality. */
    fun save(context: Context, bitmap: Bitmap, exact: Boolean): String {
        val to = file(context, if (exact) "png" else "jpg")
        val done = to.outputStream().use { bitmap.compress(if (exact) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 100, it) }
        if (!done) { to.delete(); throw IOException("The picture could not be saved") }
        return Uri.fromFile(to).toString()
    }

    /** Not larger than [largest] on its long side, but never enlarged. */
    fun load(uri: String, largest: Int = LARGEST): Bitmap {
        val path = Uri.parse(uri).path
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        val long = max(o.outWidth, o.outHeight)
        o.inJustDecodeBounds = false
        // First in halves, which saves memory, then to the exact size.
        o.inSampleSize = Integer.highestOneBit(max(1, long / largest))
        val b = BitmapFactory.decodeFile(path, o) ?: throw IOException("A picture of this project can't be opened")
        val scale = largest / max(b.width, b.height).toFloat()
        return if (scale >= 1f) b else Bitmap.createScaledBitmap(b, max(1, (b.width * scale).toInt()), max(1, (b.height * scale).toInt()), true)
    }

    private fun decode(source: ImageDecoder.Source, largest: Int): Bitmap = ImageDecoder.decodeBitmap(source) { d, info, _ ->
        val scale = min(1f, largest / max(info.size.width, info.size.height).toFloat())
        if (scale < 1f) d.setTargetSize(max(1, (info.size.width * scale).toInt()), max(1, (info.size.height * scale).toInt()))
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
    }

    fun probe(uri: Uri): Media {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(uri.path, size)
        if (size.outWidth <= 0) throw IOException("This picture can't be opened")
        val v = VideoFacts(size.outWidth, size.outHeight, 0, 30f, 0, size.outMimeType ?: "image/png", false, "picture", false, longArrayOf(0), still = true)
        return Media(MediaFacts(ENDLESS, uri.toFile().length(), v, null), null, null)
    }

    /** Blocking. The picture of a video that is seen at this time, upright and as large as it is stored, or null. */
    fun frame(context: Context, uri: String, time: Long): Bitmap? = MediaMetadataRetriever().let { r ->
        try {
            r.setDataSource(context, Uri.parse(Probe.source(uri)))
            // Right at the end there may be no picture any more.
            listOf(time, time - 20_000, time - 60_000, time - 200_000).filter { it >= 0 }.firstNotNullOfOrNull { t ->
                if (Build.VERSION.SDK_INT >= 30) r.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST, MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.ARGB_8888 })
                else r.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST)
            } ?: r.getFrameAtTime(time, MediaMetadataRetriever.OPTION_PREVIOUS_SYNC)
        } catch (_: RuntimeException) { null } finally { r.release() }
    }

    /** Deletes the copies that no project uses any more. */
    fun tidy(context: Context, used: Collection<String>) {
        val keep = used.mapNotNull { Uri.parse(it).takeIf { u -> u.scheme == "file" }?.path }.toSet()
        folder(context).listFiles()?.filter { it.path !in keep }?.forEach { it.delete() }
    }
}
