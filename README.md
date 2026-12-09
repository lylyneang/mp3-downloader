# Sam MP3 Downloader

ទាញយក MP3 ពី Link (YouTube, Facebook, TikTok…) សម្រាប់ស្តាប់ខ្លួនឯងប៉ុណ្ណោះ។

A small native Android app (Kotlin, single Activity + one foreground Service)
that downloads audio as MP3 and saves it to the phone's **Music/SamMP3**
folder, where any music player can find it. Khmer UI, dark + gold style.

## Features (V1)

- Paste a link (or Share a link to the app from YouTube / a browser)
- Big gold **DOWNLOAD MP3** button — best audio, converted to MP3 (~128 kbps)
- Progress bar + Khmer status text (downloading %, converting, done, or the
  real error message — errors are never hidden)
- List of downloaded MP3s with in-app play/pause (MediaPlayer) and delete
- "Update yt-dlp" button (also runs automatically once on first launch)
- Footer note: សម្រាប់ស្តាប់ខ្លួនឯងប៉ុណ្ណោះ កុំលក់បន្ត
  (for personal listening only, do not resell)

## Features (V1.1 — speaker playback)

UI matches the approved previews (`mp3-downloader-ui-preview.html`):
dark `#141414` + gold `#FFD24A`, Khmer text.

- **Songs screen** ("🎵 បទចម្រៀង" button): all downloaded songs
  (MediaStore scan of Music/SamMP3) with search, playlist filter chips,
  duration + size on every row.
- **4 named playlists**: បទកន្រ្តឹម / បទញ៉ាក់ / សង់ទីម៉ង / បទកំដររោង.
  Every song belongs to one list. After a download finishes, the app ASKS
  which list to save the song in.
- **Speaker screen** (landscape, locked): split in two with a WHITE line
  down the middle. LEFT shows all playlists — tap one, its songs show on
  the RIGHT. Switching playlists never changes what is playing; only
  tapping a DIFFERENT song does.
- **Full player**: play/pause, next/previous, seek bar, Play All, shuffle,
  repeat (off / all / one).
- **Background playback**: a foreground `PlayerService` with a media
  notification (Previous / Play-Pause / Next / Stop), so music keeps
  playing through the Bluetooth speaker when the phone is locked.
- **Persistent mini-player bar**: the small gold bar (Previous / Play-Pause
  / Next / Close + song title) sits above the song list and stays visible
  on EVERY screen until the user closes it (✕ stops playback).

## How it works

- Engine: [youtubedl-android 0.18.1](https://github.com/yausername/youtubedl-android)
  (yt-dlp for Android, GPL-3.0) — `library` + `ffmpeg` modules from Maven Central.
- The yt-dlp binary bundled in 0.18.1 is **2025.11.12** (13 months old at the
  time of writing). The app self-updates it at runtime on first launch
  (`updateYoutubeDL(NIGHTLY)`) and offers a manual update button, because
  video sites change their pages often.
- Download runs in a foreground `DownloadService` on a background thread, so
  it survives screen rotation. The file is first downloaded to the app cache,
  then copied into MediaStore (`Music/SamMP3`, scoped storage, API 30+).
- No server, no uploads, no payments, no ads, no Play Store code.

## Honest limits

- The library has **no curl-cffi**, so Instagram / TikTok / Facebook links
  may sometimes fail or need cookies. When a download fails, the app shows
  the yt-dlp error text in the status line.
- The 0.18.1 native `.so` files may not be **16KB page-size aligned**
  (upstream PR #350 is open). This is noted, not blocking, for V1.

## Build

```bash
./gradlew assembleDebug
```

Requires Android SDK (compileSdk 36, minSdk 24, targetSdk 36, AGP 8.5.2,
Kotlin 2.0.20, Gradle 8.7 via the wrapper). GitHub Actions builds this repo
with GameCI-style Android workflow — see `.github/workflows/` (added by the
build lead).

## License

GPL-3.0 — see [LICENSE](LICENSE). This is required because youtubedl-android
is GPL-3.0; the repo is public under the same license.
