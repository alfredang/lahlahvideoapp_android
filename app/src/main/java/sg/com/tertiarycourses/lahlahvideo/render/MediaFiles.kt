package sg.com.tertiarycourses.lahlahvideo.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import sg.com.tertiarycourses.lahlahvideo.core.*
import java.io.File
import kotlin.math.max

/**
 * Files on the phone: files/projects/<id>.lahlah and files/media/<file>.
 * Media is copied in, so a project keeps working after the original leaves the gallery.
 */
class MediaFiles(private val context: Context) {
    private val media = File(context.filesDir, "media").apply { mkdirs() }
    private val projects = File(context.filesDir, "projects").apply { mkdirs() }

    fun file(m: MediaItem): File? = m.path?.takeIf { it.isNotEmpty() }?.let { File(media, it.substringAfterLast('/').substringAfterLast('\\')) }?.takeIf { it.isFile }
    fun newFile(ext: String) = File(media, "${uid("m")}.${ext.lowercase().filter { it.isLetterOrDigit() }.ifEmpty { "mp4" }}")

    fun name(uri: Uri): String {
        val shown = runCatching { context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()
        return shown ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Media"
    }

    fun import(uri: Uri, origin: String = "local"): MediaItem {
        val name = name(uri)
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(context.contentResolver.getType(uri)) ?: name.substringAfterLast('.', "")
        val input = context.contentResolver.openInputStream(uri) ?: throw LahLahException("$name could not be opened.")
        return import(input, name, ext, origin)
    }

    fun import(input: java.io.InputStream, name: String, ext: String, origin: String): MediaItem {
        val to = newFile(ext)
        try {
            input.use { i -> to.outputStream().use { i.copyTo(it) } }
            return probe(to, name, origin)
        } catch (e: Exception) { to.delete(); throw e }
    }

    fun save(p: Project) {
        val to = projectFile(p.id); val part = File(projects, "${p.id}.part")
        part.writeText(p.toJson())
        if (!part.renameTo(to)) throw LahLahException("Could not save this project. The phone may be full.")
    }

    fun projectFile(id: String) = File(projects, "$id.lahlah")
    fun list(): List<Project> = projects.listFiles().orEmpty().filter { it.extension == "lahlah" }.mapNotNull { f -> runCatching { Project.parse(f.readText()) }.getOrNull() }.sortedByDescending { it.updatedAt }

    /** Deletes a project and any media no other project uses. */
    fun delete(p: Project) {
        projectFile(p.id).delete()
        val used = list().flatMap { it.media }.mapNotNull { it.path }.toSet()
        for (m in p.media) if (m.path !in used) file(m)?.let { Sound.forget(context, it); it.delete() }
    }

    fun thumbnail(m: MediaItem, t: Double, side: Int): Bitmap? {
        val f = file(m) ?: return null
        return when (m.kind) {
            MediaKind.audio -> null
            MediaKind.image -> loadImage(f, side)
            MediaKind.video -> retriever(f) { r ->
                val us = (t * 1_000_000).toLong()
                if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, side, side)
                else r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { shrink(it, side) }
            }
        }
    }

    companion object {
        private fun <T> retriever(f: File, use: (MediaMetadataRetriever) -> T): T? {
            val r = MediaMetadataRetriever()
            return try { r.setDataSource(f.path); use(r) } catch (_: Exception) { null } finally { r.release() }
        }

        fun probe(f: File, name: String, origin: String = "local"): MediaItem {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, o)
            if (o.outWidth > 0) {
                val turned = quarterTurns(f) % 2 == 1
                return MediaItem(name = name, kind = MediaKind.image, path = f.name, width = (if (turned) o.outHeight else o.outWidth).toDouble(), height = (if (turned) o.outWidth else o.outHeight).toDouble(), origin = origin)
            }
            var video: MediaFormat? = null; var audio: MediaFormat? = null
            val ex = MediaExtractor()
            try {
                ex.setDataSource(f.path)
                for (i in 0 until ex.trackCount) {
                    val t = ex.getTrackFormat(i); val mime = t.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("video/") && video == null) video = t else if (mime.startsWith("audio/") && audio == null) audio = t
                }
            } catch (_: Exception) {} finally { ex.release() }
            fun length(t: MediaFormat?) = if (t?.containsKey(MediaFormat.KEY_DURATION) == true) t.getLong(MediaFormat.KEY_DURATION) / 1e6 else 0.0
            val whole = retriever(f) { it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toDoubleOrNull() }?.div(1000) ?: 0.0
            video?.let { v ->
                val turned = v.int(MediaFormat.KEY_ROTATION, 0) % 180 != 0
                val w = v.getInteger(MediaFormat.KEY_WIDTH).toDouble(); val h = v.getInteger(MediaFormat.KEY_HEIGHT).toDouble()
                val fps = v.int(MediaFormat.KEY_FRAME_RATE, 0)
                return MediaItem(
                    name = name, kind = MediaKind.video, path = f.name, duration = round3(length(v).takeIf { it > 0 } ?: whole), width = if (turned) h else w, height = if (turned) w else h,
                    hasAudio = audio != null, fps = if (fps > 0) fps.toDouble() else null, origin = origin,
                )
            }
            val d = max(length(audio), whole)
            if (audio == null || d <= 0) throw LahLahException("$name is not a video, photo or sound this phone can read.")
            return MediaItem(name = name, kind = MediaKind.audio, path = f.name, duration = round3(d), hasAudio = true, origin = origin)
        }

        private fun quarterTurns(f: File) = when (runCatching { ExifInterface(f.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)) { 6, 5 -> 1; 3 -> 2; 8, 7 -> 3; else -> 0 }

        private fun shrink(b: Bitmap, side: Int): Bitmap {
            val f = side.toDouble() / max(b.width, b.height)
            return if (f >= 1) b else Bitmap.createScaledBitmap(b, max(1, (b.width * f).toInt()), max(1, (b.height * f).toInt()), true)
        }

        /** Upright and no larger than [side], so a 48-megapixel photo does not fill memory. */
        fun loadImage(f: File, side: Int): Bitmap? = try {
            if (Build.VERSION.SDK_INT >= 28) {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, i, _ ->
                    val s = side.toDouble() / max(i.size.width, i.size.height)
                    if (s < 1) d.setTargetSize(max(1, (i.size.width * s).toInt()), max(1, (i.size.height * s).toInt()))
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } else {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.path, o)
                var n = 1
                while (max(o.outWidth, o.outHeight) / (n * 2) >= side) n *= 2
                BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = n })?.let { shrink(it, side) }?.let { b ->
                    val q = quarterTurns(f)
                    if (q == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(q * 90f) }, true)
                }
            }
        } catch (_: Exception) { null }
    }
}
