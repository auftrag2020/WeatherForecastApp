package app.orbrec

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore.MediaColumns
import android.provider.MediaStore.Video.Media
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

data class Recording(
    val uri: Uri, val name: String, val seconds: Long, val bytes: Long, val width: Int, val height: Int, val addedAt: Long,
)

/** The recordings in Movies/OrbRec, where the gallery finds them too. */
object Library {
    val FOLDER = "${Environment.DIRECTORY_MOVIES}/OrbRec"

    fun fileName(prefix: String, time: LocalDateTime): String {
        val clean = prefix.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "").trim(' ', '.').take(60)
        return (if (clean.isEmpty()) "" else "${clean}_") + time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")) + ".mp4"
    }

    /** A new file that other apps only see once [publish] is called. */
    fun create(context: Context, prefix: String): Pair<Uri, ParcelFileDescriptor> {
        val resolver = context.contentResolver
        val uri = resolver.insert(Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaColumns.DISPLAY_NAME, fileName(prefix, LocalDateTime.now()))
            put(MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaColumns.RELATIVE_PATH, FOLDER)
            put(MediaColumns.IS_PENDING, 1)
        }) ?: error("The phone's storage can't be written to")
        val file = try { resolver.openFileDescriptor(uri, "rw") } catch (e: Exception) { resolver.delete(uri, null, null); throw e }
        return uri to (file ?: error("The phone's storage can't be written to"))
    }

    fun publish(context: Context, uri: Uri) {
        context.contentResolver.update(uri, ContentValues().apply { put(MediaColumns.IS_PENDING, 0) }, null, null)
    }

    fun delete(context: Context, uri: Uri) = try {
        context.contentResolver.delete(uri, null, null) > 0
    } catch (_: SecurityException) { false }

    fun list(context: Context): List<Recording> {
        val columns = arrayOf(
            MediaColumns._ID, MediaColumns.DISPLAY_NAME, MediaColumns.DURATION, MediaColumns.SIZE,
            MediaColumns.WIDTH, MediaColumns.HEIGHT, MediaColumns.DATE_ADDED,
        )
        val query = context.contentResolver.query(
            Media.EXTERNAL_CONTENT_URI, columns,
            "${MediaColumns.RELATIVE_PATH} LIKE ? AND ${MediaColumns.IS_PENDING} = 0", arrayOf("$FOLDER/%"), "${MediaColumns.DATE_ADDED} DESC",
        ) ?: return emptyList()
        return query.use { c ->
            buildList {
                while (c.moveToNext()) add(
                    Recording(
                        ContentUris.withAppendedId(Media.EXTERNAL_CONTENT_URI, c.getLong(0)), c.getString(1) ?: "", c.getLong(2) / 1000,
                        c.getLong(3), c.getInt(4), c.getInt(5), c.getLong(6),
                    ),
                )
            }
        }
    }

    fun playIntent(uri: Uri): Intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    fun shareIntent(uri: Uri): Intent {
        val send = Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newRawUri(null, uri)
        return Intent.createChooser(send, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
