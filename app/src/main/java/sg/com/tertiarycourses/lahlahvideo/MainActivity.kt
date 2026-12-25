package sg.com.tertiarycourses.lahlahvideo

import android.app.Application
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sg.com.tertiarycourses.lahlahvideo.core.*
import sg.com.tertiarycourses.lahlahvideo.render.Demo
import sg.com.tertiarycourses.lahlahvideo.render.MediaFiles
import sg.com.tertiarycourses.lahlahvideo.render.Preview
import sg.com.tertiarycourses.lahlahvideo.ui.*
import java.text.DateFormat
import java.util.Date

/** The list of videos, and the one that is open. Survives turning the phone. */
class AppModel(app: Application) : AndroidViewModel(app) {
    val files = MediaFiles(app)
    val preview by lazy { Preview(app, files) }
    var projects by mutableStateOf<List<Project>>(emptyList()); private set
    var editor by mutableStateOf<EditorModel?>(null); private set
    var busy by mutableStateOf<String?>(null)
    var message by mutableStateOf<String?>(null)

    var tab by mutableStateOf(HomeTab.CREATE)

    private val settings = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    var appearance by mutableStateOf(Appearance.of(settings.getString("appearance", null))); private set

    init { reload(); tellSystem() }

    fun choose(a: Appearance) { appearance = a; settings.edit().putString("appearance", a.name).apply(); tellSystem() }

    /** Android 12 and later: the launch screen follows the chosen theme too. AUTO here means "follow the device". */
    private fun tellSystem() {
        if (Build.VERSION.SDK_INT < 31) return
        getApplication<Application>().getSystemService(UiModeManager::class.java).setApplicationNightMode(
            when (appearance) { Appearance.LIGHT -> UiModeManager.MODE_NIGHT_NO; Appearance.DARK -> UiModeManager.MODE_NIGHT_YES; Appearance.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO })
    }

    fun reload() { viewModelScope.launch { projects = withContext(Dispatchers.IO) { files.list() } } }
    fun edit(p: Project) { editor = EditorModel(p, files, preview, viewModelScope) }
    fun close() { editor?.close(); editor = null; reload() }

    fun work(label: String, job: suspend () -> Unit) {
        viewModelScope.launch {
            busy = label
            try { job() } catch (e: Exception) { message = e.message ?: "Something went wrong." } finally { busy = null }
        }
    }

    fun demo() = work("Making the demo") { edit(withContext(Dispatchers.IO) { Demo.project(files).also(files::save) }) }

    suspend fun load(uris: List<Uri>, label: (String) -> Unit): List<MediaItem> = withContext(Dispatchers.IO) {
        uris.mapIndexedNotNull { i, u ->
            withContext(Dispatchers.Main) { label("Adding ${i + 1} of ${uris.size}") }
            runCatching { files.import(u) }.getOrNull()
        }
    }

    fun create(uris: List<Uri>) = work("Adding clips") {
        val media = load(uris) { busy = it }
        if (media.isEmpty()) throw LahLahException("Those items could not be opened.")
        edit(Project.new("Video ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date())}"))
        editor?.add(media)
        editor?.save()
    }

    fun open(uri: Uri, folder: Boolean = false) = work("Opening") {
        val p = withContext(Dispatchers.IO) {
            val i = Importer(getApplication(), files) { s -> viewModelScope.launch { busy = s } }
            (if (folder) i.openFolder(uri) else i.open(uri)).also(files::save)
        }
        editor?.close()
        edit(p)
    }

    fun rename(p: Project, name: String) = change { files.save(p.copy(name = name.trim(), updatedAt = now())) }
    fun copy(p: Project) = change { files.save(p.copy(id = uid("prj"), name = p.name + " copy", updatedAt = now())) }
    fun delete(p: Project) = change { files.delete(p) }
    private fun change(f: () -> Unit) { viewModelScope.launch { try { withContext(Dispatchers.IO) { f() } } catch (e: Exception) { message = e.message }; reload() } }

    override fun onCleared() { editor?.close(); preview.release() }
}

class MainActivity : ComponentActivity() {
    private val model by viewModels<AppModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handle(intent)
        setContent { LahLahTheme(model.appearance) { AppRoot(model) } }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }

    private fun handle(i: Intent?) {
        // Debug builds only: opens the demo straight away, for screenshots and checks.
        if (BuildConfig.DEBUG && i?.getBooleanExtra("demo", false) == true) { model.demo(); return }
        if (i?.action == Intent.ACTION_VIEW) i.data?.let { model.open(it) }
        if (i?.action == Intent.ACTION_SEND || i?.action == Intent.ACTION_SEND_MULTIPLE) {
            val c = i.clipData ?: return
            (0 until c.itemCount).mapNotNull { c.getItemAt(it).uri }.takeIf { it.isNotEmpty() }?.let { model.create(it) }
        }
    }

    override fun onStop() {
        super.onStop()
        model.editor?.let { it.preview.pause(); it.save() }
    }
}
