package sg.com.tertiarycourses.lahlahvideo.ui

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sg.com.tertiarycourses.lahlahvideo.AppModel
import sg.com.tertiarycourses.lahlahvideo.core.*
import sg.com.tertiarycourses.lahlahvideo.render.Exporter
import sg.com.tertiarycourses.lahlahvideo.render.outputSize
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun PanelSheet(panel: Panel, m: EditorModel, app: AppModel, close: () -> Unit) {
    var exporting by remember { mutableStateOf(false) }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !(exporting && it == SheetValue.Hidden) })
    // Clear behind the panel, so changes show on the video while a slider moves.
    ModalBottomSheet({ if (!exporting) close() }, sheetState = state, containerColor = LocalBrand.current.panel, scrimColor = if (panel == Panel.EXPORT) BottomSheetDefaults.ScrimColor else Color.Transparent, dragHandle = null) {
        Column(Modifier.fillMaxWidth().heightIn(max = if (panel == Panel.EXPORT || panel == Panel.TEXT) 480.dp else 360.dp).semantics { testTagsAsResourceId = true }) {
            Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(panel.title, Modifier.weight(1f), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                TextButton(close, Modifier.testTag("done"), enabled = !exporting) { Text("Done", color = LocalBrand.current.emberInk, fontWeight = FontWeight.Bold) }
            }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 24.dp), Arrangement.spacedBy(14.dp)) {
                when (panel) {
                    Panel.TEXT -> TextPanel(m)
                    Panel.STICKERS -> Stickers(m, close)
                    Panel.LOOKS -> Choices(LOOKS.map { it.id to it.name }, m.selected?.adjust?.look ?: "none", { id -> Color(LOOKS.first { it.id == id }.swatch) }) { id -> m.once { it.copy(adjust = LOOKS.first { l -> l.id == id }.adjust) } }
                    Panel.TRANSITION -> TransitionPanel(m)
                    Panel.ADJUST -> AdjustPanel(m)
                    Panel.SPEED -> SpeedPanel(m)
                    Panel.VOLUME -> {
                        Switched("Mute", m.selected?.muted ?: false) { v -> m.once { it.copy(muted = v) } }
                        Slide(m, "Volume", m.selected?.volume ?: 1.0, 0.0, 2.0, { "${(it * 100).toInt()}%" }) { v -> m.change("vol") { it.copy(volume = v) } }
                        Fades(m)
                    }
                    Panel.CANVAS -> CanvasPanel(m)
                    Panel.EXPORT -> ExportPanel(m, app) { exporting = it }
                }
            }
        }
    }
}

@Composable
private fun Slide(m: EditorModel, name: String, value: Double, from: Double, to: Double, show: (Double) -> String, set: (Double) -> Unit) {
    Column {
        Row { Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text(show(value), color = LocalBrand.current.muted, style = MaterialTheme.typography.bodyMedium) }
        Slider(value.coerceIn(from, to).toFloat(), { set(round3(it.toDouble())) }, Modifier.semantics { contentDescription = name }, valueRange = from.toFloat()..max(from + 0.01, to).toFloat(), onValueChangeFinished = { m.commit() })
    }
}

@Composable
private fun Switched(name: String, on: Boolean, set: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().clickable { set(!on) }, verticalAlignment = Alignment.CenterVertically) { Text(name, Modifier.weight(1f)); Switch(on, set) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choices(items: List<Pair<String, String>>, current: String, swatch: ((String) -> Color)? = null, columns: Int = 3, pick: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), maxItemsInEachRow = columns) {
        for ((id, name) in items) Row(
            Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).background(LocalBrand.current.back)
                .border(BorderStroke(2.5.dp, if (id == current) Ember else Color.Transparent), RoundedCornerShape(10.dp)).clickable { pick(id) }.semantics { selected = id == current }.padding(horizontal = 6.dp).testTag("choice-$id"),
            Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
        ) {
            if (swatch != null) Box(Modifier.size(16.dp).background(swatch(id), CircleShape))
            Text(name, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        repeat((columns - items.size % columns) % columns) { Spacer(Modifier.weight(1f)) }
    }
}

@Composable
private fun Dots(colors: List<String>, current: String?, label: String, pick: (String) -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    for (h in colors) Box(Modifier.size(48.dp).clip(CircleShape).clickable { pick(h) }.semantics { contentDescription = "$label $h"; selected = h == current }, Alignment.Center) {
        Box(Modifier.size(34.dp).background(Color(sg.com.tertiarycourses.lahlahvideo.render.color(h)), CircleShape).border(2.5.dp, if (h == current) Ember else LocalBrand.current.line, CircleShape))
    }
}

@Composable
private fun TextPanel(m: EditorModel) {
    val c = m.selected ?: return; val s = c.text ?: return
    var typed by remember(c.id) { mutableStateOf(s.content) }
    OutlinedTextField(typed, { v -> typed = v; m.change("text") { it.copy(text = it.text?.copy(content = v)) } }, Modifier.fillMaxWidth().testTag("text-field"), label = { Text("Your text") }, maxLines = 4)
    Choices(TEXT_PRESETS, s.preset) { id -> m.once { it.copy(text = textStyle(it.text?.content.orEmpty(), id)) } }
    Dots(listOf("#ffffff", "#111111", "#ffd400", "#e8743b", "#33f6ff", "#ff4f8b"), s.color, "Text colour") { h -> m.once { it.copy(text = it.text?.copy(color = h)) } }
    Text("Drag the text on the video to place it. Size is under Adjust.", color = LocalBrand.current.muted, style = MaterialTheme.typography.bodySmall)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Stickers(m: EditorModel, close: () -> Unit) = FlowRow {
    for (s in STICKERS) Box(Modifier.size(58.dp).clip(RoundedCornerShape(10.dp)).clickable {
        var id: String? = null
        m.edit { p -> p.addSticker(s, m.time).also { id = it.second.id }.first }
        m.selection = id; close()
    }, Alignment.Center) { Text(s, fontSize = 32.sp) }
}

@Composable
private fun TransitionPanel(m: EditorModel) {
    val c = m.selected ?: return
    Choices(TransitionType.entries.map { it.name to it.label }, c.transitionIn?.type?.name ?: "cut") { id -> m.edit { it.setTransition(c.id, TransitionType.valueOf(id), c.transitionIn?.duration ?: 0.5) } }
    c.transitionIn?.let { t -> Slide(m, "Length", t.duration, 0.1, 2.0, { "%.1f s".format(Locale.US, it) }) { v -> m.change("tlen") { it.copy(transitionIn = it.transitionIn?.copy(duration = v)) } } }
}

@Composable
private fun SpeedPanel(m: EditorModel) {
    val c = m.selected ?: return
    Slide(m, "Speed", c.speed, 0.25, 4.0, { "%.2f×".format(Locale.US, it) }) { v -> m.edit("speed-${c.id}") { it.setSpeed(c.id, v) } }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (v in listOf(0.5 to "0.5×", 1.0 to "1×", 1.5 to "1.5×", 2.0 to "2×", 4.0 to "4×")) Secondary(v.second, null, Modifier.weight(1f), c.speed == v.first) { m.edit { it.setSpeed(c.id, v.first) } } }
}

@Composable
private fun Fades(m: EditorModel) {
    val c = m.selected ?: return; val most = min(3.0, c.duration / 2)
    Slide(m, "Fade in", c.fadeIn, 0.0, most, { "%.1f s".format(Locale.US, it) }) { v -> m.change("fin") { it.copy(fadeIn = v) } }
    Slide(m, "Fade out", c.fadeOut, 0.0, most, { "%.1f s".format(Locale.US, it) }) { v -> m.change("fout") { it.copy(fadeOut = v) } }
}

@Composable
private fun AdjustPanel(m: EditorModel) {
    val c = m.selected ?: return; val t = c.transform; val a = c.adjust
    val pc = { v: Double -> "${Math.round(v * 100)}%" }; val n = { v: Double -> "${Math.round(v * 100)}" }
    Slide(m, "Size", t.scale, 0.1, 4.0, pc) { v -> m.change("scale") { it.copy(transform = it.transform.copy(scale = v), keyframes = null) } }
    Slide(m, "Rotate", t.rotation, -180.0, 180.0, { "${it.toInt()}°" }) { v -> m.change("rot") { it.copy(transform = it.transform.copy(rotation = v)) } }
    Slide(m, "Opacity", t.opacity, 0.0, 1.0, pc) { v -> m.change("op") { it.copy(transform = it.transform.copy(opacity = v)) } }
    if (c.type == ClipType.video || c.type == ClipType.image) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Secondary("Flip", Icons.Outlined.Flip, Modifier.weight(1f), t.flipH) { m.once { it.copy(transform = it.transform.copy(flipH = !it.transform.flipH)) } }
            Secondary("Zoom", Icons.Outlined.ZoomIn, Modifier.weight(1f), !c.keyframes.isNullOrEmpty()) { m.once { x -> val s = x.transform.scale; x.copy(keyframes = if (!x.keyframes.isNullOrEmpty()) null else listOf(Keyframe(0.0, scale = s), Keyframe(x.duration, scale = s * 1.2))) } }
            Secondary("Fill", Icons.Outlined.OpenInFull, Modifier.weight(1f)) {
                val md = m.project.mediaOf(c); val w = md?.width ?: 0.0; val h = md?.height ?: 0.0
                if (w > 0 && h > 0) { val r = w / h; val k = m.project.aspect.w.toDouble() / m.project.aspect.h; m.once { it.copy(transform = it.transform.copy(x = 0.0, y = 0.0, scale = round3(max(r / k, k / r))), keyframes = null) } }
            }
        }
        fun set(key: String, f: (Adjust) -> Adjust) = m.change(key) { it.copy(adjust = f(it.adjust)) }
        Slide(m, "Brightness", a.brightness, -1.0, 1.0, n) { v -> set("br") { it.copy(brightness = v) } }
        Slide(m, "Contrast", a.contrast, 0.0, 2.0, pc) { v -> set("co") { it.copy(contrast = v) } }
        Slide(m, "Colour", a.saturation, 0.0, 3.0, pc) { v -> set("sa") { it.copy(saturation = v) } }
        Slide(m, "Warmth", a.temperature, -1.0, 1.0, n) { v -> set("te") { it.copy(temperature = v) } }
        Slide(m, "Dark edges", a.vignette, 0.0, 1.0, pc) { v -> set("vi") { it.copy(vignette = v) } }
        Slide(m, "Blur", a.blur ?: 0.0, 0.0, 1.0, pc) { v -> set("bl") { it.copy(blur = v) } }
    }
    Fades(m)
}

@Composable
private fun CanvasPanel(m: EditorModel) {
    val bg = m.project.background
    Choices(Aspect.entries.map { it.id to "${it.id}  ${it.hint}" }, m.project.aspect.id, columns = 1) { id -> m.edit { it.copy(aspect = Aspect.entries.first { a -> a.id == id }) } }
    Text("Behind clips that do not fill the screen", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
    Secondary("Blurred copy", null, on = bg.type == "blur") { m.edit { it.copy(background = Background("blur", bg.color)) } }
    Dots(listOf("#000000", "#ffffff", "#e8743b", "#28507a", "#1b8a7a"), if (bg.type == "blur") null else bg.color, "Background colour") { h -> m.edit { it.copy(background = Background("color", h)) } }
    Switched("Lower music under voice-over", m.project.ducking) { v -> m.edit { it.copy(ducking = v) } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExportPanel(m: EditorModel, app: AppModel, exporting: (Boolean) -> Unit) {
    val context = LocalContext.current; val view = LocalView.current; val scope = rememberCoroutineScope(); val b = LocalBrand.current
    var short by remember { mutableIntStateOf(1080) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var file by remember { mutableStateOf<File?>(null) }
    var saved by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    DisposableEffect(Unit) { onDispose { job?.cancel(); view.keepScreenOn = false } }
    SideEffect { view.keepScreenOn = progress != null }

    fun save(f: File) { scope.launch { try { withContext(Dispatchers.IO) { saveToGallery(context, f) }; saved = true; error = null } catch (e: Exception) { error = "Could not save to your gallery. ${e.message.orEmpty()}" } } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) file?.let(::save) else error = "Allow storage in Settings, or use Share." }

    val done = file; val now = progress
    if (done != null) {
        Row(Modifier.testTag("export-done"), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Icon(Icons.Outlined.CheckCircle, null, tint = b.emberInk); Text("Your video is ready", fontWeight = FontWeight.Bold) }
        Button({
            if (Build.VERSION.SDK_INT < 29 && context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) ask.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) else save(done)
        }, Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("save-gallery"), enabled = !saved, shape = RoundedCornerShape(14.dp)) { Text(if (saved) "Saved to your gallery" else "Save to gallery", fontWeight = FontWeight.Bold) }
        Secondary("Share to TikTok, YouTube, Instagram and more", Icons.Outlined.Share, Modifier.fillMaxWidth()) { share(context, done, "video/mp4", "Share video") }
        TextButton({ file = null; saved = false }) { Text("Export again", color = b.emberInk) }
    } else if (now != null) {
        Text("Making your video, ${(now * 100).toInt()}%")
        LinearProgressIndicator({ now }, Modifier.fillMaxWidth())
        Text("Keep LahLah Video open until it finishes.", color = b.muted, style = MaterialTheme.typography.bodySmall)
        Secondary("Cancel", null) { job?.cancel() }
    } else {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf(720 to "720p", 1080 to "1080p", 2160 to "4K").forEachIndexed { i, (v, name) -> SegmentedButton(short == v, { short = v }, SegmentedButtonDefaults.itemShape(i, 3), Modifier.testTag("size-$v")) { Text(name) } }
        }
        val (w, h) = outputSize(m.project.aspect, short)
        Text("$w × $h, ${m.project.fps.let { if (it % 1 == 0.0) it.toInt().toString() else "%.2f".format(Locale.US, it) }} frames a second, ${clock(m.duration)} long", color = b.muted, style = MaterialTheme.typography.bodyMedium)
        Button({
            error = null; progress = 0f; exporting(true)
            val p = m.project
            job = scope.launch {
                try {
                    val dir = File(context.cacheDir, "exports").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
                    val out = File(dir, p.name.replace(Regex("[/\\\\:*?\"<>|]"), "-").trim().ifEmpty { "Video" } + ".mp4")
                    withContext(Dispatchers.Default) {
                        m.preview.rest()
                        val me = coroutineContext[Job]!!
                        Exporter(context, app.files).export(p, short, out, { !me.isActive }) { progress = it }
                    }
                    file = out
                } catch (_: CancellationException) {} catch (e: Exception) { error = e.message ?: "Export stopped." } finally { progress = null; exporting(false); m.preview.redraw() }
            }
        }, Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("start-export"), shape = RoundedCornerShape(14.dp)) { Text("Export video", fontWeight = FontWeight.Bold) }
    }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
}

private fun saveToGallery(c: Context, f: File) {
    val v = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, f.name); put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
        if (Build.VERSION.SDK_INT >= 29) { put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/LahLah Video"); put(MediaStore.Video.Media.IS_PENDING, 1) }
    }
    val r = c.contentResolver
    val u: Uri = r.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v) ?: throw LahLahException("The gallery did not accept the video.")
    try {
        r.openOutputStream(u)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
        if (Build.VERSION.SDK_INT >= 29) r.update(u, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
    } catch (e: Exception) { r.delete(u, null, null); throw e }
}
