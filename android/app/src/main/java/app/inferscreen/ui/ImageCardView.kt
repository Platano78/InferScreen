package app.inferscreen.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AttributeSet
import android.view.LayoutInflater
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.inferscreen.R
import app.inferscreen.voice.ImageChoice

/** The PatchBay image overlay: the picture (a square, at most 80% of the screen height), its
 *  caption, and Keep / Toss. Pure presentation; [MainActivity] owns the queue, the tap guard and
 *  what Keep does. The bitmap is decoded RGB_565 (half the memory of ARGB on a 1 GB device) and
 *  recycled the moment the card is hidden or replaced. */
class ImageCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    private val row: LinearLayout
    private val picture: ImageView
    private val side: LinearLayout
    private val caption: TextView
    private var bitmap: Bitmap? = null

    /** Called on Keep / Toss taps. The host decides whether the tap counts (700 ms guard). */
    var onChoice: (ImageChoice) -> Unit = {}

    init {
        LayoutInflater.from(context).inflate(R.layout.layout_image_card, this, true)
        row = findViewById(R.id.imageCardRow)
        picture = findViewById(R.id.imageCardPicture)
        side = findViewById(R.id.imageCardSide)
        caption = findViewById(R.id.imageCardCaption)
        findViewById<Button>(R.id.imageCardKeep).setOnClickListener { onChoice(ImageChoice.KEEP) }
        findViewById<Button>(R.id.imageCardToss).setOnClickListener { onChoice(ImageChoice.TOSS) }
    }

    /** Decodes [jpeg] and shows it. False (and nothing shown) when it will not decode. */
    fun show(jpeg: ByteArray, captionText: String): Boolean {
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
        val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts) ?: return false
        release()
        bitmap = bmp
        picture.setImageBitmap(bmp)
        caption.text = captionText
        caption.visibility = if (captionText.isEmpty()) GONE else VISIBLE
        layoutFor(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        visibility = VISIBLE
        return true
    }

    fun hide() {
        visibility = GONE
        release()
    }

    private fun release() {
        picture.setImageDrawable(null)
        bitmap?.recycle()
        bitmap = null
    }

    /** Landscape: picture left, caption + buttons right. Portrait (phone): stacked. */
    private fun layoutFor(w: Int, h: Int) {
        val landscape = w >= h
        val squarePx = if (landscape) (h * 0.8f).toInt() else minOf((h * 0.5f).toInt(), (w * 0.9f).toInt())
        row.orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        picture.layoutParams = (picture.layoutParams as LinearLayout.LayoutParams).apply {
            width = squarePx
            height = squarePx
        }
        side.layoutParams = (side.layoutParams as LinearLayout.LayoutParams).apply {
            width = if (landscape) minOf((w * 0.3f).toInt(), (280 * resources.displayMetrics.density).toInt())
            else LinearLayout.LayoutParams.MATCH_PARENT
        }
    }
}
