package com.samneang.mp3downloader

import android.content.Context

/**
 * The 4 named playlists (Neang's lists). Each downloaded song belongs to
 * exactly one list (changeable later by re-saving). Stored in
 * SharedPreferences as "playlist_<trackId>" -> index 0..3.
 * A track with no entry shows only under "ទាំងអស់" (All).
 */
object PlaylistStore {
    const val COUNT = 4
    const val ALL = -1

    data class Playlist(val index: Int, val nameRes: Int, val emoji: String)

    val PLAYLISTS = listOf(
        Playlist(0, R.string.playlist_kantrum, "🥁"),
        Playlist(1, R.string.playlist_nyak, "💃"),
        Playlist(2, R.string.playlist_sentimental, "💛"),
        Playlist(3, R.string.playlist_wedding, "💒")
    )

    private const val PREFS = "sam_mp3"

    /** Playlist index for a track, or [ALL] when not assigned yet. */
    fun get(context: Context, trackId: Long): Int {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt("playlist_$trackId", ALL)
    }

    fun set(context: Context, trackId: Long, playlist: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt("playlist_$trackId", playlist).apply()
    }

    fun clear(context: Context, trackId: Long) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("playlist_$trackId").apply()
    }

    fun name(context: Context, index: Int): String {
        if (index == ALL) return context.getString(R.string.all_songs)
        return PLAYLISTS.getOrNull(index)
            ?.let { context.getString(it.nameRes) }
            ?: context.getString(R.string.all_songs)
    }

    /** How many of [tracks] belong to playlist [index] ([ALL] = all tracks). */
    fun count(tracks: List<DownloadedTrack>, context: Context, index: Int): Int {
        if (index == ALL) return tracks.size
        return tracks.count { get(context, it.id) == index }
    }
}

/** "4:12" style duration. */
fun formatDuration(ms: Long): String {
    if (ms <= 0) return "--:--"
    val totalSec = ms / 1000
    return "%d:%02d".format(totalSec / 60, totalSec % 60)
}

/** "3.8 MB" style file size. */
fun formatSize(bytes: Long): String {
    if (bytes <= 0) return ""
    val mb = bytes / 1_048_576.0
    return if (mb >= 1) "%.1f MB".format(mb) else "%d KB".format(bytes / 1024)
}
