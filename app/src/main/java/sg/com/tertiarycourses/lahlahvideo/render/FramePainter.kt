package sg.com.tertiarycourses.lahlahvideo.render

import android.graphics.Bitmap
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import sg.com.tertiarycourses.lahlahvideo.core.*
import java.io.File
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** An upright-able video frame: the decoder's texture, its matrix and the quarter turn it needs. */
class VideoTex(val id: Int, val matrix: FloatArray, val w: Int, val h: Int, val turn: Int)

/** Even output size; [short] is the shorter side in pixels (720, 1080 or 2160). */
fun outputSize(a: Aspect, short: Int): Pair<Int, Int> {
    val f = short.toDouble() / min(a.w, a.h)
    return max(2, (a.w * f / 2).roundToInt() * 2) to max(2, (a.h * f / 2).roundToInt() * 2)
}

/** Photos, text and stickers as bitmaps, by what they show, so moving a title does not draw it again. */
class Stills(private val file: (MediaItem) -> File?) {
    fun key(p: Project, c: Clip, w: Int, h: Int): String? = when (c.type) {
        ClipType.image -> p.mediaOf(c)?.let { "img:${it.path}:${max(w, h)}" }
        ClipType.text -> c.text?.let { "txt:$it:$w:${p.aspect}" }
        ClipType.sticker -> c.sticker?.let { "stk:$it:$w:${p.aspect}" }
        else -> null
    }

    fun bitmap(p: Project, c: Clip, w: Int, h: Int): Bitmap? {
        val k = w.toDouble() / p.aspect.w
        return when (c.type) {
            ClipType.image -> p.mediaOf(c)?.let(file)?.let { MediaFiles.loadImage(it, (max(w, h) * 1.5).toInt()) }
            ClipType.text -> c.text?.let { Raster.text(it, p.aspect.w * 0.88, k) }
            ClipType.sticker -> c.sticker?.let { Raster.sticker(it, k) }
            else -> null
        }
    }
}

/** Draws one frame of a project on the current GL context. The preview and the export both come through here. */
class FramePainter(val w: Int, val h: Int) {
    private val gradeVideo = Program(Program.GRADE_VIDEO)
    private val gradeStill = Program(Program.GRADE_STILL)
    private val blur = Program(Program.BLUR)
    private val placing = Program(Program.PLACE)
    private val flat = Program(Program.FLAT)
    private val mixing = Program(Program.MIX)
    val out = Canvas(w, h)
    private val spare = ArrayList<Pair<Canvas, Int>>() // canvas, frame it was last used in
    private val busy = ArrayList<Canvas>()
    private var count = 0

    private class Source(val w: Int, val h: Int, val video: VideoTex?, val still: Tex?)

    private fun canvas(cw: Int, ch: Int): Canvas {
        val i = spare.indexOfFirst { it.first.w == cw && it.first.h == ch }
        return (if (i >= 0) spare.removeAt(i).first else Canvas(cw, ch)).also { busy += it }
    }

    fun draw(p: Project, t: Double, video: (Clip) -> VideoTex?, still: (Clip) -> Tex?) {
        val k = w.toDouble() / p.aspect.w
        fun source(c: Clip): Source? = if (c.type == ClipType.video) {
            video(c)?.let { if (it.turn % 180 == 0) Source(it.w, it.h, it, null) else Source(it.h, it.w, it, null) }
        } else still(c)?.let { Source(it.w, it.h, null, it) }

        fun main(c: Clip, into: Canvas) {
            val s = source(c)
            if (s == null) { into.clear(0); return }
            val g = grade(c, s, k)
            if (p.background.type == "blur") backdrop(g, into) else into.clear(color(p.background.color))
            place(c, g, s, t - c.start, 1.0, into)
            val fade = c.fade(t - c.start)
            if (fade < 1) { into.bind(); flat.use().matrix("uPos", Program.FULL).set("uColor", 0f, 0f, 0f, (1 - fade).toFloat()).draw(blend = true) }
        }

        val active = if (p.mainTrack.hidden == true) emptyList() else p.mainClips.filter { t >= it.start - 1e-4 && t < it.end - 1e-4 }
        when {
            active.isEmpty() -> out.clear(0)
            active.size == 1 -> main(active[0], out)
            else -> {
                val x = active.first(); val y = active.last()
                val a = canvas(w, h).also { main(x, it) }
                val b = canvas(w, h).also { main(y, it) }
                val at = ((t - y.start) / max(0.001, x.end - y.start)).coerceIn(0.0, 1.0)
                out.bind()
                mixing.use().matrix("uPos", Program.FULL).texture("uA", 0, a.id).texture("uB", 1, b.id)
                    .set("uP", at.toFloat()).set("uKind", (y.transitionIn?.type ?: TransitionType.crossfade).ordinal.toFloat()).set("uSize", w.toFloat(), h.toFloat()).draw()
            }
        }
        for (c in layers(p)) if (t >= c.start && t < c.end) {
            val s = source(c) ?: continue
            place(c, grade(c, s, k), s, t - c.start, c.fade(t - c.start), out)
        }
        count++
        busy.forEach { spare += it to count }; busy.clear()
        spare.removeAll { (c, used) -> (count - used > 40).also { if (it) c.free() } }
    }

    /** Copies the finished frame to a window or an encoder. */
    fun show(egl: Egl, s: EGLSurface, nanos: Long? = null): Boolean {
        egl.current(s)
        val (sw, sh) = egl.size(s)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, sw, sh)
        placing.use().matrix("uPos", Program.FLIPPED).texture("uTex", 0, out.id).set("uOpacity", 1f).set("uVignette", 0f).set("uGrain", 0f).draw()
        return egl.swap(s, nanos).also { egl.current() }
    }

    private fun grade(c: Clip, s: Source, k: Double): Tex {
        val a = c.adjust; val cr = c.transform.crop
        val plain = a.copy(look = null, vignette = 0.0, grain = null) == Adjust()
        if (s.still != null && plain && cr == Crop() && !c.transform.flipH && !c.transform.flipV) return s.still
        val cw = s.w * (1 - cr.l - cr.r).coerceAtLeast(0.01); val ch = s.h * (1 - cr.t - cr.b).coerceAtLeast(0.01)
        val fit = min(w / cw, h / ch)
        // No larger than it will appear on screen, and never above the source.
        val f = min(1.0, fit * ceil(max(1.0, c.transform.scale)))
        val to = canvas(max(1, (cw * f).roundToInt()), max(1, (ch * f).roundToInt()))
        to.bind()
        val g = temperatureGains(a.temperature)
        val pr = if (s.video != null) gradeVideo.use().texture("uTex", 0, s.video.id, GLES11Ext.GL_TEXTURE_EXTERNAL_OES).matrix("uTexM", s.video.matrix)
        else gradeStill.use().texture("uTex", 0, s.still!!.id)
        pr.matrix("uPos", Program.FULL).set("uTurn", (s.video?.turn ?: 0).toFloat())
            .set("uCrop", cr.l.toFloat(), cr.t.toFloat(), cr.r.toFloat(), cr.b.toFloat())
            .set("uFlip", if (c.transform.flipH) 1f else 0f, if (c.transform.flipV) 1f else 0f)
            .set("uStep", 1.5f / to.w, 1.5f / to.h).set("uSharpen", (a.sharpen ?: 0.0).toFloat())
            .set("uTone", a.brightness.toFloat(), a.contrast.toFloat(), a.saturation.toFloat()).set("uGain", g[0], g[1], g[2])
            .set("uHue", ((a.hue ?: 0.0) * PI / 180).toFloat()).set("uInvert", if (a.invert == true) 1f else 0f).draw()
        val b = a.blur ?: 0.0
        return if (b > 0) blurred(to, b * 40 * k * to.w / (cw * fit)) else to
    }

    private fun blurred(t: Tex, sigma: Double): Canvas {
        val x = canvas(t.w, t.h); val y = canvas(t.w, t.h)
        fun pass(from: Tex, to: Canvas, sx: Float, sy: Float) {
            to.bind(); blur.use().matrix("uPos", Program.FULL).texture("uTex", 0, from.id).set("uStep", sx, sy).set("uSigma", max(0.3, sigma).toFloat()).draw()
        }
        pass(t, x, 1f / t.w, 0f); pass(x, y, 0f, 1f / t.h)
        return y
    }

    /** The clip again behind itself, filling the canvas and softly blurred. Worked out small, so it costs little. */
    private fun backdrop(g: Tex, into: Canvas) {
        val sw = max(2, w * 144 / min(w, h)); val sh = max(2, h * 144 / min(w, h))
        val small = canvas(sw, sh)
        small.bind()
        val f = max(sw.toDouble() / g.w, sh.toDouble() / g.h)
        plain(g, matrix(g.w * f, g.h * f, 0.0, sw / 2.0, sh / 2.0, sw, sh))
        val soft = blurred(small, 4.0)
        into.bind()
        plain(soft, Program.FULL)
    }

    private fun plain(t: Tex, m: FloatArray) = placing.use().matrix("uPos", m).texture("uTex", 0, t.id).set("uOpacity", 1f).set("uVignette", 0f).set("uGrain", 0f).draw()

    private fun place(c: Clip, t: Tex, s: Source, local: Double, fade: Double, into: Canvas) {
        val v = c.visual(local); val cr = c.transform.crop
        val sw = s.w * (1 - cr.l - cr.r).coerceAtLeast(0.01); val sh = s.h * (1 - cr.t - cr.b).coerceAtLeast(0.01)
        val f = max(0.01, v.scale * if (c.type == ClipType.text || c.type == ClipType.sticker) 1.0 else min(w / sw, h / sh))
        into.bind()
        placing.use().matrix("uPos", matrix(sw * f, sh * f, c.transform.rotation, w * (0.5 + v.x), h * (0.5 + v.y), w, h)).texture("uTex", 0, t.id)
            .set("uOpacity", (v.opacity.coerceIn(0.0, 1.0) * fade).toFloat()).set("uVignette", c.adjust.vignette.toFloat()).set("uGrain", (c.adjust.grain ?: 0.0).toFloat())
            .set("uSeed", ((local * 30).toInt() % 97).toFloat()).set("uSize", t.w.toFloat(), t.h.toFloat()).draw(blend = true)
    }

    fun free() { listOf(gradeVideo, gradeStill, blur, placing, flat, mixing).forEach { it.free() }; out.free(); (busy + spare.map { it.first }).forEach { it.free() }; busy.clear(); spare.clear() }

    companion object {
        /** Overlay, text and caption clips, bottom track first (tracks are listed top first). */
        fun layers(p: Project) = p.tracks.reversed().filter { it.hidden != true && it.type in listOf(TrackType.overlay, TrackType.text, TrackType.caption) }.flatMap { p.clipsOn(it.id) }

        fun temperatureGains(t: Double) = (if (t >= 0) listOf(1 + 0.1 * t, 1 - 0.06 * t, 1 - 0.38 * t) else listOf(1 + 0.32 * t, 1 + 0.08 * t, 1 - 0.1 * t)).map { it.toFloat() }

        /** Unit square to a pw x ph box, turned clockwise, centred on (x, y) of a cw x ch canvas with the top row first. */
        fun matrix(pw: Double, ph: Double, degrees: Double, x: Double, y: Double, cw: Int, ch: Int): FloatArray {
            val r = degrees * PI / 180; val c = cos(r); val s = sin(r)
            val ax = pw * c; val ay = pw * s; val bx = -ph * s; val by = ph * c
            val ox = x - (ax + bx) / 2; val oy = y - (ay + by) / 2
            fun nx(v: Double) = (v * 2 / cw).toFloat()
            fun ny(v: Double) = (v * 2 / ch).toFloat()
            return floatArrayOf(nx(ax), ny(ay), 0f, 0f, nx(bx), ny(by), 0f, 0f, 0f, 0f, 1f, 0f, nx(ox) - 1, ny(oy) - 1, 0f, 1f)
        }
    }
}
