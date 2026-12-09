package com.samneang.mp3downloader

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.samneang.mp3downloader.databinding.ActivityPlayerBinding
import com.samneang.mp3downloader.databinding.ItemPlaylistBinding
import com.samneang.mp3downloader.databinding.ItemSongBinding

/**
 * Speaker screen (approved preview screen 2). LANDSCAPE (locked in the
 * manifest), split in two with a WHITE line down the middle.
 *
 * LEFT: all playlists (ទាំងអស់ + the 4 named lists). Tap one -> its songs
 * show on the RIGHT. Switching playlists NEVER changes what is playing:
 * the song keeps playing and the mini-player bar stays the same. Only
 * tapping a DIFFERENT song changes playback.
 *
 * RIGHT: songs of the selected playlist + search + Play All / Shuffle /
 * Repeat + seek bar + the gold mini-player bar at the bottom.
 */
class PlayerActivity : AppCompatActivity(), PlayerManager.Listener {

    private lateinit var binding: ActivityPlayerBinding
    private lateinit var miniPlayerBar: MiniPlayerBar

    private var allTracks: List<DownloadedTrack> = emptyList()
    private var selectedPlaylist: Int = PlaylistStore.ALL
    private var searchQuery: String = ""
    private var shownSongs: List<DownloadedTrack> = emptyList()

    private lateinit var playlistAdapter: PlaylistAdapter
    private lateinit var songAdapter: SongAdapter
    private var userSeeking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlayerManager.init(this)
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        miniPlayerBar = MiniPlayerBar(binding.minibar)
        miniPlayerBar.bind()

        playlistAdapter = PlaylistAdapter(
            onPlaylistClicked = { index ->
                // Only the RIGHT list changes. Playback is untouched.
                selectedPlaylist = index
                refreshSongs()
                playlistAdapter.notifyDataSetChanged()
            },
            isSelected = { index -> index == selectedPlaylist },
            counts = { index -> PlaylistStore.count(allTracks, this, index) }
        )
        binding.rvPlaylists.layoutManager = LinearLayoutManager(this)
        binding.rvPlaylists.adapter = playlistAdapter

        songAdapter = SongAdapter(
            onSongClicked = { track ->
                PlayerManager.play(this, shownSongs, track)
            },
            isPlaying = { track ->
                PlayerManager.currentTrack?.id == track.id && PlayerManager.isPlaying
            },
            isCurrent = { track -> PlayerManager.currentTrack?.id == track.id }
        )
        binding.rvSongs.layoutManager = LinearLayoutManager(this)
        binding.rvSongs.adapter = songAdapter

        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString()?.trim() ?: ""
                refreshSongs()
            }
        })

        binding.btnPlayAll.setOnClickListener {
            if (shownSongs.isNotEmpty()) PlayerManager.playAll(this, shownSongs)
        }
        binding.btnShuffle.setOnClickListener {
            PlayerManager.toggleShuffle()
            updateControlLabels()
        }
        binding.btnRepeat.setOnClickListener {
            PlayerManager.toggleRepeat()
            updateControlLabels()
        }

        binding.seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val duration = PlayerManager.durationMs
                    if (duration > 0) {
                        binding.tvPosition.text =
                            formatDuration(progress.toLong() * duration / 1000)
                    }
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                userSeeking = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                userSeeking = false
                val duration = PlayerManager.durationMs
                if (duration > 0) {
                    val target = ((seekBar?.progress ?: 0).toLong() * duration / 1000).toInt()
                    PlayerManager.seekTo(target)
                }
            }
        })

        updateControlLabels()
        refreshAll()
    }

    override fun onResume() {
        super.onResume()
        PlayerManager.addListener(this)
        refreshAll()
    }

    override fun onPause() {
        super.onPause()
        PlayerManager.removeListener(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        miniPlayerBar.unbind()
    }

    override fun onStateChanged() {
        updateSeekRow()
        songAdapter.notifyDataSetChanged()
        updateControlLabels()
    }

    // ---- Data ----

    private fun refreshAll() {
        allTracks = Mp3Downloader.listDownloaded(this)
        playlistAdapter.notifyDataSetChanged()
        refreshSongs()
        updateSeekRow()
        updateControlLabels()
    }

    private fun refreshSongs() {
        val base = if (selectedPlaylist == PlaylistStore.ALL) {
            allTracks
        } else {
            allTracks.filter { PlaylistStore.get(this, it.id) == selectedPlaylist }
        }
        shownSongs = if (searchQuery.isEmpty()) {
            base
        } else {
            base.filter { it.title.contains(searchQuery, ignoreCase = true) }
        }
        binding.tvPlaylistTitle.text = PlaylistStore.name(this, selectedPlaylist)
        binding.tvEmptySongs.visibility =
            if (shownSongs.isEmpty()) View.VISIBLE else View.GONE
        songAdapter.setSongs(shownSongs)
    }

    private fun updateControlLabels() {
        binding.btnShuffle.text = getString(
            if (PlayerManager.shuffle) R.string.shuffle_on else R.string.shuffle_off
        )
        binding.btnRepeat.text = getString(
            when (PlayerManager.repeatMode) {
                PlayerManager.REPEAT_ALL -> R.string.repeat_all
                PlayerManager.REPEAT_ONE -> R.string.repeat_one
                else -> R.string.repeat_off
            }
        )
    }

    private fun updateSeekRow() {
        val track = PlayerManager.currentTrack
        binding.seekRow.visibility = if (track == null) View.GONE else View.VISIBLE
        if (track == null) return
        val duration = PlayerManager.durationMs
        val position = PlayerManager.positionMs
        binding.tvDuration.text = formatDuration(duration.toLong())
        binding.tvPosition.text = formatDuration(position.toLong())
        if (!userSeeking && duration > 0) {
            binding.seekBar.progress = (position.toLong() * 1000 / duration).toInt()
        }
    }

    // ---- Adapters ----

    private class PlaylistAdapter(
        private val onPlaylistClicked: (Int) -> Unit,
        private val isSelected: (Int) -> Boolean,
        private val counts: (Int) -> Int
    ) : RecyclerView.Adapter<PlaylistAdapter.ViewHolder>() {

        class ViewHolder(val binding: ItemPlaylistBinding) :
            RecyclerView.ViewHolder(binding.root)

        /** Rows: All first, then the 4 named playlists. */
        private fun indexAt(position: Int): Int =
            if (position == 0) PlaylistStore.ALL else PlaylistStore.PLAYLISTS[position - 1].index

        override fun getItemCount(): Int = 1 + PlaylistStore.COUNT

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val binding = ItemPlaylistBinding.inflate(
                LayoutInflater.from(parent.context), parent, false
            )
            return ViewHolder(binding)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val index = indexAt(position)
            val ctx = holder.itemView.context
            val name = if (index == PlaylistStore.ALL) {
                "🎵 " + ctx.getString(R.string.all_songs)
            } else {
                val p = PlaylistStore.PLAYLISTS[index]
                p.emoji + " " + ctx.getString(p.nameRes)
            }
            holder.binding.tvPlaylistName.text = name
            holder.binding.tvPlaylistName.setTextColor(
                ContextCompat.getColor(
                    ctx,
                    if (isSelected(index)) R.color.gold else R.color.text_light
                )
            )
            holder.binding.tvPlaylistCount.text =
                ctx.getString(R.string.songs_count, counts(index))
            holder.itemView.setOnClickListener { onPlaylistClicked(index) }
        }
    }

    private class SongAdapter(
        private val onSongClicked: (DownloadedTrack) -> Unit,
        private val isPlaying: (DownloadedTrack) -> Boolean,
        private val isCurrent: (DownloadedTrack) -> Boolean
    ) : RecyclerView.Adapter<SongAdapter.ViewHolder>() {

        private var songs: List<DownloadedTrack> = emptyList()

        class ViewHolder(val binding: ItemSongBinding) :
            RecyclerView.ViewHolder(binding.root)

        fun setSongs(newSongs: List<DownloadedTrack>) {
            songs = newSongs
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = songs.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val binding = ItemSongBinding.inflate(
                LayoutInflater.from(parent.context), parent, false
            )
            return ViewHolder(binding)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val track = songs[position]
            val ctx = holder.itemView.context
            val prefix = when {
                isPlaying(track) -> "▶ "
                isCurrent(track) -> "❚❚ "
                else -> ""
            }
            holder.binding.tvSongTitle.text = prefix + track.title
            holder.binding.tvSongTitle.setTextColor(
                ContextCompat.getColor(
                    ctx,
                    if (isCurrent(track)) R.color.gold else R.color.text_light
                )
            )
            holder.binding.tvSongDuration.text = formatDuration(track.durationMs)
            holder.itemView.setOnClickListener { onSongClicked(track) }
        }
    }
}
