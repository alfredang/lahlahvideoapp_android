package sg.com.tertiarycourses.lahlahvideo

import org.junit.Assert.*
import org.junit.Test
import sg.com.tertiarycourses.lahlahvideo.core.*

/** The same cases as ios/LahLahVideoTests/CoreTests.swift, so the phones agree with each other. */
class CoreTest {
    private val e = 0.001
    private fun video(d: Double, name: String = "a.mp4") = MediaItem(name = name, kind = MediaKind.video, duration = d, width = 1080.0, height = 1920.0, hasAudio = true)
    private fun fails(f: () -> Unit) = assertTrue(runCatching(f).exceptionOrNull() is LahLahException)

    @Test fun mainTrackIsMagneticAndTransitionsOverlap() {
        val (p1, a) = Project.new().addMedia(video(5.0))
        val (p2, b) = p1.addMedia(video(4.0))
        assertEquals(5.0, b.start, e)
        val p3 = p2.setTransition(b.id, TransitionType.crossfade)
        assertEquals(4.5, p3.clip(b.id)!!.start, e)
        assertEquals(8.5, p3.totalDuration, e)
        assertEquals(0.0, p3.remove(a.id).clip(b.id)!!.start, e)
    }

    @Test fun transitionNeverLongerThanHalfAClip() {
        val (p, b) = Project.new().addMedia(video(1.0)).first.addMedia(video(4.0))
        assertEquals(4.5, p.setTransition(b.id, TransitionType.slide, 3.0).totalDuration, e)
    }

    @Test fun splitKeepsSourceContinuous() {
        val (p, a) = Project.new().addMedia(video(10.0))
        val (q, id) = p.setSpeed(a.id, 2.0).split(a.id, 2.0)
        assertEquals(4.0, q.clip(id)!!.inPoint, e)
        assertEquals(3.0, q.clip(id)!!.duration, e)
        assertEquals(5.0, q.totalDuration, e)
        assertNull(q.split(a.id, 0.01).second)
    }

    @Test fun trimStaysInsideTheSource() {
        val (p, a) = Project.new().addMedia(video(5.0))
        assertEquals(5.0, p.trim(a.id, Edge.END, 10.0).clip(a.id)!!.duration, e)
        val q = p.trim(a.id, Edge.START, 1.0)
        assertEquals(1.0, q.clip(a.id)!!.inPoint, e)
        assertEquals(0.0, q.trim(a.id, Edge.START, -9.0).clip(a.id)!!.inPoint, e)
        assertEquals(MIN_CLIP, q.trim(a.id, Edge.END, -99.0).clip(a.id)!!.duration, e)
    }

    @Test fun moveReordersAndDuplicateFollowsOriginal() {
        val (p1, a) = Project.new().addMedia(video(2.0, "a"))
        val (p2, b) = p1.addMedia(video(2.0, "b"))
        val (p3, c) = p2.addMedia(video(2.0, "c"))
        val p4 = p3.move(c.id, 0.0)
        assertEquals(listOf(c.id, a.id, b.id), p4.mainClips.map { it.id })
        val (p5, twin) = p4.duplicate(c.id)
        assertEquals(listOf(c.id, twin, a.id, b.id), p5.mainClips.map { it.id })
    }

    @Test fun keyframesFadesAndDucking() {
        val c = Clip(trackId = "t", type = ClipType.image, start = 0.0, duration = 4.0, fadeIn = 1.0, keyframes = listOf(Keyframe(0.0, scale = 1.0), Keyframe(4.0, scale = 2.0)))
        assertEquals(1.5, c.visual(2.0).scale, e)
        assertEquals(1.0, c.visual(2.0).opacity, e)
        assertEquals(0.5, c.fade(0.5), e)
        assertEquals(0.3, duckLevel(5.0, listOf(4.0 to 6.0)), e)
        assertEquals(1.0, duckLevel(7.0, listOf(4.0 to 6.0)), e)
    }

    @Test fun desktopProjectOpensAndRoundTrips() {
        val text = """{"schema":"lahlah-project/1","id":"prj_1","name":"Desk","aspect":"16:9","fps":24,"background":{"type":"color","color":"#112233"},
          "ducking":false,"media":[{"id":"m1","name":"a.mp4","kind":"video","path":"/Users/x/a.mp4","url":"","duration":6,"thumb":"data:x"}],
          "tracks":[{"id":"t_main","type":"main","name":"Main"},{"id":"t_text","type":"text","name":"Text","hidden":true}],
          "clips":[{"id":"c1","trackId":"t_main","type":"video","mediaId":"m1","start":0,"inPoint":1,"duration":3,"speed":1,"volume":1,"muted":false,
          "fadeIn":0,"fadeOut":0,"transform":{"x":0,"y":0,"scale":1,"rotation":0,"flipH":false,"flipV":false,"opacity":1,"crop":{"l":0,"t":0,"r":0,"b":0}},
          "adjust":{"brightness":0,"contrast":1,"saturation":1,"temperature":0,"vignette":0}}],"createdAt":1,"updatedAt":2}"""
        val p = Project.parse(text)
        assertEquals(Aspect.WIDE, p.aspect)
        assertEquals(1.0, p.clips[0].inPoint, e)
        assertEquals(p, Project.parse(p.toJson()))
        fails { Project.parse(text.replace("project/1", "other/1")) }
    }

    @Test fun handoffLaysOutShotsTextCaptionsAndMusic() {
        val h = Handoff.parse("""{"schema":"lahlah-edit/1","title":"Ep1","platform":"tiktok","fps":24,"clips":[
          {"id":"S1","src":"a.mp4","trim_in":0.5,"trim_out":4.5,"caption":"Tin"},{"scene":1,"shot":2,"src":"b.mp4","duration":5,"transition_in":"crossfade","voiceover":"Hi"}],
          "audio":[{"src":"m.mp3","volume":0.6,"type":"music"}]}""")
        val p = h.project(mapOf("a.mp4" to video(5.0), "b.mp4" to video(5.0), "m.mp3" to MediaItem(name = "m", kind = MediaKind.audio, duration = 20.0)))
        assertEquals(Aspect.TALL, p.aspect); assertEquals(24.0, p.fps, e)
        assertEquals(listOf(4.0, 5.0), p.mainClips.map { it.duration })
        assertEquals(3.5, p.mainClips[1].start, e)
        assertEquals("S01-SH02", p.mainClips[1].label)
        assertEquals("Tin", p.clipsOn("t_text")[0].text!!.content)
        assertEquals("Hi", p.clipsOn("t_caption")[0].text!!.content)
        assertEquals(AudioRole.music, p.clipsOn("t_music")[0].audioRole)
        fails { Handoff.parse("""{"schema":"x","clips":[]}""") }
    }

    @Test fun srt() {
        val caps = Srt.parse("1\r\n00:00:01,500 --> 00:00:03,000\r\nHello <b>you</b>\r\n\r\n2\r\n00:01:00,000 --> 00:01:02,000\r\nTwo\r\nlines\r\n")
        assertEquals(listOf(Handoff.Caption(1.5, 3.0, "Hello you"), Handoff.Caption(60.0, 62.0, "Two\nlines")), caps)
        assertEquals("01:01:01,250", Srt.stamp(3661.25))
    }

    @Test fun themeIsLightUntilChosen() {
        val a = sg.com.tertiarycourses.lahlahvideo.ui.Appearance.of(null)
        assertFalse(a.isDark(system = true)); assertFalse(a.isDark(system = false))
        val s = sg.com.tertiarycourses.lahlahvideo.ui.Appearance.of("SYSTEM")
        assertTrue(s.isDark(system = true)); assertFalse(s.isDark(system = false))
        assertTrue(sg.com.tertiarycourses.lahlahvideo.ui.Appearance.of("DARK").isDark(system = false))
    }
}
