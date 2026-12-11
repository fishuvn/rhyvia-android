package app.rhyvia.android.venue

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.DisplayMetrics
import org.maplibre.android.style.expressions.Expression

/** Draw only RHYVIA counts locally so a delayed style font cannot leave an empty marker. */
internal object CabinetBadgeImage {
    private const val PREFIX = "rhyvia-cabinet:"
    private const val SCALE = 3
    private const val WIDTH = 32
    private const val HEIGHT = 20
    private const val MAX_TEXT_WIDTH = 25f
    private val badge = Regex("""$PREFIX(#[0-9A-Fa-f]{6}):([0-9]{1,3}|999\+|\?)""")

    fun imageName(): Expression =
        Expression.concat(
            Expression.literal(PREFIX),
            Expression.get("textColor"),
            Expression.literal(":"),
            Expression.get("badgeLabel"),
        )

    fun draw(id: String): Bitmap? {
        val match = badge.matchEntire(id) ?: return null
        val (ink, label) = match.destructured
        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor(ink)
                typeface = Typeface.DEFAULT_BOLD
                textSize = 14f * SCALE
                textAlign = Paint.Align.CENTER
                val width = measureText(label)
                if (width > MAX_TEXT_WIDTH * SCALE) textSize *= MAX_TEXT_WIDTH * SCALE / width
            }
        val bitmap = Bitmap.createBitmap(WIDTH * SCALE, HEIGHT * SCALE, Bitmap.Config.ARGB_8888)
        bitmap.density = DisplayMetrics.DENSITY_DEFAULT * SCALE
        val baseline = (bitmap.height - paint.ascent() - paint.descent()) / 2f
        Canvas(bitmap).drawText(label, bitmap.width / 2f, baseline, paint)
        return bitmap
    }
}
