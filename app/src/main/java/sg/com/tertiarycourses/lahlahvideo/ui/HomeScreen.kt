package sg.com.tertiarycourses.lahlahvideo.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddBox
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sg.com.tertiarycourses.lahlahvideo.AppModel
import sg.com.tertiarycourses.lahlahvideo.BuildConfig
import sg.com.tertiarycourses.lahlahvideo.core.*
import java.io.File

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun AppRoot(app: AppModel) {
    Box(Modifier.fillMaxSize().background(LocalBrand.current.back).semantics { testTagsAsResourceId = true }) {
        val e = app.editor
        if (e == null) HomeScreen(app) else key(e) { EditorScreen(e, app) }
        (app.busy ?: e?.busy)?.let { Busy(it) }
        Message(app.message) { app.message = null }
        if (e != null) Message(e.message) { e.message = null }
    }
}

@Composable
private fun Message(text: String?, close: () -> Unit) {
    if (text != null) AlertDialog(onDismissRequest = close, confirmButton = { TextButton(close) { Text("OK") } }, title = { Text("LahLah Video") }, text = { Text(text) })
}

@Composable
private fun Busy(text: String) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)).clickable(enabled = false) {}, Alignment.Center) {
        Column(Modifier.background(LocalBrand.current.panel, RoundedCornerShape(16.dp)).padding(24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) { CircularProgressIndicator(); Text(text) }
    }
}

fun share(c: Context, f: File, type: String, title: String) {
    val u = FileProvider.getUriForFile(c, "${c.packageName}.files", f)
    c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = android.content.ClipData.newRawUri(null, u) }, title))
}

/** The bottom navigation: make a video, find one you made, change settings. */
enum class HomeTab(val title: String, val heading: String, val icon: ImageVector) {
    CREATE("Create", "LahLah Video", Icons.Filled.AddBox), VIDEOS("Videos", "Videos", Icons.Filled.VideoLibrary), SETTINGS("Settings", "Settings", Icons.Filled.Settings)
}
private const val RECENT = 4

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreen(app: AppModel) {
    val b = LocalBrand.current
    var openMenu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Project?>(null) }
    var deleting by remember { mutableStateOf<Project?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { if (it.isNotEmpty()) app.create(it) }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> u?.let { app.open(it) } }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u -> u?.let { app.open(it, folder = true) } }

    BackHandler(app.tab != HomeTab.CREATE) { app.tab = HomeTab.CREATE }

    Scaffold(containerColor = b.back, topBar = {
        LargeTopAppBar(title = { Text(app.tab.heading, fontWeight = FontWeight.Bold) }, colors = TopAppBarDefaults.topAppBarColors(containerColor = b.back))
    }, bottomBar = {
        NavigationBar(containerColor = b.panel) {
            for (t in HomeTab.entries) NavigationBarItem(app.tab == t, { app.tab = t }, { Icon(t.icon, null) }, Modifier.testTag("tab-${t.title}"), label = { Text(t.title) },
                colors = NavigationBarItemDefaults.colors(selectedTextColor = b.emberInk))
        }
    }) { pad ->
        if (app.tab == HomeTab.SETTINGS) { Settings(app, Modifier.padding(pad)); return@Scaffold }
        LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            if (app.tab == HomeTab.CREATE) item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.background(b.panel, RoundedCornerShape(16.dp)).padding(18.dp), Arrangement.spacedBy(12.dp)) {
                    Text("Cut your clips into a video", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("Pick videos and photos. They land on the timeline in order, ready to trim.", color = b.muted)
                    Button({ pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }, Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("new-video"), shape = RoundedCornerShape(14.dp)) {
                        Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(8.dp)); Text("New video", fontWeight = FontWeight.Bold)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.weight(1f)) {
                            Secondary("Open file", Icons.Outlined.FolderOpen, Modifier.fillMaxWidth().testTag("open-file")) { openMenu = true }
                            DropdownMenu(openMenu, { openMenu = false }) {
                                DropdownMenuItem({ Text("Project or lahlah-edit.json") }, { openMenu = false; file.launch(arrayOf("*/*")) })
                                DropdownMenuItem({ Text("Folder with its clips") }, { openMenu = false; folder.launch(null) })
                            }
                        }
                        Secondary("Try the demo", Icons.Outlined.PlayCircle, Modifier.weight(1f).testTag("demo")) { app.demo() }
                    }
                    Text("Open file reads a LahLah Video project, or a lahlah-edit.json from Claude. If its clips sit beside it, choose the folder.", style = MaterialTheme.typography.bodySmall, color = b.muted)
                }
            }
            if (app.tab == HomeTab.VIDEOS && app.projects.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(top = 60.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.VideoLibrary, null, Modifier.size(48.dp), tint = b.muted)
                    Text("No videos yet", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("Videos you make are kept here.", color = b.muted)
                    Button({ app.tab = HomeTab.CREATE }, shape = RoundedCornerShape(14.dp)) { Text("Make a video", fontWeight = FontWeight.Bold) }
                }
            }
            if (app.tab == HomeTab.CREATE && app.projects.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.padding(top = 6.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Your videos", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (app.projects.size > RECENT) TextButton({ app.tab = HomeTab.VIDEOS }) { Text("See all", color = b.emberInk) }
                }
            }
            items(if (app.tab == HomeTab.VIDEOS) app.projects else app.projects.take(RECENT), key = { it.id }) { p -> Card(app, p, { renaming = p }, { deleting = p }) }
        }
    }

    renaming?.let { p ->
        var name by remember(p.id) { mutableStateOf(p.name) }
        AlertDialog({ renaming = null }, { TextButton({ app.rename(p, name); renaming = null }, enabled = name.isNotBlank()) { Text("Rename") } }, dismissButton = { TextButton({ renaming = null }) { Text("Cancel") } },
            title = { Text("Rename video") }, text = { OutlinedTextField(name, { name = it }, singleLine = true) })
    }
    deleting?.let { p ->
        AlertDialog({ deleting = null }, { TextButton({ app.delete(p); deleting = null }) { Text("Delete", color = MaterialTheme.colorScheme.error) } }, dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } },
            title = { Text("Delete “${p.name}”?") }, text = { Text("The project and its copied clips are removed from this app. Videos you saved to your gallery stay there.") })
    }
}

@Composable
fun Secondary(text: String, icon: ImageVector?, modifier: Modifier = Modifier, on: Boolean = false, click: () -> Unit) {
    FilledTonalButton(click, modifier.heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 12.dp),
        border = if (on) androidx.compose.foundation.BorderStroke(2.dp, Ember) else null,
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = LocalBrand.current.back, contentColor = LocalBrand.current.ink)) {
        if (icon != null) { Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp)) }
        Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Card(app: AppModel, p: Project, rename: () -> Unit, delete: () -> Unit) {
    val b = LocalBrand.current; val c = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val cover by produceState<Bitmap?>(null, p.updatedAt) {
        value = withContext(Dispatchers.IO) { p.mainClips.firstOrNull()?.let { clip -> p.mediaOf(clip)?.let { app.files.thumbnail(it, clip.inPoint + 0.1, 400) } } }
    }
    Column(Modifier.clip(RoundedCornerShape(12.dp)).combinedClickable(onLongClick = { menu = true }, onLongClickLabel = "More") { app.edit(p) }) {
        Box(Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black), Alignment.Center) {
            cover?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } ?: Icon(Icons.Outlined.Movie, null, tint = Color.White.copy(alpha = 0.5f))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                Text("${clock(p.totalDuration)} · ${p.aspect.id}", color = b.muted, style = MaterialTheme.typography.bodySmall)
            }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, "More for ${p.name}") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Rename") }, { menu = false; rename() }, leadingIcon = { Icon(Icons.Outlined.Edit, null) })
                    DropdownMenuItem({ Text("Duplicate") }, { menu = false; app.copy(p) }, leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) })
                    DropdownMenuItem({ Text("Share project file") }, { menu = false; share(c, app.files.projectFile(p.id), "application/octet-stream", "Share project file") }, leadingIcon = { Icon(Icons.Outlined.Share, null) })
                    DropdownMenuItem({ Text("Delete") }, { menu = false; delete() }, leadingIcon = { Icon(Icons.Outlined.Delete, null) })
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Settings(app: AppModel, modifier: Modifier) {
    val b = LocalBrand.current
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(20.dp)) {
        Section("Theme") {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                Appearance.entries.forEachIndexed { i, a ->
                    SegmentedButton(app.appearance == a, { app.choose(a) }, SegmentedButtonDefaults.itemShape(i, Appearance.entries.size), Modifier.testTag("theme-${a.title}")) { Text(a.title, maxLines = 1) }
                }
            }
            if (app.appearance == Appearance.SYSTEM) Text("Follows the light or dark setting of this device.", color = b.muted, style = MaterialTheme.typography.bodySmall)
        }
        Section("With LahLah Video for Mac and Windows") {
            Text("Projects use the same file format. Share a project file from its menu, open it on the other device, then use Replace to point each clip at its video.")
            WebLink("Get the desktop app", "https://github.com/alfredang/LahLahVideo")
        }
        Section("About") {
            Text("Version ${BuildConfig.VERSION_NAME}")
            Text("Your clips stay on this device. LahLah Video has no account and collects no data.")
            WebLink("Privacy policy", "https://www.tertiaryinfotech.com/privacy")
            WebLink("Terms", "https://www.tertiaryinfotech.com/terms")
            Text("Made by Tertiary Infotech Academy Pte Ltd, Singapore.", color = b.muted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.padding(horizontal = 4.dp), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
        Column(Modifier.fillMaxWidth().background(LocalBrand.current.panel, RoundedCornerShape(16.dp)).padding(18.dp), Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun WebLink(name: String, url: String) {
    val web = LocalUriHandler.current
    Text(name, Modifier.fillMaxWidth().clickable { web.openUri(url) }.padding(vertical = 12.dp), color = LocalBrand.current.emberInk, fontWeight = FontWeight.SemiBold)
}
