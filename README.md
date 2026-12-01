# MediaDrop

An on-device social media downloader built with **Flutter** (Fluent-inspired Material 3 UI) and **youtubedl-android** (`yt-dlp` + `FFmpeg`) — no third-party proxy server, no ads, and no analytics trackers.

## Features
- **On-Device Extraction:** Powered by [youtubedl-android](https://github.com/junkfood02/youtubedl-android) (`yt-dlp` + `FFmpeg`) running locally.
- **Multi-Platform:** TikTok, Instagram, Facebook, YouTube, X/Twitter, and hundreds of sites supported by `yt-dlp`.
- **Format Options:** Best MP4, 720p MP4, and Audio MP3.
- **Smart Clipboard & Share Sheet:** Auto-detects copied links on resume and accepts links via Android Share.
- **MediaStore Export:** Saves finished downloads directly into `Downloads/MediaDrop` on Android 10-15.
- **Local SQLite History & In-App Updater:** Tracks downloads in `mediadrop.db` and updates `yt-dlp` from Settings.
