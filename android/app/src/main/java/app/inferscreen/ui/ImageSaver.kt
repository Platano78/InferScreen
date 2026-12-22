package app.inferscreen.ui

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore

/** Keep: writes the JPEG to `Pictures/PatchBay/` through MediaStore (scoped storage on API 30, so
 *  no storage permission). Blocking I/O: call off the UI thread. True when the file landed. */
object ImageSaver {
    fun save(context: Context, id: String, jpeg: ByteArray): Boolean {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "patchbay-$id.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/PatchBay")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        return try {
            resolver.openOutputStream(uri)?.use { it.write(jpeg) } ?: throw java.io.IOException("no stream")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            true
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            false
        }
    }
}
