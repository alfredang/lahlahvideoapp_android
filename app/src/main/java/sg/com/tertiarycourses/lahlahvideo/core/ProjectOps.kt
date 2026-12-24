package sg.com.tertiarycourses.lahlahvideo.core

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

// Timeline rules, ported from src/lib/project.ts. Nothing mutates: each call returns a new project.
// The main track is magnetic: its clips sit end to end and overlap only by their transition.

const val MIN_CLIP = 0.1
const val IMAGE_DEFAULT = 4.0

val Project.mainTrack: Track get() = tracks.first { it.type == TrackType.main }
val Project.mainClips: List<Clip> get() = clipsOn(mainTrack.id)
val Project.totalDuration: Double get() = clips.maxOfOrNull { it.end } ?: 0.0
fun Project.clipsOn(trackId: String) = clips.filter { it.trackId == trackId }.sortedBy { it.start }
fun Project.clip(id: String?) = clips.firstOrNull { it.id == id }
fun Project.trackOf(c: Clip) = tracks.firstOrNull { it.id == c.trackId }
fun Project.mediaOf(c: Clip) = c.mediaId?.let { id -> media.firstOrNull { it.id == id } }
fun Project.trackEnd(id: String) = clipsOn(id).maxOfOrNull { it.end } ?: 0.0

fun transitionLength(prev: Clip?, c: Clip): Double {
    val t = c.transitionIn
    if (prev == null || t == null || t.type == TransitionType.cut) return 0.0
    return round3(t.duration.coerceIn(0.1, max(0.1, min(prev.duration, c.duration) / 2)))
}

fun Project.layoutMain(): Project {
    val placed = HashMap<String, Double>()
    var prev: Clip? = null
    var end = 0.0
    for (c in mainClips) {
        val start = if (prev == null) 0.0 else round3(end - transitionLength(prev, c))
        placed[c.id] = start
        end = start + c.duration
        prev = c
    }
    return copy(clips = clips.map { c -> placed[c.id]?.let { if (it == c.start) c else c.copy(start = it) } ?: c })
}

fun Project.touch() = copy(updatedAt = now()).layoutMain()

fun Project.withTrack(type: TrackType): Pair<Project, Track> {
    tracks.firstOrNull { it.type == type }?.let { return this to it }
    val names = mapOf(TrackType.main to "Main", TrackType.overlay to "Overlay", TrackType.text to "Text", TrackType.caption to "Captions", TrackType.audio to "Audio")
    val t = Track(uid("trk"), type, names.getValue(type))
    return copy(tracks = if (type == TrackType.audio) tracks + t else listOf(t) + tracks) to t
}

private fun Project.plus(c: Clip): Pair<Project, Clip> = copy(clips = clips + c).touch().let { it to it.clip(c.id)!! }

fun Project.addMedia(m: MediaItem, trackId: String? = null, at: Double? = null): Pair<Project, Clip> {
    var p = if (media.any { it.id == m.id }) this else copy(media = media + m)
    val track = trackId?.let { id -> p.tracks.firstOrNull { it.id == id } }
        ?: if (m.kind == MediaKind.audio) p.withTrack(TrackType.audio).let { p = it.first; it.second } else p.mainTrack
    val duration = if (m.kind == MediaKind.image) IMAGE_DEFAULT else max(MIN_CLIP, if (m.duration > 0) m.duration else IMAGE_DEFAULT)
    val start = if (track.type == TrackType.main) p.trackEnd(track.id) + 0.001 else at ?: p.trackEnd(track.id)
    val role = if (m.kind != MediaKind.audio) null else if (m.origin == "recording") AudioRole.vo else if ("music" in track.name.lowercase()) AudioRole.music else AudioRole.sfx
    return p.plus(
        Clip(
            trackId = track.id, type = ClipType.valueOf(m.kind.name), mediaId = m.id, start = start, duration = duration, audioRole = role,
            transform = if (track.type == TrackType.overlay) Transform(scale = 0.5) else Transform(),
        ),
    )
}

fun Project.addText(content: String, at: Double, duration: Double = 3.0, preset: String = "clean", y: Double = 0.0): Pair<Project, Clip> {
    val (p, t) = withTrack(TrackType.text)
    return p.plus(Clip(trackId = t.id, type = ClipType.text, start = max(0.0, at), duration = duration, text = textStyle(content, preset), transform = Transform(y = y)))
}

fun Project.addSticker(emoji: String, at: Double): Pair<Project, Clip> {
    val (p, t) = withTrack(TrackType.overlay)
    return p.plus(Clip(trackId = t.id, type = ClipType.sticker, start = max(0.0, at), duration = 3.0, sticker = emoji, transform = Transform(y = 0.05)))
}

fun Project.addCaption(start: Double, end: Double, text: String): Project {
    val (p, t) = withTrack(TrackType.caption)
    return p.plus(
        Clip(
            trackId = t.id, type = ClipType.text, start = round3(start), duration = round3(max(MIN_CLIP, end - start)),
            text = textStyle(text, "caption"), transform = Transform(y = if (aspect == Aspect.WIDE) 0.38 else 0.28),
        ),
    ).first
}

fun Project.update(id: String, change: (Clip) -> Clip) = copy(clips = clips.map { if (it.id == id) change(it) else it }).touch()
fun Project.remove(id: String) = copy(clips = clips.filter { it.id != id }).touch()

/** Splits a clip at timeline time t. The second value is the id of the right-hand part, or null if nothing was cut. */
fun Project.split(id: String, t: Double): Pair<Project, String?> {
    val c = clip(id) ?: return this to null
    if (t <= c.start + MIN_CLIP / 2 || t >= c.end - MIN_CLIP / 2) return this to null
    val leftDur = round3(t - c.start)
    val timed = c.type == ClipType.video || c.type == ClipType.audio
    val left = c.copy(duration = leftDur, fadeOut = 0.0, keyframes = c.keyframes?.filter { it.t <= leftDur })
    val right = c.copy(
        id = uid("clip"), start = round3(t), inPoint = if (timed) round3(c.inPoint + leftDur * c.speed) else c.inPoint,
        duration = round3(c.duration - leftDur), transitionIn = null, fadeIn = 0.0,
        keyframes = c.keyframes?.filter { it.t > leftDur }?.map { it.copy(t = round3(it.t - leftDur)) },
    )
    return copy(clips = clips.flatMap { if (it.id == id) listOf(left, right) else listOf(it) }).touch() to right.id
}

/** The clip a split would cut: the selected one if it is under the playhead, else the main clip. */
fun Project.splitTarget(t: Double, prefer: String?): Clip? {
    val under = { c: Clip -> c.start < t && c.end > t }
    return clip(prefer)?.takeIf(under) ?: mainClips.firstOrNull(under) ?: clips.firstOrNull(under)
}

fun Project.duplicate(id: String): Pair<Project, String?> {
    val c = clip(id) ?: return this to null
    val main = trackOf(c)?.type == TrackType.main
    val twin = c.copy(id = uid("clip"), start = c.end + if (main) 0.0005 else 0.0)
    val others = if (main) clips.map { if (it.trackId == c.trackId && it.start > c.start) it.copy(start = it.start + c.duration) else it } else clips
    return copy(clips = others + twin).touch() to twin.id
}

fun Project.sourceLimit(c: Clip): Double = mediaOf(c)?.takeIf { it.kind != MediaKind.image && it.duration > 0 }?.duration ?: Double.POSITIVE_INFINITY

enum class Edge { START, END }

fun Project.trim(id: String, edge: Edge, dt: Double): Project {
    val limit = sourceLimit(clip(id) ?: return this)
    return update(id) { c ->
        val timed = c.type == ClipType.video || c.type == ClipType.audio
        if (edge == Edge.START) {
            val d = min(max(dt, if (timed) -c.inPoint / c.speed else -c.start), c.duration - MIN_CLIP)
            c.copy(start = round3(max(0.0, c.start + d)), inPoint = if (timed) round3(c.inPoint + d * c.speed) else c.inPoint, duration = round3(c.duration - d))
        } else {
            c.copy(duration = round3(max(MIN_CLIP, min(c.duration + dt, (limit - c.inPoint) / c.speed))))
        }
    }
}

fun Project.setSpeed(id: String, speed: Double): Project {
    val limit = sourceLimit(clip(id) ?: return this)
    return update(id) { c ->
        val s = round3(speed.coerceIn(0.25, 4.0))
        c.copy(speed = s, duration = round3(max(MIN_CLIP, min(c.duration * c.speed / s, (limit - c.inPoint) / s))))
    }
}

/** Main track: reorder by drop position. Other tracks: move freely. */
fun Project.move(id: String, start: Double): Project {
    val c = clip(id) ?: return this
    if (trackOf(c)?.type != TrackType.main) return update(id) { it.copy(start = round3(max(0.0, start))) }
    val order = mainClips.filter { it.id != id }.toMutableList()
    order.add(order.indexOfFirst { start < it.start + it.duration / 2 }.let { if (it < 0) order.size else it }, c)
    val seq = order.withIndex().associate { it.value.id to it.index * 1000.0 }
    return copy(clips = clips.map { x -> seq[x.id]?.let { x.copy(start = it) } ?: x }).touch()
}

fun Project.setTransition(id: String, type: TransitionType, duration: Double = 0.5) =
    update(id) { it.copy(transitionIn = if (type == TransitionType.cut) null else Transition(type, duration)) }

fun nearestAspect(w: Double, h: Double): Aspect =
    if (w <= 0 || h <= 0) Aspect.TALL else Aspect.entries.minBy { abs(ln(w / h / (it.w.toDouble() / it.h))) }

fun nearestRate(f: Double): Double = listOf(24.0, 25.0, 30.0, 50.0, 60.0).minBy { abs(it - f) }

// ---------- keyframes and fades, shared by preview and export ----------

data class VisualState(val x: Double, val y: Double, val scale: Double, val opacity: Double)

fun Clip.visual(local: Double): VisualState {
    fun value(base: Double, get: (Keyframe) -> Double?): Double {
        val pts = keyframes.orEmpty().mapNotNull { k -> get(k)?.let { k.t to it } }.sortedBy { it.first }
        if (pts.isEmpty()) return base
        if (local <= pts.first().first) return pts.first().second
        for ((a, b) in pts.zipWithNext()) if (local <= b.first) {
            val f = if (b.first == a.first) 0.0 else (local - a.first) / (b.first - a.first)
            return a.second + (b.second - a.second) * f
        }
        return pts.last().second
    }
    return VisualState(value(transform.x) { it.x }, value(transform.y) { it.y }, value(transform.scale) { it.scale }, value(transform.opacity) { it.opacity })
}

fun Clip.fade(local: Double): Double {
    var f = 1.0
    if (fadeIn > 0 && local < fadeIn) f = min(f, local / fadeIn)
    if (fadeOut > 0 && local > duration - fadeOut) f = min(f, (duration - local) / fadeOut)
    return f.coerceIn(0.0, 1.0)
}

/** Music dips to 30% under each voice clip, with a quarter-second ramp either side. */
fun duckLevel(t: Double, voice: List<Pair<Double, Double>>): Double {
    var v = 1.0
    for ((a, b) in voice) {
        val d = if (t < a) a - t else if (t > b) t - b else 0.0
        v = min(v, 0.3 + 0.7 * min(1.0, d / 0.25))
    }
    return v
}

// ---------- presets ----------

val TEXT_PRESETS = listOf(
    "clean" to "Clean white", "tiktok" to "Bold caption", "boxed" to "Boxed label", "yellow" to "Yellow pop",
    "neon" to "Neon night", "headline" to "Big headline", "lowerthird" to "Lower third",
)

fun textStyle(content: String, preset: String): TextStyle = when (preset) {
    "tiktok" -> TextStyle(content, preset, "Arial Black, Arial, sans-serif", 84.0, "#ffffff", stroke = "#000000")
    "boxed" -> TextStyle(content, preset, "Inter, Arial, sans-serif", 64.0, "#111111", bg = "#ffffff")
    "yellow" -> TextStyle(content, preset, "Arial Black, Arial, sans-serif", 76.0, "#ffd400", stroke = "#000000")
    "neon" -> TextStyle(content, preset, "Trebuchet MS, Arial, sans-serif", 80.0, "#33f6ff", stroke = "#ff2bd6")
    "headline" -> TextStyle(content, preset, "Georgia, serif", 110.0, "#ffffff", stroke = "#000000")
    "lowerthird" -> TextStyle(content, preset, "Inter, Arial, sans-serif", 54.0, "#ffffff", bg = "#000000b3", bold = false, align = "left")
    "caption" -> TextStyle(content, preset, "Arial, sans-serif", 60.0, "#ffffff", stroke = "#000000")
    else -> TextStyle(content, preset, "Inter, Arial, sans-serif", 72.0, "#ffffff", stroke = "#000000")
}

data class Look(val id: String, val name: String, val adjust: Adjust, val swatch: Long)

val LOOKS = listOf(
    Look("none", "Original", Adjust(), 0xFF8A8F98),
    Look("kopi-warm", "Kopi Warm", Adjust(0.02, 1.05, 1.15, 0.45, 0.15, "kopi-warm"), 0xFFB5783A),
    Look("shiok-pop", "Shiok Pop", Adjust(0.03, 1.2, 1.55, 0.05, 0.0, "shiok-pop"), 0xFFFF4F8B),
    Look("noir", "Noir", Adjust(0.0, 1.35, 0.0, 0.0, 0.35, "noir"), 0xFF222222),
    Look("vintage", "Vintage", Adjust(0.02, 0.9, 0.7, 0.35, 0.5, "vintage"), 0xFFC9A66B),
    Look("cool-night", "Cool Night", Adjust(-0.05, 1.1, 0.9, -0.55, 0.25, "cool-night"), 0xFF3A6DF0),
    Look("soft-film", "Soft Film", Adjust(0.05, 0.85, 0.9, 0.1, 0.1, "soft-film"), 0xFFD9C7B8),
    Look("golden-hour", "Golden Hour", Adjust(0.05, 1.05, 1.25, 0.7, 0.2, "golden-hour"), 0xFFFFB02E),
)

val STICKERS = listOf("🔥", "😂", "😍", "👍", "👏", "🎉", "💯", "✨", "❤️", "😮", "🤯", "🙌", "💰", "☕", "🌧️", "⭐", "✅", "❌", "👉", "📌", "🎬", "📈", "🪙", "🇸🇬")
