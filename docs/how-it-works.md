# How Siphon works

What happens between a link and a file, on the computer. The phone follows the same order with its own
parts ([`android/`](../android/)): the link itself, then yt-dlp, the site's embed player, pictures, a paper's
own document, and Siphon's browser for the rest.

## From a link to a file

```
URL ─► direct (0.1s) ──► ytdlp (1-5s) ──► sniff: real Chrome (5-30s)
        is the URL         a dedicated       network: every request in every frame
        itself media?      extractor?        capture: blob:/MediaSource bytes in-page
                                             dom:     <video src>, og:video, URLs in HTML
                    │
                    ▼
              [Candidate]  ── the one seam: resolvers produce it, downloaders consume it
                    │
   site → yt-dlp   hls/dash → yt-dlp fragments + page headers
   file → segmented downloader (adaptive, resumable)   capture → ffmpeg remux
```

- **System Chrome over raw CDP, no Playwright.** siphon speaks the Chrome DevTools Protocol
  itself (`resolve/cdp.py`, ~300 lines over one WebSocket) to the Chrome you already have.
  That saved 137 MB (the venv went 239 → 61 MB), drops a Node driver process per run, and
  removes a version pin. Chrome rather than Chromium because Chromium lacks H.264/AAC and
  many players fail silently on it before requesting any media. `SIPHON_CHROME` overrides.
- **HLS master over renditions.** The master lists every quality, including ones the
  player never requested.
- **Ads are blocked at the route layer** (host list + IAB banner sizes), and related-video
  previews scraped from HTML are dropped once the network has found the real stream.

## blob: video

A `blob:` URL is a handle into one tab's memory, so nothing can fetch it from outside.
siphon goes inside the tab instead:

- **MediaSource** (most streaming players): hooks `SourceBuffer.appendBuffer`, records
  every byte the player decodes, plays the video through at 16×, and remuxes the tracks.
  This kicks in automatically when the network pass found nothing fetchable
  (`--capture force` always records; `--capture off` never does).
- **Plain Blob**: grabbed at `URL.createObjectURL`, before the page can revoke it.

Limits: seeking or quality switches during a recording can leave gaps; MSE inside a
Web Worker isn't hooked.

## Segmented downloader

Dynamic segmentation: when a connection goes idle, it steals the back half of
the largest range still in flight. Resume is checkpointed to `<file>.part.json` and
validated against size + ETag.

Parallelism is **adaptive**. It starts with 1 connection and adds one at a time only
while total throughput rises by at least 15%. Measured on a 40 Mbit line, one connection
already saturates the link: fixed 16 connections took 28 s against 6.3 s for one.
More connections only help when each one is capped
(throttling CDNs, file hosts). `-N` sets the ceiling (default 8).

## What it stands on

One excellent project, and the parts it doesn't cover:

- **[yt-dlp](https://github.com/yt-dlp/yt-dlp)** ships 1,700+ site extractors. siphon uses it as a library
  for every site it recognises.
- **Everything else is siphon's own:** a picture engine that opens a post in a browser out of sight, tells its own
  pictures from the ones around it and finds each one's largest copy; a real Chrome that watches the network on pages no
  extractor knows; an in-page recorder for `blob:` and MediaSource video; a browser button that
  downloads what you're looking at; an adaptive segmented downloader with resume; a persistent
  queue; a diagnosis that tells an ISP block from a geofence in seconds instead of hanging; and
  `siphon setup`, which fetches its own dependencies.

New video sites come from yt-dlp, whose community keeps them working as sites change;
siphon inherits each fix the moment you update. See [CONTRIBUTING.md](../CONTRIBUTING.md) for where a
contribution belongs.

## Tests

`uv run pytest` runs the suite (174 tests). The end-to-end tests drive real Chrome against a local
fixture site built with ffmpeg: a late-loaded `<video>`, an XHR-loaded HLS master, an MSE player
fed from obscured URLs (the network pass can't win there, so only capture can), and a revoked
Blob. Every output file is checked with ffprobe for its streams and duration. Each core
mechanism (work-stealing, resume, adaptive growth, the appendBuffer hook, the Blob grab, the
checksum and path guards in `siphon setup`) has been broken on purpose to confirm its test fails.

## Copy-protected media

Siphon doesn't decrypt anything. Where a service plays something only in its own app, Siphon looks for the same thing in the open:
a song's page says which song it is, and that song is searched for by name, artist and length (`engine/sites/Songs.kt`).
