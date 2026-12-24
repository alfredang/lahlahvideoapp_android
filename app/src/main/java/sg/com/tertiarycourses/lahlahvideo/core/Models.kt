package sg.com.tertiarycourses.lahlahvideo.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID
import kotlin.math.round

// The lahlah-project/1 model, field for field the same as src/lib/types.ts in the desktop app,
// so a .lahlah file opens on the desktop, on an iPhone and here.

@Suppress("EnumEntryName") @Serializable enum class MediaKind { video, image, audio }
@Suppress("EnumEntryName") @Serializable enum class TrackType { main, overlay, text, caption, audio }
@Suppress("EnumEntryName") @Serializable enum class ClipType { video, image, audio, text, sticker }
@Suppress("EnumEntryName") @Serializable enum class AudioRole { music, vo, sfx }
@Suppress("EnumEntryName") @Serializable
enum class TransitionType(val label: String) {
    cut("None"), crossfade("Crossfade"), slide("Slide left"), zoom("Zoom"), wipe("Wipe left"), dip("Dip to black"),
    slideright("Slide right"), slideup("Slide up"), slidedown("Slide down"), wiperight("Wipe right"), wipeup("Wipe up"),
    wipedown("Wipe down"), circleopen("Circle open"), circleclose("Circle close"), flash("Flash")
}

@Serializable
enum class Aspect(val id: String, val w: Int, val h: Int, val hint: String) {
    @SerialName("9:16") TALL("9:16", 1080, 1920, "TikTok, Shorts, Reels"),
    @SerialName("16:9") WIDE("16:9", 1920, 1080, "YouTube"),
    @SerialName("1:1") SQUARE("1:1", 1080, 1080, "Square feed post"),
    @SerialName("4:5") PORTRAIT("4:5", 1080, 1350, "Instagram portrait"),
}

@Serializable
data class MediaItem(
    val id: String = uid("med"),
    val name: String = "Media",
    val kind: MediaKind,
    /** On the phone: a file name inside the app's media folder. On the desktop: an absolute path. */
    val path: String? = null,
    val url: String = "",
    val duration: Double = 0.0,
    val width: Double? = null,
    val height: Double? = null,
    val hasAudio: Boolean? = null,
    val fps: Double? = null,
    val origin: String? = "local",
)

@Serializable
data class Track(
    val id: String, val type: TrackType, val name: String,
    val muted: Boolean? = null, val hidden: Boolean? = null, val locked: Boolean? = null, val volume: Double? = null,
)

@Serializable data class Marker(val id: String, val t: Double, val color: String, val label: String? = null)
@Serializable data class Crop(val l: Double = 0.0, val t: Double = 0.0, val r: Double = 0.0, val b: Double = 0.0)

@Serializable
data class Transform(
    val x: Double = 0.0, val y: Double = 0.0, val scale: Double = 1.0, val rotation: Double = 0.0,
    val flipH: Boolean = false, val flipV: Boolean = false, val opacity: Double = 1.0, val crop: Crop = Crop(),
)

@Serializable
data class Adjust(
    val brightness: Double = 0.0, val contrast: Double = 1.0, val saturation: Double = 1.0, val temperature: Double = 0.0,
    val vignette: Double = 0.0, val look: String? = null, val blur: Double? = null, val sharpen: Double? = null,
    val grain: Double? = null, val hue: Double? = null, val invert: Boolean? = null,
)

@Serializable data class Keyframe(val t: Double, val x: Double? = null, val y: Double? = null, val scale: Double? = null, val opacity: Double? = null)

@Serializable
data class TextStyle(
    val content: String, val preset: String = "clean", val font: String = "Arial, sans-serif", val size: Double = 72.0, val color: String = "#ffffff",
    val bg: String? = null, val stroke: String? = null, val bold: Boolean = true, val italic: Boolean? = null, val align: String = "center",
)

@Serializable data class Transition(val type: TransitionType, val duration: Double = 0.5)

@Serializable
data class Clip(
    val id: String = uid("clip"),
    val trackId: String,
    val type: ClipType,
    val mediaId: String? = null,
    val start: Double,
    val inPoint: Double = 0.0,
    val duration: Double,
    val speed: Double = 1.0,
    val volume: Double = 1.0,
    val muted: Boolean = false,
    val fadeIn: Double = 0.0,
    val fadeOut: Double = 0.0,
    val transform: Transform = Transform(),
    val adjust: Adjust = Adjust(),
    val transitionIn: Transition? = null,
    val keyframes: List<Keyframe>? = null,
    val text: TextStyle? = null,
    val sticker: String? = null,
    val audioRole: AudioRole? = null,
    val label: String? = null,
) {
    val end: Double get() = start + duration
}

@Serializable data class Background(val type: String = "blur", val color: String = "#000000")
@Serializable data class HiggsfieldRef(val name: String? = null, val url: String? = null)

@Serializable
data class Project(
    val schema: String,
    val id: String = uid("prj"),
    val name: String = "Untitled video",
    val aspect: Aspect = Aspect.TALL,
    val fps: Double = 30.0,
    val background: Background = Background(),
    val ducking: Boolean = true,
    val media: List<MediaItem> = emptyList(),
    val tracks: List<Track>,
    val clips: List<Clip>,
    val markers: List<Marker>? = null,
    val higgsfield: HiggsfieldRef? = null,
    val platform: String? = null,
    val createdAt: Double = now(),
    val updatedAt: Double = now(),
) {
    companion object {
        const val SCHEMA = "lahlah-project/1"

        fun new(name: String = "Untitled video", aspect: Aspect = Aspect.TALL) = Project(
            schema = SCHEMA, name = name, aspect = aspect, clips = emptyList(),
            tracks = listOf(
                Track("t_text", TrackType.text, "Text"), Track("t_caption", TrackType.caption, "Captions"),
                Track("t_overlay", TrackType.overlay, "Overlay"), Track("t_main", TrackType.main, "Main video"),
                Track("t_music", TrackType.audio, "Music"), Track("t_voice", TrackType.audio, "Voice-over & SFX"),
            ),
        )

        fun parse(text: String): Project {
            val p = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()
            if (p == null || p.schema != SCHEMA || p.tracks.none { it.type == TrackType.main }) throw LahLahException("This is not a LahLah Video project file.")
            return p.copy(fps = p.fps.coerceIn(1.0, 60.0), clips = p.clips.map { if (it.speed < 0.05) it.copy(speed = 1.0) else it })
        }
    }

    fun toJson(): String = json.encodeToString(serializer(), this)
}

/** Unknown fields are skipped and unknown enum values fall back, so newer desktop files still open. */
val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; encodeDefaults = true; explicitNulls = false; prettyPrint = true }

class LahLahException(message: String) : Exception(message)

fun uid(prefix: String) = "${prefix}_" + UUID.randomUUID().toString().replace("-", "").take(14)
fun now(): Double = System.currentTimeMillis().toDouble()
fun round3(v: Double) = round(v * 1000) / 1000
