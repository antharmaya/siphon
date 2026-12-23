<p align="center">
  <img src="assets/hero.svg" alt="Siphon: four streams of colour flow in and wind into one mark" width="100%">
</p>

<h1 align="center">Any link becomes yours.</h1>

<p align="center">
Videos, music, pictures, papers, whole playlists. Share the link, see what it is, keep it.<br>
Free and open, on your phone, your computer and in your browser. No account, no ads, no tracking. The Android app speaks 21 languages.
</p>

<p align="center">
  <a href="#on-your-phone"><b>Get it for Android</b></a>
  &nbsp;&nbsp;&nbsp;
  <a href="#on-your-computer"><b>On your computer</b></a>
  &nbsp;&nbsp;&nbsp;
  <a href="#in-your-browser"><b>In your browser</b></a>
</p>

<p align="center"><img src="assets/shots/phones.webp" alt="Four screens of the Android app: Home with a film arriving, the sheet that comes up over any app, an album where every video says so, and the library" width="100%"></p>

## Share it, see it, keep it

**It comes to you.** Share a link from any app and a small sheet rises over it. One tap, and you are back where you were
while the picture goes up into the notifications.

**It looks before it leaps.** Siphon tells you what a link holds: one video, six pictures, a paper's PDF, a
channel of hundreds. You take all of it, or just the ones you touch.

**It fits the device in your hand.** Siphon asks your phone how sharp its screen is and what its chip can play,
and gets that. Want the finest there is instead? One tap, and it says what that costs.

**It holds its place.** Pause, lose the signal, lock the phone: the download carries on from where it was. Three run
side by side, or as many as you choose.

**It checks its work.** A file is only called saved once Siphon has opened it and found it whole. A sign-in page
named `.mp4` never reaches your library.

**It's all yours.** Files land in your own Downloads folder, and nothing goes through a server of ours.

<p align="center"><img src="assets/shots/more.webp" alt="Four more screens: a video and its choices, a download filling its own picture, what goes on inside a download, and settings that show each choice live" width="100%"></p>

## On your phone

1. On your phone, open the [newest release](https://github.com/antharmaya/siphon/releases/latest) and tap **siphon-android.apk**
   (28 MB, for Android 8 and newer).
2. Open the file. Android asks once whether your browser may install apps; say yes, then **Install**.
3. Share a link to Siphon from any app, or copy one and open Siphon.

A newer version installs over the old one and keeps everything. Siphon renews the part that reads sites by itself, in between.

## What it can get

| | |
|---|---|
| **Video and sound** | Videos, playlists and channels, live streams, just the sound, or only the part you name |
| **Songs** | Paste a link to a song, an album or a playlist. When it only plays in its own app, Siphon shows where the same song is open and you pick; its name, artist and cover go inside |
| **Pictures** | Every picture of a post at full size, whole galleries, and the digitised books of libraries and museums |
| **Albums** | A page of small pictures that each lead somewhere: Siphon says which are videos, and brings the real files |
| **Files and papers** | Any file behind a link, on several connections at once; the PDF behind a paper's page |
| **Projects** | A link to a code project: all of it, its newest release, one folder, or the app built for your phone |
| **Shared clouds** | Files and whole folders people share from their cloud drives, documents as PDF or Word |
| **Torrents** | Magnet links and torrent files: see what's inside first, take only what you want |
| **A whole page** | Every picture it shows, at the largest size, and every file it links to |
| **What only shows while it plays** | Siphon's own browser: play it on the page, and what plays can be kept |

## On your computer

```bash
curl -fsSL https://raw.githubusercontent.com/antharmaya/siphon/master/install.sh | sh
siphon 'https://example.com/a-page-with-a-video'
```

No sudo needed. It asks once where downloads should go; the app and the browser button follow the same answer.
The same engine has a desktop app (`siphon app`), a queue, and a web page your phone can open
(`siphon serve`). It can send files straight to your own cloud storage or NAS.
[Everything it can do](docs/usage.md)

## In your browser

A small button on every video and picture, in Chrome, Brave, Edge, Vivaldi, Firefox and their cousins. One click
hands it to the Siphon on your computer. [Set it up](docs/usage.md#the-browser-button)

## To the places that are yours

The phone sends files by itself to your Nextcloud or NAS, an R2, S3 or Backblaze bucket, a memory card or a USB drive:
one file, a whole handful, or a copy of everything you save. It checks each one arrived whole.

## Your devices, together

Paste a link on your own Siphon page from any computer and it goes straight to your phone, which fetches it.
Or start on the phone and let your computer, a server at home or your own Cloudflare account do the heavy part; the
files come back to you. What you choose on one, the quality, the names, the colours, is there on the others; each keeps
its own folder. You pair them with a code, and nobody sits in between. [Run your own](docs/self-host.md)

## Yours alone

No account, no ads, no telemetry. Nothing about you is sent anywhere, and your files stay where you put them. What you
keep is your own choice.

## Look inside

| | |
|---|---|
| [How it works](docs/how-it-works.md) | From a link to a file, step by step |
| [Using it on a computer](docs/usage.md) | Every command |
| [API](docs/api-v1.md) | Queue downloads from your own scripts |
| [Design notes](docs/design.md) | Why it is built this way |
| [Contributing](CONTRIBUTING.md) | Where a fix or a new site belongs |

<details>
<summary>Build the Android app</summary>

```bash
android/native/build.sh                        # once: the engines the app carries, about 10 minutes
cd android && ./gradlew installDebug           # needs the Android SDK and Java 17
```
</details>

MIT, see [LICENSE](LICENSE). Siphon stands on [yt-dlp](https://github.com/yt-dlp/yt-dlp),
[FFmpeg](https://ffmpeg.org), [Python](https://python.org) and others, each under its own licence
([what the app carries](android/NOTICE)). The photos above are NASA's.

<p align="center">Made at <a href="https://antharmaya.com">Antharmaya Labs</a></p>
