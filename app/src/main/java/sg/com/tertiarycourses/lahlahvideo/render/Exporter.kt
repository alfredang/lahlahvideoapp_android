package sg.com.tertiarycourses.lahlahvideo.render

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import sg.com.tertiarycourses.lahlahvideo.core.*
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CancellationException
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Everything needed to draw a project on the current thread. */
class Stage(media: MediaFiles, w: Int, h: Int) {
    var w = w; private set
    var h = h; private set
    val egl = Egl()
    var painter = FramePainter(w, h); private set
    val decoders = Decoders(media::file)
    private val stills = Stills(media::file)
    private val textures = HashMap<String, Tex?>()

    fun draw(p: Project, t: Double) {
        val active = p.clips.filter { it.type == ClipType.video && t >= it.start - 1e-4 && t < it.end - 1e-4 }.map { it.id }.toSet()
        val used = HashSet<String>()
        painter.draw(p, t, { decoders.frame(p, it, t, active) }) { c ->
            stills.key(p, c, w, h)?.let { k -> used += k; textures.getOrPut(k) { stills.bitmap(p, c, w, h)?.let(Tex::of) } }
        }
        decoders.warm(p, t, active)
        if (textures.size > 24) textures.keys.filter { it !in used }.forEach { textures.remove(it)?.free() }
    }

    /** The video shape changed: text and photos are drawn again at the new size. */
    fun resize(nw: Int, nh: Int) {
        painter.free(); textures.values.forEach { it?.free() }; textures.clear()
        w = nw; h = nh; painter = FramePainter(nw, nh)
    }

    fun release() { decoders.release(); textures.values.forEach { it?.free() }; painter.free(); egl.release() }
}

class Exporter(private val context: Context, private val media: MediaFiles) {
    fun still(p: Project, t: Double, short: Int): Bitmap {
        val (w, h) = outputSize(p.aspect, short)
        val s = Stage(media, w, h)
        return try { s.draw(p, t); s.painter.out.read() } finally { s.release() }
    }

    /** Compressed samples wait here until both tracks are known, because a muxer cannot start before that. */
    private class Output(file: File, private val tracks: Int) {
        private class Held(val track: Int, val data: ByteBuffer, val info: MediaCodec.BufferInfo)
        private val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        private val waiting = ArrayList<Held>()
        private var added = 0
        fun add(f: MediaFormat): Int = muxer.addTrack(f).also {
            if (++added == tracks) { muxer.start(); waiting.forEach { h -> muxer.writeSampleData(h.track, h.data, h.info) }; waiting.clear() }
        }
        fun write(track: Int, b: ByteBuffer, i: MediaCodec.BufferInfo) {
            if (added == tracks) muxer.writeSampleData(track, b, i) else {
                b.position(i.offset); b.limit(i.offset + i.size)
                val copy = ByteBuffer.allocateDirect(i.size).put(b); copy.flip()
                waiting += Held(track, copy, MediaCodec.BufferInfo().apply { set(0, i.size, i.presentationTimeUs, i.flags) })
            }
        }
        fun finish() { muxer.stop(); muxer.release() }
        fun abandon() { runCatching { muxer.release() } }
    }

    private class Encoder(val codec: MediaCodec, private val out: Output) {
        private val info = MediaCodec.BufferInfo()
        private var track = -1
        /** Writes what is ready; with [end], waits for the last sample. */
        fun drain(end: Boolean) {
            val stop = System.nanoTime() + 20_000_000_000
            while (true) {
                val o = codec.dequeueOutputBuffer(info, if (end) 10_000 else 0)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = out.add(codec.outputFormat); continue }
                if (o < 0) { if (!end) return; if (System.nanoTime() > stop) throw LahLahException("Export stopped: the phone's video encoder did not finish."); continue }
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) out.write(track, codec.getOutputBuffer(o)!!, info)
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            }
        }
        fun close() { runCatching { codec.stop() }; codec.release() }
    }

    fun export(p: Project, short: Int, to: File, cancelled: () -> Boolean = { false }, progress: (Float) -> Unit = {}) {
        val total = p.totalDuration
        if (total <= 0) throw LahLahException("The timeline is empty. Add a clip first.")
        val (w, h) = outputSize(p.aspect, short)
        val fps = p.fps
        val mixer = Mixer(p) { m, speed -> media.file(m)?.let { Sound.samples(context, it, speed) } }
        val closers = ArrayList<() -> Unit>()
        var out: Output? = null
        var ok = false
        to.delete()
        try {
            val o = Output(to, if (mixer.silent) 1 else 2).also { out = it }
            val vf = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, when { short >= 2160 -> 45_000_000; short >= 1080 -> 14_000_000; else -> 8_000_000 })
                setInteger(MediaFormat.KEY_FRAME_RATE, fps.roundToInt())
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            }
            val video = Encoder(MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC), o).also { closers += it::close }
            try { video.codec.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE) } catch (e: Exception) { throw LahLahException("This phone cannot export at $w × $h. Choose a smaller size.") }
            val input = video.codec.createInputSurface().also { closers += it::release }
            video.codec.start()
            val audio = if (mixer.silent) null else Encoder(MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC), o).also { closers += it::close }
            audio?.codec?.run {
                configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 2).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC); setInteger(MediaFormat.KEY_BIT_RATE, 192_000); setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 shl 15)
                }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            val stage = Stage(media, w, h).also { closers += it::release }
            val window = stage.egl.window(input).also { closers += { stage.egl.destroy(it) } }

            val samples = (total * RATE).toLong(); var mixed = 0L
            val chunk = ShortArray(2048)
            fun sound(until: Long, end: Boolean) {
                if (audio == null) return
                while (mixed < until) {
                    if (cancelled()) throw CancellationException()
                    val i = audio.codec.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        val n = min(1024L, samples - mixed).toInt()
                        mixer.mix(mixed, n, chunk)
                        val b = audio.codec.getInputBuffer(i)!!.order(java.nio.ByteOrder.nativeOrder()); b.clear(); b.asShortBuffer().put(chunk, 0, n * 2)
                        audio.codec.queueInputBuffer(i, 0, n * 4, mixed * 1_000_000 / RATE, 0)
                        mixed += n
                    }
                    audio.drain(false)
                }
                if (end) {
                    while (true) { val i = audio.codec.dequeueInputBuffer(10_000); if (i >= 0) { audio.codec.queueInputBuffer(i, 0, 0, samples * 1_000_000 / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM); break } else audio.drain(false) }
                    audio.drain(true)
                }
            }

            val frames = ceil(total * fps - 1e-6).toInt().coerceAtLeast(1)
            for (f in 0 until frames) {
                if (cancelled()) throw CancellationException()
                val t = f / fps
                stage.draw(p, t)
                video.drain(false)
                if (!stage.painter.show(stage.egl, window, (t * 1e9).roundToLong())) throw LahLahException("Export stopped: the video encoder closed.")
                video.drain(false)
                sound(min(samples, (t * RATE).toLong()), false)
                progress((f + 1f) / frames)
            }
            video.codec.signalEndOfInputStream()
            sound(samples, true)
            video.drain(true)
            o.finish()
            ok = true
        } finally {
            closers.reversed().forEach { runCatching(it) }
            if (!ok) { out?.abandon(); to.delete() }
        }
    }
}
