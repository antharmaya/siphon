# Siphon for Android — Research & Architecture (2026-12-21)

## Competitive Landscape (Android "Download Anything" Apps)

| App | Core strength | Where it stops |
|---|---|---|
| **Seal** | Clean Material 3 Compose UI, `yt-dlp` via `youtubedl-android`, quick Video/Audio sheet | `yt-dlp` only; no browser network/`blob:` sniffer; no multi-device box sync |
| **YTDLnis** | Deep `yt-dlp` queue, format picker, SponsorBlock, live notifications, Share quick-download | `yt-dlp` only; heavy config surface; no standalone direct-file segmented/WebView sniffer |
| **1DM** | Built-in browser sniffer, multi-threaded HTTP chunk downloader, link interception | Weak on modern extractor sites (`yt-dlp` / X / YouTube / SponsorBlock); ads/proprietary |

## Why Siphon for Android is Different

Siphon brings the CLI's **"one sink for any download"** model to Android in native Kotlin + Jetpack Compose:

1. **Share-Sheet First (`ACTION_SEND` / `ACTION_VIEW`)**: Sharing any post/video from X, YouTube, Instagram, Reddit, or a browser opens a Material 3 Quick Grab sheet right over context, remembering your last quality preset (`Best`, `Compat`, `Small`, `Archive`), audio-only toggle, review-first toggle, and target.
2. **Three-tier On-Device Pipeline (works offline from any PC)**:
   - **Direct / Multi-part HTTP (`OkHttp` `Range`)** for plain files saved straight to `Downloads/Siphon` via `MediaStore`.
   - **`yt-dlp` + `ffmpeg` + `aria2c`** (`io.github.junkfood02.youtubedl-android:0.18.1`) for 1,700+ sites, format review (`getInfo`), SponsorBlock, section clips, and metadata/chapter embedding.
   - **In-App WebView Sniffer** (`shouldInterceptRequest` + injected `MediaSource.appendBuffer` / `URL.createObjectURL` capture hook) for pages and embedded players that `yt-dlp` doesn't know.
3. **First-class Siphon Box Client (`docs/api-v1.md`)**: Pairs with any `siphon serve` machine (Tailscale, Cloudflare tunnel, LAN, or `adb reverse`) via 8-digit pairing code or Bearer token, streams live SSE events (`Last-Event-ID`), pulls finished files to Android `Downloads/Siphon` (`Save on phone`) or keeps them on the Box / Cloud (`rclone`), and shares one queue across CLI, Qt desktop app, browser extension, and phone.
4. **Diagnosis & Provenance**: Every job records which resolvers were tried (`tried`), what succeeded (`chosen`), logs, and appends to `siphon.jsonl`.
