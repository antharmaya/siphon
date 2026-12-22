# Handoff — 2026-12-21

State of Siphon at the end of the laptop session, for whoever picks it up next (a Claude Duet
session or the laptop). Rules and checks: `AGENTS.md`. Direction: `docs/vision-and-direction-2026-12-21.md`.

## Live now

| Piece | State |
|---|---|
| Hub `siphon.antharmaya.com` | Worker version `96479385` (2026-12-22). D1 migrations 0001–0003 applied, none pending. `RELAY_MODE=container` |
| Cloud relay (Cloudflare Container) | Runs jobs; reports as `container:cloud`. Has Chromium, deno and curl_cffi (deployed 2026-12-22) |
| Laptop relay `siphon-serve.service` | Stopped, still enabled. Retire (disable it, the `siphon-box` tunnel, the `box-relay.antharmaya.com` route) once the cloud relay passes the phone test |
| Android app | 0.4.0 at master `2a343f1` (PRs 4–9 merged), release-signed; APK sent to the owner 2026-12-22 for the phone test |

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
   **Won't fix:** no client reads `claimedBy`, and only a few days of rows have the old value.
   Don't edit live rows for it; if a screen ever shows "ran on", map the label there.
4. ~~Debian Chromium lacks H.264/AAC.~~ **Not a bug:** Debian builds Chromium with
   `proprietary_codecs=true` and `ffmpeg_branding="Chrome"`. The warning came from `siphon doctor`
   guessing by the binary's name; it now asks the browser (`MediaSource.isTypeSupported` for
   avc1/mp4a). Don't bundle Google Chrome: Google's terms bar redistributing it, and its H.264
   notice covers personal use only. To confirm in the container: `siphon doctor` should show
   `/usr/bin/chromium (H.264/AAC)`.

## Base test set (vision §9, first slice)

`scripts/eval_corpus.py` runs real public links from `eval/public-corpus.toml` (21 links over
7 kinds, free-licence or public-domain files and published test streams, short clips only),
checks every saved file by bytes and ffprobe, and reports pass or a named reason per kind.
Run it where sites are reachable (the laptop or the container, not the cloud agent):

    uv run python scripts/eval_corpus.py --report eval/reports/$(date +%F).json

**2026-12-22 on the laptop: 13/21, then 17/21** after plain files (`4b920aa`, phone `51ebfb9`).
Video platforms 3/3, embeds and streaming masters 3/3, audio 3/3, media inside pages 3/3,
documents 4/4, images 1/2. Still failing, ranked:

1. **Live** 0/3: one test stream is dead (404, replace the link); an Akamai test stream gives "no
   media found"; a DASH live stream makes ffmpeg exit 183. Live needs its own look.
2. `Category:Big_Buck_Bunny` passes the 200 MB cap: give the corpus entry a limit (not an engine bug).
3. The Wikimedia file page passed on the second run through gallery-dl. The first failure is no longer
   labelled `auth_required`: only gallery-dl's own sign-in exit flag says that now.

Social posts, ad-heavy players and file-host links go in a private corpus outside git
(`--corpus ~/siphon-corpus.toml` or `SIPHON_CORPUS`). Grow toward 200 once the 21 stop
teaching anything new. Not in CI: live sites change and would make CI flaky.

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

## Link intake: identify anything, then let the user choose (owner, 2026-12-22)

The owner's direction for the next big piece, modelled on qBittorrent's "add torrent" dialog.
The plain-file failures in the base test are the first slice of it.

1. **Identify any link** with one cheap look (HEAD, then a ranged GET and a byte sniff): a file of
   any type (PDF, zip, APK, ISO, image) · a media file or stream manifest · a page with media
   (extractor, embed player, browser) · a playlist, channel or album (yt-dlp flat extraction:
   entries in about a second, nothing downloaded) · a post or gallery (gallery-dl) · a plain page
   (saved as a page). `Content-Disposition: attachment` or any non-HTML type means "this is the file".
2. **"What's here" sheet before downloading:** title, source, total size; every item with a
   checkbox, size and quality; select all / none / invert; filter; where to save (folder or
   connector) and a name pattern; start now, queue, or hold.
3. **Smart defaults, user in control** (built, see below): one obvious file starts at once; playlists, galleries and
   anything ambiguous open the sheet. Settings: "always ask", or remember per kind of link.
4. **The picked items become a group** in the job list: pause, retry or cancel the group or any item.
5. **Same everywhere, phone first:** the phone does it on its own; the box and the hub expose the
   same thing as an inspect call that returns the items, then one job per pick with a group id
   (extend `/api/v1` and `docs/api-v1.md`).

Reuse what exists: held jobs and review-first, the box's inspect (`jobs.py`), PR 8's capture sheet
(select all, qualities), PR 6's base test (add playlist, file and gallery links to measure it).

Engineering notes for it:
- **Root cause of the plain-file failures:** `src/siphon/media.py:65` calls a response a file only
  for `video/*`, `audio/*` or a media extension, and `resolve/direct.py` returns `None` otherwise,
  ignoring `Content-Disposition`. The phone's direct probe does the same. Rule: HTML is a page (go
  on to extractors); anything else, or `Content-Disposition: attachment`, is the file.
- **File name:** `Content-Disposition` `filename*=` is RFC 5987 (percent-decode as UTF-8, `+` stays
  `+`), then `filename=`, then the URL's last segment; then "the name follows the bytes".
- **Resume:** trust it only on a 206 with a `Content-Range` total.
- **Contract:** inspect returns `{id, title, size, items:[{name, size, kind, qualities}]}` and is
  cancellable; create takes `{inspectId, pick:[indexes], options}`; an empty pick means all.
- **Playlist sheet controls:** select all, invert, reverse order, a from–to range, drag to select,
  and a live "N selected · size" count.
- **Fast listing:** for a YouTube channel or playlist, the public feed
  (`youtube.com/feeds/videos.xml?channel_id=` or `?playlist_id=`) gives the latest 15 at once;
  yt-dlp `--flat-playlist` gives the full list. Show the feed first, fill in the rest.
- **Folders by kind:** Videos, Music, Pictures, Documents, Compressed, Programs, chosen by
  extension, each changeable.
- **Licences:** Siphon is MIT. Adapt code only from MIT or Apache-2.0 projects, keeping their
  notice; read GPL and AGPL projects for ideas only.

**Smart defaults, as built** (engine `intake.py`, phone `model/Intake.kt`; cases in
`tests/shared/link_rules.json`, read by both test suites, so change a rule there first):
- Kinds: file and video start; playlist, gallery and other ask. Each can be changed, "always ask" wins.
  A live stream and a list too long to count always ask.
- Phone: only a link the person just shared may start by itself. A link opened from a web page, one
  Android delivers again after a rotation, text with several links, and a link typed in the app all wait
  on the sheet. Touching any option also stops it.
- Engine: `siphon` asks on a terminal only. The API has `"hold": "auto"`; the hub doesn't know it yet
  (it holds the job, so nothing starts unasked).
- Not built: "where to save" and a name pattern on the sheet, and picking single photos of a gallery.

## Before the next release

1. Phone test (next section), with a build that has this morning's playlist work and smart defaults.
2. Base test on the laptop: `scripts/eval_corpus.py`, 17/21 before these changes.
3. Bump the version in `pyproject.toml`, `src/siphon/__init__.py`, `extension/host/siphon_host.py`,
   `extension/manifest.json` and `android/app/build.gradle.kts` (`versionCode` too, still 400).
4. Release-signed APKs from the laptop. The v0.4.0 APK was signed with a debug key, so Android won't
   update over it: the release notes must say to uninstall 0.4.0 first.
5. Tag, release and any hub deploy are the owner's call.

## Next, in order

1. **Phone test** (owner's phone, APK from 2026-12-22): share `https://vimeo.com/1251800528`
   on-device → expect `embed` in `tried` and a playable file; a >10 min download with the phone
   locked; a YouTube link and the Vimeo link to the hub → both jobs `container:cloud`, files in the
   vault. When the hub part passes, retire the laptop relay (disable `siphon-serve.service`, the
   `siphon-box` tunnel and the `box-relay.antharmaya.com` route).
2. **Link intake** (section above). Done: plain files and declared documents, engine and phone.
   Done: playlists on the command line and the phone, and smart defaults.
   Next: the inspect API (`inspectId`, `pick`, a group id), the box and hub half of the sheet; then live.
3. Re-run the base test after each fix; grow the corpus where it stops teaching anything new.
4. Vision phases 2–6 (connectors, Docker self-host compose, auth bridge, organizer, release).

## Gotchas

- `cf` CLI: use its own login; a stray `CLOUDFLARE_API_TOKEN` for another account gives 403 on D1.
- D1 queries: `npx cf d1 query <db-id> --sql "..."`. Pair codes: 10 chars from
  `23456789ABCDEFGHJKMNPQRSTUVWXYZ`, stored as sha256 hex, minted via Access at `/api/pair/code`.
- Gradle on the laptop: cap memory (`systemd-run --user --scope -p MemoryMax=6G`),
  `--max-workers=1`, and build releases with `./gradlew --stop` first and `--no-daemon`: a daemon
  left from the test run got the release build killed twice.
- Hub deploy from the laptop needs a temporary `DOCKER_CONFIG` holding `{"auths":{}}` (plus the
  `cli-plugins` and `buildx` folders linked in): Docker's `desktop` credential store fails there.
