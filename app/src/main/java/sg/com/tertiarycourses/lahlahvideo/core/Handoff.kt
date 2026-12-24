package sg.com.tertiarycourses.lahlahvideo.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

// lahlah-edit/1, the hand-off file from the higgsfield-video skill, and SRT captions.
// Same rules as src/lib/handoff.ts. Never rename its fields.

@Serializable
data class Handoff(
    val schema: String, val title: String? = null, val platform: String? = null, val aspect: String? = null, val fps: Double? = null,
    val higgsfield_project: HiggsfieldRef? = null, val clips: List<Shot>, val audio: List<Sound>? = null, val captions: List<Caption>? = null,
) {
    @Serializable
    data class Shot(
        val id: String? = null, val scene: Int? = null, val shot: Int? = null, val src: String? = null, val duration: Double? = null,
        val trim_in: Double? = null, val trim_out: Double? = null, val transition_in: String? = null, val caption: String? = null, val voiceover: String? = null,
    )
    @Serializable data class Sound(val src: String? = null, val start: Double? = null, val volume: Double? = null, val type: String? = null)
    @Serializable data class Caption(val start: Double, val end: Double, val text: String)

    val canvas: Aspect
        get() = Aspect.entries.firstOrNull { it.id == aspect?.replace(" ", "") } ?: if (platform?.lowercase() == "youtube") Aspect.WIDE else Aspect.TALL

    /** Every distinct source, with whether it is only used as sound. */
    val sources: List<String> get() = (clips.mapNotNull { it.src } + audio.orEmpty().mapNotNull { it.src }).filter { it.isNotBlank() }.distinct()

    fun project(media: Map<String, MediaItem>): Project {
        var p = Project.new(title?.trim().orEmpty().ifEmpty { "Higgsfield edit" }, canvas)
            .copy(fps = fps?.takeIf { it in listOf(24.0, 25.0, 30.0, 50.0, 60.0) } ?: 30.0, higgsfield = higgsfield_project, platform = platform)
        val placed = ArrayList<Pair<String, Shot>>()
        for (shot in clips) {
            val m = media[shot.src] ?: continue
            val (q, c) = p.addMedia(m, p.mainTrack.id)
            val inPoint = max(0.0, shot.trim_in ?: 0.0)
            val still = m.kind == MediaKind.image
            val length = if (still) Double.POSITIVE_INFINITY else if (m.duration > 0) m.duration else shot.duration ?: 5.0
            var end = shot.trim_out ?: shot.duration?.let { inPoint + it } ?: length
            if (end.isInfinite()) end = inPoint + 4
            val t = transition(shot.transition_in)
            p = q.update(c.id) {
                it.copy(
                    inPoint = if (still) 0.0 else inPoint, duration = max(MIN_CLIP, min(end, length) - inPoint),
                    transitionIn = if (t == TransitionType.cut) null else Transition(t, 0.5),
                    label = shot.id ?: shot.scene?.let { s -> String.format(Locale.US, "S%02d-SH%02d", s, shot.shot ?: 1) },
                )
            }
            placed += c.id to shot
        }
        for ((id, shot) in placed) {
            val c = p.clip(id) ?: continue
            val text = shot.caption?.trim().orEmpty()
            if (text.isNotEmpty()) p = p.addText(text, c.start, c.duration, "tiktok", if (p.aspect == Aspect.WIDE) -0.32 else -0.3).first
        }
        if (!captions.isNullOrEmpty()) {
            for (k in captions) if (k.end > k.start && k.text.isNotBlank()) p = p.addCaption(k.start, k.end, k.text.trim())
        } else for ((id, shot) in placed) {
            val c = p.clip(id) ?: continue
            if (!shot.voiceover.isNullOrBlank()) p = p.addCaption(c.start, c.end, shot.voiceover.trim())
        }
        for (a in audio.orEmpty()) {
            val m = media[a.src] ?: continue
            val role = when (a.type) { "music" -> AudioRole.music; "vo" -> AudioRole.vo; else -> AudioRole.sfx }
            val (q, c) = p.addMedia(m, if (role == AudioRole.music) "t_music" else "t_voice", max(0.0, a.start ?: 0.0))
            p = q.update(c.id) { it.copy(volume = (a.volume ?: 1.0).coerceIn(0.0, 2.0), audioRole = role) }
        }
        return p
    }

    companion object {
        fun parse(text: String): Handoff {
            val o = runCatching { json.parseToJsonElement(text) as JsonObject }.getOrNull() ?: throw LahLahException("This file is not JSON.")
            val schema = runCatching { o["schema"]?.jsonPrimitive?.contentOrNull }.getOrNull().orEmpty()
            if (!schema.startsWith("lahlah-edit/")) throw LahLahException("This is not a LahLah hand-off file (schema should be \"lahlah-edit/1\").")
            val h = runCatching { json.decodeFromString(serializer(), text) }.getOrNull() ?: throw LahLahException("This hand-off file has a field LahLah Video cannot read.")
            if (h.clips.none { !it.src.isNullOrBlank() }) throw LahLahException("The hand-off file has no clips.")
            return h
        }

        fun transition(v: String?): TransitionType {
            val s = (v ?: "cut").lowercase()
            fun has(vararg w: String) = w.any { it in s }
            return when {
                has("cross", "fade", "dissolve", "mix") && !has("black", "dip") -> TransitionType.crossfade
                has("slide", "push") -> TransitionType.slide
                has("zoom") -> TransitionType.zoom
                has("wipe") -> TransitionType.wipe
                has("dip", "black") -> TransitionType.dip
                else -> TransitionType.cut
            }
        }
    }
}

object Srt {
    private val time = Regex("""(\d+):(\d+):(\d+)[,.](\d+)""")
    private fun seconds(s: String): Double? = time.find(s)?.destructured?.let { (h, m, sec, ms) ->
        h.toInt() * 3600.0 + m.toInt() * 60 + sec.toInt() + ms.padEnd(3, '0').take(3).toInt() / 1000.0
    }

    fun parse(text: String): List<Handoff.Caption> = text.replace("\r", "").removePrefix("\uFEFF").split(Regex("\n\\s*\n")).mapNotNull { block ->
        val lines = block.split("\n").filter { it.isNotBlank() }
        val i = lines.indexOfFirst { "-->" in it }
        if (i < 0) return@mapNotNull null
        val (a, z) = lines[i].split("-->")
        val body = lines.drop(i + 1).joinToString("\n").replace(Regex("<[^>]+>"), "").trim()
        val start = seconds(a); val end = seconds(z)
        if (start == null || end == null || body.isEmpty()) null else Handoff.Caption(start, end, body)
    }

    fun stamp(t: Double): String {
        val ms = (max(0.0, t) * 1000).roundToLong()
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", ms / 3_600_000, ms % 3_600_000 / 60_000, ms % 60_000 / 1000, ms % 1000)
    }
}
