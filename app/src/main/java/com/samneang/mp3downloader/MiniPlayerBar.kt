package com.samneang.mp3downloader

import android.view.View
import com.samneang.mp3downloader.databinding.MinibarBinding

/**
 * The small gold play bar (Previous / Play-Pause / Next / Close + song
 * title) from the approved UI previews. One instance lives on every
 * screen (download screen + speaker screen) and all of them show the
 * SAME state, because they all listen to [PlayerManager].
 *
 * It is visible whenever a song is loaded, on every screen, until the
 * user closes it (✕) — closing stops playback. Switching playlists
 * never touches it: it only changes when a DIFFERENT song is tapped.
 */
class MiniPlayerBar(private val binding: MinibarBinding) : PlayerManager.Listener {

    private val root: View = binding.root

    fun bind() {
        binding.mbPrev.setOnClickListener { PlayerManager.prev() }
        binding.mbPlayPause.setOnClickListener { PlayerManager.togglePlayPause() }
        binding.mbNext.setOnClickListener { PlayerManager.next(manual = true) }
        binding.mbClose.setOnClickListener { PlayerManager.stop() }
        PlayerManager.addListener(this)
        update()
    }

    fun unbind() {
        PlayerManager.removeListener(this)
    }

    override fun onStateChanged() {
        update()
    }

    private fun update() {
        val track = PlayerManager.currentTrack
        root.visibility = if (track == null) View.GONE else View.VISIBLE
        if (track != null) {
            binding.mbTitle.text = track.title
            binding.mbPlayPause.text = if (PlayerManager.isPlaying) "⏸" else "▶"
        }
    }
}
