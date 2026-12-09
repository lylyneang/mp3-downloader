package com.samneang.mp3downloader

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.samneang.mp3downloader.databinding.ActivityMainBinding
import com.samneang.mp3downloader.databinding.ItemDownloadBinding

/**
 * Download screen (approved preview screen 1) — unchanged in v1.1 except:
 * - filter chips (ទាំងអស់ + the 4 named playlists) above the list,
 * - a "🎵 បទចម្រៀង" button opening the speaker screen (PlayerActivity),
 * - the gold mini-player bar at the bottom (same bar as the speaker
 *   screen — it stays visible on every screen until ✕),
 * - after a download finishes, a dialog asks which named list to save
 *   the song in (item 3).
 *
 * Playback itself moved to [PlayerManager] (shared with the speaker
 * screen), so a song keeps playing when the user leaves this screen.
 */
class MainActivity : AppCompatActivity(), DownloadService.DownloadListener,
    PlayerManager.Listener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var miniPlayerBar: MiniPlayerBar

    private var allTracks: List<DownloadedTrack> = emptyList()
    private var tracks: List<DownloadedTrack> = emptyList()
    private var selectedFilter: Int = PlaylistStore.ALL
    private lateinit var adapter: TrackAdapter

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* notification is a bonus; download works without it */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlayerManager.init(this)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        miniPlayerBar = MiniPlayerBar(binding.minibar)
        miniPlayerBar.bind()

        adapter = TrackAdapter(
            onPlayClicked = { track -> PlayerManager.play(this, tracks, track) },
            onDeleteClicked = { track -> confirmDelete(track) },
            isPlaying = { track ->
                PlayerManager.currentTrack?.id == track.id && PlayerManager.isPlaying
            },
            isCurrent = { track -> PlayerManager.currentTrack?.id == track.id },
            playlistName = { track ->
                val index = PlaylistStore.get(this, track.id)
                if (index == PlaylistStore.ALL) "" else PlaylistStore.name(this, index)
            }
        )
        binding.rvDownloads.layoutManager = LinearLayoutManager(this)
        binding.rvDownloads.adapter = adapter

        binding.btnPaste.setOnClickListener { pasteFromClipboard() }
        binding.btnDownload.setOnClickListener { startDownload() }
        binding.btnSongs.setOnClickListener {
            startActivity(Intent(this, PlayerActivity::class.java))
        }
        binding.btnUpdateYtDlp.setOnClickListener {
            binding.tvStatus.text = getString(R.string.updating_ytdlp)
            DownloadService.startYtDlpUpdate(this)
        }

        binding.chipAll.setOnClickListener { selectFilter(PlaylistStore.ALL) }
        binding.chipKantrum.setOnClickListener { selectFilter(0) }
        binding.chipNyak.setOnClickListener { selectFilter(1) }
        binding.chipSentimental.setOnClickListener { selectFilter(2) }
        binding.chipWedding.setOnClickListener { selectFilter(3) }
        updateChips()

        // Pre-fill the link when the user used "Share" from YouTube/browser.
        if (intent?.action == Intent.ACTION_SEND) {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { shared ->
                binding.etLink.setText(extractUrl(shared) ?: shared)
            }
        }

        askNotificationPermission()
        refreshList()
    }

    override fun onResume() {
        super.onResume()
        DownloadService.listener = this
        PlayerManager.addListener(this)
        refreshList()
    }

    override fun onPause() {
        super.onPause()
        if (DownloadService.listener === this) DownloadService.listener = null
        PlayerManager.removeListener(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        miniPlayerBar.unbind()
    }

    override fun onStateChanged() {
        adapter.notifyDataSetChanged()
    }

    // ---- Filter chips ----

    private fun selectFilter(index: Int) {
        selectedFilter = index
        updateChips()
        refreshList()
    }

    private fun updateChips() {
        val chips = listOf(
            binding.chipAll to PlaylistStore.ALL,
            binding.chipKantrum to 0,
            binding.chipNyak to 1,
            binding.chipSentimental to 2,
            binding.chipWedding to 3
        )
        for ((view, index) in chips) {
            val selected = index == selectedFilter
            view.setBackgroundResource(
                if (selected) R.drawable.bg_chip_selected else R.drawable.bg_chip
            )
            view.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (selected) R.color.bg_dark else R.color.text_light
                )
            )
        }
    }

    // ---- Download ----

    private fun startDownload() {
        val url = extractUrl(binding.etLink.text.toString().trim())
        if (url.isNullOrBlank()) {
            binding.tvStatus.text = getString(R.string.enter_link_first)
            return
        }
        if (DownloadService.isDownloading) return
        binding.progressBar.visibility = View.VISIBLE
        binding.progressBar.progress = 0
        binding.tvStatus.text = getString(R.string.preparing)
        DownloadService.startDownload(this, url)
    }

    override fun onProgress(percent: Int, status: String) {
        binding.progressBar.visibility = View.VISIBLE
        binding.progressBar.progress = percent
        binding.tvStatus.text = "$status $percent%"
    }

    override fun onFinished(success: Boolean, message: String) {
        binding.progressBar.visibility = View.GONE
        binding.tvStatus.text = message
        if (success) {
            binding.etLink.text?.clear()
            refreshList()
            showChoosePlaylistDialog()
        }
    }

    override fun onYtDlpUpdated(message: String) {
        binding.tvStatus.text = message
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    /**
     * Item 3: after a download finishes, ask which named list to save
     * the new song in. The newest download is first in [allTracks]
     * (DATE_ADDED DESC). Skipping leaves it unassigned (All only).
     */
    private fun showChoosePlaylistDialog() {
        val track = allTracks.firstOrNull() ?: return
        val names = PlaylistStore.PLAYLISTS.map { p ->
            p.emoji + " " + getString(p.nameRes)
        }.toTypedArray()
        var chosen = 0
        AlertDialog.Builder(this)
            .setTitle(R.string.choose_playlist_title)
            .setSingleChoiceItems(names, chosen) { _, which -> chosen = which }
            .setPositiveButton(R.string.save) { _, _ ->
                PlaylistStore.set(this, track.id, chosen)
                Toast.makeText(
                    this,
                    getString(R.string.saved_to_playlist, getString(PlaylistStore.PLAYLISTS[chosen].nameRes)),
                    Toast.LENGTH_SHORT
                ).show()
                refreshList()
            }
            .setNegativeButton(R.string.skip, null)
            .show()
    }

    // ---- Clipboard / share ----

    private fun pasteFromClipboard() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = clipboard.primaryClip
            ?.getItemAt(0)?.coerceToText(this)?.toString()
        val url = text?.let { extractUrl(it) }
        if (url.isNullOrBlank()) {
            Toast.makeText(this, R.string.clipboard_empty, Toast.LENGTH_SHORT).show()
        } else {
            binding.etLink.setText(url)
        }
    }

    /** Pulls the first http(s) URL out of pasted/shared text, if any. */
    private fun extractUrl(text: String): String? {
        val match = Regex("https?://\\S+").find(text)
        return match?.value?.trimEnd('.', ',', ')')
    }

    // ---- Downloaded list ----

    private fun refreshList() {
        allTracks = Mp3Downloader.listDownloaded(this)
        tracks = if (selectedFilter == PlaylistStore.ALL) {
            allTracks
        } else {
            allTracks.filter { PlaylistStore.get(this, it.id) == selectedFilter }
        }
        binding.tvEmpty.visibility = if (tracks.isEmpty()) View.VISIBLE else View.GONE
        adapter.setTracks(tracks)
    }

    private fun confirmDelete(track: DownloadedTrack) {
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.confirm_delete))
            .setPositiveButton(R.string.yes) { _, _ ->
                if (PlayerManager.currentTrack?.id == track.id) {
                    PlayerManager.stop()
                }
                if (Mp3Downloader.deleteTrack(this, track)) {
                    PlaylistStore.clear(this, track.id)
                    Toast.makeText(this, R.string.deleted, Toast.LENGTH_SHORT).show()
                    refreshList()
                }
            }
            .setNegativeButton(R.string.no, null)
            .show()
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // ---- List adapter ----

    private class TrackAdapter(
        private val onPlayClicked: (DownloadedTrack) -> Unit,
        private val onDeleteClicked: (DownloadedTrack) -> Unit,
        private val isPlaying: (DownloadedTrack) -> Boolean,
        private val isCurrent: (DownloadedTrack) -> Boolean,
        private val playlistName: (DownloadedTrack) -> String
    ) : RecyclerView.Adapter<TrackAdapter.ViewHolder>() {

        private var tracks: List<DownloadedTrack> = emptyList()

        class ViewHolder(val binding: ItemDownloadBinding) :
            RecyclerView.ViewHolder(binding.root)

        fun setTracks(newTracks: List<DownloadedTrack>) {
            tracks = newTracks
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val binding = ItemDownloadBinding.inflate(
                LayoutInflater.from(parent.context), parent, false
            )
            return ViewHolder(binding)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val track = tracks[position]
            val ctx = holder.itemView.context
            holder.binding.tvTitle.text = track.title
            val playlist = playlistName(track)
            val detail = listOfNotNull(
                playlist.takeIf { it.isNotEmpty() },
                formatDuration(track.durationMs).takeIf { track.durationMs > 0 },
                formatSize(track.sizeBytes).takeIf { track.sizeBytes > 0 }
            ).joinToString(" • ")
            holder.binding.tvDetail.text = detail
            holder.binding.tvDetail.visibility =
                if (detail.isEmpty()) View.GONE else View.VISIBLE
            holder.binding.tvTitle.setTextColor(
                ContextCompat.getColor(
                    ctx,
                    if (isCurrent(track)) R.color.gold else R.color.text_light
                )
            )
            holder.binding.btnPlay.text = ctx.getString(
                if (isPlaying(track)) R.string.pause else R.string.play
            )
            holder.binding.btnPlay.setOnClickListener { onPlayClicked(track) }
            holder.binding.btnDelete.setOnClickListener { onDeleteClicked(track) }
        }

        override fun getItemCount(): Int = tracks.size
    }
}
