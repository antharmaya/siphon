# Siphon — Vision, Direction & Next-Agent Blueprint (2026-12-21)

**Thesis:** *One sink for any download, built with the calm craft of a modern consumer app and the
composability of a developer tool* — simple enough that anyone pastes or shares a link and gets the
real file; deep enough that a power user can script it, plug in storage/resolvers, scrape threads
and channels, archive authenticated sessions safely, and run the whole stack across phone, desktop,
browser, Docker, and Cloudflare in sync.

This document supersedes the early feature list in [`roadmap-2026-10-10.md`](roadmap-2026-10-10.md)
for strategic direction and serves as the concrete handoff for the next agent.

---

## 1. Competitive Research: Why Every Existing Tool Falls Short

| Tool | What it nails | Where it loses real users |
|---|---|---|
| **IDM** | Adaptive dynamic segmentation, instant speed, resume, browser grabber | Windows-only, dated UI, no extractor ecosystem, no cloud/mobile sync |
| **JDownloader 2** | Bulk link grabber, filehoster plugins, containers (DLC/CCF), caps | Heavy Java UI, awkward self-hosting (VNC/MyJD), no modern channel DVR |
| **Motrix / aria2c** | Clean GUI over multi-protocol (HTTP/FTP/BitTorrent) | Weak on modern streaming sites (no `yt-dlp` / `blob:` / `gallery-dl`), desktop-only |
| **yt-dlp / gallery-dl** | 1,700+ site extractors, SponsorBlock, clips, full-res image posts | CLI-only, no unified queue/vault/mobile/plugin UI, manual cookie hygiene |
| **Pinchflat / NGX** | Lightweight single-container YouTube channel/playlist DVR to NAS | Optimized for recurring feeds, awkward for arbitrary one-off/social links |
| **TubeArchivist** | Full-text search across transcripts, subtitles, comments; Plex/Jellyfin | Heavy multi-container stack (Elasticsearch + Redis, 4 GB+ RAM) |
| **ArchiveBox** | Long-term web snapshots (HTML, PDF, media, text) | Bookmark archiver UX, not a fast daily downloader or media library |
| **MeTube / yt-dlp Web UI** | Quick paste-URL Docker box | Stateless dropzone; no sync, no multi-storage connectors, no auth bridge |
| **Seal / YTDLnis / 1DM** | Android Material 3 (`yt-dlp`) or built-in browser sniffer | Siloed on phone; no desktop/cloud sync, no real R2/NAS/FTP connector layer, brittle on X/auth walls |

**The gap Siphon owns:** *No single product combines* (1) IDM-level adaptive segmented speed + resume,
(2) `yt-dlp` + `gallery-dl` + real browser `blob:`/MSE capture, (3) **deterministic validation that
the saved file actually matches what the user asked for**, (4) **one synced library across CLI,
desktop, extension, Android, Docker, and Cloudflare**, (5) **pluggable storage connectors (R2, Drive,
NAS/SMB, FTP/SFTP, WebDAV, S3)** via one screen, and (6) **safe, explicit authenticated session
handling** for private/login-only content.

---

## 2. Core Design Principles ("Pro & Simpleton Alike")

1. **Zero-friction default, full power one layer down.**
   - Default view: paste or share a link → get the real file → see a calm status ring and Open/Share.
   - Progressive disclosure ("More" / CLI flags / JSON API / plugin configs): presets, exact format
     selectors, sections, SponsorBlock, resolver override, cookies, storage target, naming templates,
     automation rules.
2. **Choice of *where it runs* AND *where it lands*.**
   - Compute (execution) and storage (destination) are independent axes. A user can resolve on their
     laptop and land in R2, resolve in the Cloudflare Container and pull to their phone, or run
     100% locally onto a NAS over SMB/SFTP with zero cloud involvement.
3. **Never lie with a green checkmark.**
   - Every completed job passes deterministic validation against **user intent** before entering
     `done`. A 786 B CMAF init segment, an HTML login page, an empty file, a UI animation saved
     for an image post, or an obfuscated error like `pa0` is a **bug and a test failure**.
4. **Local-first privacy & honest boundaries.**
   - No account required, no telemetry, no forced cloud.
   - Cookies/tokens are domain-scoped, never logged, never committed, and stay on-device / on-Box
     unless the user explicitly opts in.
   - DRM (Widevine / PlayReady / FairPlay) is detected and explained honestly — never faked.
5. **Compose with proven engines, own the seams.**
   - `yt-dlp` / `gallery-dl` for extractors; `rclone` (and `rclone rcd`) for 70+ storage protocols;
     `ffmpeg`/`ffprobe` for muxing and verification; `offgrid-sync` pattern (SQLite triggers + D1
     change log) for cross-device sync.

---

## 3. Real Validation Against User Intent (Anti-Silent-Failure Contract)

Real bugs caught during this repo's build (all must stay permanently guarded by tests):

- **786 B CMAF init segment saved as `.mp4`** (`ftypiso5...cmf2dash`, `moov` box with **no `mdat`**)
  grabbed by the Android WebView sniffer on X.
- **HTML login wall / JSON error / HLS `#EXTM3U` playlist saved with a `.mp4` extension** when a
  direct fetch returns `200 OK` with misleading headers or path.
- **R8-obfuscated exception class name (`pa0`) shown to users** when `org.apache.commons.compress`
  was stripped in release builds.
- **UI animation loop video saved for an image-only post** when an extractor says "no video" and
  fallback sniffs page chrome.
- **Stale bundled `yt-dlp 2025.11.12`** silently failing on X/Twitter GraphQL changes.
- **Cloudflare `error code: 1010`** blocking default `Python-urllib` User-Agents.
- **Android `dataSync` foreground service time limit** killing long downloads.
- **SSE stream silently stalling** behind proxies without polling/resume fallback.

### The Validation Gate (`src/siphon/validate.py` + Kotlin mirror)

Every job output **must** pass before a runner (CLI, `siphon serve`, `hub_relay`, Container,
Android `DownloadPump`) marks it `done`:

1. **Byte-level container sniff (`inspect_media_bytes`)**:
   - Reject `0`-byte files and unreadable paths.
   - Reject HTML (`<!doctype html`, `<html`), JSON error objects (`{"error": ...}`), XML/DASH MPD,
     and HLS `#EXTM3U` playlists when a binary media extension (`.mp4`, `.mkv`, `.webm`, `.mp3`,
     `.m4a`, `.png`, `.jpg`, etc.) was expected.
   - Parse top-level ISO-BMFF boxes on `.mp4`/`.m4v`/`.m4a`/`.mov` files: **reject init-only CMAF
     segments** (`ftyp` + `moov` with zero `mdat` box).
   - Verify magic bytes match claimed media family (EBML for `.mkv`/`.webm`, PNG/JPEG/WebP/GIF
     headers, `%PDF-`, `ID3`/MPEG frame sync for `.mp3`).
2. **Intent parity check (`validate_output_against_intent`)**:
   - `audio=True` → probed streams must contain audio and must not be video-only.
   - `preset="compat"` → output container is `.mp4` and (when `ffprobe` data is provided) video is
     H.264 (`h264`/`avc1`) and audio is AAC (`aac`/`mp4a`).
   - `expect_images=True` → must not return a lone `.mp4`/`.webm` UI loop with zero image files.
   - Minimum duration / size sanity when `expect_video=True`.
3. **Human-facing error check (`validate_error_message`)**:
   - Reject empty strings, bare obfuscated identifiers (`pa0`, `a1`), or raw Java/Python tracebacks
     at UI boundaries; map known classes to actionable explanations.
4. **Release & config regression checks** (`tests/test_intent_validation.py`):
   - `Candidate.to_json()` never exposes `Cookie` headers.
   - `jobs.build_args()` rejects unknown/injected flags and invalid presets/formats.
   - `android/app/proguard-rules.pro` keeps `com.yausername.**`, `org.apache.commons.compress.**`,
     `org.apache.commons.io.**`, and `com.fasterxml.jackson.**`.
   - `workers/siphon-hub/cloudflare.config.ts` never ships `DEV_NO_ACCESS` enabled.
   - Versions across `pyproject.toml`, `src/siphon/__init__.py`, `extension/manifest.json`,
     `extension/host/siphon_host.py`, and `android/app/build.gradle.kts` stay synchronized.

**Next agent task:** Wire `siphon.validate.validate_output_against_intent()` into `cli.py`,
`download/`, and `hub_relay.py` post-download step (with a clear `--no-validate` escape hatch only
for raw non-media files), and port the identical byte/MP4-box check into Android `LocalDownloader.kt`
+ `VaultClient.kt`.

---

## 4. All-Surface Sync With Choice to Choose

Every surface shares the **same job & library model**:

```text
Execution target (per job or default)       Storage target (per job or default)
├── on-device (Phone / Laptop / CLI)   ──►  ├── local folder / Downloads/Siphon
├── home box (siphon serve + Tunnel)   ──►  ├── SSD / HDD offload path
├── docker self-host box               ──►  ├── Cloudflare R2 (siphon-vault)
├── cloudflare edge (siphon-hub)       ──►  ├── Google Drive / Dropbox / OneDrive / MEGA
└── cloudflare container (siphon-relay)──►  ├── S3 / Backblaze B2 / MinIO
                                            ├── NAS (SMB / NFS)
                                            └── FTP / SFTP / WebDAV
```

### Sync & Self-Host Architecture

1. **Docker Compose first-class self-host (`docker/compose.yml`)**:
   - Single repo-root image (`siphon-engine`) bundling `siphon serve`, `yt-dlp`, `gallery-dl`,
     `ffmpeg`/`ffprobe`, Chromium, `deno`, and optional `rclone rcd` sidecar.
   - Works identically on a home NAS (Synology/Unraid/TrueNAS), Raspberry Pi 5, VPS, or laptop.
   - Exposes `/api/v1/*`, `/api/vault/*` (optional), and connects to `siphon-hub` via `RELAY_MODE=tunnel`
     OR stands completely standalone with zero Cloudflare account.
   - Read-only secret mount for `cookies.txt` (copied into a tmpfs scratch jar per job so `yt-dlp`
     write-back never corrupts or leaks the baseline file).
2. **Offline-first cross-device library sync (`offgrid-sync` pattern)**:
   - Migrate `siphon-db` (D1) and local SQLite (`store.py`, Android Room/SQLite) to share `sync_log`
     change cursors (`seq`), `items`, `collections`, `rules`, `archive_ids`, `connectors` (metadata
     only — secrets stay on the node or encrypted), and `updated_at` conflict detection.
   - Binaries never ride inside D1/sync rows: rows carry connector ID + object key + SHA-256 +
     provenance (`source_url`, `author`, `title`, `created_at`).
   - Any device can **Stream** (Range-capable signed GET), **Pull locally**, **Copy to another
     connector** (e.g. R2 → NAS or Phone → Google Drive), or **Delete everywhere / local only**.
3. **Relay choice & fallback chain**:
   - User-ordered strategy per device, e.g.:
     `device → home-box (tunnel) → cloudflare-edge → cloudflare-container`.
   - Each job records *which* node resolved it, *which* resolver won, *why* earlier ones declined,
     and *where* the validated bytes landed.

---

## 5. Connectors & Plugins Screen (Unified Across Android, Desktop, Web)

### Storage Connector SPI

Define one small contract (`connectors/` in Python, `Connector` interface in Kotlin & Hub TS):

```text
Connector {
  id, kind, label, scope (device | box | hub)
  capabilities: { multipart, presign, range_read, delete, list, oauth, local_mount }
  test() -> { ok, latency_ms, free_bytes?, error? }
  put(local_path, remote_key, progress) -> { key, size, sha256 }
  get(remote_key, local_path, range?)
  list(prefix, cursor)
  delete(remote_key)
}
```

### Backends (Zero Reinventing)

- **Built-in native**: Local Folder / Downloads, SSD/HDD Offload (`min_free_gb` rule), Cloudflare R2
  (`siphon-vault` S3 presigned multipart).
- **Via `rclone rcd` JSON-RPC** (spooled safely to disk for non-random-write protocols like FTP/SFTP,
  VFS-safe with retry/backoff for Google Drive 429s):
  - **NAS / Home Server:** SMB (`smb`), NFS/local mount, **FTP / FTPS**, **SFTP (SSH key or password)**,
    **WebDAV** (Nextcloud, Synology, OwnCloud).
  - **Cloud Drives:** Google Drive, Dropbox, OneDrive, MEGA, pCloud, Box.
  - **Object Storage:** S3, Backblaze B2, MinIO, Cloudflare R2, Wasabi.
- **No-secret-leak rule:** Credentials live in `rclone.conf` (`0600`), Android Keystore, or Worker
  secrets — **never** returned by `GET /api/connectors` (masked status + last tested timestamp only).

### Resolver & Post-Processor Plugins

- **Resolver plugins** drop straight into the existing `Candidate` seam (`src/siphon/models.py`):
  manifest entry (`id`, `match_patterns`, `capabilities`, `requires_auth`, `entrypoint`) discovered
  from `~/.local/share/siphon/plugins/` (or configured repo).
- **Post-processor / Organizer plugins**: naming templates (`{site}/{author}/{date}_{title}.{ext}`),
  sidecar `.json`/`.nfo` for Plex/Jellyfin, subtitle/transcript extraction, webhook/ntfy/Telegram
  completion ping, auto-archive, opt-in ffmpeg remux/transcode.

### Screen UX (Simpletons + Pros)

- **Top row:** Quick preset tiles with crisp icons & status dots:
  `This Device` · `Cloudflare R2` · `Google Drive` · `My NAS (SMB)` · `SFTP / FTP` · `WebDAV` ·
  `S3 / B2` · `Add Plugin…`
- **Each connector card shows:** Status (`Connected` / `Offline` / `Needs sign-in`), Free/Used space
  when available, Last sync/test time, **Test** button, **Set Default** toggle, and an expandable
  **Advanced** section (path template, bandwidth cap, `delete local after upload`, raw rclone flags,
  retention policy, allowed domains).
- **Never expose raw errors or tokens** in the card; show a clear fix action (e.g. *"Reconnect Google
  Drive"*, *"Check SSH port 22 on 192.168.1.20"*).

---

## 6. Authenticated / Login-Only / Private Content (Done Right)

Downloading a video that only appears after logging in (private X/IG posts, courses you paid for,
members-only YouTube, internal portals, gated Slack/Drive/Loom links) must work cleanly **without
exposing your main account or sending raw session cookies carelessly**:

| Path | How it works | Default trust boundary |
|---|---|---|
| **1. Browser Extension Session Bridge** | Click the button on a logged-in page → extension captures **only that origin's** active media URL + `Referer` + `Origin` + `User-Agent` + scoped `Cookie` header and passes it via Native Messaging directly to local `siphon` (or paired home Box over Tailscale/Tunnel). | Stays on your own machine/home Box. `Cookie` is stripped from logs & `to_json()`. |
| **2. Android In-App Sign-In (`WebViewSniffer`)** | User signs in once inside Siphon's in-app WebView; toggle *"Use my in-app sign-in"* (off by default) attaches cookies **only for the matching domain** to `yt-dlp` / `SegmentedDownloader`. | Stays on the phone (Android WebView cookie jar). |
| **3. Local Browser / Alt-Account `cookies.txt`** | `siphon --cookies-from-browser firefox` (or closed Chromium) or a clean-room alt-account `cookies.txt` (`chmod 600`). In Docker/Container, mount read-only and copy to a per-job scratch file so `yt-dlp` write-back never mutates the baseline secret. | Explicit user opt-in; never committed or logged. |
| **4. Private-Mode Routing Guard (`requires_auth`)** | Any job flagged with cookies/auth stays strictly on **Device** or **Home Box**. It is **refused** from forwarding to third-party or shared cloud relays unless the user explicitly enables *"Allow forwarding session cookies to my own Cloudflare Container"*. | Fails closed (privacy first). |

**Honest UX for auth failures:** Distinguish clearly between:
- *Needs login* → offer one-tap **"Open in Browser & Sign In"** (Android WebView / Desktop Chrome `-B`) or **"Attach site login"**.
- *Session expired / rotated* → explain token rotation and link to clean-room refresh.
- *DRM protected* → state key system (`Widevine`/`FairPlay`/`PlayReady`) and explain Siphon does not decrypt DRM.
- *ISP sinkhole vs geofence* → keep existing `netcheck` diagnosis with proxy suggestion.

---

## 7. Full-Fledged Online Scraper, Puller & Data Organizer

Beyond one-off URLs, evolve Siphon into a lightweight, zero-bloat personal media & knowledge puller
(Pinchflat's DVR simplicity + ArchiveBox's breadth, **no Elasticsearch RAM tax**):

1. **Multi-shape ingestion:**
   - Single URL (video, audio, image, file, PDF, archive)
   - Mixed posts & threads (all images + videos + text caption/metadata as sidecar JSON/Markdown)
   - Playlists & bulk lists (`urls.txt`, clipboard watcher, JDownloader-style link grabber)
   - **Watchlists / Feeds (lightweight DVR):** channels, playlists, RSS/Atom, creator feeds checked
     on a schedule (Cron / systemd timer / Worker alarm), skipping already-seen IDs via archive table.
   - **Web Article / Snapshot mode (opt-in):** clean Reader-mode Markdown + PDF + embedded media
     for docs/blogs/newsletters alongside videos.
2. **Organization & Search (SQLite FTS5):**
   - Index title, author, source URL, domain, tags, category, caption/description, subtitles/VTT
     transcript, notes, file hash, and storage connector(s).
   - **Instant full-text search** across all devices — even when the video itself lives in R2 or on
     a sleeping NAS.
3. **Auto-Routing Rules:**
   - Simple human-readable rules editable in the UI or `rules.toml`:
     - `site == "youtube.com" and duration > 1800` → `preset: small`, `dest: nas:/Media/LongForm`
     - `site == "x.com" and kind == "gallery"` → `dest: r2:photos/x/{author}/`, `tags: ["thread"]`
     - `has_auth == true` → `exec: device-or-home-box`, `dest: local`
     - `local_free_gb < 15` → auto-offload oldest verified items to NAS/R2 (matches SSD offload).
4. **Deduplication & Provenance:**
   - Content hash (`SHA-256`) + extractor archive ID (`youtube:dQw4w9WgXcQ`) prevent re-downloading
     across devices.
   - `siphon.jsonl` provenance stays universal across CLI, Box, Android, and Hub D1 exports.

---

## 8. Phased Execution Plan for the Next Agent

| Phase | Scope | Acceptance Gate |
|---|---|---|
| **1. Wire validation & parity** | Hook `src/siphon/validate.py` into `cli.py`, `download/`, and `hub_relay.py`; mirror byte/MP4-box + error validation in Android `LocalDownloader.kt` & `VaultClient.kt`. | Bad fixtures (786 B CMAF init, HTML-as-MP4, JSON-as-MP4, HLS-as-MP4, `pa0`) never reach `done` anywhere. |
| **2. Connectors API & UI** | Add `src/siphon/connectors/` (`rclone rcd` wrapper + local + R2 native + SMB/FTP/SFTP/WebDAV presets), `/api/v1/connectors` (`GET`/`POST`/`test`/`DELETE`, secrets masked), and **Connectors & Plugins** screen on Android, Desktop Qt, and Hub web UI. | Test real upload/download/delete against local folder, mock FTP/SFTP/WebDAV, and R2 vault. |
| **3. Docker self-host & sync parity** | Ship `docker/compose.yml` (siphon engine + optional `rclone rcd` + Chromium + deno + read-only cookie mount) and add `offgrid-sync` `sync_log` + `seq` cursor across D1/SQLite/Android so Device, Box, Container, and Docker stay in sync. | Fresh `docker compose up` pairs with Android & Extension cleanly and syncs queue + library state. |
| **4. Safe auth bridge & login UX** | Extension domain-scoped session handoff for native host/home Box, `requires_auth` routing guard (fail closed before cloud relays), clean-room cookie guidance, and Android one-tap "Open & Sign In" recovery flow. | Verify private-auth routing refuses cloud relay when guard is on; verify cookies never appear in logs/`to_json()`. |
| **5. Organizer, Watchlists & FTS5** | Add SQLite FTS5 search over titles/captions/subtitles/tags, rule-based auto-routing (`rules.toml` + UI), scheduled watchlists/RSS, and optional article/PDF snapshot mode. | End-to-end test: add feed → fetch once → rerun skips duplicate → full-text search finds subtitle phrase. |
| **6. Live release & device check** | Bump version across all 5 manifests together, build signed per-ABI APKs + wheel/sdist + extension zips, deploy `siphon-hub` (verify Container relay + `tunnel` fallback live), stream-install `arm64-v8a` APK over `adb`, test a real public X video + multi-photo thread + login-gated page + R2 backup. | All Python, Hub Vitest, Android JVM tests green; real phone screenshot & live downloads verified. |

### Guardrails for Every Future Agent
- **Never commit secrets** (`.dev.vars`, `*.token`, `hub.json`, `cookies.txt`, keystores).
- **Never push `pre-public` branch**; push only feature branches or `master` + version tags.
- **No silent AI hallucinations:** validate every downloaded artifact against bytes + user intent and
  verify live endpoints/APKs before claiming completion.
- **Keep `tests/test_intent_validation.py` green** on every PR.

---

## 9. The 200-Site Capability Corpus & Webpage Asset Engine

To make Siphon reliably pull *any downloadable asset or object from any webpage* without brittle
one-off site hacks, evaluate Siphon against a **200-slot Coverage Corpus** split across **10
technical delivery archetypes** (20 targets per bucket):

| # | Archetype (20 slots each = 200) | Core technical pattern to master |
|---|---|---|
| 1 | **Major video platforms** (YouTube-class) | DASH/AV1/H.264 splitting, JS signature challenges (`deno`), chapters, subs, SponsorBlock, age/member auth |
| 2 | **Vimeo-like / pro & embed hosts** (Vimeo, Wistia, Loom, Mux, Bunny Stream, Cloudflare Stream, JW Player, Video.js, Kaltura, Brightcove, PeerTube, Dailymotion, Rumble) | Cross-origin iframe embeds, `Referer`/`Origin`-gated CDNs, signed HLS/DASH masters, player config JSON scraping |
| 3 | **Social & mixed posts** (X, Instagram, Reddit, TikTok, Threads, Bluesky, Mastodon, LinkedIn, Pinterest, Facebook, Tumblr) | Mixed video + multi-image galleries, syndication/GraphQL APIs, canonical URL dedupe, caption/thread sidecars |
| 4 | **Livestreams & clip platforms** (Twitch, Kick, YouTube Live, generic HLS live) | Sliding-window HLS/DVR playlists, wait-for-live retry, bounded `--live-duration` recording, VOD recovery |
| 5 | **Audio, podcast & music hosts** (SoundCloud, Bandcamp, Mixcloud, RSS/Atom feeds, Audius, Internet Archive) | Cover art + ID3/Vorbis tags, RSS enclosure scraping, HLS audio-only streams |
| 6 | **Image, gallery & portfolio hosts** (Imgur, Flickr, DeviantArt, ArtStation, Pixiv, Behance, Unsplash, Wikimedia Commons, booru-class) | Full-res original URL rewrite (`?name=orig`), pagination/infinite-scroll cursors, bulk rate limiting |
| 7 | **Ad-heavy / tube-player archetypes** (tested via synthetic fixtures + user-supplied private corpus — no explicit URLs in git) | Pre-roll/popunder/IAB ad stripping, obfuscated player JS configs, tokenized HLS + AES-128 keys, multi-quality selector parsing, age-gate interstitial handling |
| 8 | **Documents, academic & open data** (arXiv, Zenodo, Hugging Face, GitHub Releases, OSF, NASA, government CSV/Parquet/ZIP portals) | Multi-connection adaptive `Range` downloads, `ETag`/checksum resume, archive/directory crawlers, MIME verification |
| 9 | **Cloud / file-hoster & transfer links** (Drive, Dropbox, OneDrive, MEGA, WeTransfer, MediaFire, Gofile, Pixeldrain) | Interstitial confirm tokens, redirect chains, quota/429 backoff, direct API vs browser handoff |
| 10 | **Arbitrary webpage assets & hostile players** | Lazy `<video>`/`<source>`, XHR `.m3u8`/`.mpd`, `MediaSource`/`blob:` capture, revoked `Blob`, Shadow DOM players, nested iframes, PDF/SVG/image asset extraction, **negative DRM tests** (Widevine/FairPlay/PlayReady) |

### Keeping CI Deterministic & the Repo Clean

- **In-repo CI (`tests/test_e2e.py` + `tests/test_intent_validation.py`):** Test every delivery
  pattern above against **local deterministic `ffmpeg`-built fixtures** (zero flakiness, zero
  external rate limits, zero copyrighted or explicit URLs committed to a public MIT repo).
- **Opt-in live compatibility eval (`scripts/eval_corpus.py`, next agent task):** Reads a
  **local/private `corpus.toml`** supplied by the user (outside git), runs `-F`/`-j` probe +
  optional small test download + `siphon.validate.validate_output_against_intent()`, and emits a
  machine-readable report per archetype:
  - `pass` (validated bytes + intent parity),
  - `auth_required`, `drm_protected`, `isp_blocked`, `geofenced`, `extractor_broken`, or
    `invalid_output` (caught by byte/box/stream check).
- **Outcome:** Instead of chasing anecdotes one site at a time, every failing archetype points
  directly to a generic resolver upgrade (better iframe/Shadow-DOM discovery, cleaner HLS master
  ranking, smarter asset walker, or upstream `yt-dlp`/`gallery-dl` update) that unlocks dozens of
  sites at once.
