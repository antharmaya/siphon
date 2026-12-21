# Handoff — 2026-12-21

State of Siphon at the end of the laptop session, for whoever picks it up next (a Claude Duet
session or the laptop). Rules and checks: `AGENTS.md`. Direction: `docs/vision-and-direction-2026-12-21.md`.

## Live now

| Piece | State |
|---|---|
| Hub `siphon.antharmaya.com` | Worker version `a5aa474a` (2026-12-21). D1 migrations 0001–0003 applied. `RELAY_MODE=container` |
| Cloud relay (Cloudflare Container) | Runs jobs; reports as `container:cloud` (older heartbeat rows show a hash host). Has Chromium + deno. **Not yet deployed:** commit `3151d87` (curl_cffi impersonation) — needs a hub deploy |
| Laptop relay `siphon-serve.service` | Stopped, still enabled. Retire (disable it, the `siphon-box` tunnel, the `box-relay.antharmaya.com` route) once the cloud relay passes the phone test |
| Android app | 0.4.0, release-signed (new release key), installed on the owner's OnePlus 8T (Android 14) and paired with the hub |

## Done this session (all on `master`)

- Release builds signed with a dedicated release key, never the debug key; one APK per ABI
  (arm64 58 MB) plus universal.
- Android 14+: downloads run as user-initiated data-transfer jobs (no 6 h `dataSync` cap);
  below 14 the foreground service handles `onTimeout` by re-queueing. `engine/DownloadPump.kt`.
- Android: polls the box every 2 s when its SSE stream can't get through (quick tunnels).
- Hub: one heartbeat row per relay (`relays` table) and `jobs.claimed_by`.
- Cloud relay image: Chromium (`SIPHON_CHROME_FLAGS="--no-sandbox --disable-dev-shm-usage"`), deno,
  curl_cffi. Sniff verified in the image at 1 GB / 0.5 CPU.
- **Embed-player fallback** (engine `resolve/embed.py`, phone `engine/EmbedFinder.kt`): when a known
  site's page refuses, find its official embed player (oEmbed link, og:video, twitter:player,
  extractor-claimed iframes, oembed.com registry) and retry yt-dlp with the page as Referer.
  Verified on the engine: `vimeo.com/1251800528` (page needs login) downloads via the player.

## Verified vs not

| Claim | Evidence |
|---|---|
| Engine embed fallback works on Vimeo | Laptop download, ffprobe (video+audio), frame looked at |
| Python checks | ruff clean; unit 50, e2e/serve/api 61, validation+relay+queue green |
| Android JVM tests | 30/30 incl. `EmbedFinderTest` (local server, full discovery) |
| Hub tests | 9/9 Vitest, `npm run check` clean |
| **Phone: UIDT long downloads, SSE polling, embed fallback** | **Not yet run on the device.** Build and test over adb |
| **YouTube from the cloud container** | **Unknown**: datacenter IPs may be bot-blocked. Share a YouTube link to the hub and read the job's `tried` |

## Known bugs, ranked

1. ~~A section clip (`--section`) of an HLS source is written as MP4 bytes with an `.mkv` name.~~
   Fixed by one rule, "the name follows the bytes" (`validate.name_follows_bytes`, phone
   `engine/ContainerNames.kt`): yt-dlp's ffmpeg downloader always writes MP4 for HLS, whatever the
   merged extension. Reproduced and tested with a local two-rendition HLS fixture.
2. ~~`validate.py` is not wired in yet.~~ Wired: the CLI runs `validate.check_outputs()` after every
   download (bytes, then audio-only/compat intent with ffprobe) and moves failures to
   `.siphon-rejected/` (`--no-validate` keeps them); the hub relay re-checks bytes before upload;
   the phone checks every file with `engine/OutputCheck.kt` before saving. `serve` and the relay
   run the CLI, so they inherit the gate.
3. The hub job record keeps `container:<hash>` for jobs claimed before the `cloud` name.
4. Debian Chromium lacks H.264/AAC, so some players won't play during sniff in the container.
   Google Chrome fixes it but its licence terms need checking before it goes in a public image.

## What the owner asked for (product requirements, in force)

1. **The phone app is the core product.** It must be fully capable on its own: no box, hub or
   laptop required. Every resolver step the engine has (direct, yt-dlp, embed fallback, gallery,
   in-app browser sniff) belongs on the phone too. Box, hub and cloud are optional extras.
2. **A world-class one-off downloader, not a pile of site hacks.** A failing site is a sample of a
   delivery pattern. Fix the pattern, test it with fixtures, and measure it with the 200-slot
   corpus (vision §9).
3. **Five ways to run, user's choice, any combination:** phone only · phone + devices on the same
   Wi-Fi · own computer anywhere (Tailscale or Cloudflare Tunnel) · own server/NAS via Docker ·
   Cloudflare only (Worker + R2 + Container). The app must work with any of them, or none.
4. **Pristine onboarding:** one-line installer for the engine; a first-run flow on the phone that
   picks the run mode; pairing by QR or short code.
5. **Docker image = the full engine** for anyone who wants to run everything themselves (resolve,
   download, serve the API, act as a relay), no Cloudflare account needed.
6. **Connectors, ES File Explorer style:** use what people already have (Google Drive, SMB/NAS,
   FTP/SFTP, WebDAV, S3/R2, local folders) as places to save to and browse, from the phone.
7. **A download hub and center:** one place for every job, file and destination across devices.
8. **Logs as good as Claude Code's:** scrollable live engine logs per job (follow-tail, jump to
   latest, step headers, search, secrets redacted), a sticky line count, and an environment block
   for where the job ran (device or relay, versions, network). Engine-level logs and a "doctor" view.
9. **Look and feel:** calm and polished; Phosphor icons. **Before choosing any visual style, icon
   weight or font, show the owner sample sheets to pick from.**
10. **Browser extension:** download everything possible everywhere; the Chrome Web Store build
    alone blocks YouTube (store policy) and the README says why.
11. **Peer-to-peer:** evaluate iroh (Apache-2.0, has Kotlin/Android and Python bindings) for direct
    phone↔box transfer and pairing without a hub; prototype before adopting.
12. **Research task:** study how Soul Browser drives adoption and teaches users its features;
    bring back concrete onboarding and learning patterns. Findings go to the owner, not this repo.

## Next, in order

1. **Phone test over adb** (owner's phone): install the arm64 release (laptop only, needs the key)
   or a debug build; share `https://vimeo.com/1251800528` on-device → expect `embed` in `tried`
   and a playable file; run a >10 min download and lock the phone; share a YouTube link to the hub.
2. **Wire validation** (vision phase 1): `validate_output_against_intent()` in `cli.py`, `download/`,
   `hub_relay.py`; Kotlin mirror in `LocalDownloader.kt` before `completeLocalJob`.
3. **Deploy the hub** for the curl_cffi image (owner runs `cd workers/siphon-hub && npx cf deploy
   --secrets-file .dev.vars`; on the laptop it needs a temporary `DOCKER_CONFIG` with
   `{"auths":{}}` because Docker's `desktop` credential store fails there).
4. Vision phases 2–6 (connectors, Docker self-host compose, auth bridge, organizer, release).

## Gotchas

- `cf` CLI: use its own login; a stray `CLOUDFLARE_API_TOKEN` for another account gives 403 on D1.
- D1 queries: `npx cf d1 query <db-id> --sql "..."`. Pair codes: 10 chars from
  `23456789ABCDEFGHJKMNPQRSTUVWXYZ`, stored as sha256 hex, minted via Access at `/api/pair/code`.
- Gradle on the laptop: cap memory (`systemd-run --user --scope -p MemoryMax=5G`) and
  `--max-workers=1`; at 4 GB the release build's daemon was killed.
