package sg.com.tertiarycourses.lahlahvideo.ui

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import sg.com.tertiarycourses.lahlahvideo.core.*
import sg.com.tertiarycourses.lahlahvideo.render.MediaFiles
import java.net.HttpURLConnection
import java.net.URL

/** Opens .lahlah projects and lahlah-edit.json hand-offs. Call it off the main thread. */
class Importer(private val context: Context, private val files: MediaFiles, private val progress: (String) -> Unit) {
    fun open(uri: Uri): Project {
        val text = read(uri)
        runCatching { Project.parse(text) }.getOrNull()?.let { return it.copy(id = uid("prj")).touch() } // never overwrite a project already on this phone
        return handoff(Handoff.parse(text), emptyMap())
    }

    /** A folder with lahlah-edit.json and its clips beside it. */
    fun openFolder(tree: Uri): Project {
        val found = HashMap<String, Uri>()
        fun walk(id: String, path: String, depth: Int) {
            context.contentResolver.query(
                DocumentsContract.buildChildDocumentsUriUsingTree(tree, id),
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val name = path + c.getString(1)
                    if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) { if (depth < 3) walk(c.getString(0), "$name/", depth + 1) } else found[name] = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                }
            }
        }
        walk(DocumentsContract.getTreeDocumentId(tree), "", 0)
        val edit = found["lahlah-edit.json"] ?: throw LahLahException("There is no lahlah-edit.json in that folder.")
        return handoff(Handoff.parse(read(edit)), found)
    }

    private fun read(uri: Uri): String {
        val b = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw LahLahException("That file could not be opened.")
        return b.toString(Charsets.UTF_8).removePrefix("\uFEFF")
    }

    private fun handoff(h: Handoff, beside: Map<String, Uri>): Project {
        val media = HashMap<String, MediaItem>()
        h.sources.forEachIndexed { i, src ->
            progress("Getting clip ${i + 1} of ${h.sources.size}")
            runCatching { fetch(src, beside) }.getOrNull()?.let { media[src] = it }
        }
        if (media.isEmpty()) throw LahLahException("None of the clips could be opened. If they sit next to the file, choose the whole folder instead. If they are links, they may have expired.")
        return h.project(media)
    }

    private fun fetch(src: String, beside: Map<String, Uri>): MediaItem {
        if (!src.startsWith("https://")) return files.import(beside[src.removePrefix("./")] ?: beside[src.substringAfterLast('/')] ?: throw LahLahException("missing"), "handoff")
        val c = URL(src).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000; c.readTimeout = 60_000
        try {
            if (c.responseCode != 200) throw LahLahException("Download failed.")
            val name = src.substringBefore('?').substringAfterLast('/')
            return files.import(c.inputStream, name.ifEmpty { "Clip" }, name.substringAfterLast('.', "mp4"), "higgsfield")
        } finally { c.disconnect() }
    }
}
