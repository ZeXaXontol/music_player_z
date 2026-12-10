package com.music.bitchord.data.canvas

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.webkit.MimeTypeMap
import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.model.Song
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Clips the listener uploaded, one per track plus one global fallback.
 *
 * The file is copied into app storage so the picker's grant can go away and
 * the clip still plays offline. A small JSON index holds the edit: the looping
 * window and the crop pan/zoom.
 */
object CustomCanvasStore {
    const val GLOBAL_KEY = "global"
    private const val MAX_BYTES = 160L * 1024 * 1024
    private const val MIN_TRIM_MS = 500L

    data class Entry(
        val key: String,
        val file: File,
        val mimeType: String,
        val durationMs: Long,
        val trimStartMs: Long = 0L,
        val trimEndMs: Long = 0L,
        val zoom: Float = 1f,
        val offsetX: Float = 0f,
        val offsetY: Float = 0f,
    ) {
        fun artworkFor(song: Song?): CanvasArtwork = CanvasArtwork(
            url = Uri.fromFile(file).toString(),
            title = song?.title,
            artist = song?.artist,
            album = song?.albumName,
            source = CanvasSource.CUSTOM,
            mimeType = mimeType,
            clipStartMs = trimStartMs,
            clipEndMs = trimEndMs,
            zoom = zoom,
            offsetX = offsetX,
            offsetY = offsetY,
        )
    }

    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision

    private var entries: MutableMap<String, Entry>? = null

    @Volatile
    private var lastResolution: String? = null

    /**
     * A stable key: title and artist when both are known, else the provider or
     * local identity. A video id changes with the selected rendition of the
     * same track, and a custom Canvas should follow the song, not one cut of
     * it; a reopened player or a local download used to lose the upload.
     */
    fun keyFor(song: Song): String {
        val title = song.title.trim().lowercase()
        val artist = song.artist.trim().lowercase()
        if (title.isNotBlank() && artist.isNotBlank()) return "m:$title|$artist"
        val videoId = song.videoId
        if (videoId.isNotBlank()) return "v:$videoId"
        val local = song.localUri ?: song.localPath
        if (!local.isNullOrBlank()) return "l:$local"
        return "m:$title|$artist"
    }

    /** Keys written before [keyFor] became title/artist first. */
    private fun legacyKeys(song: Song): List<String> = buildList {
        if (song.videoId.isNotBlank()) add("v:${song.videoId}")
        val local = song.localUri ?: song.localPath
        if (!local.isNullOrBlank()) add("l:$local")
    }

    /** Per-track clip, then the global fallback, then null. */
    fun artwork(context: Context, song: Song): CanvasArtwork? {
        val entry = entryForSong(context, song) ?: entry(context, GLOBAL_KEY)
        val resolution = "${song.videoId.takeIf { it.isNotBlank() } ?: song.title}:${entry?.key ?: "none"}"
        if (resolution != lastResolution) {
            lastResolution = resolution
            TrackLog.i("CustomCanvas", "artwork $resolution")
        }
        return entry?.artworkFor(if (entry.key == GLOBAL_KEY) null else song)
    }

    fun entry(context: Context, key: String): Entry? = synchronized(this) {
        load(context)[key]
    }

    /** [keyFor]'s entry, falling back to a clip saved under its old video/local key. */
    fun entryForSong(context: Context, song: Song): Entry? = synchronized(this) {
        val map = load(context)
        map[keyFor(song)] ?: legacyKeys(song).firstNotNullOfOrNull { map[it] }
    }

    suspend fun import(context: Context, key: String, uri: Uri): Result<Entry> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val extensionName = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase().orEmpty()
            val reported = resolver.getType(uri)
            val byExtension = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extensionName)
            val mime = listOf(reported, byExtension)
                .firstOrNull { it != null && (it.startsWith("video/") || it == "image/gif") }
                ?: ""
            require(mime.isNotEmpty()) {
                "Pilih berkas video (MP4/WebM) atau GIF."
            }
            val dir = directory(context)
            val extension = when {
                mime == "image/gif" || extensionName == "gif" -> "gif"
                mime.contains("webm") -> "webm"
                mime.contains("quicktime") -> "mov"
                else -> "mp4"
            }
            val destination = File(dir, "${Integer.toHexString(key.hashCode())}-${System.currentTimeMillis()}.$extension")
            var copied = 0L
            resolver.openInputStream(uri)?.use { input ->
                destination.outputStream().use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        copied += read
                        require(copied <= MAX_BYTES) { "Berkas terlalu besar (maksimal 160 MB)." }
                        output.write(buffer, 0, read)
                    }
                }
            } ?: error("Berkas tidak bisa dibuka.")
            require(copied > 0) { "Berkas kosong." }

            val duration = if (mime == "image/gif") 0L else runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(destination.absolutePath)
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                } finally {
                    retriever.release()
                }
            }.getOrDefault(0L)

            synchronized(this@CustomCanvasStore) {
                val map = load(context)
                map[key]?.file?.takeIf { it != destination }?.delete()
                val entry = Entry(key, destination, mime, duration, trimEndMs = duration)
                map[key] = entry
                write(context, map)
                _revision.value++
                entry
            }
        }
    }

    suspend fun remove(context: Context, key: String) = withContext(Dispatchers.IO) {
        synchronized(this@CustomCanvasStore) {
            val map = load(context)
            map.remove(key)?.file?.delete()
            write(context, map)
            _revision.value++
        }
    }

    /** Save the editor's values for [key]. Trim end 0 means the file's end. */
    fun update(
        context: Context,
        key: String,
        trimStartMs: Long,
        trimEndMs: Long,
        zoom: Float,
        offsetX: Float,
        offsetY: Float,
    ): Entry? = synchronized(this) {
        val map = load(context)
        val current = map[key] ?: return null
        val duration = current.durationMs
        val start = trimStartMs.coerceIn(0L, maxOf(0L, duration - MIN_TRIM_MS))
        val end = when {
            trimEndMs <= 0L || duration <= 0L -> 0L
            else -> trimEndMs.coerceIn(start + MIN_TRIM_MS, duration)
        }
        val updated = current.copy(
            trimStartMs = start,
            trimEndMs = end,
            zoom = zoom.coerceIn(1f, 3f),
            offsetX = offsetX.coerceIn(-2f, 2f),
            offsetY = offsetY.coerceIn(-2f, 2f),
        )
        map[key] = updated
        write(context, map)
        _revision.value++
        updated
    }

    /** Copy an existing clip's file and edit to the global slot. */
    suspend fun promoteToGlobal(context: Context, key: String): Entry? = withContext(Dispatchers.IO) {
        val promoted = synchronized(this@CustomCanvasStore) {
            val map = load(context)
            val source = map[key] ?: return@synchronized null
            val destination = File(directory(context), "global-${System.currentTimeMillis()}.${source.file.extension}")
            source.file.copyTo(destination, overwrite = true)
            map[GLOBAL_KEY]?.file?.delete()
            val entry = source.copy(key = GLOBAL_KEY, file = destination)
            map[GLOBAL_KEY] = entry
            write(context, map)
            entry
        }
        if (promoted != null) _revision.value++
        promoted
    }

    private fun directory(context: Context): File =
        File(context.filesDir, "custom_canvas").apply { mkdirs() }

    private fun index(context: Context): File = File(directory(context), "index.json")

    private fun load(context: Context): MutableMap<String, Entry> = entries ?: run {
        val map = linkedMapOf<String, Entry>()
        runCatching {
            val json = JSONObject(index(context).readText())
            val items = json.optJSONObject("entries") ?: JSONObject()
            items.keys().forEach { key ->
                val item = items.optJSONObject(key) ?: return@forEach
                val file = File(item.optString("file"))
                if (!file.isFile) return@forEach
                map[key] = Entry(
                    key = key,
                    file = file,
                    mimeType = item.optString("mime"),
                    durationMs = item.optLong("duration"),
                    trimStartMs = item.optLong("trimStart"),
                    trimEndMs = item.optLong("trimEnd"),
                    zoom = item.optDouble("zoom", 1.0).toFloat(),
                    offsetX = item.optDouble("offsetX", 0.0).toFloat(),
                    offsetY = item.optDouble("offsetY", 0.0).toFloat(),
                )
            }
        }
        entries = map
        map
    }

    private fun write(context: Context, map: MutableMap<String, Entry>) {
        val items = JSONObject()
        map.forEach { (key, entry) ->
            items.put(
                key,
                JSONObject()
                    .put("file", entry.file.absolutePath)
                    .put("mime", entry.mimeType)
                    .put("duration", entry.durationMs)
                    .put("trimStart", entry.trimStartMs)
                    .put("trimEnd", entry.trimEndMs)
                    .put("zoom", entry.zoom.toDouble())
                    .put("offsetX", entry.offsetX.toDouble())
                    .put("offsetY", entry.offsetY.toDouble()),
            )
        }
        val target = index(context)
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeText(JSONObject().put("entries", items).toString())
        if (!temp.renameTo(target)) {
            target.writeText(temp.readText())
            temp.delete()
        }
    }
}
