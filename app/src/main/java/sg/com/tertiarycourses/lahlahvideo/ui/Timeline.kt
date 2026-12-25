package sg.com.tertiarycourses.lahlahvideo.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CompareArrows
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sg.com.tertiarycourses.lahlahvideo.core.*
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The playhead stays in the middle and the clips slide under it, so a thumb can scrub anywhere. */
@Composable
fun Timeline(m: EditorModel, modifier: Modifier) {
    val b = LocalBrand.current; val density = LocalDensity.current
    val time by m.preview.time.collectAsState()
    var perSecond by remember { mutableFloatStateOf(with(density) { 60.dp.toPx() }) }
    var moving by remember { mutableStateOf<Pair<String, Float>?>(null) }
    val p = m.project
    val lanes = p.tracks.filter { t -> t.type == TrackType.main || p.clips.any { it.trackId == t.id } }

    BoxWithConstraints(
        modifier.background(b.back).clipToBounds().testTag("timeline")
            .pointerInput(Unit) {
                // Two fingers zoom.
                awaitEachGesture {
                    awaitFirstDown(false, PointerEventPass.Initial)
                    do {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        if (e.changes.count { it.pressed } >= 2) { perSecond = (perSecond * e.calculateZoom()).coerceIn(12.dp.toPx(), 300.dp.toPx()); e.changes.forEach { it.consume() } }
                    } while (e.changes.any { it.pressed })
                }
            }
            .pointerInput(Unit) { detectTapGestures { m.selection = null } }
            .pointerInput(Unit) {
                var from = 0.0; var dx = 0f
                detectHorizontalDragGestures({ from = m.time; dx = 0f; m.preview.pause() }) { ch, d -> ch.consume(); dx += d; m.preview.seek(from - dx / perSecond) }
            },
    ) {
        val width = constraints.maxWidth
        val origin = width / 2f - (time * perSecond).toFloat()
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 8.dp), Arrangement.spacedBy(5.dp)) {
            Ruler(origin, perSecond)
            for (t in lanes) {
                val h = if (t.type == TrackType.main) 58.dp else 34.dp
                Box(Modifier.fillMaxWidth().height(h)) {
                    for (c in p.clipsOn(t.id)) {
                        if (origin + c.end * perSecond < -100 || origin + c.start * perSecond > width + 100) continue
                        key(c.id) {
                            val shift = moving?.takeIf { it.first == c.id }?.second
                            Block(m, c, t, h, perSecond, { moving = it },
                                Modifier.zIndex(if (shift != null) 2f else if (m.selection == c.id) 1f else 0f).offset { IntOffset((origin + c.start * perSecond + (shift ?: 0f)).roundToInt(), 0) })
                        }
                    }
                }
            }
        }
        Box(Modifier.align(Alignment.TopCenter).fillMaxHeight().padding(vertical = 2.dp).width(3.dp).background(Ember, CircleShape))
    }
}

@Composable
private fun Ruler(origin: Float, perSecond: Float) {
    val measure = rememberTextMeasurer(); val style = TextStyle(LocalBrand.current.muted, 10.sp)
    Canvas(Modifier.fillMaxWidth().height(20.dp)) {
        val step = listOf(0.5, 1.0, 2.0, 5.0, 10.0, 30.0, 60.0).firstOrNull { it * perSecond >= 56.dp.toPx() } ?: 60.0
        var t = max(0.0, floor(-origin / perSecond / step) * step)
        while (origin + t * perSecond < size.width) {
            val l = measure.measure(clock(t, step < 1), style)
            val x = origin + (t * perSecond).toFloat() - l.size.width / 2
            if (x < size.width) drawText(l, topLeft = androidx.compose.ui.geometry.Offset(x, 3.dp.toPx()))
            t += step
        }
    }
}

@Composable
private fun Block(m: EditorModel, c: Clip, t: Track, h: Dp, perSecond: Float, moving: (Pair<String, Float>?) -> Unit, modifier: Modifier) {
    val b = LocalBrand.current; val density = LocalDensity.current; val haptic = LocalHapticFeedback.current
    val on = m.selection == c.id
    val w = with(density) { max(6.dp.toPx(), (c.duration * perSecond).toFloat() - 1).toDp() }
    val scale by rememberUpdatedState(perSecond)
    val shape = RoundedCornerShape(7.dp)
    val name = when (c.type) {
        ClipType.text -> c.text?.content?.replace("\n", " ") ?: "Text"
        ClipType.sticker -> c.sticker ?: "Sticker"
        else -> c.label ?: m.project.mediaOf(c)?.name ?: "Missing clip"
    }
    val tint = when (c.type) { ClipType.text -> b.text; ClipType.sticker -> b.sticker; ClipType.audio -> b.audio; else -> b.video }
    Box(
        // Not requiredWidth: that centres a clip wider than the screen, which draws it away from its start.
        modifier.wrapContentWidth(Alignment.Start, unbounded = true).width(w).height(h).clip(shape).background(tint)
            .pointerInput(c.id) { detectTapGestures { m.selection = if (m.selection == c.id) null else c.id } }
            .pointerInput(c.id) {
                var dx = 0f
                detectDragGesturesAfterLongPress(
                    { dx = 0f; m.preview.pause(); m.selection = c.id; haptic.performHapticFeedback(HapticFeedbackType.LongPress); moving(c.id to 0f) },
                    { m.project.clip(c.id)?.let { now -> m.edit { it.move(c.id, now.start + dx / scale) } }; moving(null) }, { moving(null) },
                ) { ch, d -> ch.consume(); dx += d.x; moving(c.id to dx) }
            }
            .testTag("clip-${c.type}")
            .clearAndSetSemantics { contentDescription = "$name, ${clock(c.duration, true)} long, at ${clock(c.start, true)}"; selected = on; onClick { m.selection = c.id; true } },
        Alignment.CenterStart,
    ) {
        val media = m.project.mediaOf(c)
        if (media != null && (c.type == ClipType.video || c.type == ClipType.image)) FilmStrip(m, media, c, w, h)
        else Text(name, Modifier.padding(horizontal = 8.dp), color = b.ink, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (t.type == TrackType.main && c.transitionIn != null) Icon(Icons.AutoMirrored.Outlined.CompareArrows, null, Modifier.padding(3.dp).size(18.dp).background(Ember, CircleShape).padding(3.dp), tint = OnEmber)
        if (on) {
            Box(Modifier.matchParentSize().border(2.5.dp, Ember, shape))
            Handle(m, c, Edge.START, scale, Modifier.align(Alignment.CenterStart)); Handle(m, c, Edge.END, scale, Modifier.align(Alignment.CenterEnd))
        }
    }
}

@Composable
private fun Handle(m: EditorModel, c: Clip, edge: Edge, perSecond: Float, modifier: Modifier) {
    val scale by rememberUpdatedState(perSecond)
    Box(modifier.width(18.dp).fillMaxHeight().background(Ember).pointerInput(c.id, edge) {
        // The start handle moves with the clip's own edge, so only the part it has not followed yet counts.
        detectHorizontalDragGestures({ m.preview.pause() }, { m.commit() }, { m.commit() }) { ch, d -> ch.consume(); m.edit("trim-${c.id}") { it.trim(c.id, edge, (d / scale).toDouble()) } }
    }, Alignment.Center) { Box(Modifier.size(2.dp, 14.dp).background(OnEmber)) }
}

@Composable
private fun FilmStrip(m: EditorModel, media: MediaItem, c: Clip, w: Dp, h: Dp) {
    val tile = h * ((media.width ?: 1.0) / max(1.0, media.height ?: 1.0)).coerceIn(0.56, 1.8).toFloat()
    val tiles = max(1, ceil(w / tile).toInt()); val count = if (media.kind == MediaKind.image) 1 else min(8, tiles)
    var frames by remember { mutableStateOf<List<Bitmap>>(emptyList()) }
    LaunchedEffect(media.id, count, c.inPoint.toInt()) {
        frames = withContext(Dispatchers.IO) { (0 until count).mapNotNull { m.files.thumbnail(media, c.inPoint + c.duration * c.speed * (it + 0.5) / count, 160) } }
    }
    if (frames.isNotEmpty()) Row(Modifier.requiredWidth(w).fillMaxHeight()) {
        repeat(min(tiles, 60)) { i -> Image(frames[min(frames.size - 1, i * frames.size / tiles)].asImageBitmap(), null, Modifier.requiredWidth(tile).fillMaxHeight(), contentScale = ContentScale.Crop) }
    }
}
