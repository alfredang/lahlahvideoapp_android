package sg.com.tertiarycourses.lahlahvideo.render

import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import sg.com.tertiarycourses.lahlahvideo.core.*
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

fun MediaExtractor.pick(kind: String): MediaFormat? {
    for (i in 0 until trackCount) {
        val f = getTrackFormat(i)
        if (f.getString(MediaFormat.KEY_MIME)?.startsWith(kind) == true) { selectTrack(i); return f }
    }
    return null
}

fun MediaFormat.int(key: String, or: Int) = if (containsKey(key)) runCatching { getInteger(key) }.getOrElse { runCatching { getFloat(key).toInt() }.getOrDefault(or) } else or

/** One open video file that can show the frame at any time. Decoding may run on any one thread; [latch] needs the GL thread. */
class VideoSource(val file: File) {
    private val extractor = MediaExtractor()
    private val picture = SurfaceTexture(false)
    private val surface = Surface(picture)
    private val codec: MediaCodec
    private val arrived = Semaphore(0)
    private val info = MediaCodec.BufferInfo()
    private val w: Int
    private val h: Int
    private val turn: Int
    private var texture = 0
    private val matrix = FloatArray(16)
    private var ready = false

    // Two decoded frames wait their turn: `held` is due now, `next` comes after it.
    private var held = -1; private var heldAt = 0L
    private var next = -1; private var nextAt = 0L
    private var shown = -1L
    private var fed = false
    private var done = false
    private var queued = false  // the decoder was given something since it started or was last flushed
    private var alive = false   // it has answered at least once
    private var setup = emptyList<ByteArray>()
    private val toSend = ArrayDeque<ByteArray>()

    init {
        try {
            extractor.setDataSource(file.path)
            val f = extractor.pick("video/") ?: throw LahLahException("${file.name} has no picture.")
            w = f.getInteger(MediaFormat.KEY_WIDTH); h = f.getInteger(MediaFormat.KEY_HEIGHT)
            turn = f.int(MediaFormat.KEY_ROTATION, 0)
            f.setInteger(MediaFormat.KEY_ROTATION, 0) // turned upright by the painter, the same on every phone
            if (Build.VERSION.SDK_INT >= 31 && f.int(MediaFormat.KEY_COLOR_TRANSFER, 3) in listOf(6, 7)) {
                f.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            }
            picture.setOnFrameAvailableListener({ arrived.release() }, callbacks)
            setup = listOf("csd-0", "csd-1", "csd-2").mapNotNull { k -> f.getByteBuffer(k)?.duplicate()?.let { b -> b.rewind(); ByteArray(b.remaining()).also(b::get) } }
            codec = open(f)
        } catch (e: Throwable) { extractor.release(); surface.release(); picture.release(); throw e }
    }

    /** The phone's own choice first, then any other decoder for this format (a phone runs only a few hardware ones at once). */
    private fun open(f: MediaFormat): MediaCodec {
        val mime = f.getString(MediaFormat.KEY_MIME)!!
        val names = listOf<String?>(null) + MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder && mime in it.supportedTypes }.map { it.name }
        var last: Throwable? = null
        for (n in names) {
            val c = try { if (n == null) MediaCodec.createDecoderByType(mime) else MediaCodec.createByCodecName(n) } catch (e: Exception) { last = e; continue }
            try { c.configure(f, surface, null, 0); c.start(); return c } catch (e: Exception) { last = e; c.release() }
        }
        throw LahLahException("This phone cannot play ${file.name} (${last?.message ?: mime}).")
    }

    private fun seek(us: Long) {
        if (queued) {
            codec.flush(); queued = false
            // A flush before the first answer throws away the stream's setup data, and nothing decodes after that.
            if (!alive) { toSend.clear(); toSend += setup }
        }
        held = -1; next = -1; shown = -1; fed = false; done = false
        extractor.seekTo(us, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
    }

    private fun pull() {
        val stop = System.nanoTime() + 3_000_000_000
        while (next < 0 && !done && System.nanoTime() < stop) {
            while (!fed) {
                val i = codec.dequeueInputBuffer(0)
                if (i < 0) break
                queued = true
                val c = toSend.removeFirstOrNull()
                if (c != null) { codec.getInputBuffer(i)!!.put(c); codec.queueInputBuffer(i, 0, c.size, 0, MediaCodec.BUFFER_FLAG_CODEC_CONFIG); continue }
                val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true } else {
                    codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                    extractor.advance()
                }
            }
            val o = codec.dequeueOutputBuffer(info, 5_000)
            if (o >= 0 || o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) alive = true
            if (o < 0) continue
            val last = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            if (last) done = true
            if (last && info.size == 0) codec.releaseOutputBuffer(o, false) else { next = o; nextAt = info.presentationTimeUs }
        }
    }

    /** Decodes until the newest frame at or before [seconds] is ready. */
    fun prepare(seconds: Double) {
        val target = (seconds * 1_000_000).toLong().coerceAtLeast(0)
        val at = if (held >= 0) heldAt else shown
        if (at < 0 && held < 0 && next < 0) { if (target > 1_000_000) seek(target) } else if (target < at - 1_000 || target > at + 2_500_000) seek(target)
        while (true) {
            if (next < 0) pull()
            if (next < 0) break
            if (nextAt > target + 500 && (held >= 0 || shown >= 0)) break
            if (held >= 0) codec.releaseOutputBuffer(held, false)
            held = next; heldAt = nextAt; next = -1
        }
    }

    fun latch(): VideoTex? {
        if (texture == 0) { texture = Tex.external(); picture.attachToGLContext(texture) }
        if (held >= 0) {
            arrived.drainPermits()
            codec.releaseOutputBuffer(held, true)
            shown = heldAt; held = -1
            if (arrived.tryAcquire(2, TimeUnit.SECONDS)) { picture.updateTexImage(); picture.getTransformMatrix(matrix); ready = true }
        }
        return if (ready) VideoTex(texture, matrix, w, h, turn) else null
    }

    fun close() {
        runCatching { codec.stop() }
        codec.release(); extractor.release(); surface.release(); picture.release()
        if (texture != 0) Tex(texture, 0, 0).free()
    }

    companion object {
        private val callbacks = Handler(HandlerThread("lahlah-frames").apply { start() }.looper)
    }
}

/** The open videos. A split recording keeps one decoder, and the next clip is opened before its cut. */
class Decoders(private val file: (MediaItem) -> File?) {
    private class Open(val source: VideoSource, var clip: String, var used: Long)
    private val open = ArrayList<Open>()
    private val warming = HashMap<String, Future<VideoSource?>>()
    private val broken = HashSet<String>()
    private val worker = Executors.newSingleThreadExecutor()
    private var tick = 0L

    fun frame(p: Project, c: Clip, t: Double, active: Set<String>): VideoTex? {
        val f = p.mediaOf(c)?.let(file) ?: return null
        if (f.path in broken) return null
        val at = c.inPoint + (t - c.start) * c.speed
        val o = open.firstOrNull { it.clip == c.id && it.source.file == f }
            ?: warming.remove(c.id)?.get()?.let { Open(it, c.id, 0).also(open::add) }
            ?: open.firstOrNull { it.source.file == f && it.clip !in active }?.also { it.clip = c.id }
            ?: run {
                makeRoom(active)
                try { Open(VideoSource(f), c.id, 0).also(open::add) } catch (e: Exception) { android.util.Log.w("LahLah", "open failed", e); broken += f.path; return null }
            }
        o.used = ++tick
        return try { o.source.prepare(at); o.source.latch() } catch (e: Exception) {
            android.util.Log.w("LahLah", "decode failed", e)
            open.remove(o); o.source.close(); null
        }
    }

    /** Opens clips that start within a second, off the drawing thread. */
    fun warm(p: Project, t: Double, active: Set<String>) {
        for (c in p.clips) {
            if (c.type != ClipType.video || c.start <= t || c.start > t + 1 || c.id in warming || open.any { it.clip == c.id }) continue
            val f = p.mediaOf(c)?.let(file) ?: continue
            // The clip before it plays the same file up to this point: that decoder simply carries on.
            if (f.path in broken || p.clips.any { it.id in active && it.mediaId == c.mediaId && kotlin.math.abs(it.end - c.start) < 0.01 && kotlin.math.abs(it.inPoint + it.duration * it.speed - c.inPoint) < 0.05 }) continue
            makeRoom(active)
            warming[c.id] = worker.submit<VideoSource?> { runCatching { VideoSource(f).also { it.prepare(c.inPoint) } }.getOrNull() }
        }
    }

    private fun makeRoom(active: Set<String>) {
        while (open.size >= 3) { val o = open.filter { it.clip !in active }.minByOrNull { it.used } ?: return; open.remove(o); o.source.close() }
    }

    fun closeAll() {
        open.forEach { it.source.close() }; open.clear()
        warming.values.forEach { f -> runCatching { f.get()?.close() } }; warming.clear()
        broken.clear()
    }

    fun release() { closeAll(); worker.shutdown() }
}
