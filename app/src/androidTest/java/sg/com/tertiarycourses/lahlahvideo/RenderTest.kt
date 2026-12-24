package sg.com.tertiarycourses.lahlahvideo

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import sg.com.tertiarycourses.lahlahvideo.core.*
import sg.com.tertiarycourses.lahlahvideo.render.*
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/** Exports real videos and looks at the pixels. The same cases as ios/LahLahVideoTests/RenderTests.swift. */
@RunWith(AndroidJUnit4::class)
class RenderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val files = MediaFiles(context)
    private val exporter = Exporter(context, files)

    private fun photo(color: Int, w: Int = 360, h: Int = 640): MediaItem {
        val f = files.newFile("png")
        f.outputStream().use { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return MediaFiles.probe(f, "photo")
    }

    /** A real H.264 clip, made with the app's own exporter. */
    private fun clip(color: Int, seconds: Double = 2.0): MediaItem {
        val (p, c) = Project.new().addMedia(photo(color))
        val f = files.newFile("mp4")
        exporter.export(p.update(c.id) { it.copy(duration = seconds) }, 720, f)
        return MediaFiles.probe(f, "clip")
    }

    private fun Bitmap.at(x: Double, y: Double) = getPixel((x * (width - 1)).toInt(), (y * (height - 1)).toInt()).let { Triple(Color.red(it), Color.green(it), Color.blue(it)) }

    private fun frame(f: File, t: Double): Bitmap = MediaMetadataRetriever().run { setDataSource(f.path); getFrameAtTime((t * 1e6).toLong(), MediaMetadataRetriever.OPTION_CLOSEST)!!.also { release() } }

    @Test fun exportHasRightLengthSizeAndCuts() {
        val (p, b) = Project.new().addMedia(clip(Color.RED)).first.addMedia(clip(Color.BLUE))
        val out = File(context.cacheDir, "t.mp4")
        var last = 0f
        exporter.export(p.setTransition(b.id, TransitionType.wiperight, 1.0), 720, out) { last = it }
        assertEquals(1f, last, 0.001f)
        val m = MediaFiles.probe(out, "t")
        assertEquals(3.0, m.duration, 0.1)
        assertEquals(720.0, m.width!!, 0.0); assertEquals(1280.0, m.height!!, 0.0)
        val first = frame(out, 0.5).at(0.5, 0.5); val end = frame(out, 2.7).at(0.5, 0.5); val mid = frame(out, 1.5)
        assertTrue("$first", first.first > 200 && first.third < 60)
        assertTrue("$end", end.third > 200 && end.first < 60)
        assertTrue("the new clip comes in from the left ${mid.at(0.1, 0.5)}", mid.at(0.1, 0.5).third > 200)
        assertTrue("${mid.at(0.9, 0.5)}", mid.at(0.9, 0.5).first > 200)
    }

    @Test fun speedShortensAndSplitPlaysOn() {
        val (p, a) = Project.new().addMedia(clip(Color.GREEN, 4.0))
        val q = p.setSpeed(a.id, 2.0).split(a.id, 1.0).first
        assertEquals(2.0, q.totalDuration, 0.05)
        for (t in listOf(0.5, 0.99, 1.01, 1.9)) assertTrue("at $t", exporter.still(q, t, 360).at(0.5, 0.5).second > 200)
    }

    @Test fun phoneVideoShotUprightIsNotSideways() {
        // Top half red, bottom half blue, stored on its side with a quarter turn, the way phones record.
        val pic = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        for (x in 0 until 1280) for (y in 0 until 720) pic.setPixel(x, y, if (x < 640) Color.RED else Color.BLUE)
        val f = files.newFile("png"); f.outputStream().use { pic.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val flat = files.newFile("mp4")
        exporter.export(Project.new(aspect = Aspect.WIDE).addMedia(MediaFiles.probe(f, "p")).let { (p, c) -> p.update(c.id) { it.copy(duration = 1.0) } }, 720, flat)
        val turned = files.newFile("mp4"); turn(flat, turned)
        val m = MediaFiles.probe(turned, "turned")
        assertEquals(720.0, m.width!!, 0.0); assertEquals(1280.0, m.height!!, 0.0)
        val i = exporter.still(Project.new().copy(background = Background("color", "#00ff00")).addMedia(m).first, 0.5, 360)
        for (x in listOf(0.05, 0.95)) {
            assertTrue("top $x ${i.at(x, 0.05)}", i.at(x, 0.05).first > 200)
            assertTrue("bottom $x ${i.at(x, 0.95)}", i.at(x, 0.95).third > 200)
        }
    }

    private fun turn(from: File, to: File) {
        val ex = MediaExtractor(); ex.setDataSource(from.path); val format = ex.pick("video/")!!
        val mux = MediaMuxer(to.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        mux.setOrientationHint(90)
        val t = mux.addTrack(format); mux.start()
        val b = ByteBuffer.allocateDirect(1 shl 21); val info = MediaCodec.BufferInfo()
        while (true) {
            val n = ex.readSampleData(b, 0); if (n < 0) break
            info.set(0, n, ex.sampleTime, if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            mux.writeSampleData(t, b, info); ex.advance()
        }
        mux.stop(); mux.release(); ex.release()
    }

    @Test fun positionsTextLooksAndColourBackground() {
        var (p, a) = Project.new("t", Aspect.SQUARE).copy(background = Background("color", "#00ff00")).addMedia(clip(Color.RED))
        p = p.addText("HELLO", 0.0, 2.0, "boxed", -0.35).first
        var i = exporter.still(p, 1.0, 540)
        assertTrue("background beside a portrait clip", i.at(0.05, 0.5).second > 200)
        assertTrue(i.at(0.5, 0.6).first > 200)
        val box = i.at(0.5, 0.12) // y is negative upwards, so the label sits near the top
        assertTrue("$box", box.second > 200 && box.third > 200)
        p = p.update(a.id) { it.copy(transform = it.transform.copy(x = 0.3), adjust = LOOKS[3].adjust) }
        i = exporter.still(p, 1.0, 540)
        val grey = i.at(0.8, 0.5)
        assertTrue("Noir has no colour $grey", abs(grey.first - grey.third) < 12)
        assertTrue(i.at(0.3, 0.5).second > 200)
    }

    @Test fun soundKeepsPitchAtDoubleSpeedAndDips() {
        // One second of a 440 Hz tone at 44.1 kHz mono.
        val n = 44100 * 2
        val b = ByteBuffer.allocate(44 + n * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(44100).putInt(88200).putShort(2).putShort(16).put("data".toByteArray()).putInt(n * 2)
        for (i in 0 until n) b.putShort((sin(2 * PI * 440 * i / 44100) * 16000).toInt().toShort())
        val f = files.newFile("wav"); f.writeBytes(b.array())
        val m = MediaFiles.probe(f, "tone")
        assertEquals(MediaKind.audio, m.kind); assertEquals(2.0, m.duration, 0.05)
        var (p, c) = Project.new().addMedia(m, "t_music", 0.0)
        fun hz(from: Int, x: ShortArray): Double { var k = 0; for (i in from until from + 24000 - 1) if (x[i * 2] < 0 && x[i * 2 + 2] >= 0) k++; return k * 2.0 }
        fun rms(x: ShortArray, a: Int, z: Int) = sqrt((a until z).sumOf { x[it * 2].toDouble() * x[it * 2] } / (z - a))
        val once = ShortArray(RATE * 2 * 2); Mixer(p) { i, s -> Sound.samples(context, files.file(i)!!, s) }.mix(0, RATE * 2, once)
        assertEquals(440.0, hz(12000, once), 6.0)
        p = p.setSpeed(c.id, 2.0)
        val twice = ShortArray(RATE * 2); Mixer(p) { i, s -> Sound.samples(context, files.file(i)!!, s) }.mix(0, RATE, twice)
        assertEquals("pitch unchanged", 440.0, hz(12000, twice), 12.0)
        // A voice clip from 1.0 s to 1.5 s lowers the music under it.
        val q = Project.new().addMedia(m, "t_music", 0.0).first.addMedia(m.copy(id = "vo", origin = "recording"), "t_voice", 1.0).let { (x, v) -> x.update(v.id) { it.copy(duration = 0.5, volume = 0.0001) } }
        val dip = ShortArray(RATE * 4); Mixer(q) { i, s -> Sound.samples(context, files.file(i)!!, s) }.mix(0, RATE * 2, dip)
        assertEquals(0.3, rms(dip, (RATE * 1.1).toInt(), (RATE * 1.4).toInt()) / rms(dip, RATE / 10, RATE / 2), 0.03)
    }

    @Test fun demoRendersWithSound() {
        val p = Demo.project(files)
        val out = File(context.cacheDir, "demo.mp4")
        exporter.export(p, 720, out)
        val m = MediaFiles.probe(out, "demo")
        assertEquals(p.totalDuration, m.duration, 0.15)
        assertEquals(true, m.hasAudio)
        val pcm = Sound.samples(context, out, 1.0)!!
        assertEquals(p.totalDuration, pcm.capacity() / 2.0 / RATE, 0.15)
        assertTrue("sound is not silent", (RATE until RATE * 2).maxOf { abs(pcm.get(it * 2).toInt()) } > 800)
        File(context.getExternalFilesDir(null), "demo-frame.png").outputStream().use { frame(out, 1.5).compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun projectsSaveAndDeleteTheirMedia() {
        val p = Project.new("keep").addMedia(photo(Color.RED)).first
        files.save(p)
        assertEquals(p, files.list().first { it.id == p.id })
        files.delete(p)
        assertNull(files.file(p.media[0]))
        assertTrue(files.list().none { it.id == p.id })
    }
}
