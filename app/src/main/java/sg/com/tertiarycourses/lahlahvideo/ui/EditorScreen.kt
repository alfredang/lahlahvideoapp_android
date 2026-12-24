package sg.com.tertiarycourses.lahlahvideo.ui

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sg.com.tertiarycourses.lahlahvideo.AppModel
import sg.com.tertiarycourses.lahlahvideo.core.*
import sg.com.tertiarycourses.lahlahvideo.render.Demo

enum class Panel(val title: String) { TEXT("Text"), STICKERS("Stickers"), LOOKS("Looks"), TRANSITION("Transition"), ADJUST("Adjust"), SPEED("Speed"), VOLUME("Volume"), CANVAS("Video shape"), EXPORT("Export") }

@Composable
fun EditorScreen(m: EditorModel, app: AppModel) {
    val b = LocalBrand.current
    var panel by remember { mutableStateOf<Panel?>(null) }
    var overlay by remember { mutableStateOf(false) }
    val problem by m.preview.problem.collectAsState()
    LaunchedEffect(problem) { problem?.let { m.message = it; m.preview.problem.value = null } }

    suspend fun load(uris: List<android.net.Uri>) = try { app.load(uris) { m.busy = it } } finally { m.busy = null }
    var picked by remember { mutableStateOf<List<android.net.Uri>>(emptyList()) }
    var swap by remember { mutableStateOf(false) }
    LaunchedEffect(picked) {
        if (picked.isEmpty()) return@LaunchedEffect
        val media = load(picked)
        if (media.isEmpty()) m.message = "Those items could not be opened." else if (swap) m.replace(media[0]) else m.add(media, overlay)
        picked = emptyList()
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { swap = false; picked = it }
    val one = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> swap = true; picked = listOfNotNull(u) }
    val sound = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> swap = false; overlay = false; picked = listOfNotNull(u) }
    val srt = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) app.work("Reading captions") {
            val caps = withContext(Dispatchers.IO) { app.getApplication<android.app.Application>().contentResolver.openInputStream(u)?.use { Srt.parse(it.readBytes().toString(Charsets.UTF_8)) } }.orEmpty()
            if (caps.isEmpty()) throw LahLahException("That file has no captions LahLah Video can read. Choose an .srt file.")
            m.edit { caps.fold(it) { p, c -> p.addCaption(c.start, c.end, c.text) } }
        }
    }
    val media = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
    BackHandler { app.close() }

    val header = @Composable {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ app.close() }, Modifier.testTag("back")) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back to your videos") }
            Text(m.project.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton({ m.undo() }, Modifier.testTag("undo"), enabled = m.canUndo) { Icon(Icons.AutoMirrored.Outlined.Undo, "Undo") }
            IconButton({ m.redo() }, enabled = m.canRedo) { Icon(Icons.AutoMirrored.Outlined.Redo, "Redo") }
            Button({ m.preview.pause(); panel = Panel.EXPORT }, Modifier.padding(end = 6.dp).testTag("export"), enabled = m.project.clips.isNotEmpty()) { Text("Export", fontWeight = FontWeight.Bold) }
        }
    }
    val below = @Composable { mod: Modifier ->
        Column(mod) {
            Transport(m) { panel = Panel.CANVAS }
            Timeline(m, Modifier.fillMaxWidth().weight(1f))
            HorizontalDivider(color = b.line)
            Tools(m, { panel = it }, { overlay = false; pick.launch(media) }, { overlay = true; pick.launch(media) }, { one.launch(media) }, { sound.launch(arrayOf("audio/*")) }, { srt.launch(arrayOf("*/*")) }) {
                app.work("Adding the loop") { m.add(listOf(withContext(Dispatchers.IO) { Demo.music(m.files) })) }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(b.back).safeDrawingPadding()) {
        // On its side, the picture goes left and the timeline right, so neither is squeezed.
        if (maxWidth > maxHeight && maxHeight < 520.dp) Column { header(); Row(Modifier.weight(1f)) { Picture(m, Modifier.weight(0.8f).fillMaxHeight()); below(Modifier.weight(1.2f).fillMaxHeight()) } }
        else { val low = (maxHeight * 0.42f).coerceIn(300.dp, 420.dp); Column { header(); Picture(m, Modifier.weight(1f).fillMaxWidth()); below(Modifier.height(low)) } }
    }
    panel?.let { PanelSheet(it, m, app) { m.commit(); panel = null } }
}

@Composable
private fun Picture(m: EditorModel, modifier: Modifier) {
    val a = m.project.aspect
    BoxWithConstraints(modifier.padding(horizontal = 10.dp), Alignment.Center) {
        val s = minOf(maxWidth / a.w, maxHeight / a.h)
        Box(
            Modifier.size(s * a.w, s * a.h).background(Color.Black).testTag("preview").semantics { contentDescription = "Video preview" }
                .pointerInput(Unit) { detectTapGestures { if (m.preview.playing.value) m.preview.pause() else m.preview.play() } }
                .pointerInput(Unit) {
                    var from: Transform? = null; var dx = 0f; var dy = 0f
                    detectDragGestures({ dx = 0f; dy = 0f; from = m.selected?.takeIf { it.type != ClipType.audio && it.keyframes.isNullOrEmpty() }?.transform; if (from != null) m.preview.pause() }, { from = null; m.commit() }, { from = null; m.commit() }) { ch, d ->
                        ch.consume(); dx += d.x; dy += d.y
                        from?.let { f -> m.change("place") { it.copy(transform = it.transform.copy(x = round3((f.x + dx / size.width).coerceIn(-1.0, 1.0)), y = round3((f.y + dy / size.height).coerceIn(-1.0, 1.0)))) } }
                    }
                },
            Alignment.Center,
        ) {
            AndroidView({ c ->
                SurfaceView(c).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(h: SurfaceHolder) = Unit
                        override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, ht: Int) = m.preview.setSurface(h.surface)
                        override fun surfaceDestroyed(h: SurfaceHolder) = m.preview.setSurface(null)
                    })
                }
            }, Modifier.fillMaxSize())
            if (m.project.clips.isEmpty()) Text("Add a clip to begin", color = Color.White.copy(alpha = 0.75f))
        }
        if (m.missing > 0) Text("${m.missing} clip${if (m.missing == 1) "" else "s"} not on this device. Select one, then Replace.", Modifier.align(Alignment.TopCenter).background(LocalBrand.current.panel, RoundedCornerShape(50)).padding(10.dp, 8.dp), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Transport(m: EditorModel, shape: () -> Unit) {
    val t by m.preview.time.collectAsState(); val on by m.preview.playing.collectAsState()
    Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("${clock(t, true)} / ${clock(m.duration, true)}", Modifier.weight(1f), color = LocalBrand.current.muted, style = MaterialTheme.typography.bodySmall)
        IconButton({ if (on) m.preview.pause() else m.preview.play() }, Modifier.testTag("play")) { Icon(if (on) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (on) "Pause" else "Play", Modifier.size(32.dp)) }
        Box(Modifier.weight(1f), Alignment.CenterEnd) { IconButton(shape) { Icon(Icons.Outlined.AspectRatio, "Video shape and background") } }
    }
}

@Composable
private fun Tools(m: EditorModel, open: (Panel) -> Unit, add: () -> Unit, overlay: () -> Unit, replace: () -> Unit, sound: () -> Unit, captions: () -> Unit, loop: () -> Unit) {
    val b = LocalBrand.current; val c = m.selected
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().background(b.panel).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp).height(68.dp), verticalAlignment = Alignment.CenterVertically) {
        if (c != null) {
            val picture = c.type == ClipType.video || c.type == ClipType.image; val timed = c.type == ClipType.video || c.type == ClipType.audio
            Tool("Split", Icons.Outlined.ContentCut) { m.split() }
            Tool("Delete", Icons.Outlined.Delete) { m.delete() }
            if (c.type == ClipType.text) Tool("Edit text", Icons.Outlined.Edit) { open(Panel.TEXT) }
            if (m.project.trackOf(c)?.type == TrackType.main && m.project.mainClips.first().id != c.id) Tool("Transition", Icons.AutoMirrored.Outlined.CompareArrows) { open(Panel.TRANSITION) }
            if (picture) Tool("Looks", Icons.Outlined.AutoFixHigh) { open(Panel.LOOKS) }
            if (c.type != ClipType.audio) Tool("Adjust", Icons.Outlined.Tune) { open(Panel.ADJUST) }
            if (timed) { Tool("Speed", Icons.Outlined.Speed) { open(Panel.SPEED) }; Tool("Volume", Icons.AutoMirrored.Outlined.VolumeUp) { open(Panel.VOLUME) } }
            Tool("Duplicate", Icons.Outlined.ContentCopy) { m.duplicate() }
            if (picture) Tool("Replace", Icons.Outlined.Cached, replace)
        } else {
            Tool("Add clips", Icons.Outlined.AddPhotoAlternate, add)
            Tool("Split", Icons.Outlined.ContentCut) { m.split() }
            Tool("Text", Icons.Outlined.TextFields) {
                var id: String? = null
                m.edit { p -> p.addText("Your text", m.time, y = -0.25).also { id = it.second.id }.first }
                m.selection = id; open(Panel.TEXT)
            }
            Tool("Stickers", Icons.Outlined.EmojiEmotions) { open(Panel.STICKERS) }
            Box {
                Tool("Sound", Icons.Outlined.MusicNote) { menu = true }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Choose a sound file") }, { menu = false; sound() }, leadingIcon = { Icon(Icons.Outlined.FolderOpen, null) })
                    DropdownMenuItem({ Text("Add the lo-fi loop") }, { menu = false; loop() }, leadingIcon = { Icon(Icons.Outlined.MusicNote, null) })
                }
            }
            Tool("Overlay", Icons.Outlined.PictureInPicture, overlay)
            Tool("Captions", Icons.Outlined.ClosedCaption, captions)
            Tool("Shape", Icons.Outlined.AspectRatio) { open(Panel.CANVAS) }
        }
    }
}

@Composable
private fun Tool(name: String, icon: ImageVector, click: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = click).widthIn(min = 66.dp).height(60.dp).padding(horizontal = 4.dp).testTag("tool-$name"), Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(23.dp)); Text(name, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}
