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
     *
     * YOUTUBE BOT-BLOCK FIX (v1.1.2, Dec 2026): YouTube sometimes answers a
     * phone with "HTTP Error 429: Too Many Requests" + "Sign in to confirm
     * you're not a bot". Which request gets blocked is per-IP / per-session:
     * on one network the default web client works and the Android client is
     * blocked, on another network it is the other way round (verified Dec 9
     * 2026: the exact failing link zjfTHDDb82g worked with the default
     * client on our test network but failed with android/tv/web_embedded
     * clients, while Neang's phone failed with the default client). So no
     * single player client is "the fix" — RETRYING with a different client
     * is. Attempts, in order:
     *   1. Default player client (web) + --force-ipv4.
     *   2. Android-first: player_client=android,android_vr,tv_downgraded,web_embedded
     *   3. TV-first: player_client=tv_downgraded,web_embedded,android_vr
     * Retries happen ONLY when the error looks like a 429 / bot-check
     * ([isBotBlockError]); other errors (video unavailable, private video,
     * bad link) fail immediately. A 3-second pause precedes each retry
     * because 429 means "slow down". NOTE: player_skip=webpage was tested
     * and made things WORSE (it failed where the plain default worked), so
     * it is deliberately NOT used. The nightly self-update stays as-is.
     *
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

        // null = yt-dlp default player client (web).
        val attempts: List<String?> = listOf(
            null,
            "android,android_vr,tv_downgraded,web_embedded",
            "tv_downgraded,web_embedded,android_vr"
        )
        var lastError: Exception? = null
        for ((index, playerClient) in attempts.withIndex()) {
            try {
                val request = buildDownloadRequest(url, cacheDir, playerClient)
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
                val found = cacheDir.listFiles()
                    ?.filter { it.extension == "mp3" }
                    ?.maxByOrNull { it.lastModified() }
                // execute() succeeded: return the file, or null if yt-dlp
                // produced no mp3 (caller shows "cannot read title").
                return found
            } catch (e: Exception) {
                lastError = e
                val msg = e.message ?: ""
                if (!isBotBlockError(msg) || index == attempts.lastIndex) throw e
                // Rate-limit: pause briefly, then retry with another client.
                try { Thread.sleep(3000) } catch (ignored: InterruptedException) { /* ignore */ }
            }
        }
        throw lastError ?: Exception("download failed")
    }

    /** Builds one yt-dlp download request; [playerClient] null = default. */
    private fun buildDownloadRequest(
        url: String,
        cacheDir: File,
        playerClient: String?
    ): YoutubeDLRequest {
        val request = YoutubeDLRequest(url)
        request.addOption("-f", "bestaudio")
        request.addOption("-x")
        request.addOption("--audio-format", "mp3")
        request.addOption("--audio-quality", "5") // ~128 kbps
        request.addOption("--no-playlist")
        // Force IPv4: some networks rate-limit IPv6 differently, and the
        // yt-dlp guides recommend it for the 429/bot-check case.
        request.addOption("--force-ipv4")
        if (playerClient != null) {
            request.addOption(
                "--extractor-args", "youtube:player_client=$playerClient"
            )
        }
        request.addOption("-o", File(cacheDir, "%(title)s.%(ext)s").absolutePath)
        return request
    }

    /** True when [message] looks like YouTube's 429 / bot-check block. */
    fun isBotBlockError(message: String?): Boolean {
        if (message.isNullOrBlank()) return false
        val lower = message.lowercase()
        return lower.contains("429") ||
            lower.contains("too many requests") ||
            lower.contains("not a bot") ||
            lower.contains("sign in to confirm")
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
