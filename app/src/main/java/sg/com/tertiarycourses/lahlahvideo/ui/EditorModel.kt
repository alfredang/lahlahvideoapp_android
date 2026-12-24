package sg.com.tertiarycourses.lahlahvideo.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sg.com.tertiarycourses.lahlahvideo.core.*
import sg.com.tertiarycourses.lahlahvideo.render.MediaFiles
import sg.com.tertiarycourses.lahlahvideo.render.Preview
import kotlin.math.max
import kotlin.math.min

/** One open project: the edits, undo, and the player. */
class EditorModel(first: Project, val files: MediaFiles, val preview: Preview, private val scope: CoroutineScope) {
    var project by mutableStateOf(first); private set
    var selection by mutableStateOf<String?>(null)
    var message by mutableStateOf<String?>(null)
    var busy by mutableStateOf<String?>(null)
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set
    var missing by mutableStateOf(0); private set

    private val undo = ArrayList<Project>()
    private val redo = ArrayList<Project>()
    private var lastKey: String? = null
    private var saving: Job? = null

    val selected: Clip? get() = project.clip(selection)
    val duration: Double get() = project.totalDuration
    val time: Double get() = preview.time.value

    init { preview.time.value = 0.0; show() }

    /** Every change goes through here. Changes with the same key (a slider drag) undo as one step. */
    fun edit(key: String? = null, change: (Project) -> Project) {
        val p = change(project)
        if (p.copy(updatedAt = project.updatedAt) == project) return
        if (key == null || key != lastKey) { undo += project; if (undo.size > 60) undo.removeAt(0) }
        lastKey = key
        redo.clear()
        apply(p)
    }

    /** Ends a slider or trim drag, so the next one is its own undo step. */
    fun commit() { lastKey = null }
    fun undo() { undo.removeLastOrNull()?.let { redo += project; lastKey = null; apply(it) } }
    fun redo() { redo.removeLastOrNull()?.let { undo += project; lastKey = null; apply(it) } }

    private fun <T> ArrayList<T>.removeLastOrNull(): T? = if (isEmpty()) null else removeAt(size - 1)

    private fun apply(p: Project) {
        project = p
        if (p.clip(selection) == null) selection = null
        show()
        saving?.cancel()
        saving = scope.launch { delay(600); withContext(Dispatchers.IO) { save(p) } }
    }

    private fun show() {
        canUndo = undo.isNotEmpty(); canRedo = redo.isNotEmpty()
        val used = project.clips.mapNotNull { it.mediaId }.toSet()
        missing = used.count { id -> project.media.firstOrNull { it.id == id }?.let(files::file) == null }
        preview.setProject(project)
    }

    fun save(p: Project = project) { try { files.save(p) } catch (e: Exception) { message = e.message ?: "Could not save this project." } }
    fun close() { saving?.cancel(); preview.pause(); save() }

    fun change(key: String, f: (Clip) -> Clip) { selection?.let { id -> edit("$key-$id") { it.update(id, f) } } }
    fun once(f: (Clip) -> Clip) { selection?.let { id -> edit { it.update(id, f) } } }

    fun split() {
        val c = project.splitTarget(time, selection) ?: run { message = "Move the playhead over a clip to split it."; return }
        var right: String? = null
        edit { p -> p.split(c.id, time).also { right = it.second }.first }
        right?.let { selection = it }
    }
    fun delete() { selection?.let { id -> edit { it.remove(id) } } }
    fun duplicate() { selection?.let { id -> var n: String? = null; edit { p -> p.duplicate(id).also { n = it.second }.first }; selection = n ?: id } }

    fun add(items: List<MediaItem>, overlay: Boolean = false) {
        if (items.isEmpty()) return
        val fresh = project.clips.isEmpty(); val now = time
        edit { start ->
            var p = start
            if (fresh) {
                items.firstOrNull { it.kind != MediaKind.audio }?.let { if (it.width != null && it.height != null) p = p.copy(aspect = nearestAspect(it.width, it.height)) }
                items.firstOrNull { it.kind == MediaKind.video }?.fps?.let { if (it > 1) p = p.copy(fps = nearestRate(it)) }
            }
            for (m in items) p = when {
                m.kind == MediaKind.audio -> p.addMedia(m, at = now).first
                overlay -> p.withTrack(TrackType.overlay).let { (q, t) -> q.addMedia(m, t.id, now).first }
                else -> p.addMedia(m).first
            }
            p
        }
        selection = null
    }

    fun replace(m: MediaItem) {
        val id = selection ?: return
        edit { p ->
            p.copy(media = p.media + m).update(id) { c ->
                val from = if (m.kind == MediaKind.image) c.inPoint else min(c.inPoint, max(0.0, m.duration - MIN_CLIP))
                c.copy(mediaId = m.id, type = ClipType.valueOf(m.kind.name), inPoint = from, duration = if (m.kind == MediaKind.image) c.duration else min(c.duration, (m.duration - from) / c.speed))
            }
        }
    }
}

fun clock(s: Double, tenths: Boolean = false): String {
    val t = max(0.0, s); val whole = t.toInt()
    val base = String.format(java.util.Locale.US, "%d:%02d", whole / 60, whole % 60)
    return if (tenths) base + "." + ((t - whole) * 10).toInt() else base
}
