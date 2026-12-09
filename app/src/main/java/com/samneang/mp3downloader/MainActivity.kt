package com.samneang.mp3downloader

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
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
 * Single screen: paste a link -> DOWNLOAD MP3 -> file lands in
 * Music/SamMP3 and appears in the list below, playable in-app.
 *
 * Download work lives in [DownloadService] (foreground service, survives
 * rotation). This Activity only shows progress and owns the list + player.
 */
class MainActivity : AppCompatActivity(), DownloadService.DownloadListener {

    private lateinit var binding: ActivityMainBinding
    private val tracks = mutableListOf<DownloadedTrack>()
    private lateinit var adapter: TrackAdapter

    private var mediaPlayer: MediaPlayer? = null
    private var playingId: Long? = null

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* notification is a bonus; download works without it */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        adapter = TrackAdapter(
            tracks,
            onPlayClicked = { track -> togglePlay(track) },
            onDeleteClicked = { track -> confirmDelete(track) },
            isPlaying = { track -> playingId == track.id }
        )
        binding.rvDownloads.layoutManager = LinearLayoutManager(this)
        binding.rvDownloads.adapter = adapter

        binding.btnPaste.setOnClickListener { pasteFromClipboard() }
        binding.btnDownload.setOnClickListener { startDownload() }
        binding.btnUpdateYtDlp.setOnClickListener {
            binding.tvStatus.text = getString(R.string.updating_ytdlp)
            DownloadService.startYtDlpUpdate(this)
        }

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
        refreshList()
    }

    override fun onPause() {
        super.onPause()
        if (DownloadService.listener === this) DownloadService.listener = null
    }

    override fun onDestroy() {
        super.onDestroy()
        mediaPlayer?.release()
        mediaPlayer = null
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
        }
    }

    override fun onYtDlpUpdated(message: String) {
        binding.tvStatus.text = message
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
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

    // ---- Downloaded list + player ----

    private fun refreshList() {
        tracks.clear()
        tracks.addAll(Mp3Downloader.listDownloaded(this))
        binding.tvEmpty.visibility = if (tracks.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
    }

    private fun togglePlay(track: DownloadedTrack) {
        if (playingId == track.id) {
            mediaPlayer?.pause()
            playingId = null
            adapter.notifyDataSetChanged()
            return
        }
        mediaPlayer?.release()
        mediaPlayer = MediaPlayer().apply {
            setDataSource(this@MainActivity, track.uri)
            setOnCompletionListener {
                playingId = null
                adapter.notifyDataSetChanged()
            }
            prepare()
            start()
        }
        playingId = track.id
        adapter.notifyDataSetChanged()
    }

    private fun confirmDelete(track: DownloadedTrack) {
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.confirm_delete))
            .setPositiveButton(R.string.yes) { _, _ ->
                if (playingId == track.id) {
                    mediaPlayer?.release()
                    mediaPlayer = null
                    playingId = null
                }
                if (Mp3Downloader.deleteTrack(this, track)) {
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
        private val tracks: List<DownloadedTrack>,
        private val onPlayClicked: (DownloadedTrack) -> Unit,
        private val onDeleteClicked: (DownloadedTrack) -> Unit,
        private val isPlaying: (DownloadedTrack) -> Boolean
    ) : RecyclerView.Adapter<TrackAdapter.ViewHolder>() {

        class ViewHolder(val binding: ItemDownloadBinding) :
            RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val binding = ItemDownloadBinding.inflate(
                LayoutInflater.from(parent.context), parent, false
            )
            return ViewHolder(binding)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val track = tracks[position]
            holder.binding.tvTitle.text = track.title
            holder.binding.btnPlay.text = holder.itemView.context.getString(
                if (isPlaying(track)) R.string.pause else R.string.play
            )
            holder.binding.btnPlay.setOnClickListener { onPlayClicked(track) }
            holder.binding.btnDelete.setOnClickListener { onDeleteClicked(track) }
        }

        override fun getItemCount(): Int = tracks.size
    }
}
