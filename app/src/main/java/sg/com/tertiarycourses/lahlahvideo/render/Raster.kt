package sg.com.tertiarycourses.lahlahvideo.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import sg.com.tertiarycourses.lahlahvideo.core.TextStyle
import kotlin.math.ceil
import kotlin.math.max

/** "#rrggbb" or "#rrggbbaa" to an Android colour. */
fun color(hex: String): Int {
    val s = hex.trim(' ', '#')
    val v = s.toLongOrNull(16) ?: 0L
    return if (s.length == 8) ((v and 0xff shl 24) or (v shr 8)).toInt() else (0xff000000L or v).toInt()
}

/** Text and stickers drawn at k output pixels per reference pixel (see src/lib/raster.ts in the desktop app). */
object Raster {
    private fun face(s: TextStyle): Typeface {
        val style = (if (s.bold) Typeface.BOLD else 0) or (if (s.italic == true) Typeface.ITALIC else 0)
        return when {
            s.font.startsWith("Arial Black") -> Typeface.create("sans-serif-black", if (s.italic == true) Typeface.ITALIC else Typeface.NORMAL)
            s.font.startsWith("Georgia") -> Typeface.create("serif", style)
            s.bold -> Typeface.create("sans-serif", style)
            else -> Typeface.create("sans-serif-medium", style)
        }
    }

    fun text(s: TextStyle, maxWidth: Double, k: Double): Bitmap? {
        if (s.content.isBlank()) return null
        val size = max(8.0, s.size * k).toFloat()
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face(s); textSize = size; color = color(s.color) }
        val align = when (s.align) { "left" -> Layout.Alignment.ALIGN_NORMAL; "right" -> Layout.Alignment.ALIGN_OPPOSITE; else -> Layout.Alignment.ALIGN_CENTER }
        val gap = size * 1.2f - (paint.fontMetrics.descent - paint.fontMetrics.ascent)
        fun layout(width: Int) = StaticLayout.Builder.obtain(s.content, 0, s.content.length, paint, max(1, width)).setAlignment(align).setLineSpacing(gap, 1f).setIncludePad(false).build()
        val loose = layout(ceil(maxWidth * k).toInt())
        val fit = layout(ceil((0 until loose.lineCount).maxOf { loose.getLineWidth(it) }).toInt() + 1)
        val pad = if (s.bg != null) size * 0.35f else if (s.stroke != null) size * 0.12f else size * 0.05f
        val b = Bitmap.createBitmap(ceil(fit.width + pad * 2 + 2).toInt(), ceil(fit.height + pad * 2).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        s.bg?.let { c.drawRoundRect(RectF(0f, 0f, b.width.toFloat(), b.height.toFloat()), size * 0.25f, size * 0.25f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(it) }) }
        c.translate(pad + 1, pad)
        s.stroke?.let {
            paint.style = Paint.Style.STROKE; paint.strokeWidth = size * 0.14f; paint.strokeJoin = Paint.Join.ROUND; paint.color = color(it)
            fit.draw(c)
            paint.style = Paint.Style.FILL; paint.color = color(s.color)
        }
        fit.draw(c)
        return b
    }

    fun sticker(emoji: String, k: Double): Bitmap {
        val size = (220 * k).toFloat()
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; textAlign = Paint.Align.CENTER }
        val side = max(2, ceil(size * 1.3f).toInt())
        return Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawText(emoji, side / 2f, side / 2f - (paint.fontMetrics.ascent + paint.fontMetrics.descent) / 2, paint)
        }
    }
}
