package sg.com.tertiarycourses.lahlahvideo.render

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.opengl.EGLSurface
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import kotlinx.coroutines.flow.MutableStateFlow
import sg.com.tertiarycourses.lahlahvideo.core.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min

/** The live picture in the editor. Sound runs on its own thread and is the clock the picture follows. */
class Preview(private val context: Context, private val media: MediaFiles) {
    val time = MutableStateFlow(0.0)
    val playing = MutableStateFlow(false)
    val problem = MutableStateFlow<String?>(null)

    private val gl = Handler(HandlerThread("lahlah-preview").apply { start() }.looper)
    private var stage: Stage? = null
    private var window: EGLSurface? = null
    @Volatile private var project: Project? = null
    @Volatile private var run: Run? = null

    fun setSurface(s: Surface?) {
        val done = CountDownLatch(1)
        gl.post {
            try {
                window?.let { stage?.egl?.destroy(it) }; window = null
                if (s != null && s.isValid) { ensureStage(); window = stage?.egl?.window(s) }
            } catch (e: Exception) { Log.w("LahLah", "surface", e); problem.value = e.message } finally { done.countDown() }
        }
        // The view may destroy its surface as soon as this returns.
        if (s == null) done.await(2, TimeUnit.SECONDS) else redraw()
    }

    fun setProject(p: Project) {
        val before = project
        project = p
        if (time.value > p.totalDuration) time.value = p.totalDuration
        if (playing.value && before?.clips != p.clips) pause()
        redraw()
    }

    private fun ensureStage() {
        val p = project ?: return
        if (stage == null) outputSize(p.aspect, 720).let { (w, h) -> stage = Stage(media, w, h) }
    }

    private val draw = Runnable {
        val p = project ?: return@Runnable
        try {
            val (w, h) = outputSize(p.aspect, 720)
            stage?.let { if (it.w != w || it.h != h) it.resize(w, h) }
            val s = stage ?: return@Runnable
            val win = window ?: return@Runnable
            val end = p.totalDuration
            s.draw(p, min(time.value, max(0.0, end - 0.02)))
            s.painter.show(s.egl, win)
        } catch (e: Exception) { Log.w("LahLah", "draw", e); problem.value = e.message }
    }

    fun redraw() { gl.removeCallbacks(draw); gl.post(draw) }
    fun seek(t: Double) { time.value = t.coerceIn(0.0, project?.totalDuration ?: 0.0); redraw() }

    fun play() {
        val p = project ?: return
        if (playing.value || p.totalDuration <= 0) return
        if (time.value >= p.totalDuration - 0.05) time.value = 0.0
        playing.value = true
        run = Run(p, time.value).also { r -> r.start(); gl.post { follow(r) } }
    }

    fun pause() { run?.stopped = true; run = null; playing.value = false; redraw() }

    /** Draws the frame the sound has reached, again and again, dropping frames rather than falling behind. */
    private fun follow(r: Run) {
        if (r.stopped) return
        val now = r.position()
        val end = r.p.totalDuration
        if (now >= end) { time.value = end; run = null; r.stopped = true; playing.value = false; return }
        val frame = (now * r.p.fps).toLong()
        if (frame != r.frame) { r.frame = frame; time.value = now; draw.run() }
        gl.postDelayed({ follow(r) }, 3)
    }

    private inner class Run(val p: Project, val from: Double) {
        @Volatile var stopped = false
        var frame = -1L
        @Volatile private var track: AudioTrack? = null
        private val stamp = AudioTimestamp()

        fun position(): Double {
            val t = track ?: return from
            val played = runCatching {
                if (t.getTimestamp(stamp) && stamp.framePosition > 0) stamp.framePosition + (System.nanoTime() - stamp.nanoTime) * RATE / 1_000_000_000 else (t.playbackHeadPosition.toLong() and 0xffffffffL)
            }.getOrDefault(0L)
            return max(from, from + played.toDouble() / RATE).coerceAtLeast(time.value.takeIf { frame >= 0 } ?: from)
        }

        fun start() = thread(name = "lahlah-sound") {
            try {
                val mixer = Mixer(p) { m, speed -> media.file(m)?.let { runCatching { Sound.samples(context, it, speed) }.getOrNull() } }
                if (stopped) return@thread
                val format = AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
                val size = max(AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT), RATE / 5 * 4)
                val t = AudioTrack.Builder().setAudioFormat(format).setBufferSizeInBytes(size)
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()).build()
                val chunk = ShortArray(1920)
                var at = (from * RATE).toLong()
                try {
                    t.play()
                    track = t
                    while (!stopped) { mixer.mix(at, 960, chunk); if (t.write(chunk, 0, chunk.size) < 0) break; at += 960 }
                } finally { track = null; runCatching { t.pause(); t.flush() }; t.release() }
            } catch (e: Exception) { Log.w("LahLah", "sound", e); problem.value = "This phone could not play the sound."; gl.post { pause() } }
        }
    }

    /** Gives the phone's video decoders back, for an export or when the app is hidden. */
    fun rest() { pause(); val d = CountDownLatch(1); gl.post { stage?.decoders?.closeAll(); d.countDown() }; d.await(3, TimeUnit.SECONDS) }

    fun release() {
        pause()
        gl.post { window?.let { stage?.egl?.destroy(it) }; window = null; stage?.release(); stage = null; gl.looper.quitSafely() }
    }
}
