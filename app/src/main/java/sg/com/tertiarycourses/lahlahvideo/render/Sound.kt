package sg.com.tertiarycourses.lahlahvideo.render

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import sg.com.tertiarycourses.lahlahvideo.core.*
import java.io.BufferedOutputStream
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.nio.channels.FileChannel
import kotlin.math.max
import kotlin.math.min

const val RATE = 48_000

/**
 * Each file's sound is decoded once to 48 kHz stereo in the cache folder, then read from there by both
 * the preview and the export, so what you hear while editing is what is saved.
 */
@androidx.annotation.OptIn(UnstableApi::class)
object Sound {
    private fun dir(c: Context) = File(c.cacheDir, "sound").apply { mkdirs() }
    private fun cache(c: Context, f: File, speed: Double) = File(dir(c), "${f.name}-${f.length()}${if (speed == 1.0) "" else "@$speed"}.pcm")
    fun forget(c: Context, f: File) { dir(c).listFiles().orEmpty().filter { it.name.startsWith("${f.name}-") }.forEach { it.delete() } }

    /** Stereo samples of the whole file at this speed, pitch unchanged. Null when it has no sound. */
    @Synchronized fun samples(c: Context, f: File, speed: Double): ShortBuffer? {
        val whole = cache(c, f, 1.0)
        if (!whole.exists()) write(whole) { decode(f, it) }
        val use = if (speed == 1.0) whole else cache(c, f, speed).also { to -> if (!to.exists()) write(to) { stretch(whole, speed, it) } }
        if (use.length() < 4) return null
        return RandomAccessFile(use, "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, min(it.length(), Int.MAX_VALUE.toLong() - 3) / 4 * 4) }.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
    }

    private fun write(to: File, fill: (OutputStream) -> Unit) {
        val part = File(to.path + ".part")
        try { BufferedOutputStream(part.outputStream(), 1 shl 16).use(fill); part.renameTo(to) } finally { part.delete() }
    }

    private fun decode(f: File, out: OutputStream) {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(f.path)
            val format = ex.pick("audio/") ?: return
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE); var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT); var float = false
            val info = MediaCodec.BufferInfo()
            var fed = false; var first = true
            // Straight-line resampling to 48 kHz.
            var pl = 0f; var pr = 0f; var at = 0.0
            val bytes = ByteBuffer.allocate(1 shl 16).order(ByteOrder.LITTLE_ENDIAN)
            fun put(l: Float, r: Float) {
                if (bytes.remaining() < 4) { out.write(bytes.array(), 0, bytes.position()); bytes.clear() }
                bytes.putShort((l * 32767f).toInt().coerceIn(-32768, 32767).toShort()); bytes.putShort((r * 32767f).toInt().coerceIn(-32768, 32767).toShort())
            }
            while (true) {
                if (!fed) codec.dequeueInputBuffer(5_000).takeIf { it >= 0 }?.let { i ->
                    val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                    if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true } else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                }
                val o = codec.dequeueOutputBuffer(info, 5_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val g = codec.outputFormat
                    rate = g.getInteger(MediaFormat.KEY_SAMPLE_RATE); channels = g.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    val e = g.int(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    float = e == AudioFormat.ENCODING_PCM_FLOAT
                    if (!float && e != AudioFormat.ENCODING_PCM_16BIT) throw LahLahException("${f.name} uses a sound format this phone cannot read.")
                }
                if (o < 0) continue
                val b = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                b.position(info.offset); b.limit(info.offset + info.size)
                if (first && info.size > 0) { first = false; repeat((min(info.presentationTimeUs, 60_000_000L).coerceAtLeast(0) * RATE / 1_000_000).toInt()) { put(0f, 0f) } }
                val step = rate.toDouble() / RATE
                val frames = info.size / (channels * if (float) 4 else 2)
                val shorts = if (float) null else b.slice().order(ByteOrder.nativeOrder()).asShortBuffer(); val floats = if (float) b.slice().order(ByteOrder.nativeOrder()).asFloatBuffer() else null
                fun s(i: Int) = if (shorts != null) shorts.get(i) / 32768f else floats!!.get(i)
                for (i in 0 until frames) {
                    var l = s(i * channels); var r = if (channels > 1) s(i * channels + 1) else l
                    if (channels >= 6) { val c = s(i * channels + 2) * 0.707f; l = (l + c + s(i * channels + 4) * 0.707f) * 0.5f; r = (r + c + s(i * channels + 5) * 0.707f) * 0.5f }
                    while (at < 1) { val t = at.toFloat(); put(pl + (l - pl) * t, pr + (r - pr) * t); at += step }
                    at -= 1; pl = l; pr = r
                }
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            out.write(bytes.array(), 0, bytes.position())
        } finally { runCatching { codec?.stop() }; codec?.release(); ex.release() }
    }

    private fun stretch(whole: File, speed: Double, out: OutputStream) {
        val sonic = SonicAudioProcessor()
        sonic.setSpeed(speed.toFloat()); sonic.setPitch(1f)
        sonic.configure(AudioProcessor.AudioFormat(RATE, 2, C.ENCODING_PCM_16BIT))
        sonic.flush()
        fun drain() { while (true) { val b = sonic.output; if (!b.hasRemaining()) return; val a = ByteArray(b.remaining()); b.get(a); out.write(a) } }
        whole.inputStream().use { input ->
            val chunk = ByteArray(1 shl 15)
            while (true) {
                val n = input.readNBytesCompat(chunk)
                if (n <= 0) break
                val b = ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder()).put(chunk, 0, n); b.flip()
                while (b.hasRemaining()) { sonic.queueInput(b); drain() }
            }
        }
        sonic.queueEndOfStream(); drain()
    }

    private fun java.io.InputStream.readNBytesCompat(b: ByteArray): Int {
        var n = 0
        while (n < b.size) { val r = read(b, n, b.size - n); if (r < 0) break; n += r }
        return n / 4 * 4
    }
}

/** Adds up every audible clip: volume, fades, and music dipping under each voice clip. */
class Mixer(p: Project, samples: (MediaItem, Double) -> ShortBuffer?) {
    private class Voice(val clip: Clip, val pcm: ShortBuffer, val level: Double, val duck: List<Pair<Double, Double>>) {
        val from = (clip.start * RATE).toLong(); val to = (clip.end * RATE).toLong(); val offset = (clip.inPoint / clip.speed * RATE).toLong()
        fun gain(t: Double) = (level * clip.fade(t - clip.start) * (if (duck.isEmpty()) 1.0 else duckLevel(t, duck))).toFloat()
    }

    private val voices: List<Voice>
    val silent get() = voices.isEmpty()

    init {
        val heard = p.clips.filter { c -> !c.muted && p.trackOf(c)?.let { it.muted != true && it.hidden != true } == true && (c.type == ClipType.video || c.type == ClipType.audio) }
        val vo = heard.filter { it.audioRole == AudioRole.vo }.map { it.start to it.end }
        voices = heard.mapNotNull { c ->
            val level = c.volume * (p.trackOf(c)?.volume ?: 1.0)
            val m = p.mediaOf(c)
            if (level <= 0 || m == null || m.hasAudio == false) return@mapNotNull null
            samples(m, c.speed)?.let { Voice(c, it, level, if (p.ducking && c.audioRole == AudioRole.music) vo else emptyList()) }
        }
    }

    private var sum = FloatArray(0)

    /** [frames] stereo frames from timeline frame [from]. */
    fun mix(from: Long, frames: Int, out: ShortArray) {
        if (sum.size < frames * 2) sum = FloatArray(frames * 2)
        sum.fill(0f)
        for (v in voices) {
            val a = max(from, v.from); val b = min(min(from + frames, v.to), v.from + v.pcm.capacity() / 2 - v.offset)
            var i = a
            while (i < b) {
                // Gain is worked out every 5 ms and joined by straight lines.
                val stop = min(b, i + 240)
                val g0 = v.gain(i.toDouble() / RATE); val g1 = v.gain(stop.toDouble() / RATE - 1e-6)
                for (j in i until stop) {
                    val g = g0 + (g1 - g0) * (j - i) / (stop - i); val s = ((j - v.from + v.offset) * 2).toInt(); val d = ((j - from) * 2).toInt()
                    sum[d] += v.pcm.get(s) * g; sum[d + 1] += v.pcm.get(s + 1) * g
                }
                i = stop
            }
        }
        for (i in 0 until frames * 2) out[i] = sum[i].toInt().coerceIn(-32768, 32767).toShort()
    }
}
