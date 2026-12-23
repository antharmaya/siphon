# Using Siphon on a computer

The command line, the desktop app, the browser button, your phone as a remote, and your own cloud. For the
Android app, see the [front page](../README.md); for what happens inside, [how it works](how-it-works.md).

```bash
siphon 'https://example.com/a-page-with-a-video'       # any page with a video
siphon 'https://example.com/a-post'                    # a post: its video, or every picture
siphon 'blob:https://site.example/uuid'                # tab-only video: opens the page, records it
siphon queue add URL URL URL && siphon queue run -N 3  # line them up, three at a time
siphon setup engine && siphon app                      # background engine and the desktop app
siphon doctor                                          # what works here, and the fix for what doesn't
```

## Install, other ways

```bash
uv tool install "antharmaya-siphon @ git+https://github.com/antharmaya/siphon"               # CLI + engine
uv tool install "antharmaya-siphon[app] @ git+https://github.com/antharmaya/siphon"          # + Qt desktop app
uv tool install "antharmaya-siphon[impersonate] @ git+https://github.com/antharmaya/siphon"  # + TLS impersonation (+38 MB)
```

The package is `antharmaya-siphon` (PyPI's plain `siphon` is an unrelated weather library);
the command is `siphon`. On Windows, install uv from PowerShell
(`irm https://astral.sh/uv/install.ps1 | iex`), then run the same `uv tool install` and
`siphon setup -y`.

`siphon setup` downloads ffmpeg, deno, rclone or cloudflared from their official releases into
`~/.local/share/siphon/bin`, checks the published SHA-256 where one exists, and runs each binary
once before installing it. `siphon doctor` lists every capability, what it needs, and the
command that fixes it.

## Everyday commands

```bash
siphon URL                          # best stream, any page
siphon -F URL                       # list everything found, download nothing
siphon -j URL                       # same, as JSON (cookies redacted)
siphon -p URL                       # choose which candidate
siphon --all URL                    # every distinct stream on the page
siphon -B URL                       # browse mode: you drive Chrome, siphon catches what plays
siphon -a urls.txt -o ~/research    # batch
siphon --cookies-from-browser chrome URL   # your login, this site's cookies only
siphon -f 'bv*[height<=1080]+ba' URL       # yt-dlp format selection passes through
siphon -x URL                       # audio only
siphon -P compat URL                # H.264+AAC MP4: plays on any phone/TV/editor/WhatsApp
siphon -P archive URL               # best + metadata, chapters, subs, thumbnail, info.json (MKV)
siphon --live-duration 600 URL      # record 10 minutes of a live stream
siphon --sponsorblock URL           # cut sponsor segments (comma list to add intro,outro,...)
siphon --section 1:30-2:45 URL      # download only that span
siphon -r 2M URL                    # cap speed
siphon --archive seen.txt -a list.txt   # batch, skip anything already downloaded
siphon --proxy socks5h://127.0.0.1:1080 URL   # route through a tunnel (env: SIPHON_PROXY)
siphon queue add URL... [flags]     # queue jobs (flags stored per job); list / run -N 3 / pause / resume / clear / rm ID
```

### Where downloads go

Siphon asks once, in whichever place you use first: the terminal, the desktop app or the browser button. All three
follow the answer.

```bash
siphon setup folder                 # asks, and says where downloads go now
siphon setup folder ~/Films         # sets it
siphon -o ~/research URL            # this one time, somewhere else
```

If the folder is gone (a disk that isn't plugged in, say), Siphon tells you and puts nothing anywhere else. A script is
never asked: until someone has chosen, its files land in the folder it runs in. `SIPHON_DOWNLOAD_DIR` goes before the answer.

Blocked sites are diagnosed in about 4 s instead of hanging: siphon tells an ISP DNS sinkhole
(fixable with any proxy) apart from a platform geofence (needs an exit in another country).
`SIPHON_PROXY_DOMAINS=one.example,two.example` routes only those sites through the tunnel.

Every download is appended to `<output>/siphon.jsonl` with the page URL, the media URL, a
timestamp and the SHA-256: provenance for research use. `--no-log` turns it off.

## Your phone, anywhere: `siphon serve`

Run siphon on your computer (or a small server) and use it from your phone. Paste a link, choose
**this device** (the file lands in the phone's Downloads) or **the box** (it stays on the computer),
and watch it live.

```bash
siphon serve --tailscale     # private: only your own devices, through your tailnet (recommended)
siphon serve                 # this machine only: http://127.0.0.1:8765
siphon serve --cloudflare    # a public https link with no account; pairing is still required
siphon serve pair            # a new pairing code (and QR) for another device
```

Scan the QR code it prints, or type the 8-digit code, once per device. To run an always-on box
(an old laptop, a Pi, a small VPS) with downloads landing in your own R2 bucket, see
[docs/self-host.md](self-host.md). On the phone, *Add to Home
Screen* gives it an icon. None of these opens a port on your router, so it works behind CGNAT,
and the tunnel closes when siphon stops.

How it stays private: it listens on 127.0.0.1 unless you choose otherwise, answers only to
hostnames it knows (no DNS rebinding), pairs each device with a one-time code (10 minutes, five
tries), and accepts *what* to download (a link, a quality, a destination), never command-line
flags. It only fetches http(s) links, never this machine's own addresses or cloud-metadata ones.
It serves back only the files a job saved, from inside the download folder.

## Desktop app and background engine

If you want a persistent background downloader and a desktop UI alongside the CLI:

```bash
siphon setup engine            # run `siphon serve` in the background at login (systemd --user)
siphon app                     # open the Qt download manager (requires the [app] extra)
siphon setup app --autostart   # add desktop launcher + start quietly in the tray at login
```

When the engine is running, `siphon queue`, the phone web UI, the browser extension, and the
desktop app all share one SQLite-backed queue over the local HTTP API ([docs/api-v1.md](api-v1.md)):
review formats before downloading, cap global speed and concurrency from the tray or status bar,
and inspect per-job diagnosis and live logs.

## Straight to your own cloud

```bash
siphon setup rclone                 # once: fetches rclone (no sudo)
siphon cloud add gdrive             # signs in to your Google Drive in the browser
siphon URL --to gdrive:siphon       # download, upload, remove the local copy (--keep keeps it)
siphon cloud default gdrive:siphon  # then: --to cloud, and the phone shows it under "Save to"
```

Anything [rclone](https://rclone.org/overview/) speaks works: the big cloud drives,
pCloud, Cloudflare R2 (`siphon cloud add r2 --type r2 access_key_id=… secret_access_key=… endpoint=…`),
S3, B2, WebDAV, SFTP. Your sign-in stays in rclone's own config; siphon never sees or sends it.
The provenance record keeps the SHA-256 of what was uploaded and where it went.

## The browser button

[`extension/`](../extension/) adds a compact circular download button in the top-right corner of
every video and image in Chromium browsers (Chrome, Vivaldi, Brave, Edge, Codex) and in Firefox,
Zen, and LibreWolf. Mounted inside the player when possible so it scrolls without lag and stays
hidden behind open modals and dialogs, the button tracks progress around its ring without changing
size or cluttering the video with text: Siphon's mark, a ring around it that turns while it looks
and fills from 0 to 100% while the file arrives, and a green check (hover to copy the file path) when
it's saved. Multi-image posts offer *this one*, *all*, or *cancel*.

```bash
siphon setup browser    # once: lets the extension hand streams to this siphon
```

Then reload the extension. That works for the Chrome Web Store build, the Firefox build and the
GitHub zip alike; loading the extension from source is in [extension/README.md](../extension/README.md).

A Flatpak or Snap browser is sandboxed and can't start a program on your computer. There, run
`siphon serve`, and in the extension's popup choose **My own Siphon** with `http://127.0.0.1:8765`
and the token from `siphon serve token`. `siphon setup browser` tells you when that applies.

## Formats

siphon never re-encodes. It chooses among the streams a site serves and stream-copies them.
`-P best` (default) takes the highest quality, usually AV1. `-P compat` prefers
H.264 + AAC in MP4, which is hardware-decoded on GPUs without AV1 support (anything before
Intel 11th gen / NVIDIA RTX 30). `-P archive` keeps everything in MKV, and where
the same format is served at different bitrates it samples several answers and keeps the richest
(measured: 374 vs 711 kbps).

See [docs/design.md](design.md) for the decisions behind the server, the clouds and the mark.
