package sg.com.tertiarycourses.lahlahvideo.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import sg.com.tertiarycourses.lahlahvideo.core.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/** The built-in "Kopi & Coins" demo and lo-fi loop, drawn and synthesised on the phone (see src/lib/demo.ts). */
object Demo {
    private const val W = 1080f
    private const val H = 1920f

    private fun fill(c: String) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(c) }
    private fun line(c: String, w: Float) = fill(c).apply { style = Paint.Style.STROKE; strokeWidth = w }
    private fun Canvas.gradient(a: String, b: String) = drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 0f, H, color(a), color(b), Shader.TileMode.CLAMP) })
    private fun box(x: Float, y: Float, rx: Float, ry: Float) = RectF(x - rx, y - ry, x + rx, y + ry)
    private fun Canvas.coin(x: Float, y: Float, r: Float) {
        drawOval(box(x, y + r * 0.12f, r, r * 0.42f), fill("#c98a1b"))
        drawOval(box(x, y, r, r * 0.42f), fill("#ffcf4a"))
        drawOval(box(x, y, r * 0.72f, r * 0.3f), line("#e3a82a", r * 0.08f))
    }

    private val scenes: List<Pair<String, Canvas.() -> Unit>> = listOf(
        "Rainy window" to {
            gradient("#0b1e3a", "#28507a")
            val rain = line("#bfdbff59", 4f)
            for (i in 0 until 160) { val x = (i * 97 % W.toInt()).toFloat(); val y = (i * 263 % H.toInt()).toFloat(); drawLine(x, y, x - 18, y + 70, rain) }
            val wood = line("#3a2516", 40f)
            drawRect(120f, 300f, W - 120, H - 600, wood); drawLine(W / 2, 300f, W / 2, H - 600, wood)
            drawRect(0f, H - 520, W, H, fill("#5b3a22"))
        },
        "Biscuit tin" to {
            gradient("#4a2a14", "#a0612c")
            drawOval(box(W / 2, H * 0.62f, 360f, 140f), fill("#1f6f8b"))
            drawRect(W / 2 - 360, H * 0.45f, W / 2 + 360, H * 0.62f, fill("#1f6f8b"))
            drawOval(box(W / 2, H * 0.45f, 360f, 140f), fill("#2a8fb2"))
            drawOval(box(W / 2, H * 0.45f, 330f, 120f), line("#ffd36b", 16f))
        },
        "Coins" to {
            gradient("#0f4c4a", "#1b8a7a")
            for (s in 0 until 3) for (i in 0 until 6 + s * 3) coin(260f + s * 280, H * 0.72f - i * 46, 120f)
        },
        "Save first" to {
            gradient("#ff5f7e", "#ffb347")
            coin(W / 2, H * 0.5f, 330f)
            val p = fill("#b5730f").apply { typeface = Typeface.create("serif", Typeface.BOLD); textSize = 260f; textAlign = Paint.Align.CENTER }
            drawText("$", W / 2, H * 0.5f - (p.fontMetrics.ascent + p.fontMetrics.descent) / 2, p)
        },
    )

    fun music(files: MediaFiles): MediaItem {
        val seconds = 12.0; val rate = 22050; val n = (seconds * rate).toInt()
        val b = ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(n * 2)
        val chords = listOf(listOf(220.0, 261.63, 329.63), listOf(174.61, 220.0, 261.63), listOf(196.0, 246.94, 293.66), listOf(164.81, 207.65, 246.94))
        for (i in 0 until n) {
            val t = i.toDouble() / rate; val ch = chords[(t / 1.5).toInt() % 4]
            var s = ch.sumOf { sin(2 * PI * t * it) * 0.08 }
            s += sin(2 * PI * t * ch[(t / 0.375).toInt() % 3] * 2) * exp(-(t % 0.375) * 9) * 0.18
            b.putShort(((s * min(1.0, min(t / 0.5, seconds - t))).coerceIn(-1.0, 1.0) * 32767).toInt().toShort())
        }
        val f = files.newFile("wav")
        f.writeBytes(b.array())
        return MediaItem(name = "Lo-fi kopi loop", kind = MediaKind.audio, path = f.name, duration = seconds, hasAudio = true, origin = "demo")
    }

    fun project(files: MediaFiles): Project {
        var p = Project.new("Kopi & Coins demo")
        val ids = scenes.map { (name, paint) ->
            val bmp = Bitmap.createBitmap(W.toInt(), H.toInt(), Bitmap.Config.ARGB_8888)
            Canvas(bmp).paint()
            val f = files.newFile("png")
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val (q, c) = p.addMedia(MediaItem(name = name, kind = MediaKind.image, path = f.name, width = W.toDouble(), height = H.toDouble(), origin = "demo"))
            p = q.update(c.id) { it.copy(duration = 3.2) }
            c.id
        }
        p = p.update(ids[0]) { it.copy(keyframes = listOf(Keyframe(0.0, scale = 1.0), Keyframe(3.2, scale = 1.15)), fadeIn = 0.4) }
            .update(ids[2]) { it.copy(adjust = LOOKS[1].adjust) }
            .setTransition(ids[1], TransitionType.crossfade).setTransition(ids[2], TransitionType.slide, 0.4).setTransition(ids[3], TransitionType.zoom)
            .update(ids[3]) { it.copy(fadeOut = 0.6) }
            .addText("Kopi & Coins", 0.2, 2.6, "headline", -0.3).first
            .addText("Save first, spend later", 8.2, 3.1, "yellow", -0.28).first
            .addSticker("☕", 3.2).first
        listOf("Every rainy day, Ah Ma opened the same old tin.", "Inside: coins from every kopi she skipped.", "Small coins. Big rainy-day fund.", "Your turn. Save first.")
            .forEachIndexed { i, l -> p = p.addCaption(i * 2.8 + 0.2, i * 2.8 + 2.9, l) }
        val (q, m) = p.addMedia(music(files), "t_music", 0.0)
        val end = q.mainClips.last().end
        return q.update(m.id) { it.copy(volume = 0.5, fadeOut = 1.0, duration = end) }
    }
}
