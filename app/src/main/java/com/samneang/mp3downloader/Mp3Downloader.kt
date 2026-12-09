package com.samneang.mp3downloader

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File

/**
 * Small wrapper around youtubedl-android (yt-dlp) + MediaStore.
 *
 * Library: io.github.junkfood02.youtubedl-android 0.18.1 (library + ffmpeg).
 * Repo: https://github.com/yausername/youtubedl-android (GPL-3.0).
 *
 * NOTE — bundled yt-dlp version: the yt-dlp binary shipped inside 0.18.1 is
 * 2025.11.12 (13 months old when this app was written). Sites change their
 * pages often, so the app self-updates yt-dlp at runtime on first launch
 * (see [updateYtDlp]) and offers a manual "Update yt-dlp" button.
 * Do NOT remove the update call — without it downloads will break over time.
 *
 * HONEST LIMITS: this library has no curl-cffi, so Instagram / TikTok /
 * Facebook links may sometimes fail or need cookies. When a download fails
 * we show the real yt-dlp error text in the status line — we never hide it.
 */
object Mp3Downloader {

    /** yt-dlp version bundled inside youtubedl-android 0.18.1. */
    const val BUNDLED_YTDLP_VERSION = "2025.11.12"

    /** Folder inside the phone's Music folder where MP3s are saved. */
    const val MUSIC_FOLDER = "Music/SamMP3"

    @Volatile
    private var initialized = false

    /** Must be called once before any download or update. Safe to call twice. */
    @Synchronized
    @Throws(Exception::class)
    fun init(context: Context) {
        if (initialized) return
        // FFmpeg binary is REQUIRED for MP3 extraction (-x --audio-format mp3).
        YoutubeDL.getInstance().init(context.applicationContext)
        FFmpeg.getInstance().init(context.applicationContext)
        initialized = true
    }

    /**
     * Downloads the newest yt-dlp binary (NIGHTLY channel) and replaces the
     * bundled one. Must run on a background thread (network I/O).
     * Returns the library's UpdateStatus — its name is shown to the user.
     * Nullable: the library's updateYoutubeDL returns UpdateStatus? (null
     * when it reports no status); callers must not assume non-null.
     */
    @Throws(Exception::class)
    fun updateYtDlp(context: Context): YoutubeDL.UpdateStatus? {
        init(context)
        return YoutubeDL.getInstance()
            .updateYoutubeDL(context.applicationContext, YoutubeDL.UpdateChannel.NIGHTLY)
    }

    /**
     * Downloads [url] as MP3 into the app cache dir.
     * @param onProgress called with 0..100 download percent.
     * @param onConverting called when yt-dlp finishes downloading and starts
     *   the ffmpeg MP3 conversion.
     * @return the downloaded .mp3 file in the cache dir, or null if yt-dlp
     *   produced no mp3 file (the caller then shows the yt-dlp error text).
     * @throws Exception with the real yt-dlp error message on failure.
     */
    @Throws(Exception::class)
    fun downloadMp3(
        context: Context,
        url: String,
        onProgress: (Int) -> Unit,
        onConverting: () -> Unit
    ): File? {
        init(context)
        val cacheDir = File(context.cacheDir, "downloads").apply { mkdirs() }
        // Remove stale mp3s so we can find the new file afterwards.
        cacheDir.listFiles()?.forEach { if (it.extension == "mp3") it.delete() }

        val request = YoutubeDLRequest(url)
        request.addOption("-f", "bestaudio")
        request.addOption("-x")
        request.addOption("--audio-format", "mp3")
        request.addOption("--audio-quality", "5") // ~128 kbps
        request.addOption("--no-playlist")
        request.addOption("-o", File(cacheDir, "%(title)s.%(ext)s").absolutePath)

        YoutubeDL.getInstance().execute(request) { progress, _, message ->
            if (message != null &&
                (message.contains("ffmpeg", ignoreCase = true) ||
                    message.contains("ExtractAudio", ignoreCase = true) ||
                    message.contains("Post-process", ignoreCase = true))
            ) {
                onConverting()
            } else if (progress >= 0f) {
                onProgress(progress.toInt().coerceIn(0, 100))
            }
        }

        return cacheDir.listFiles()
            ?.filter { it.extension == "mp3" }
            ?.maxByOrNull { it.lastModified() }
    }

    /** Removes characters that are illegal in a file name. */
    fun sanitizeFileName(name: String): String {
        val clean = name.replace(Regex("[\\\\/:*?\"<>|]"), "").trim()
        return if (clean.isEmpty()) "SamMP3" else clean.take(120)
    }

    /**
     * Copies [sourceFile] into the phone's Music folder (Music/SamMP3) via
     * MediaStore, so it shows up in music players. Scoped storage, API 30+.
     * @return the MediaStore Uri of the saved file, or null on failure.
     */
    fun saveMp3ToMusic(context: Context, sourceFile: File, title: String): Uri? {
        val displayName = sanitizeFileName(title) + ".mp3"
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
            put(MediaStore.Audio.Media.RELATIVE_PATH, MUSIC_FOLDER)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values
        ) ?: return null
        try {
            resolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { input -> input.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            return null
        }
        return uri
    }

    /** All MP3s previously saved in Music/SamMP3, newest first. */
    fun listDownloaded(context: Context): List<DownloadedTrack> {
        val result = mutableListOf<DownloadedTrack>()
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.SIZE
        )
        val selection = "${MediaStore.Audio.Media.RELATIVE_PATH} = ?"
        val selectionArgs = arrayOf("$MUSIC_FOLDER/")
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            "${MediaStore.Audio.Media.DATE_ADDED} DESC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val durCol = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION)
            val sizeCol = cursor.getColumnIndex(MediaStore.Audio.Media.SIZE)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val name = cursor.getString(nameCol) ?: "SamMP3"
                val duration = if (durCol >= 0) cursor.getLong(durCol) else 0L
                val size = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
                val uri = Uri.withAppendedPath(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id.toString()
                )
                result.add(
                    DownloadedTrack(id, name.removeSuffix(".mp3"), uri, duration, size)
                )
            }
        }
        return result
    }

    /** Deletes a track from MediaStore (removes the file too). */
    fun deleteTrack(context: Context, track: DownloadedTrack): Boolean {
        return context.contentResolver.delete(track.uri, null, null) > 0
    }
}

data class DownloadedTrack(
    val id: Long,
    val title: String,
    val uri: Uri,
    val durationMs: Long = 0,
    val sizeBytes: Long = 0
)
