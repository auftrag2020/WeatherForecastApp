package app.truecut

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import app.truecut.media.Pictures
import app.truecut.media.Probe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Small still pictures for the timeline. One decoder at a time, because phones only have a few. */
object Thumbs {
    private val cache = object : LruCache<String, Bitmap>(48 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }
    private val worker: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)
    private var open: Pair<String, MediaMetadataRetriever>? = null

    fun cached(uri: String, time: Long): Bitmap? = cache.get("$uri ${if (still(uri)) 0 else time}")

    suspend fun load(context: Context, uri: String, time: Long): Bitmap? = cached(uri, time) ?: withContext(worker) {
        // A picture is the same at all times.
        cached(uri, time) ?: (if (still(uri)) cached(uri, 0) else null) ?: frame(context, uri, time, 160, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.also { cache.put("$uri ${if (still(uri)) 0 else time}", it) }
    }

    private fun still(uri: String) = Pictures.isPicture(Uri.parse(uri))

    /** The picture at exactly this time, for cropping. */
    suspend fun still(context: Context, uri: String, time: Long): Bitmap? = withContext(worker) { frame(context, uri, time, 1280, MediaMetadataRetriever.OPTION_CLOSEST) }

    private fun frame(context: Context, uri: String, time: Long, size: Int, option: Int): Bitmap? = try {
        if (still(uri)) Pictures.load(uri, size) else {
            val r = open?.takeIf { it.first == uri }?.second ?: MediaMetadataRetriever().also {
                open?.second?.release()
                open = null
                it.setDataSource(context, Uri.parse(Probe.source(uri)))
                open = uri to it
            }
            // The size is a box the picture is fitted into.
            r.getScaledFrameAtTime(time, option, size, size)
        }
    } catch (_: Exception) { null }
}
