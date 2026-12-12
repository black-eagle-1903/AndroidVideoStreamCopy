# Android Video Stream Copy

A tiny Android app that copies selected streams (video/audio) from a video file into a new MP4
**without re-encoding** (a "stream copy" / remux, like Avidemux's *Copy* mode).

Typical use: fix MP4 files from the web (e.g. fragmented MP4 with broken seeking) so that older
players and devices can seek and play them properly.

## Features

- Pick a video, see its streams, check the ones to copy (first video + first audio are preselected)
- Writes the new MP4 directly to the location you choose (no temporary copy, no extra storage)
- The save dialog opens in the source file's folder
- Progress bar, completion notification and "open" button
- No third-party libraries, very small APK
- Requires Android 8.0 (API 26) or newer. UI in English, with Turkish translation

## Limits

Uses Android's built-in `MediaExtractor` / `MediaMuxer`, so it can only write codecs the platform
MP4 muxer supports (e.g. H.264, H.265, AAC). Others (e.g. AC3, DTS audio) fail with an error.

## Build

No local setup needed. Every push to `main` runs the **Build APK** workflow on GitHub Actions.
Open **Actions → latest run → Artifacts**, download `Android-Video-Stream-Copy-apk`, unzip,
and install `Android-Video-Stream-Copy.apk` (allow installs from unknown sources).
