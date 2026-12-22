package app.inferscreen.ui.cockpit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory

/** The deck's ONE icon cache (the two old pages each kept their own, decoding the same files twice).
 *
 *  Decodes lazily from `assets/cockpit_icons/` at RGB_565 and with `inSampleSize`, so a bitmap is
 *  never much larger than the tile it fills ([DeckLogic.iconSampleSize] holds the rule): on a 1 GB
 *  device a 256 px source for a 14 dp status mark was 128 KB for nothing. [clear] recycles every
 *  bitmap; the owner calls it the moment its view stops being shown. */
internal class IconCache(private val context: Context) {
    private val cache = HashMap<String, Bitmap?>()

    /** [targetPx] is the on-screen width the bitmap will fill; null [file] is "no icon". */
    fun get(file: String?, targetPx: Int): Bitmap? {
        if (file == null) return null
        val key = "$file@$targetPx"
        if (cache.containsKey(key)) return cache[key]
        val bitmap = decode(file, targetPx)
        cache[key] = bitmap
        return bitmap
    }

    private fun decode(file: String, targetPx: Int): Bitmap? = try {
        val path = "$ICON_ASSET_DIR/$file"
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.assets.open(path).use { BitmapFactory.decodeStream(it, null, bounds) }
        val sample = DeckLogic.iconSampleSize(minOf(bounds.outWidth, bounds.outHeight), targetPx)
        context.assets.open(path).use { stream ->
            BitmapFactory.decodeStream(
                stream,
                null,
                BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.RGB_565
                    inSampleSize = sample
                },
            )
        }
    } catch (e: Exception) {
        null
    }

    fun clear() {
        for (bitmap in cache.values) bitmap?.recycle()
        cache.clear()
    }

    companion object {
        const val ICON_ASSET_DIR = "cockpit_icons"
    }
}
